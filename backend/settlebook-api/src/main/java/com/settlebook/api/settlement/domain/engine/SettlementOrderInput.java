// ---
// title: settlebook-api/settlement/domain/engine/SettlementOrderInput
// description: '정산 계산 엔진에 투입하는 단일 배달 주문의 정수 원 단위 입력값과 불변 조건 검증 레코드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 매출액을 초과하는 면세 금액이나 쿠폰 금액 같은 비정상 주문 입력이 정산 계산 단계로 진입하는 것을 조기 차단해야 한다.
// [동작] 주문 식별자·시각·매출·배달비·쿠폰·면세액·월 누적 매출을 빈 검증 애너테이션과 콤팩트 생성자 조건식으로 검사한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest(비정상 입력 즉시 실패),
//   M2SecurityAndRulesIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 음수 매출 조정 주문이나 주문당 복수 부가가치세율 품목 분리는 표현하지 않는다.

package com.settlebook.api.settlement.domain.engine;

import com.settlebook.api.kernel.ContractGuards;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import lombok.Builder;
import lombok.NonNull;
import lombok.With;

/**
 * Pure domain input representing a single normalized delivery order for settlement & bookkeeping evaluation.
 */
@Builder(toBuilder = true)
@With
public record SettlementOrderInput(
	@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCode,
	@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String externalOrderId,
	@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant orderedAt,
	@Min(1) @Max(MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long grossAmountKrw,
	@Min(0) @Max(MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long deliveryFeeKrw,
	@Min(0) @Max(MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformCouponKrw,
	@Min(0) @Max(MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long hqCouponKrw,
	@Min(0) @Max(MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long storeCouponKrw,
	@Min(0) @Max(MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long sharedPromoCouponKrw,
	@Min(0) @Max(MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long vatExemptKrw,
	@Min(0) @Max(MAX_MONTHLY_SALES_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long monthToDateSalesKrw
) {
	public static final long MAX_ORDER_AMOUNT_KRW = 100_000_000_000L;
	public static final long MAX_MONTHLY_SALES_KRW = 10_000_000_000_000L;

	public SettlementOrderInput {
		ContractGuards.requireNonBlank(platformCode, "platformCode");
		ContractGuards.requireNonBlank(externalOrderId, "externalOrderId");
		if (grossAmountKrw < 1L || grossAmountKrw > MAX_ORDER_AMOUNT_KRW) {
			throw new IllegalArgumentException("grossAmountKrw must be between 1 and " + MAX_ORDER_AMOUNT_KRW);
		}
		validateNonNegativeBounded("deliveryFeeKrw", deliveryFeeKrw, MAX_ORDER_AMOUNT_KRW);
		validateNonNegativeBounded("platformCouponKrw", platformCouponKrw, MAX_ORDER_AMOUNT_KRW);
		validateNonNegativeBounded("hqCouponKrw", hqCouponKrw, MAX_ORDER_AMOUNT_KRW);
		validateNonNegativeBounded("storeCouponKrw", storeCouponKrw, MAX_ORDER_AMOUNT_KRW);
		validateNonNegativeBounded("sharedPromoCouponKrw", sharedPromoCouponKrw, MAX_ORDER_AMOUNT_KRW);
		validateNonNegativeBounded("vatExemptKrw", vatExemptKrw, MAX_ORDER_AMOUNT_KRW);
		validateNonNegativeBounded("monthToDateSalesKrw", monthToDateSalesKrw, MAX_MONTHLY_SALES_KRW);
		if (vatExemptKrw > grossAmountKrw) {
			throw new IllegalArgumentException("vatExemptKrw cannot exceed grossAmountKrw");
		}
		long merchantAndPromoCoupons = Math.addExact(Math.addExact(hqCouponKrw, storeCouponKrw), sharedPromoCouponKrw);
		if (merchantAndPromoCoupons > grossAmountKrw) {
			throw new IllegalArgumentException("Merchant/promo coupons cannot exceed grossAmountKrw");
		}
		long totalCoupons = Math.addExact(merchantAndPromoCoupons, platformCouponKrw);
		long grossPlusDelivery = Math.addExact(grossAmountKrw, deliveryFeeKrw);
		if (totalCoupons > grossPlusDelivery) {
			throw new IllegalArgumentException("Total coupons cannot exceed grossAmountKrw + deliveryFeeKrw");
		}
	}

	private static void validateNonNegativeBounded(String field, long value, long max) {
		if (value < 0L || value > max) {
			throw new IllegalArgumentException(field + " must be between 0 and " + max);
		}
	}
}
