// ---
// title: settlebook-api/reconciliation/ReconciliationRepository
// description: '대량 3자 대사 다중 테이블 집합 집계는 jOOQ로, 단건 감사 스냅샷(ReconciliationRunEntity) 저장은 Spring Data JPA로 분리한 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] DDD(ReconciliationSnapshot 3자 차액 판정) + JPA(단건 감사 스냅샷 및 2계층 차집합 영속화) + jOOQ(대량 3자 대사 및 집합 쿼리)
//   역할 분리를 정확히 구현해 복합 파티션 조인 성능과 단건 쓰기 일관성을 모두 지킨다.
// [동작] 파티션 키(business_date)를 포함한 복합 조인·집계·이력 조회는 jOOQ로 수행하고(플랫폼 순이동 집계는 ORIGINAL/REVERSAL로 한정해
//   수동 ADJUSTMENT 분개로 인한 오탐을 방지), saveSnapshot()과 saveExternalDiff()는 JPA로 불변 감사 레코드를 저장한다.
// [확인] M4ReconciliationAndQueryOptimizationTest, AccountingPeriodAndExternalReconIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.reconciliation;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.ORDER_CANCELLATION_EVENTS;
import static com.settlebook.api.jooq.Tables.ORDER_REFUND_EVENTS;
import static com.settlebook.api.jooq.Tables.RECONCILIATION_RUNS;
import static com.settlebook.api.jooq.Tables.TENANT_SETTLEMENT_RULES;
import static com.settlebook.api.jooq.Tables.VOUCHER_LEDGER_LINKS;

import com.settlebook.api.domain.settlement.ExternalReconciliationDiffEntity;
import com.settlebook.api.domain.settlement.ExternalReconciliationDiffJpaRepository;
import com.settlebook.api.domain.settlement.ReconciliationRunEntity;
import com.settlebook.api.domain.settlement.ReconciliationRunJpaRepository;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.settlement.engine.SettlementCalculationEngine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

	/**
	 * Computes true business-date order-book net platform settlement strictly independent of ledger_entries
	 * (using immutable order_cancellation_events and order_refund_events instead of self-referencing ledger_entries):
	 * SUM(net_payment_krw completed on businessDate)
	 * - SUM(order_cancellation_events.cancelled_net_payment_krw on businessDate)
	 * - SUM(order_refund_events.refund_amount_krw on businessDate).
	 */
	MoneyKrw sumActiveOrderNetPayments(LocalDate businessDate) {
		long completedOnDate = dsl.select(DSL.coalesce(DSL.sum(NORMALIZED_ORDERS.NET_PAYMENT_KRW), BigDecimal.ZERO))
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();

		long cancelledOnDate = dsl.select(DSL.coalesce(DSL.sum(ORDER_CANCELLATION_EVENTS.CANCELLED_NET_PAYMENT_KRW), BigDecimal.ZERO))
			.from(ORDER_CANCELLATION_EVENTS)
			.where(ORDER_CANCELLATION_EVENTS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();

		long partialRefundedOnDate = dsl.select(DSL.coalesce(DSL.sum(ORDER_REFUND_EVENTS.REFUND_AMOUNT_KRW), BigDecimal.ZERO))
			.from(ORDER_REFUND_EVENTS)
			.where(ORDER_REFUND_EVENTS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();

		return MoneyKrw.of(Math.subtractExact(Math.subtractExact(completedOnDate, cancelledOnDate), partialRefundedOnDate));
	}

	/**
	 * Verifies CQRS projection parity between daily_store_settlements.net_settlement_krw and net double-entry
	 * settlement balance lines (platformReceivable + 2590 + deliveryFeePayable + royaltyPayable) for businessDate.
	 */
	MoneyKrw sumDailySettlementProjectionDiscrepancy(LocalDate businessDate) {
		long projectedNetSettlementKrw = dsl.select(
				DSL.coalesce(DSL.sum(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW), BigDecimal.ZERO)
			)
			.from(DAILY_STORE_SETTLEMENTS)
			.where(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();

		Field<String> receivableAccount = DSL.coalesce(
			DSL.jsonbGetAttributeAsText(DSL.jsonbGetAttribute(TENANT_SETTLEMENT_RULES.RULE_SPEC, "accounts"), "platformReceivable"),
			DSL.inline("1080")
		);
		Field<String> deliveryPayableAccount = DSL.coalesce(
			DSL.jsonbGetAttributeAsText(DSL.jsonbGetAttribute(TENANT_SETTLEMENT_RULES.RULE_SPEC, "accounts"), "deliveryFeePayable"),
			DSL.inline("2510")
		);
		Field<String> royaltyPayableAccount = DSL.coalesce(
			DSL.jsonbGetAttributeAsText(DSL.jsonbGetAttribute(TENANT_SETTLEMENT_RULES.RULE_SPEC, "accounts"), "royaltyPayable"),
			DSL.inline("2520")
		);
		Field<Long> signedAmount = DSL.when(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()), LEDGER_LINES.AMOUNT_KRW)
			.otherwise(LEDGER_LINES.AMOUNT_KRW.neg());

		long ledgerNetSettlementKrw = dsl.select(DSL.coalesce(DSL.sum(signedAmount), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.join(LEDGER_ENTRIES)
			.on(LEDGER_LINES.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(LEDGER_LINES.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.leftJoin(TENANT_SETTLEMENT_RULES)
			.on(TENANT_SETTLEMENT_RULES.TENANT_ID.eq(LEDGER_ENTRIES.TENANT_ID)
				.and(TENANT_SETTLEMENT_RULES.VERSION.eq(LEDGER_ENTRIES.RULE_VERSION)))
			.where(LEDGER_LINES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(receivableAccount)
				.or(LEDGER_LINES.ACCOUNT_CODE.eq(SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE))
				.or(LEDGER_LINES.ACCOUNT_CODE.eq(deliveryPayableAccount))
				.or(LEDGER_LINES.ACCOUNT_CODE.eq(royaltyPayableAccount)))
			.fetchSingle()
			.value1()
			.longValueExact();

		return MoneyKrw.of(Math.subtractExact(projectedNetSettlementKrw, ledgerNetSettlementKrw));
	}

	int countUnvoucheredOriginalEntries(LocalDate businessDate) {
		var hasDirectVoucher = DSL.exists(
			DSL.selectOne()
				.from(ACCOUNTING_VOUCHERS)
				.where(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID))
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE))
		);
		var hasBatchLink = DSL.exists(
			DSL.selectOne()
				.from(VOUCHER_LEDGER_LINKS)
				.where(VOUCHER_LEDGER_LINKS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID))
				.and(VOUCHER_LEDGER_LINKS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE))
		);
		Integer count = dsl.selectCount()
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name()))
			.and(DSL.not(hasDirectVoucher))
			.and(DSL.not(hasBatchLink))
			.fetchSingle()
			.value1();
		return count != null ? count : 0;
	}

	Set<String> findInFlightVoucherKeysForDate(LocalDate businessDate) {
		List<String> keys = dsl.select(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY)
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.in(VoucherStatus.PENDING.name(), VoucherStatus.FAILED.name()))
			.fetch(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY);
		return Set.copyOf(keys);
	}

	/**
	 * Computes the net platform settlement movement posted in double-entry ledger lines on businessDate
	 * using type-safe jOOQ JSONB accessors (zero raw SQL string fragments).
	 */
	MoneyKrw sumLedgerPlatformMovement(LocalDate businessDate) {
		Field<String> receivableAcct = DSL.coalesce(
			DSL.jsonbGetAttributeAsText(DSL.jsonbGetAttribute(TENANT_SETTLEMENT_RULES.RULE_SPEC, "accounts"), "platformReceivable"),
			DSL.inline("1080")
		);
		Field<String> commissionAcct = DSL.coalesce(
			DSL.jsonbGetAttributeAsText(DSL.jsonbGetAttribute(TENANT_SETTLEMENT_RULES.RULE_SPEC, "accounts"), "platformCommissionExpense"),
			DSL.inline("8310")
		);
		Field<Long> signedAmount = DSL.when(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()), LEDGER_LINES.AMOUNT_KRW)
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

	/**
	 * Aggregates all 4 ledger entry categories (ORIGINAL, manual ADJUSTMENT, partial-refund ADJUSTMENT, REVERSAL)
	 * in ONE PostgreSQL FILTER (WHERE ...) pass instead of 4 separate queries.
	 */
	LedgerTotals aggregateLedgerTotals(LocalDate businessDate) {
		var origSum = DSL.coalesce(
			DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW).filterWhere(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name())),
			BigDecimal.ZERO
		);
		var manualAdjSum = DSL.coalesce(
			DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW).filterWhere(
				LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()).and(LEDGER_ENTRIES.ORDER_ID.isNull())
			),
			BigDecimal.ZERO
		);
		var partialRefundSum = DSL.coalesce(
			DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW).filterWhere(
				LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()).and(LEDGER_ENTRIES.ORDER_ID.isNotNull())
			),
			BigDecimal.ZERO
		);
		var reversalSum = DSL.coalesce(
			DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW).filterWhere(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.REVERSAL.name())),
			BigDecimal.ZERO
		);
		var rec = dsl.select(origSum, manualAdjSum, partialRefundSum, reversalSum)
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.fetchSingle();
		return new LedgerTotals(
			MoneyKrw.of(rec.value1().longValueExact()),
			MoneyKrw.of(rec.value2().longValueExact()),
			MoneyKrw.of(rec.value3().longValueExact()),
			MoneyKrw.of(rec.value4().longValueExact())
		);
	}

	/**
	 * Aggregates all SENT ERP voucher totals and unresolved voucher status counts in ONE PostgreSQL FILTER pass
	 * instead of 8 separate scans of accounting_vouchers.
	 */
	VoucherTotals aggregateVoucherTotals(LocalDate businessDate, OffsetDateTime stalePendingBefore) {
		Field<Long> effectiveTotal = effectiveVoucherTotalField();
		var isSent = ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.SENT.name());

		var sentOrig = DSL.coalesce(
			DSL.sum(effectiveTotal).filterWhere(isSent.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name()))),
			BigDecimal.ZERO
		);
		var sentManualAdj = DSL.coalesce(
			DSL.sum(effectiveTotal).filterWhere(
				isSent.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name())).and(LEDGER_ENTRIES.ORDER_ID.isNull())
			),
			BigDecimal.ZERO
		);
		var sentPartialRefund = DSL.coalesce(
			DSL.sum(effectiveTotal).filterWhere(
				isSent.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name())).and(LEDGER_ENTRIES.ORDER_ID.isNotNull())
			),
			BigDecimal.ZERO
		);
		var sentReversal = DSL.coalesce(
			DSL.sum(effectiveTotal).filterWhere(isSent.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.REVERSAL.name()))),
			BigDecimal.ZERO
		);
		var pendingCnt = DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name()));
		var stalePendingCnt = DSL.count().filterWhere(
			ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name())
				.and(ACCOUNTING_VOUCHERS.CREATED_AT.le(stalePendingBefore))
		);
		var failedCnt = DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.FAILED.name()));
		var deadLetterCnt = DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.DEAD_LETTER.name()));

		var rec = dsl.select(
				sentOrig,
				sentManualAdj,
				sentPartialRefund,
				sentReversal,
				pendingCnt,
				stalePendingCnt,
				failedCnt,
				deadLetterCnt
			)
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE))) // ---- 1
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle();

		int pending = rec.value5();
		int stalePending = Math.min(pending, rec.value6());
		return new VoucherTotals(
			MoneyKrw.of(rec.value1().longValueExact()),
			MoneyKrw.of(rec.value2().longValueExact()),
			MoneyKrw.of(rec.value3().longValueExact()),
			MoneyKrw.of(rec.value4().longValueExact()),
			pending,
			stalePending,
			rec.value7(),
			rec.value8()
		);
	}

	private static Field<Long> effectiveVoucherTotalField() {
		return DSL.coalesce(
			ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
			LEDGER_ENTRIES.TOTAL_DEBIT_KRW
		);
	}

	/**
	 * Computes true business-date net per-order movements for Tier-2 External Ground-Truth Reconciliation:
	 * +net_payment_krw for orders completed on businessDate
	 * -cancelled_net_payment_krw for order_cancellation_events posted on businessDate
	 * -refund_amount_krw for order_refund_events posted on businessDate.
	 * Same-day fully cancelled/refunded orders net to 0 KRW and are omitted, whereas active 0-won 100%-coupon
	 * orders are preserved so platform statement drift on free orders cannot hide silently.
	 */
	List<ExternalReconciliationEvaluator.InternalOrderRecord> findOrderKeysForDate(LocalDate businessDate) {
		record OrderKey(String platformCode, String externalOrderId) {
		}
		Map<OrderKey, Long> netByOrder = new LinkedHashMap<>();
		Set<OrderKey> offsetByCancelOrRefund = new LinkedHashSet<>();

		dsl.select(
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				NORMALIZED_ORDERS.NET_PAYMENT_KRW
			)
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.BUSINESS_DATE.eq(businessDate))
			.fetch()
			.forEach(record -> {
				OrderKey key = new OrderKey(
					record.get(NORMALIZED_ORDERS.PLATFORM_CODE).trim().toUpperCase(Locale.ROOT),
					record.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID).trim()
				);
				netByOrder.merge(key, record.get(NORMALIZED_ORDERS.NET_PAYMENT_KRW), Math::addExact);
			});

		dsl.select(
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				ORDER_CANCELLATION_EVENTS.CANCELLED_NET_PAYMENT_KRW
			)
			.from(ORDER_CANCELLATION_EVENTS)
			.join(NORMALIZED_ORDERS)
			.on(ORDER_CANCELLATION_EVENTS.ORDER_ID.eq(NORMALIZED_ORDERS.ID))
			.where(ORDER_CANCELLATION_EVENTS.BUSINESS_DATE.eq(businessDate))
			.fetch()
			.forEach(record -> {
				OrderKey key = new OrderKey(
					record.get(NORMALIZED_ORDERS.PLATFORM_CODE).trim().toUpperCase(Locale.ROOT),
					record.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID).trim()
				);
				offsetByCancelOrRefund.add(key);
				netByOrder.merge(key, -record.get(ORDER_CANCELLATION_EVENTS.CANCELLED_NET_PAYMENT_KRW), Math::addExact);
			});

		dsl.select(
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				ORDER_REFUND_EVENTS.REFUND_AMOUNT_KRW
			)
			.from(ORDER_REFUND_EVENTS)
			.join(NORMALIZED_ORDERS)
			.on(ORDER_REFUND_EVENTS.ORDER_ID.eq(NORMALIZED_ORDERS.ID))
			.where(ORDER_REFUND_EVENTS.BUSINESS_DATE.eq(businessDate))
			.fetch()
			.forEach(record -> {
				OrderKey key = new OrderKey(
					record.get(NORMALIZED_ORDERS.PLATFORM_CODE).trim().toUpperCase(Locale.ROOT),
					record.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID).trim()
				);
				offsetByCancelOrRefund.add(key);
				netByOrder.merge(key, -record.get(ORDER_REFUND_EVENTS.REFUND_AMOUNT_KRW), Math::addExact);
			});

		List<ExternalReconciliationEvaluator.InternalOrderRecord> result = new ArrayList<>();
		for (Map.Entry<OrderKey, Long> entry : netByOrder.entrySet()) {
			if (entry.getValue() != 0L || !offsetByCancelOrRefund.contains(entry.getKey())) {
				result.add(new ExternalReconciliationEvaluator.InternalOrderRecord(
					entry.getKey().platformCode(),
					entry.getKey().externalOrderId(),
					entry.getValue()
				));
			}
		}
		return result;
	}

	record LedgerTotals(
		MoneyKrw original,
		MoneyKrw manualAdjustment,
		MoneyKrw partialRefund,
		MoneyKrw reversal
	) {
	}

	record VoucherTotals(
		MoneyKrw sentOriginal,
		MoneyKrw sentManualAdjustment,
		MoneyKrw sentPartialRefund,
		MoneyKrw sentReversal,
		int pendingCount,
		int stalePendingCount,
		int failedCount,
		int deadLetterCount
	) {
	}

	List<ExternalReconciliationEvaluator.InternalSentVoucherRecord> findSentVoucherKeysForDate(LocalDate businessDate) {
		Field<Long> effectiveTotal = effectiveVoucherTotalField().as("effective_total_krw");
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
		var query = dsl.select(
				RECONCILIATION_RUNS.ID,
				RECONCILIATION_RUNS.BUSINESS_DATE,
				RECONCILIATION_RUNS.STATUS,
				RECONCILIATION_RUNS.PLATFORM_TOTAL_KRW,
				RECONCILIATION_RUNS.LEDGER_TOTAL_KRW,
				RECONCILIATION_RUNS.ERP_VOUCHER_TOTAL_KRW,
				RECONCILIATION_RUNS.DISCREPANCY_KRW,
				RECONCILIATION_RUNS.DETAILS,
				RECONCILIATION_RUNS.EXECUTED_AT
			)
			.from(RECONCILIATION_RUNS)
			.where(DSL.trueCondition());
		if (from != null) {
			query = query.and(RECONCILIATION_RUNS.BUSINESS_DATE.ge(from));
		}
		if (to != null) {
			query = query.and(RECONCILIATION_RUNS.BUSINESS_DATE.le(to));
		}
		return query.orderBy(RECONCILIATION_RUNS.BUSINESS_DATE.desc(), RECONCILIATION_RUNS.EXECUTED_AT.desc())
			.limit(100)
			.fetch(rec -> {
				UUID runId = rec.get(RECONCILIATION_RUNS.ID);
				Map<String, Object> parsedDetails = parseDetailsSafely(runId, rec.get(RECONCILIATION_RUNS.DETAILS));
				return new ReconciliationService.ReconciliationRunView(
					runId,
					rec.get(RECONCILIATION_RUNS.BUSINESS_DATE),
					rec.get(RECONCILIATION_RUNS.STATUS),
					rec.get(RECONCILIATION_RUNS.PLATFORM_TOTAL_KRW),
					rec.get(RECONCILIATION_RUNS.LEDGER_TOTAL_KRW),
					rec.get(RECONCILIATION_RUNS.ERP_VOUCHER_TOTAL_KRW),
					rec.get(RECONCILIATION_RUNS.DISCREPANCY_KRW),
					parsedDetails,
					rec.get(RECONCILIATION_RUNS.EXECUTED_AT)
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
