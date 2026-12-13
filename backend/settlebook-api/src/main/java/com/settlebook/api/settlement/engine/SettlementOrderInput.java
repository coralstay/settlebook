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
