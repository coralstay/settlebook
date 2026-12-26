// ---
// title: settlebook-api/reconciliation/infra/ExternalReconciliationSourceRepository
// description: '2계층 외부 정본 대사용 영업일별 내부 주문 순이동 키·전송 전표 키·진행 중 전표 키를 추출하는 jOOQ 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] 2계층 외부 정본 대사 키 추출 로직을 1계층 집계와 JPA 감사 저장에서 분리해
//   메서드 길이와 순환 복잡도를 낮춰야 한다.
// [동작] 당일 완료 주문(+), 당일 취소 이벤트(-), 당일 부분 환불 이벤트(-)를 단계별 누적기로 합산해
//   순이동 주문 키 목록을 산출하고, 당일 SENT 및 PENDING/FAILED 전표 키 목록을 조회한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest 및 SettlementIntegrityRegressionTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 REPEATABLE READ 트랜잭션 안에서 실행해야 한다.

package com.settlebook.api.reconciliation.infra;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.ORDER_CANCELLATION_EVENTS;
import static com.settlebook.api.jooq.Tables.ORDER_REFUND_EVENTS;

import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ read adapter extracting internal order-movement and voucher keys for Tier-2 external reconciliation.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ExternalReconciliationSourceRepository {

	private final DSLContext dsl;

	public Map<String, Long> findInFlightVoucherAmountsForDate(LocalDate businessDate) {
		Field<Long> effectiveTotal = ReconciliationAggregationRepository.effectiveVoucherTotalField().as("effective_total_krw");
		Map<String, Long> amountsByKey = new LinkedHashMap<>();
		dsl.select(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY, effectiveTotal)
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.in(VoucherStatus.PENDING.name(), VoucherStatus.FAILED.name()))
			.fetch()
			.forEach(record -> amountsByKey.put(
				record.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY).trim(),
				record.get(effectiveTotal)
			));
		return Map.copyOf(amountsByKey);
	}

	public Map<String, Long> findVoucherAmountsByIdempotencyKeys(LocalDate businessDate, Set<String> idempotencyKeys) {
		if (idempotencyKeys == null || idempotencyKeys.isEmpty()) {
			return Map.of();
		}
		Field<Long> effectiveTotal = ReconciliationAggregationRepository.effectiveVoucherTotalField().as("effective_total_krw");
		Map<String, Long> amountsByKey = new LinkedHashMap<>();
		dsl.select(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY, effectiveTotal)
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY.in(idempotencyKeys))
			.fetch()
			.forEach(record -> amountsByKey.put(
				record.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY).trim(),
				record.get(effectiveTotal)
			));
		return Map.copyOf(amountsByKey);
	}

	public List<ExternalReconciliationEvaluator.InternalOrderRecord> findOrderKeysForDate(LocalDate businessDate) {
		Map<OrderKey, Long> netByOrder = new LinkedHashMap<>();
		Set<OrderKey> offsetByCancelOrRefund = new LinkedHashSet<>();

		accumulateCompletedOrders(businessDate, netByOrder);
		accumulateCancellations(businessDate, netByOrder, offsetByCancelOrRefund);
		accumulatePartialRefunds(businessDate, netByOrder, offsetByCancelOrRefund);

		return toActiveOrderRecords(netByOrder, offsetByCancelOrRefund);
	}

	public List<ExternalReconciliationEvaluator.InternalSentVoucherRecord> findSentVoucherKeysForDate(LocalDate businessDate) {
		Field<Long> effectiveTotal = ReconciliationAggregationRepository.effectiveVoucherTotalField().as("effective_total_krw");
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
			.fetch(record -> new ExternalReconciliationEvaluator.InternalSentVoucherRecord(
				record.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
				record.get(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO),
				record.get(effectiveTotal)
			));
	}

	private void accumulateCompletedOrders(LocalDate businessDate, Map<OrderKey, Long> netByOrder) {
		dsl.select(
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				NORMALIZED_ORDERS.NET_PAYMENT_KRW
			)
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.BUSINESS_DATE.eq(businessDate))
			.fetch()
			.forEach(record -> {
				OrderKey key = OrderKey.of(
					record.get(NORMALIZED_ORDERS.PLATFORM_CODE),
					record.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID)
				);
				netByOrder.merge(key, record.get(NORMALIZED_ORDERS.NET_PAYMENT_KRW), Math::addExact);
			});
	}

	private void accumulateCancellations(
		LocalDate businessDate,
		Map<OrderKey, Long> netByOrder,
		Set<OrderKey> offsetByCancelOrRefund
	) {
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
				OrderKey key = OrderKey.of(
					record.get(NORMALIZED_ORDERS.PLATFORM_CODE),
					record.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID)
				);
				offsetByCancelOrRefund.add(key);
				netByOrder.merge(key, -record.get(ORDER_CANCELLATION_EVENTS.CANCELLED_NET_PAYMENT_KRW), Math::addExact);
			});
	}

	private void accumulatePartialRefunds(
		LocalDate businessDate,
		Map<OrderKey, Long> netByOrder,
		Set<OrderKey> offsetByCancelOrRefund
	) {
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
				OrderKey key = OrderKey.of(
					record.get(NORMALIZED_ORDERS.PLATFORM_CODE),
					record.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID)
				);
				offsetByCancelOrRefund.add(key);
				netByOrder.merge(key, -record.get(ORDER_REFUND_EVENTS.REFUND_AMOUNT_KRW), Math::addExact);
			});
	}

	private static List<ExternalReconciliationEvaluator.InternalOrderRecord> toActiveOrderRecords(
		Map<OrderKey, Long> netByOrder,
		Set<OrderKey> offsetByCancelOrRefund
	) {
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

	private record OrderKey(String platformCode, String externalOrderId) {
		static OrderKey of(String platformCode, String externalOrderId) {
			return new OrderKey(platformCode.trim().toUpperCase(Locale.ROOT), externalOrderId.trim());
		}
	}
}
