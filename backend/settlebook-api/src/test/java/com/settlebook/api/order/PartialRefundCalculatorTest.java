// ---
// title: settlebook-api/test/PartialRefundCalculatorTest
// description: '부분 환불 상품/배달비 분리·혼합 과세/면세 정수 부가가치세 안분·누적 상한·상태 전이 순수 단위·변이 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 부분 환불의 부가가치세 정수 계산, 과세/면세 혼합 비례 안분, 배달비 비과세 분리, 누적 부가세 상한,
//   전액 환불 시 CANCELLED 전이 규칙을 I/O 없이 빠르게 단위·변이 검증해야 한다.
// [동작] 일반 과세 주문, 과세/면세 혼합 주문, 배달비 포함 분할 환불, 누적 부가세 상한 도달,
//   환불 가능액 초과·비양수 금액 예외 경계를 단위 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.order.PartialRefundCalculatorTest 및 pitest로 검증한다.
// [한계] 회계 기간 잠금과 멱등성 영속화는 OrderSearchPartialRefundAndCsvIntegrationTest가 담당한다.

package com.settlebook.api.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.settlement.rule.RoundingStrategy;
import com.settlebook.api.settlement.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import org.junit.jupiter.api.Test;

class PartialRefundCalculatorTest {

	private final RoundingStrategy halfUp = new RoundingStrategyRegistry().resolve(SettlementRuleSpec.RoundingMode.HALF_UP);

	@Test
	void splitsGoodsAndDeliveryRefundAndTransitionsToCancelledAtZeroRemaining() {
		// Order: gross=30,000, delivery=3,000, netPayment=33,000, originalVat=2,727
		var first = PartialRefundCalculator.calculate(
			30_000L, 3_000L, 0L, 33_000L, 0L, 2_727L, 0L, 11_000L, halfUp
		);
		assertThat(first.goodsRefundKrw()).isEqualTo(11_000L);
		assertThat(first.deliveryRefundKrw()).isZero();
		assertThat(first.refundVatKrw()).isEqualTo(1_000L);
		assertThat(first.refundSupplyKrw()).isEqualTo(10_000L);
		assertThat(first.remainingRefundableKrw()).isEqualTo(22_000L);
		assertThat(first.nextStatus()).isEqualTo(OrderStatus.PARTIALLY_CANCELLED);

		// Second refund consumes remaining goods (19,000) + full delivery fee (3,000) = 22,000 -> CANCELLED
		var second = PartialRefundCalculator.calculate(
			30_000L, 3_000L, 0L, 33_000L, 11_000L, 2_727L, 1_000L, 22_000L, halfUp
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
			22_000L, 0L, 11_000L, 22_000L, 0L, 1_000L, 0L, 11_000L, halfUp
		);
		// Taxable portion of 11,000 refund is 5,500 -> supply 5,000 + vat 500
		assertThat(mixed.refundVatKrw()).isEqualTo(500L);
		assertThat(mixed.refundSupplyKrw()).isEqualTo(10_500L);

		// Fully VAT-exempt order produces zero VAT
		var exempt = PartialRefundCalculator.calculate(
			20_000L, 0L, 20_000L, 20_000L, 0L, 0L, 0L, 10_000L, halfUp
		);
		assertThat(exempt.refundVatKrw()).isZero();
		assertThat(exempt.refundSupplyKrw()).isEqualTo(10_000L);

		assertThat(PartialRefundCalculator.estimateOriginalVatKrw(22_000L, 11_000L, halfUp)).isEqualTo(1_000L);
		assertThat(PartialRefundCalculator.estimateOriginalVatKrw(20_000L, 20_000L, halfUp)).isZero();
	}

	@Test
	void rejectsNonPositiveOrOverRefundAndNonRefundableOrders() {
		assertThatThrownBy(() -> PartialRefundCalculator.calculate(
			10_000L, 0L, 0L, 10_000L, 0L, 909L, 0L, 0L, halfUp
		)).isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> PartialRefundCalculator.calculate(
			10_000L, 0L, 0L, 0L, 0L, 0L, 0L, 1_000L, halfUp
		)).isInstanceOf(IllegalStateException.class);

		assertThatThrownBy(() -> PartialRefundCalculator.calculate(
			10_000L, 0L, 0L, 10_000L, 6_000L, 909L, 500L, 5_000L, halfUp
		)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("exceeds remaining refundable amount");
	}
}
