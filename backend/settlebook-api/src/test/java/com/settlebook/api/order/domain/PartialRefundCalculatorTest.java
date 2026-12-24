// ---
// title: settlebook-api/test/PartialRefundCalculatorTest
// description: '부분 환불 상품/배달비 분리·쿠폰 차감 후 실과세 기준 혼합 안분·최종 회차 부가세 잔여 소진·누적 상한·상태 전이 순수 단위·변이 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 부분 환불의 부가가치세 정수 계산, 쿠폰 차감 후 실과세 매출 기준 혼합 비례 안분(H3), 분할 환불 마지막 회차의
//   잔여 부가가치세 1원 단위 완전 소진, 배달비 비과세 분리, 누적 부가세 상한, 전액 환불 시 CANCELLED 전이 규칙을
//   I/O 없이 빠르게 단위·변이 검증해야 한다.
// [동작] 일반 과세 주문, 쿠폰 적용 혼합 과세/면세 주문, 다회 분할 환불 후 최종 회차 0원 잔여 검증,
//   배달비 포함 분할 환불, 환불 가능액 초과·비양수 금액 예외 경계를 단위 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.order.domain.PartialRefundCalculatorTest 및 pitest로 검증한다.
// [한계] 회계 기간 잠금과 멱등성 영속화는 OrderSearchPartialRefundAndCsvIntegrationTest가 담당한다.

package com.settlebook.api.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import org.junit.jupiter.api.Test;

class PartialRefundCalculatorTest {

	private final RoundingStrategy halfUp = new RoundingStrategyRegistry().resolve(SettlementRuleSpec.RoundingMode.HALF_UP);

	private static PartialRefundCalculator.PartialRefundInput refundInput(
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
		long fallbackTaxableGrossKrw = Math.max(0L, grossAmountKrw - vatExemptKrw);
		return new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(grossAmountKrw),
			MoneyKrw.of(deliveryFeeKrw),
			MoneyKrw.of(vatExemptKrw),
			MoneyKrw.of(netPaymentKrw),
			MoneyKrw.of(alreadyRefundedKrw),
			MoneyKrw.of(originalVatKrw),
			MoneyKrw.of(fallbackTaxableGrossKrw),
			MoneyKrw.of(alreadyRefundedVatKrw),
			MoneyKrw.of(refundAmountKrw),
			rounding
		);
	}

	@Test
	void splitsGoodsAndDeliveryRefundAndTransitionsToCancelledAtZeroRemaining() {
		// Order: gross=30,000, delivery=3,000, netPayment=33,000, originalVat=2,727
		var first = PartialRefundCalculator.calculate(
			refundInput(30_000L, 3_000L, 0L, 33_000L, 0L, 2_727L, 0L, 11_000L, halfUp)
		);
		assertThat(first.goodsRefundKrw()).isEqualTo(11_000L);
		assertThat(first.deliveryRefundKrw()).isZero();
		assertThat(first.refundVatKrw()).isEqualTo(1_000L);
		assertThat(first.refundSupplyKrw()).isEqualTo(10_000L);
		assertThat(first.remainingRefundableKrw()).isEqualTo(22_000L);
		assertThat(first.nextStatus()).isEqualTo(OrderStatus.PARTIALLY_CANCELLED);

		// Second refund consumes remaining goods (19,000) + full delivery fee (3,000) = 22,000 -> CANCELLED
		var second = PartialRefundCalculator.calculate(
			refundInput(30_000L, 3_000L, 0L, 33_000L, 11_000L, 2_727L, 1_000L, 22_000L, halfUp)
		);
		assertThat(second.goodsRefundKrw()).isEqualTo(19_000L);
		assertThat(second.deliveryRefundKrw()).isEqualTo(3_000L);
		assertThat(second.refundVatKrw()).isEqualTo(1_727L);
		assertThat(second.refundSupplyKrw()).isEqualTo(17_273L);
		assertThat(second.remainingRefundableKrw()).isZero();
		assertThat(second.nextStatus()).isEqualTo(OrderStatus.CANCELLED);
	}

	@Test
	void proratesMixedTaxableAndExemptGoodsWithoutFloatingPointAndRespectsVatCap() {
		// 50% taxable (11,000), 50% exempt (11,000), gross=22,000, originalVat=1,000
		var mixed = PartialRefundCalculator.calculate(
			refundInput(22_000L, 0L, 11_000L, 22_000L, 0L, 1_000L, 0L, 11_000L, halfUp)
		);
		// Taxable portion of 11,000 refund is 5,500 -> supply 5,000 + vat 500
		assertThat(mixed.refundVatKrw()).isEqualTo(500L);
		assertThat(mixed.refundSupplyKrw()).isEqualTo(10_500L);

		// Fully VAT-exempt order produces zero VAT
		var exempt = PartialRefundCalculator.calculate(
			refundInput(20_000L, 0L, 20_000L, 20_000L, 0L, 0L, 0L, 10_000L, halfUp)
		);
		assertThat(exempt.refundVatKrw()).isZero();
		assertThat(exempt.refundSupplyKrw()).isEqualTo(10_000L);

		assertThat(PartialRefundCalculator.estimateOriginalVatKrw(22_000L, 11_000L, halfUp)).isEqualTo(1_000L);
		assertThat(PartialRefundCalculator.estimateOriginalVatKrw(20_000L, 20_000L, halfUp)).isZero();
	}

	@Test
	void clearsFinalInstallmentVatResidualAndUsesPostCouponTaxableBasisForMixedOrders() {
		// H3: Coupon-discounted mixed order: gross=25,000, exempt=11,000, coupon=3,000 -> netGoods=22,000,
		// actual posted taxable gross (taxableSales + vatPayable) = 11,000 (supply 10,000 + VAT 1,000).
		// Refunding half of netGoods (11,000) should refund 50% of taxable gross (5,500 -> VAT 500),
		// and refunding the remaining 11,000 must clear the exact remaining VAT (500 -> total 1,000, zero residual).
		var firstHalf = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(25_000L),
			MoneyKrw.ZERO,
			MoneyKrw.of(11_000L),
			MoneyKrw.of(22_000L),
			MoneyKrw.ZERO,
			MoneyKrw.of(1_000L),
			MoneyKrw.of(11_000L),
			MoneyKrw.ZERO,
			MoneyKrw.of(11_000L),
			halfUp
		));
		assertThat(firstHalf.refundVatKrw()).isEqualTo(500L);
		assertThat(firstHalf.refundSupplyKrw()).isEqualTo(10_500L);
		assertThat(firstHalf.nextStatus()).isEqualTo(OrderStatus.PARTIALLY_CANCELLED);

		// Multi-installment odd split (3 x 3,000 + final 1,000 -> final clears remaining 90 KRW).
		var finalInstallment = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(10_000L),
			MoneyKrw.ZERO,
			MoneyKrw.ZERO,
			MoneyKrw.of(10_000L),
			MoneyKrw.of(9_000L),
			MoneyKrw.of(909L),
			MoneyKrw.of(10_000L),
			MoneyKrw.of(819L),
			MoneyKrw.of(1_000L),
			halfUp
		));
		assertThat(finalInstallment.refundVatKrw()).isEqualTo(90L);
		assertThat(finalInstallment.refundSupplyKrw()).isEqualTo(910L);
		assertThat(finalInstallment.remainingRefundableKrw()).isZero();
		assertThat(finalInstallment.nextStatus()).isEqualTo(OrderStatus.CANCELLED);
	}

	@Test
	void clearsFinalInstallmentVatResidualAcrossRoundingAndPromotionExpenseModels() {
		RoundingStrategy floorKrw = new RoundingStrategyRegistry().resolve(SettlementRuleSpec.RoundingMode.FLOOR_KRW);

		// Case 2A (HALF_UP + FLOOR_KRW): Pure taxable 10,005 KRW (originalVat = 910) -> 10,004 KRW then 1 KRW
		var case2aHalfUpFirst = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(10_005L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(10_005L),
			MoneyKrw.ZERO, MoneyKrw.of(910L), MoneyKrw.of(10_005L), MoneyKrw.ZERO,
			MoneyKrw.of(10_004L), halfUp
		));
		var case2aHalfUpSecond = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(10_005L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(10_005L),
			MoneyKrw.of(10_004L), MoneyKrw.of(910L), MoneyKrw.of(10_005L), MoneyKrw.of(case2aHalfUpFirst.refundVatKrw()),
			MoneyKrw.of(1L), halfUp
		));
		assertThat(case2aHalfUpFirst.refundVatKrw() + case2aHalfUpSecond.refundVatKrw()).isEqualTo(910L);
		assertThat(case2aHalfUpSecond.nextStatus()).isEqualTo(OrderStatus.CANCELLED);

		// Under FLOOR_KRW, 10,004 * 910 / 10,005 floors to 909 -> final 1 KRW must clear remaining 1 KRW VAT (supply=0)
		var case2aFloorFirst = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(10_005L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(10_005L),
			MoneyKrw.ZERO, MoneyKrw.of(910L), MoneyKrw.of(10_005L), MoneyKrw.ZERO,
			MoneyKrw.of(10_004L), floorKrw
		));
		var case2aFloorSecond = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(10_005L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(10_005L),
			MoneyKrw.of(10_004L), MoneyKrw.of(910L), MoneyKrw.of(10_005L), MoneyKrw.of(case2aFloorFirst.refundVatKrw()),
			MoneyKrw.of(1L), floorKrw
		));
		assertThat(case2aFloorFirst.refundVatKrw()).isEqualTo(909L);
		assertThat(case2aFloorSecond.refundVatKrw()).isEqualTo(1L);
		assertThat(case2aFloorSecond.refundSupplyKrw()).isZero();
		assertThat(case2aFloorSecond.nextStatus()).isEqualTo(OrderStatus.CANCELLED);

		// Case 2B: 100 KRW pure taxable (originalVat = 9) refunded in 20 x 5 KRW installments clears exact 9/9 KRW VAT
		long cumulativeRefunded = 0L;
		long cumulativeVat = 0L;
		for (int installment = 0; installment < 20; installment++) {
			var step = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
				MoneyKrw.of(100L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(100L),
				MoneyKrw.of(cumulativeRefunded), MoneyKrw.of(9L), MoneyKrw.of(100L), MoneyKrw.of(cumulativeVat),
				MoneyKrw.of(5L), halfUp
			));
			cumulativeRefunded += 5L;
			cumulativeVat += step.refundVatKrw();
		}
		assertThat(cumulativeVat).isEqualTo(9L);

		// Case 2C: PROMOTION_EXPENSE gross=20,000, storeCoupon=10,000 -> netPayment=10,000, originalVat=1,818
		// Refunding 9,999 then 1 KRW must clear 100% of 1,818 KRW VAT (no stranded VAT in 2550)
		var case2cFirst = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(20_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(10_000L),
			MoneyKrw.ZERO, MoneyKrw.of(1_818L), MoneyKrw.of(20_000L), MoneyKrw.ZERO,
			MoneyKrw.of(9_999L), halfUp
		));
		var case2cSecond = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(20_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(10_000L),
			MoneyKrw.of(9_999L), MoneyKrw.of(1_818L), MoneyKrw.of(20_000L), MoneyKrw.of(case2cFirst.refundVatKrw()),
			MoneyKrw.of(1L), halfUp
		));
		assertThat(case2cFirst.refundVatKrw()).isEqualTo(1_818L);
		assertThat(case2cSecond.refundVatKrw()).isZero();
		assertThat(case2cFirst.refundVatKrw() + case2cSecond.refundVatKrw()).isEqualTo(1_818L);

		// Case 2D: PROMOTION_EXPENSE mixed taxable(10,000)/exempt(10,000) + coupon(12,000) -> netPayment=8,000, originalVat=909
		// Two equal 4,000 KRW refunds must split proportionally (455 + 454 = 909), never jumping 4x on installment 1
		var case2dFirst = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(20_000L), MoneyKrw.ZERO, MoneyKrw.of(10_000L), MoneyKrw.of(8_000L),
			MoneyKrw.ZERO, MoneyKrw.of(909L), MoneyKrw.of(10_000L), MoneyKrw.ZERO,
			MoneyKrw.of(4_000L), halfUp
		));
		var case2dSecond = PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(20_000L), MoneyKrw.ZERO, MoneyKrw.of(10_000L), MoneyKrw.of(8_000L),
			MoneyKrw.of(4_000L), MoneyKrw.of(909L), MoneyKrw.of(10_000L), MoneyKrw.of(case2dFirst.refundVatKrw()),
			MoneyKrw.of(4_000L), halfUp
		));
		assertThat(case2dFirst.refundVatKrw()).isEqualTo(455L);
		assertThat(case2dSecond.refundVatKrw()).isEqualTo(454L);
		assertThat(case2dFirst.refundVatKrw() + case2dSecond.refundVatKrw()).isEqualTo(909L);
	}

	@Test
	void rejectsNonPositiveOrOverRefundAndNonRefundableOrders() {
		assertThatThrownBy(() -> PartialRefundCalculator.calculate(
			refundInput(10_000L, 0L, 0L, 10_000L, 0L, 909L, 0L, 0L, halfUp)
		)).isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> PartialRefundCalculator.calculate(
			refundInput(10_000L, 0L, 0L, 0L, 0L, 0L, 0L, 1_000L, halfUp)
		)).isInstanceOf(IllegalStateException.class);

		assertThatThrownBy(() -> PartialRefundCalculator.calculate(
			refundInput(10_000L, 0L, 0L, 10_000L, 6_000L, 909L, 500L, 5_000L, halfUp)
		)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("exceeds remaining refundable amount");
	}
}
