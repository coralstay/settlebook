// ---
// title: settlebook-api/settlement/engine/SettlementOrderInput
// description: '정산 계산 엔진에 투입하는 단일 배달 주문의 정수 원 단위 입력값과 불변 조건 검증 레코드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 매출액을 초과하는 면세 금액이나 쿠폰 금액 같은 비정상 주문 입력이 정산 계산 단계로 진입하는 것을 조기 차단해야 한다.
// [동작] 주문 식별자·시각·매출·배달비·쿠폰·면세액·월 누적 매출을 빈 검증 애너테이션과 콤팩트 생성자 조건식으로 검사한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest(비정상 입력 즉시 실패),
//   M2SecurityAndRulesIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 음수 매출 조정 주문이나 주문당 복수 부가가치세율 품목 분리는 표현하지 않는다.

package com.settlebook.api.settlement.engine;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * Pure domain input representing a single normalized delivery order for settlement & bookkeeping evaluation.
 */
public record SettlementOrderInput(
	@NotBlank String platformCode,
	@NotBlank String externalOrderId,
	@NotNull Instant orderedAt,
	@Min(1) long grossAmountKrw,
	@Min(0) long deliveryFeeKrw,
	@Min(0) long platformCouponKrw,
	@Min(0) long hqCouponKrw,
	@Min(0) long storeCouponKrw,
	@Min(0) long sharedPromoCouponKrw,
	@Min(0) long vatExemptKrw,
	@Min(0) long monthToDateSalesKrw
) {
	public SettlementOrderInput {
		if (vatExemptKrw > grossAmountKrw) {
			throw new IllegalArgumentException("vatExemptKrw cannot exceed grossAmountKrw");
		}
		if (hqCouponKrw + storeCouponKrw + sharedPromoCouponKrw > grossAmountKrw) {
			throw new IllegalArgumentException("Merchant/promo coupons cannot exceed grossAmountKrw");
		}
	}
}
