// ---
// title: settlebook-api/reconciliation/ReconciliationRepository
// description: '대량 3자 대사 다중 테이블 집합 집계는 jOOQ로, 단건 감사 스냅샷(ReconciliationRunEntity) 저장은 Spring Data JPA로 분리한 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] DDD(ReconciliationSnapshot 3자 차액 판정) + JPA(단건 감사 스냅샷 및 2계층 차집합 영속화) + jOOQ(대량 3자 대사 및 집합 쿼리)
//   역할 분리를 정확히 구현해 복합 파티션 조인 성능과 단건 쓰기 일관성을 모두 지킨다.
// [동작] 파티션 키(business_date)를 포함한 복합 조인·집계·이력 조회는 jOOQ로 수행하고(플랫폼 순이동 집계는 ORIGINAL/REVERSAL로 한정해
//   수동 ADJUSTMENT 분개로 인한 오탐을 방지), saveSnapshot()과 saveExternalDiff()는 JPA로 불변 감사 레코드를 저장한다.
// [확인] M4ReconciliationAndQueryOptimizationTest, AccountingPeriodAndExternalReconIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.reconciliation;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.RECONCILIATION_RUNS;
import static com.settlebook.api.jooq.Tables.TENANT_SETTLEMENT_RULES;

import com.settlebook.api.domain.settlement.ExternalReconciliationDiffEntity;
import com.settlebook.api.domain.settlement.ExternalReconciliationDiffJpaRepository;
import com.settlebook.api.domain.settlement.ReconciliationRunEntity;
import com.settlebook.api.domain.settlement.ReconciliationRunJpaRepository;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.settlement.engine.SettlementCalculationEngine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Hexagonal persistence adapter splitting bulk 3-way reconciliation set aggregations (jOOQ)
 * from single ReconciliationSnapshot and ExternalReconciliationDiff audit persistence (Spring Data JPA).
 */
@Slf4j
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ReconciliationRepository {

	private static final int MAX_PERSISTED_DIFF_ITEMS = 500;
	private static final LocalDate MIN_FILTER_DATE = LocalDate.of(2000, 1, 1);
	private static final LocalDate MAX_FILTER_DATE = LocalDate.of(2100, 12, 31);

	private final ReconciliationRunJpaRepository reconciliationRunJpaRepository;
	private final ExternalReconciliationDiffJpaRepository externalDiffJpaRepository;
	private final DSLContext dsl;
	private final ObjectMapper objectMapper;

	boolean tryAcquireReconciliationLock(UUID tenantId, LocalDate businessDate) {
		String lockKey = "reconciliation:" + tenantId + ":" + businessDate;
		Boolean acquired = dsl.fetchValue(
			DSL.field("pg_try_advisory_xact_lock(hashtextextended({0}, 0))", Boolean.class, DSL.val(lockKey))
		);
		return Boolean.TRUE.equals(acquired);
	}

	/**
	 * Computes true business-date order-book net platform settlement:
	 * SUM(net_payment_krw for orders completed on businessDate)
	 * - SUM(net_payment_krw for orders reversed on businessDate)
	 * - SUM(total_debit_krw for order-linked partial refund ADJUSTMENT entries on businessDate).
	 * Preserves immutable historical reconciliation even across midnight cancellations and partial refunds.
	 */
	MoneyKrw sumActiveOrderNetPayments(LocalDate businessDate) {
		long completedOnDate = dsl.select(DSL.coalesce(DSL.sum(NORMALIZED_ORDERS.NET_PAYMENT_KRW), BigDecimal.ZERO))
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();

		long reversedOnDate = dsl.select(DSL.coalesce(DSL.sum(NORMALIZED_ORDERS.NET_PAYMENT_KRW), BigDecimal.ZERO))
			.from(LEDGER_ENTRIES)
			.join(NORMALIZED_ORDERS)
			.on(LEDGER_ENTRIES.ORDER_ID.eq(NORMALIZED_ORDERS.ID))
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.REVERSAL.name()))
			.fetchSingle()
			.value1()
			.longValueExact();

		long partialRefundedOnDate = sumLedgerPartialRefunds(businessDate).amountKrw();

		return MoneyKrw.of(Math.subtractExact(Math.subtractExact(completedOnDate, reversedOnDate), partialRefundedOnDate));
	}

	/**
	 * Computes the net platform settlement movement posted in double-entry ledger lines on businessDate
	 * across platform receivable, platform payable (2590), and platform commission expense accounts
	 * for ORIGINAL, REVERSAL, and order-linked partial refund ADJUSTMENT entries (excluding standalone
	 * manual ADJUSTMENT entries so manual non-platform adjustments never cause false-positive mismatches).
	 */
	MoneyKrw sumLedgerPlatformMovement(LocalDate businessDate) {
		Field<String> receivableAcct = DSL.coalesce(
			DSL.field("({0} -> 'accounts' ->> 'platformReceivable')", String.class, TENANT_SETTLEMENT_RULES.RULE_SPEC),
			DSL.inline("1080")
		);
		Field<String> commissionAcct = DSL.coalesce(
			DSL.field("({0} -> 'accounts' ->> 'platformCommissionExpense')", String.class, TENANT_SETTLEMENT_RULES.RULE_SPEC),
			DSL.inline("8310")
		);
		Field<Long> signedAmount = DSL.when(LEDGER_LINES.ENTRY_SIDE.eq("DEBIT"), LEDGER_LINES.AMOUNT_KRW)
			.otherwise(LEDGER_LINES.AMOUNT_KRW.neg());

		long sum = dsl.select(DSL.coalesce(DSL.sum(signedAmount), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.join(LEDGER_ENTRIES)
			.on(LEDGER_LINES.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(LEDGER_LINES.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.leftJoin(TENANT_SETTLEMENT_RULES)
			.on(TENANT_SETTLEMENT_RULES.TENANT_ID.eq(LEDGER_ENTRIES.TENANT_ID)
				.and(TENANT_SETTLEMENT_RULES.VERSION.eq(LEDGER_ENTRIES.RULE_VERSION)))
			.where(LEDGER_LINES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.in(EntryType.ORIGINAL.name(), EntryType.REVERSAL.name())
				.or(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name())
					.and(LEDGER_ENTRIES.ORDER_ID.isNotNull())))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(receivableAcct)
				.or(LEDGER_LINES.ACCOUNT_CODE.eq(commissionAcct))
				.or(LEDGER_LINES.ACCOUNT_CODE.eq(SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE)))
			.fetchSingle()
			.value1()
			.longValueExact();
		return MoneyKrw.of(sum);
	}

	MoneyKrw sumLedgerEntries(LocalDate businessDate, EntryType entryType) {
		long sum = dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(entryType.name()))
			.fetchSingle()
			.value1()
			.longValueExact();
		return MoneyKrw.of(sum);
	}

	MoneyKrw sumLedgerManualAdjustments(LocalDate businessDate) {
		long sum = dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()))
			.and(LEDGER_ENTRIES.ORDER_ID.isNull())
			.fetchSingle()
			.value1()
			.longValueExact();
		return MoneyKrw.of(sum);
	}

	MoneyKrw sumLedgerPartialRefunds(LocalDate businessDate) {
		long sum = dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()))
			.and(LEDGER_ENTRIES.ORDER_ID.isNotNull())
			.fetchSingle()
			.value1()
			.longValueExact();
		return MoneyKrw.of(sum);
	}

	MoneyKrw sumErpVouchersByStatusAndType(LocalDate businessDate, VoucherStatus status, EntryType entryType) {
		Field<Long> effectiveTotal = DSL.coalesce(
			ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
			LEDGER_ENTRIES.TOTAL_DEBIT_KRW
		);
		long sum = dsl.select(DSL.coalesce(DSL.sum(effectiveTotal), BigDecimal.ZERO))
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE))) // ---- 1
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(status.name()))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(entryType.name()))
			.fetchSingle()
			.value1()
			.longValueExact();
		return MoneyKrw.of(sum);
	}

	MoneyKrw sumErpVouchersManualAdjustments(LocalDate businessDate, VoucherStatus status) {
		Field<Long> effectiveTotal = DSL.coalesce(
			ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
			LEDGER_ENTRIES.TOTAL_DEBIT_KRW
		);
		long sum = dsl.select(DSL.coalesce(DSL.sum(effectiveTotal), BigDecimal.ZERO))
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(status.name()))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()))
			.and(LEDGER_ENTRIES.ORDER_ID.isNull())
			.fetchSingle()
			.value1()
			.longValueExact();
		return MoneyKrw.of(sum);
	}

	MoneyKrw sumErpVouchersPartialRefunds(LocalDate businessDate, VoucherStatus status) {
		Field<Long> effectiveTotal = DSL.coalesce(
			ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
			LEDGER_ENTRIES.TOTAL_DEBIT_KRW
		);
		long sum = dsl.select(DSL.coalesce(DSL.sum(effectiveTotal), BigDecimal.ZERO))
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(status.name()))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()))
			.and(LEDGER_ENTRIES.ORDER_ID.isNotNull())
			.fetchSingle()
			.value1()
			.longValueExact();
		return MoneyKrw.of(sum);
	}

	int countVouchersByStatus(LocalDate businessDate, VoucherStatus status) {
		return dsl.selectCount()
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(status.name()))
			.fetchSingle(0, Integer.class);
	}

	int countStalePendingVouchers(LocalDate businessDate, OffsetDateTime staleBefore) {
		return dsl.selectCount()
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name()))
			.and(ACCOUNTING_VOUCHERS.CREATED_AT.le(staleBefore))
			.fetchSingle(0, Integer.class);
	}

	List<ExternalReconciliationEvaluator.InternalOrderRecord> findOrderKeysForDate(LocalDate businessDate) {
		return dsl.select(
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				NORMALIZED_ORDERS.NET_PAYMENT_KRW
			)
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.BUSINESS_DATE.eq(businessDate))
			.fetch(r -> new ExternalReconciliationEvaluator.InternalOrderRecord(
				r.get(NORMALIZED_ORDERS.PLATFORM_CODE),
				r.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID),
				r.get(NORMALIZED_ORDERS.NET_PAYMENT_KRW)
			));
	}

	List<ExternalReconciliationEvaluator.InternalSentVoucherRecord> findSentVoucherKeysForDate(LocalDate businessDate) {
		Field<Long> effectiveTotal = DSL.coalesce(
			ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
			LEDGER_ENTRIES.TOTAL_DEBIT_KRW
		).as("effective_total_krw");
		return dsl.select(
				ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY,
				ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO,
				effectiveTotal
			)
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.SENT.name()))
			.fetch(r -> new ExternalReconciliationEvaluator.InternalSentVoucherRecord(
				r.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
				r.get(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO),
				r.get(effectiveTotal)
			));
	}

	void saveSnapshot(ReconciliationSnapshot snapshot) {
		String detailsJson = objectMapper.writeValueAsString(snapshot.details());
		ReconciliationRunEntity entity = new ReconciliationRunEntity(
			snapshot.id(),
			snapshot.tenantId(),
			snapshot.businessDate(),
			snapshot.status().name(),
			snapshot.platformNetTotal().amountKrw(),
			snapshot.ledgerNetTotal().amountKrw(),
			snapshot.erpVoucherNetTotal().amountKrw(),
			snapshot.discrepancy().amountKrw(),
			detailsJson,
			snapshot.executedAt().toInstant()
		);
		reconciliationRunJpaRepository.saveAndFlush(entity);
	}

	void saveExternalDiff(
		UUID id,
		UUID tenantId,
		ExternalReconciliationEvaluator.ExternalGroundTruthReport report,
		String executedByEmail,
		OffsetDateTime executedAt
	) {
		Map<String, Object> detailsMap = new LinkedHashMap<>();
		detailsMap.put("missingInSettlebookOrders", capList(report.missingInSettlebookOrders()));
		detailsMap.put("extraInSettlebookOrders", capList(report.extraInSettlebookOrders()));
		detailsMap.put("platformAmountDriftOrders", capList(report.platformAmountDriftOrders()));
		detailsMap.put("missingInExternalErpVouchers", capList(report.missingInExternalErpVouchers()));
		detailsMap.put("orphanInExternalErpVouchers", capList(report.orphanInExternalErpVouchers()));
		detailsMap.put("erpAmountDriftVouchers", capList(report.erpAmountDriftVouchers()));
		boolean truncated = report.missingInSettlebookOrders().size() > MAX_PERSISTED_DIFF_ITEMS
			|| report.extraInSettlebookOrders().size() > MAX_PERSISTED_DIFF_ITEMS
			|| report.platformAmountDriftOrders().size() > MAX_PERSISTED_DIFF_ITEMS
			|| report.missingInExternalErpVouchers().size() > MAX_PERSISTED_DIFF_ITEMS
			|| report.orphanInExternalErpVouchers().size() > MAX_PERSISTED_DIFF_ITEMS
			|| report.erpAmountDriftVouchers().size() > MAX_PERSISTED_DIFF_ITEMS;
		detailsMap.put("truncated", truncated);

		String reasonCodesJson = objectMapper.writeValueAsString(report.reasonCodes());
		String detailsJson = objectMapper.writeValueAsString(detailsMap);
		ExternalReconciliationDiffEntity entity = new ExternalReconciliationDiffEntity(
			id,
			tenantId,
			report.businessDate(),
			report.status(),
			report.alertable(),
			reasonCodesJson,
			report.internalRun().id(),
			report.externalPlatformOrderCount(),
			report.internalOrderCount(),
			report.externalErpVoucherCount(),
			report.internalSentVoucherCount(),
			report.missingInSettlebookOrders().size(),
			report.extraInSettlebookOrders().size(),
			report.platformAmountDriftOrders().size(),
			report.missingInExternalErpVouchers().size(),
			report.orphanInExternalErpVouchers().size(),
			report.erpAmountDriftVouchers().size(),
			detailsJson,
			executedByEmail,
			executedAt.toInstant()
		);
		externalDiffJpaRepository.saveAndFlush(entity);
	}

	List<ReconciliationService.ExternalReconciliationDiffView> findExternalDiffs(
		UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to
	) {
		List<ExternalReconciliationDiffEntity> entities = (from == null && to == null)
			? externalDiffJpaRepository.findTop50ByTenantIdOrderByBusinessDateDescExecutedAtDesc(tenantId)
			: externalDiffJpaRepository.findTop50ByTenantIdAndBusinessDateBetweenOrderByBusinessDateDescExecutedAtDesc(
				tenantId,
				from != null ? from : MIN_FILTER_DATE,
				to != null ? to : MAX_FILTER_DATE
			);
		return entities.stream().map(this::toExternalDiffView).toList();
	}

	private ReconciliationService.ExternalReconciliationDiffView toExternalDiffView(ExternalReconciliationDiffEntity e) {
		return new ReconciliationService.ExternalReconciliationDiffView(
			e.getId(),
			e.getBusinessDate(),
			e.getStatus(),
			e.isAlertable(),
			parseStringListSafely(e.getId(), e.getReasonCodesJson()),
			e.getInternalRunId(),
			e.getExternalPlatformOrderCount(),
			e.getInternalOrderCount(),
			e.getExternalErpVoucherCount(),
			e.getInternalSentVoucherCount(),
			e.getMissingInSettlebookCount(),
			e.getExtraInSettlebookCount(),
			e.getPlatformAmountDriftCount(),
			e.getMissingInErpCount(),
			e.getOrphanInErpCount(),
			e.getErpAmountDriftCount(),
			parseJsonObjectSafely(e.getId(), e.getDetailsJson()),
			e.getExecutedByEmail(),
			OffsetDateTime.ofInstant(e.getExecutedAt(), ZoneOffset.UTC)
		);
	}

	private static List<String> capList(List<String> items) {
		if (items.size() <= MAX_PERSISTED_DIFF_ITEMS) {
			return items;
		}
		return items.subList(0, MAX_PERSISTED_DIFF_ITEMS);
	}

	@SuppressWarnings("unchecked")
	private List<String> parseStringListSafely(UUID diffId, String rawJson) {
		if (rawJson == null || rawJson.isBlank()) {
			return List.of("MATCHED");
		}
		try {
			List<Object> raw = objectMapper.readValue(rawJson, List.class);
			if (raw == null || raw.isEmpty()) {
				return List.of("MATCHED");
			}
			return raw.stream().map(String::valueOf).toList();
		} catch (JacksonException ex) {
			log.error("Corrupted external reconciliation reasonCodes JSONB diffId={}", diffId, ex);
			return List.of("CORRUPTED_REASON_CODES");
		}
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> parseJsonObjectSafely(UUID diffId, String rawJson) {
		if (rawJson == null || rawJson.isBlank()) {
			return Map.of();
		}
		try {
			Map<String, Object> parsed = objectMapper.readValue(rawJson, Map.class);
			return parsed != null ? parsed : Map.of();
		} catch (JacksonException ex) {
			log.error("Corrupted external reconciliation details JSONB diffId={}", diffId, ex);
			return Map.of("corruptedDetails", true);
		}
	}

	List<ReconciliationService.ReconciliationRunView> findRuns(LocalDate from, LocalDate to) {
		var query = dsl.selectFrom(RECONCILIATION_RUNS).where(DSL.trueCondition());
		if (from != null) {
			query = query.and(RECONCILIATION_RUNS.BUSINESS_DATE.ge(from));
		}
		if (to != null) {
			query = query.and(RECONCILIATION_RUNS.BUSINESS_DATE.le(to));
		}
		return query.orderBy(RECONCILIATION_RUNS.BUSINESS_DATE.desc(), RECONCILIATION_RUNS.EXECUTED_AT.desc())
			.limit(100)
			.fetch(rec -> {
				Map<String, Object> parsedDetails = parseDetailsSafely(rec.getId(), rec.getDetails());
				return new ReconciliationService.ReconciliationRunView(
					rec.getId(),
					rec.getBusinessDate(),
					rec.getStatus(),
					rec.getPlatformTotalKrw(),
					rec.getLedgerTotalKrw(),
					rec.getErpVoucherTotalKrw(),
					rec.getDiscrepancyKrw(),
					parsedDetails,
					rec.getExecutedAt()
				);
			});
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> parseDetailsSafely(UUID runId, JSONB rawDetails) {
		if (rawDetails == null || rawDetails.data() == null || rawDetails.data().isBlank()) {
			return Map.of();
		}
		try {
			Map<String, Object> parsed = objectMapper.readValue(rawDetails.data(), Map.class);
			return parsed != null ? parsed : Map.of();
		} catch (JacksonException ex) {
			log.error("Corrupted reconciliation details JSONB runId={}", runId, ex);
			return Map.of("corruptedDetails", true);
		}
	}
}

// ======== 노트 ========
// 1 파티션 키 복합 조인 조건
//   설명: ledger_entries가 business_date 기준 월별 범위 파티션 테이블이므로 조인에 business_date를 포함해 불필요한 월 파티션 스캔을 제거한다.
//   관련: docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md
//   개념: 파티션 프루닝(Partition Pruning), 복합 파티션 키 조인
