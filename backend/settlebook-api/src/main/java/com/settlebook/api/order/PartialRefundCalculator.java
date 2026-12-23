// ---
// title: settlebook-api/order/PartialRefundCalculator
// description: '부분 환불 시 상품/배달비 분리·쿠폰 차감 후 과세/면세 정수 비례 부가가치세 안분·전액 마감 잔여 부가세 해소·주문 상태 전이를 수행하는 순수 함수형 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-23'
// ---
// [왜] 부분 환불의 상품/배달비 분해, 쿠폰 차감 후 실제 과세 비중 기준 정수 안분, 누적 부가가치세 상한 및
//   전액 다회 분할 환불 시 잔여 부가세(1~9원) 정산 해소, 주문 상태 전이 계산을 영속성 트랜잭션(OrderService)에서
//   분리해 험블 객체·순수 함수형 코어로 고정해야 한다.
// [동작] 타입 안전한 PartialRefundInput(MoneyKrw)으로 원 주문 금액·실제 과세 총액·기환불액·기환불 부가세·요청 환불액·
//   반올림 전략을 받아 상품/배달비 분리, 정수 비례 과세 환불액, 최종 상품 환불 잔여 부가세 해소, 잔여액 및 다음 상태를 계산한다.
// [확인] PartialRefundCalculatorTest(단위·PIT 변이 테스트) 및 OrderSearchPartialRefundAndCsvIntegrationTest로 검증한다.
// [한계] 플랫폼 중개수수료 및 로열티의 부분 환불 연동 환급은 포함하지 않으며 순수 원장 조정 금액만 계산한다.

package com.settlebook.api.order;

import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.settlement.rule.RoundingStrategy;
import java.math.BigInteger;
import java.util.Objects;

/**
 * Pure zero-I/O calculator for partial refund goods/delivery split, post-coupon integer VAT proration,
 * final-installment VAT residual clearing, and post-refund order status transitions.
 */
public final class PartialRefundCalculator {

	private PartialRefundCalculator() {
	}

	/**
	 * Typed value-object input avoiding positional-long argument transposition bugs.
	 */
	public record PartialRefundInput(
		MoneyKrw grossAmount,
		MoneyKrw deliveryFee,
		MoneyKrw vatExempt,
		MoneyKrw netPayment,
		MoneyKrw alreadyRefunded,
		MoneyKrw originalVat,
		MoneyKrw originalNetTaxableGross,
		MoneyKrw alreadyRefundedVat,
		MoneyKrw refundAmount,
		RoundingStrategy rounding
	) {
		public PartialRefundInput {
			Objects.requireNonNull(grossAmount, "grossAmount must not be null");
			Objects.requireNonNull(deliveryFee, "deliveryFee must not be null");
			Objects.requireNonNull(vatExempt, "vatExempt must not be null");
			Objects.requireNonNull(netPayment, "netPayment must not be null");
			Objects.requireNonNull(alreadyRefunded, "alreadyRefunded must not be null");
			Objects.requireNonNull(originalVat, "originalVat must not be null");
			Objects.requireNonNull(originalNetTaxableGross, "originalNetTaxableGross must not be null");
			Objects.requireNonNull(alreadyRefundedVat, "alreadyRefundedVat must not be null");
			Objects.requireNonNull(refundAmount, "refundAmount must not be null");
			Objects.requireNonNull(rounding, "rounding must not be null");
		}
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
		long fallbackTaxableGross = Math.max(0L, grossAmountKrw - vatExemptKrw);
		return calculate(new PartialRefundInput(
			MoneyKrw.of(grossAmountKrw),
			MoneyKrw.of(deliveryFeeKrw),
			MoneyKrw.of(vatExemptKrw),
			MoneyKrw.of(netPaymentKrw),
			MoneyKrw.of(alreadyRefundedKrw),
			MoneyKrw.of(originalVatKrw),
			MoneyKrw.of(fallbackTaxableGross),
			MoneyKrw.of(alreadyRefundedVatKrw),
			MoneyKrw.of(refundAmountKrw),
			rounding
		));
	}

	public static PartialRefundBreakdown calculate(PartialRefundInput input) {
		Objects.requireNonNull(input, "input must not be null");
		long refundAmountKrw = input.refundAmount().amountKrw();
		long netPaymentKrw = input.netPayment().amountKrw();
		long alreadyRefundedKrw = input.alreadyRefunded().amountKrw();
		long deliveryFeeKrw = input.deliveryFee().amountKrw();
		long grossAmountKrw = input.grossAmount().amountKrw();
		long vatExemptKrw = input.vatExempt().amountKrw();
		long originalVatKrw = input.originalVat().amountKrw();
		long alreadyRefundedVatKrw = input.alreadyRefundedVat().amountKrw();
		long originalNetTaxableGrossKrw = input.originalNetTaxableGross().amountKrw();

		if (refundAmountKrw <= 0L) {
			throw new IllegalArgumentException("refundAmountKrw must be positive");
		}
		if (netPaymentKrw <= 0L) {
			throw new IllegalStateException("Order has no refundable net payment");
		}
		long remainingBefore = Math.subtractExact(netPaymentKrw, alreadyRefundedKrw);
		if (refundAmountKrw > remainingBefore) {
			throw new IllegalStateException(
				"Refund amount (" + refundAmountKrw + ") exceeds remaining refundable amount (" + remainingBefore + ")"
			);
		}

		// Separate refundable goods portion from non-taxable delivery fee portion
		long maxGoodsRefundable = Math.max(0L, netPaymentKrw - deliveryFeeKrw);
		long alreadyRefundedGoodsKrw = Math.min(alreadyRefundedKrw, maxGoodsRefundable);
		long goodsRemainingBefore = Math.max(0L, maxGoodsRefundable - alreadyRefundedGoodsKrw);
		long goodsRefundKrw = Math.min(refundAmountKrw, goodsRemainingBefore);
		long deliveryRefundKrw = refundAmountKrw - goodsRefundKrw;
		boolean exhaustsGoodsPortion = goodsRefundKrw > 0L && goodsRefundKrw == goodsRemainingBefore;

		long remainingOriginalVatKrw = Math.max(0L, originalVatKrw - alreadyRefundedVatKrw);
		long cumulativeGoodsRefundedKrw = Math.addExact(alreadyRefundedGoodsKrw, goodsRefundKrw);
		long refundVatKrw = computePartialRefundVatKrw(
			maxGoodsRefundable,
			originalVatKrw,
			alreadyRefundedVatKrw,
			cumulativeGoodsRefundedKrw,
			goodsRefundKrw,
			remainingOriginalVatKrw,
			exhaustsGoodsPortion,
			input.rounding()
		);
		long refundSupplyKrw = goodsRefundKrw - refundVatKrw;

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
		long maxGoodsRefundableKrw,
		long originalVatKrw,
		long alreadyRefundedVatKrw,
		long cumulativeGoodsRefundedKrw,
		long goodsRefundKrw,
		long remainingOriginalVatKrw,
		boolean exhaustsGoodsPortion,
		RoundingStrategy rounding
	) {
		if (goodsRefundKrw <= 0L || remainingOriginalVatKrw <= 0L || maxGoodsRefundableKrw <= 0L) {
			return 0L;
		}
		long targetCumulativeVatKrw;
		if (exhaustsGoodsPortion) {
			// Final goods installment clears residual VAT rounding drift so 100% refunded orders zero out 2550 cleanly
			targetCumulativeVatKrw = originalVatKrw;
		} else {
			BigInteger numerator = BigInteger.valueOf(originalVatKrw)
				.multiply(BigInteger.valueOf(cumulativeGoodsRefundedKrw));
			BigInteger denominator = BigInteger.valueOf(maxGoodsRefundableKrw);
			targetCumulativeVatKrw = divideWithRounding(numerator, denominator, rounding);
		}
		long deltaVatKrw = Math.max(0L, targetCumulativeVatKrw - alreadyRefundedVatKrw);
		return Math.min(Math.min(deltaVatKrw, remainingOriginalVatKrw), goodsRefundKrw);
	}

	private static long divideWithRounding(
		BigInteger numerator,
		BigInteger denominator,
		RoundingStrategy rounding
	) {
		BigInteger[] quotientAndRemainder = numerator.divideAndRemainder(denominator);
		BigInteger quotient = quotientAndRemainder[0];
		BigInteger remainder = quotientAndRemainder[1];
		if (remainder.signum() == 0) {
			return quotient.longValueExact();
		}
		return switch (rounding.mode()) {
			case FLOOR_KRW -> quotient.longValueExact();
			case CEIL_KRW -> quotient.add(BigInteger.ONE).longValueExact();
			case HALF_UP -> {
				BigInteger doubledRemainder = remainder.shiftLeft(1);
				BigInteger rounded = doubledRemainder.compareTo(denominator) >= 0
					? quotient.add(BigInteger.ONE)
					: quotient;
				yield rounded.longValueExact();
			}
		};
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
