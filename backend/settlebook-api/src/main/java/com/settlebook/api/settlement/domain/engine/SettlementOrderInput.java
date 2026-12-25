// ---
// title: settlebook-api/settlement/domain/engine/SettlementOrderInput
// description: '정산 계산 엔진에 투입하는 단일 배달 주문의 정수 원 단위 순수 도메인 입력 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 매출액을 초과하는 면세 금액이나 쿠폰 금액 같은 비정상 주문 입력을 순수 도메인 생성자에서 조기 차단하고
//   표현 계층(OpenAPI·Bean Validation) 의존성 없이 순수 Java로 유지해야 한다.
// [동작] 주문 식별자·시각·매출·배달비·쿠폰·면세액·월 누적 매출의 범위 및 합산 불변식을 콤팩트 생성자에서 검증한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, ArchitectureBoundaryTest로 검증한다.
// [한계] OpenAPI 스키마와 HTTP 요청 검증은 settlement.api.SettlementApiModels에서 수행한다.

package com.settlebook.api.settlement.domain.engine;

import com.settlebook.api.kernel.ContractGuards;
import java.time.Instant;
import lombok.Builder;
import lombok.NonNull;
import lombok.With;

@Builder(toBuilder = true)
@With
public record SettlementOrderInput(
	@NonNull String platformCode,
	@NonNull String externalOrderId,
	@NonNull Instant orderedAt,
	long grossAmountKrw,
	long deliveryFeeKrw,
	long platformCouponKrw,
	long hqCouponKrw,
	long storeCouponKrw,
	long sharedPromoCouponKrw,
	long vatExemptKrw,
	long monthToDateSalesKrw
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
