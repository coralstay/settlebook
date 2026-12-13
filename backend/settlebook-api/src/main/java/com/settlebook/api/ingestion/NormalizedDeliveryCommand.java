package com.settlebook.api.ingestion;

import java.time.Instant;

/**
 * Canonical normalized delivery event produced by platform-specific adapters.
 */
public record NormalizedDeliveryCommand(
	String platformCode,
	String externalEventId,
	EventType eventType,
	String storeCode,
	String externalOrderId,
	Instant orderedAt,
	long grossAmountKrw,
	long deliveryFeeKrw,
	long platformCouponKrw,
	long hqCouponKrw,
	long storeCouponKrw,
	long sharedPromoCouponKrw,
	long vatExemptKrw
) {
	public enum EventType {
		ORDER_COMPLETED,
		ORDER_CANCELLED
	}
}
