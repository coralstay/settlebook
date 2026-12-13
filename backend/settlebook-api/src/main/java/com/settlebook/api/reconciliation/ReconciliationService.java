// ---
// title: settlebook-api/reconciliation/ReconciliationService
// description: '배달 주문·복식부기 원장·회계 시스템 전송 전표의 3자 합계를 대조해 차액을 기록하는 대사 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 배달 주문 금액, 복식부기 원장 합계, 회계 전사적 자원 관리 시스템 전송 전표 간 누락이나 차액을 1원 단위로 감지해야 한다.
// [동작] 행 수준 보안 트랜잭션에서 영업일 기준 취소 제외 주문 순결제액, 원장 순합계(ORIGINAL+ADJUSTMENT-REVERSAL),
//   SENT 전표 순합계와 미전송·실패·사서함 전표 건수를 집계해 reconciliation_runs에 저장하고 Micrometer 카운터를 증가시킨다.
// [확인] M4ReconciliationAndQueryOptimizationTest(전송 전 MISMATCHED 감지 및 릴레이 후 MATCHED 전환)와
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 차액 자동 보정 분개는 생성하지 않으며, MATCHED 판정은 원장 대 회계 전송 전표 차액 0원 및 미완료 전표 0건 기준이다.

package com.settlebook.api.reconciliation;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.RECONCILIATION_RUNS;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Performs 3-way financial reconciliation per tenant and business date:
 * 1) Delivery platform normalized order net totals
 * 2) Double-entry ledger net totals (ORIGINAL - REVERSAL)
 * 3) Accounting ERP SENT voucher totals
 */
@Service
public class ReconciliationService {

	private final DSLContext dsl;
	private final TenantTransactionExecutor tenantTx;
	private final ObjectMapper objectMapper;
	private final MeterRegistry meterRegistry;
	private final Clock clock;

	public ReconciliationService(
		DSLContext dsl,
		TenantTransactionExecutor tenantTx,
		ObjectMapper objectMapper,
		MeterRegistry meterRegistry
	) {
		this.dsl = dsl;
		this.tenantTx = tenantTx;
		this.objectMapper = objectMapper;
		this.meterRegistry = meterRegistry;
		this.clock = Clock.systemUTC();
	}

	public ReconciliationRunView runReconciliation(UUID tenantId, LocalDate businessDate) {
		if (businessDate == null) {
			throw new IllegalArgumentException("businessDate must not be null");
		}
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		ReconciliationRunView result = tenantTx.executeAsTenant(tenantId, () -> {
			long platformNetTotal = dsl.select(DSL.coalesce(DSL.sum(NORMALIZED_ORDERS.NET_PAYMENT_KRW), BigDecimal.ZERO))
				.from(NORMALIZED_ORDERS)
				.where(NORMALIZED_ORDERS.BUSINESS_DATE.eq(businessDate))
				.and(NORMALIZED_ORDERS.ORDER_STATUS.ne("CANCELLED"))
				.fetchSingle()
				.value1()
				.longValueExact();

			long ledgerOriginal = sumLedgerEntries(businessDate, "ORIGINAL");
			long ledgerReversal = sumLedgerEntries(businessDate, "REVERSAL");
			long ledgerAdjustment = sumLedgerEntries(businessDate, "ADJUSTMENT");
			long ledgerNetTotal = ledgerOriginal + ledgerAdjustment - ledgerReversal; // ---- 1

			long erpSentOriginal = sumErpVouchersByStatusAndType(businessDate, "SENT", "ORIGINAL");
			long erpSentAdjustment = sumErpVouchersByStatusAndType(businessDate, "SENT", "ADJUSTMENT");
			long erpSentReversal = sumErpVouchersByStatusAndType(businessDate, "SENT", "REVERSAL");
			long erpVoucherNetTotal = erpSentOriginal + erpSentAdjustment - erpSentReversal;

			int pendingVouchers = countVouchersByStatus(businessDate, "PENDING");
			int failedVouchers = countVouchersByStatus(businessDate, "FAILED");
			int deadLetterVouchers = countVouchersByStatus(businessDate, "DEAD_LETTER");

			long discrepancy = ledgerNetTotal - erpVoucherNetTotal;
			boolean matched = discrepancy == 0L && pendingVouchers == 0 && failedVouchers == 0 && deadLetterVouchers == 0; // ---- 2
			String status = matched ? "MATCHED" : "MISMATCHED";

			Map<String, Object> details = new LinkedHashMap<>();
			details.put("ledgerOriginalKrw", ledgerOriginal);
			details.put("ledgerReversalKrw", ledgerReversal);
			details.put("erpSentOriginalKrw", erpSentOriginal);
			details.put("erpSentReversalKrw", erpSentReversal);
			details.put("pendingVoucherCount", pendingVouchers);
			details.put("failedVoucherCount", failedVouchers);
			details.put("deadLetterVoucherCount", deadLetterVouchers);
			String detailsJson = objectMapper.writeValueAsString(details);

			UUID runId = UUID.randomUUID();
			dsl.insertInto(RECONCILIATION_RUNS)
				.set(RECONCILIATION_RUNS.ID, runId)
				.set(RECONCILIATION_RUNS.TENANT_ID, tenantId)
				.set(RECONCILIATION_RUNS.BUSINESS_DATE, businessDate)
				.set(RECONCILIATION_RUNS.STATUS, status)
				.set(RECONCILIATION_RUNS.PLATFORM_TOTAL_KRW, platformNetTotal)
				.set(RECONCILIATION_RUNS.LEDGER_TOTAL_KRW, ledgerNetTotal)
				.set(RECONCILIATION_RUNS.ERP_VOUCHER_TOTAL_KRW, erpVoucherNetTotal)
				.set(RECONCILIATION_RUNS.DISCREPANCY_KRW, discrepancy)
				.set(RECONCILIATION_RUNS.DETAILS, JSONB.jsonb(detailsJson))
				.set(RECONCILIATION_RUNS.EXECUTED_AT, now)
				.execute();

			return new ReconciliationRunView(
				runId,
				businessDate,
				status,
				platformNetTotal,
				ledgerNetTotal,
				erpVoucherNetTotal,
				discrepancy,
				details,
				now
			);
		});

		meterRegistry.counter("settlebook.reconciliations.total", "status", result.status()).increment();
		return result;
	}

	public List<ReconciliationRunView> listRuns(UUID tenantId, LocalDate from, LocalDate to) {
		return tenantTx.executeAsTenant(tenantId, () -> {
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
					@SuppressWarnings("unchecked")
					Map<String, Object> parsedDetails = objectMapper.readValue(rec.getDetails().data(), Map.class);
					return new ReconciliationRunView(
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
		});
	}

	private long sumLedgerEntries(LocalDate businessDate, String entryType) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(entryType))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	private long sumErpVouchersByStatusAndType(LocalDate businessDate, String status, String entryType) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE))) // ---- 3
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(status))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(entryType))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	private int countVouchersByStatus(LocalDate businessDate, String status) {
		return dsl.selectCount()
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(status))
			.fetchSingle(0, Integer.class);
	}

	public record ReconciliationRunView(
		UUID id,
		LocalDate businessDate,
		String status,
		long platformTotalKrw,
		long ledgerTotalKrw,
		long erpVoucherTotalKrw,
		long discrepancyKrw,
		Map<String, Object> details,
		OffsetDateTime executedAt
	) {
	}
}

// ======== 노트 ========
// 1 불변 원장 순합계 산식
//   설명: 원장은 덮어쓰기 없이 추가 전용으로 쌓이므로 당일 순합계는 원본(ORIGINAL)과 조정(ADJUSTMENT) 합에서 역분개(REVERSAL)를 차감해 계산한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, DeliveryEventIngestionService.java
//   개념: 불변 복식부기 원장(Immutable Double-Entry Ledger), 역분개 차감
// 2 무차액·무미완료 일치 불변식
//   설명: 금액 차액이 0원이어도 대기(PENDING)·실패(FAILED)·사서함(DEAD_LETTER) 전표가 남아 있으면 상쇄 착시가 가능하므로 전표 건수 0건까지 함께 요구한다.
//   관련: M4ReconciliationAndQueryOptimizationTest.java, VoucherDispatchService.java
//   개념: 3자 대사 일치 조건(Three-Way Reconciliation Invariant)
// 3 파티션 키 복합 조인 조건
//   설명: ledger_entries가 business_date 기준 월별 범위 파티션 테이블이므로 조인에 business_date를 포함해 불필요한 월 파티션 스캔을 제거한다.
//   관련: docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md
//   개념: 파티션 프루닝(Partition Pruning), 복합 파티션 키 조인
