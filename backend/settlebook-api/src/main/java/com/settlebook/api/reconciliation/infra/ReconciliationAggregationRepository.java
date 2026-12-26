// ---
// title: settlebook-api/reconciliation/infra/ReconciliationAggregationRepository
// description: '1계층 3자 대사(주문·원장·일별 정산 프로젝션·ERP 전표 합계)를 단일 패스로 집계하는 jOOQ 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] 1계층 3자 대사의 다중 테이블 합계 집계를 2계층 키 추출 및 JPA 감사 기록 저장소에서 분리해
//   단일 책임과 파일 길이 상한을 유지해야 한다.
// [동작] 주문부 순이동, 일별 정산 프로젝션 차액, 미전표 원분개 건수, 원장 플랫폼 순이동,
//   원장 유형별 합계 및 ERP 전표 상태별 합계·건수를 jOOQ FILTER 패스로 집계한다.
// [확인] M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 REPEATABLE READ 트랜잭션 안에서 실행해야 한다.

package com.settlebook.api.reconciliation.infra;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.ORDER_CANCELLATION_EVENTS;
import static com.settlebook.api.jooq.Tables.ORDER_REFUND_EVENTS;
import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static com.settlebook.api.jooq.Tables.TENANT_SETTLEMENT_RULES;
import static com.settlebook.api.jooq.Tables.VOUCHER_LEDGER_LINKS;

import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ aggregation adapter for Tier-1 3-way reconciliation totals.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReconciliationAggregationRepository {

	private final DSLContext dsl;

	public MoneyKrw sumActiveOrderNetPayments(LocalDate businessDate) {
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

	public MoneyKrw sumDailySettlementProjectionDiscrepancy(LocalDate businessDate) {
		long projectedNetSettlementKrw = dsl.select(
				DSL.coalesce(DSL.sum(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW), BigDecimal.ZERO)
			)
			.from(DAILY_STORE_SETTLEMENTS)
			.where(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();

		Field<String> receivableAccount = ruleAccountCode("platformReceivable", "1080");
		Field<String> deliveryPayableAccount = ruleAccountCode("deliveryFeePayable", "2510");
		Field<String> royaltyPayableAccount = ruleAccountCode("royaltyPayable", "2520");
		Field<Long> signedAmount = signedLedgerLineAmount();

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

	public UnvoucheredOriginalSummary summarizeUnvoucheredOriginalEntries(LocalDate businessDate) {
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
		var record = dsl.select(
				DSL.count(),
				DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO)
			)
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name()))
			.and(DSL.not(hasDirectVoucher))
			.and(DSL.not(hasBatchLink))
			.fetchSingle();
		int count = record.value1() != null ? record.value1() : 0;
		return new UnvoucheredOriginalSummary(count, MoneyKrw.of(record.value2().longValueExact()));
	}

	public int countDeadLetterOutboxEvents(LocalDate businessDate) {
		Integer count = dsl.selectCount()
			.from(OUTBOX_EVENTS)
			.join(ACCOUNTING_VOUCHERS)
			.on(OUTBOX_EVENTS.AGGREGATE_ID.eq(ACCOUNTING_VOUCHERS.ID))
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(OUTBOX_EVENTS.STATUS.eq(OutboxStatus.DEAD_LETTER.name()))
			.and(ACCOUNTING_VOUCHERS.STATUS.ne(VoucherStatus.SENT.name()))
			.fetchSingle()
			.value1();
		return count != null ? count : 0;
	}

	public MoneyKrw sumLedgerPlatformMovement(LocalDate businessDate) {
		Field<String> receivableAccount = ruleAccountCode("platformReceivable", "1080");
		Field<String> commissionAccount = ruleAccountCode("platformCommissionExpense", "8310");
		Field<Long> signedAmount = signedLedgerLineAmount();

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
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(receivableAccount)
				.or(LEDGER_LINES.ACCOUNT_CODE.eq(commissionAccount))
				.or(LEDGER_LINES.ACCOUNT_CODE.eq(SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE)))
			.fetchSingle()
			.value1()
			.longValueExact();
		return MoneyKrw.of(sum);
	}

	public LedgerTotals aggregateLedgerTotals(LocalDate businessDate) {
		var originalSum = DSL.coalesce(
			DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW).filterWhere(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name())),
			BigDecimal.ZERO
		);
		var manualAdjustmentSum = DSL.coalesce(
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
		var record = dsl.select(originalSum, manualAdjustmentSum, partialRefundSum, reversalSum)
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.fetchSingle();
		return new LedgerTotals(
			MoneyKrw.of(record.value1().longValueExact()),
			MoneyKrw.of(record.value2().longValueExact()),
			MoneyKrw.of(record.value3().longValueExact()),
			MoneyKrw.of(record.value4().longValueExact())
		);
	}

	public VoucherTotals aggregateVoucherTotals(LocalDate businessDate, OffsetDateTime stalePendingBefore) {
		Field<Long> effectiveTotal = effectiveVoucherTotalField();
		var isSent = ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.SENT.name());
		var isPending = ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name());
		var isOriginal = LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name());
		var isManualAdjustment = LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()).and(LEDGER_ENTRIES.ORDER_ID.isNull());
		var isPartialRefund = LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()).and(LEDGER_ENTRIES.ORDER_ID.isNotNull());
		var isReversal = LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.REVERSAL.name());

		var sentOriginal = DSL.coalesce(DSL.sum(effectiveTotal).filterWhere(isSent.and(isOriginal)), BigDecimal.ZERO);
		var sentManualAdjustment = DSL.coalesce(DSL.sum(effectiveTotal).filterWhere(isSent.and(isManualAdjustment)), BigDecimal.ZERO);
		var sentPartialRefund = DSL.coalesce(DSL.sum(effectiveTotal).filterWhere(isSent.and(isPartialRefund)), BigDecimal.ZERO);
		var sentReversal = DSL.coalesce(DSL.sum(effectiveTotal).filterWhere(isSent.and(isReversal)), BigDecimal.ZERO);

		var pendingOriginal = DSL.coalesce(DSL.sum(effectiveTotal).filterWhere(isPending.and(isOriginal)), BigDecimal.ZERO);
		var pendingManualAdjustment = DSL.coalesce(DSL.sum(effectiveTotal).filterWhere(isPending.and(isManualAdjustment)), BigDecimal.ZERO);
		var pendingPartialRefund = DSL.coalesce(DSL.sum(effectiveTotal).filterWhere(isPending.and(isPartialRefund)), BigDecimal.ZERO);
		var pendingReversal = DSL.coalesce(DSL.sum(effectiveTotal).filterWhere(isPending.and(isReversal)), BigDecimal.ZERO);

		var pendingCount = DSL.count().filterWhere(isPending);
		var stalePendingCount = DSL.count().filterWhere(isPending.and(ACCOUNTING_VOUCHERS.CREATED_AT.le(stalePendingBefore)));
		var failedCount = DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.FAILED.name()));
		var deadLetterCount = DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.DEAD_LETTER.name()));

		var record = dsl.select(
				sentOriginal,
				sentManualAdjustment,
				sentPartialRefund,
				sentReversal,
				pendingOriginal,
				pendingManualAdjustment,
				pendingPartialRefund,
				pendingReversal,
				pendingCount,
				stalePendingCount,
				failedCount,
				deadLetterCount
			)
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE))) // ---- 1
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle();

		int pending = record.value9();
		int stalePending = Math.min(pending, record.value10());
		return new VoucherTotals(
			MoneyKrw.of(record.value1().longValueExact()),
			MoneyKrw.of(record.value2().longValueExact()),
			MoneyKrw.of(record.value3().longValueExact()),
			MoneyKrw.of(record.value4().longValueExact()),
			MoneyKrw.of(record.value5().longValueExact()),
			MoneyKrw.of(record.value6().longValueExact()),
			MoneyKrw.of(record.value7().longValueExact()),
			MoneyKrw.of(record.value8().longValueExact()),
			pending,
			stalePending,
			record.value11(),
			record.value12()
		);
	}

	public static Field<Long> effectiveVoucherTotalField() {
		return DSL.coalesce(ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW, LEDGER_ENTRIES.TOTAL_DEBIT_KRW);
	}

	private static Field<String> ruleAccountCode(String jsonFieldName, String defaultCode) {
		return DSL.coalesce(
			DSL.jsonbGetAttributeAsText(DSL.jsonbGetAttribute(TENANT_SETTLEMENT_RULES.RULE_SPEC, "accounts"), jsonFieldName),
			DSL.inline(defaultCode)
		);
	}

	private static Field<Long> signedLedgerLineAmount() {
		return DSL.when(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()), LEDGER_LINES.AMOUNT_KRW)
			.otherwise(LEDGER_LINES.AMOUNT_KRW.neg());
	}

	public record LedgerTotals(
		MoneyKrw original,
		MoneyKrw manualAdjustment,
		MoneyKrw partialRefund,
		MoneyKrw reversal
	) {
	}

	public record UnvoucheredOriginalSummary(int count, MoneyKrw totalDebitKrw) {
	}

	public record VoucherTotals(
		MoneyKrw sentOriginal,
		MoneyKrw sentManualAdjustment,
		MoneyKrw sentPartialRefund,
		MoneyKrw sentReversal,
		MoneyKrw pendingOriginal,
		MoneyKrw pendingManualAdjustment,
		MoneyKrw pendingPartialRefund,
		MoneyKrw pendingReversal,
		int pendingCount,
		int stalePendingCount,
		int failedCount,
		int deadLetterCount
	) {
	}
}

// ======== 노트 ========
// 1 파티션 키 복합 조인 조건
//   설명: ledger_entries가 business_date 기준 월별 범위 파티션 테이블이므로 조인에 business_date를 포함해 불필요한 월 파티션 스캔을 제거한다.
//   관련: docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md
//   개념: 파티션 프루닝(Partition Pruning), 복합 파티션 키 조인
