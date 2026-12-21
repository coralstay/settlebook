// ---
// title: settlebook-api/order/PartialRefundCalculator
// description: '부분 환불 시 상품/배달비 분리·과세/면세 혼합 정수 비례 부가가치세 계산·주문 상태 전이를 수행하는 순수 함수형 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 부분 환불의 상품/배달비 분해, 혼합 과세·면세 BigInteger 정수 안분, 누적 부가가치세 상한,
//   잔여 환불 가능액과 주문 상태 전이 계산을 영속성 트랜잭션(OrderService)에서 분리해
//   단위 테스트 7장(험블 객체·순수 계산 추출) 기준의 빠른 단위·변이 테스트 대상으로 고정해야 한다.
// [동작] 입력: 원 주문 금액·기환불액·기환불 부가세·요청 환불액·반올림 전략 → 처리: 상품/배달비 분리,
//   정수 비례 과세 환불액 및 부가세 상한 적용, 공급가액 하한 보정, 잔여액 및 다음 상태 계산 → 출력: PartialRefundBreakdown.
// [확인] PartialRefundCalculatorTest(단위·PIT 변이 테스트) 및 OrderSearchPartialRefundAndCsvIntegrationTest로 검증한다.
// [한계] 플랫폼 중개수수료 및 로열티의 부분 환불 연동 환급은 포함하지 않으며 순수 원장 조정 금액만 계산한다.

package com.settlebook.api.order;

import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.settlement.rule.RoundingStrategy;
import java.math.BigInteger;

/**
 * Pure zero-I/O calculator for partial refund goods/delivery split, integer VAT proration,
 * and post-refund order status transitions (Humble Object / Functional Core pattern).
 */
public final class PartialRefundCalculator {

	private PartialRefundCalculator() {
	}

	public static PartialRefundBreakdown calculate(
		long grossAmountKrw,
		long deliveryFeeKrw,
		long vatExemptKrw,
		long netPaymentKrw,
		long alreadyRefundedKrw,
		long originalVatKrw,
		long alreadyRefundedVatKrw,
		long refundAmountKrw,
		RoundingStrategy rounding
	) {
		if (refundAmountKrw <= 0L) {
			throw new IllegalArgumentException("refundAmountKrw must be positive");
		}
		if (netPaymentKrw <= 0L) {
			throw new IllegalStateException("Order has no refundable net payment");
		}
		long remainingBefore = netPaymentKrw - alreadyRefundedKrw;
		if (refundAmountKrw > remainingBefore) {
			throw new IllegalStateException(
				"Refund amount (" + refundAmountKrw + ") exceeds remaining refundable amount (" + remainingBefore + ")"
			);
		}

		// Separate refundable goods portion from non-taxable delivery fee portion
		long maxGoodsRefundable = Math.max(0L, netPaymentKrw - deliveryFeeKrw);
		long goodsRemainingBefore = Math.max(0L, maxGoodsRefundable - alreadyRefundedKrw);
		long goodsRefundKrw = Math.min(refundAmountKrw, goodsRemainingBefore);
		long deliveryRefundKrw = refundAmountKrw - goodsRefundKrw;

		long remainingOriginalVatKrw = Math.max(0L, originalVatKrw - alreadyRefundedVatKrw);
		long refundVatKrw = computePartialRefundVatKrw(
			grossAmountKrw,
			vatExemptKrw,
			goodsRefundKrw,
			remainingOriginalVatKrw,
			rounding
		);
		long refundSupplyKrw = goodsRefundKrw - refundVatKrw;
		if (goodsRefundKrw > 0L && refundSupplyKrw <= 0L) {
			refundSupplyKrw = goodsRefundKrw;
			refundVatKrw = 0L;
		}

		long remainingAfter = remainingBefore - refundAmountKrw;
		OrderStatus nextStatus = remainingAfter == 0L
			? OrderStatus.CANCELLED
			: OrderStatus.PARTIALLY_CANCELLED;

		return new PartialRefundBreakdown(
			goodsRefundKrw,
			refundSupplyKrw,
			refundVatKrw,
			deliveryRefundKrw,
			remainingAfter,
			nextStatus
		);
	}

	public static long estimateOriginalVatKrw(long grossAmountKrw, long vatExemptKrw, RoundingStrategy rounding) {
		long taxableGross = Math.max(0L, grossAmountKrw - vatExemptKrw);
		if (taxableGross <= 0L) {
			return 0L;
		}
		long supply = rounding.divideToKrw(Math.multiplyExact(taxableGross, 10L), 11L);
		return Math.max(0L, taxableGross - supply);
	}

	static long computePartialRefundVatKrw(
		long grossAmountKrw,
		long vatExemptKrw,
		long goodsRefundKrw,
		long remainingOriginalVatKrw,
		RoundingStrategy rounding
	) {
		if (goodsRefundKrw <= 0L || remainingOriginalVatKrw <= 0L || grossAmountKrw <= 0L) {
			return 0L;
		}
		long taxableGross = Math.max(0L, grossAmountKrw - vatExemptKrw);
		if (taxableGross <= 0L) {
			return 0L;
		}
		long taxableRefundKrw;
		if (vatExemptKrw <= 0L) {
			taxableRefundKrw = goodsRefundKrw;
		} else {
			// Exact integer proration for mixed taxable/exempt orders without floating point or long overflow
			BigInteger numerator = BigInteger.valueOf(goodsRefundKrw).multiply(BigInteger.valueOf(taxableGross));
			BigInteger denominator = BigInteger.valueOf(grossAmountKrw);
			taxableRefundKrw = numerator.divide(denominator).longValueExact();
		}
		if (taxableRefundKrw <= 0L) {
			return 0L;
		}
		long computedSupplyKrw = rounding.divideToKrw(Math.multiplyExact(taxableRefundKrw, 10L), 11L);
		long computedVatKrw = Math.max(0L, taxableRefundKrw - computedSupplyKrw);
		return Math.min(computedVatKrw, remainingOriginalVatKrw);
	}

	public record PartialRefundBreakdown(
		long goodsRefundKrw,
		long refundSupplyKrw,
		long refundVatKrw,
		long deliveryRefundKrw,
		long remainingRefundableKrw,
		OrderStatus nextStatus
	) {
	}
}
