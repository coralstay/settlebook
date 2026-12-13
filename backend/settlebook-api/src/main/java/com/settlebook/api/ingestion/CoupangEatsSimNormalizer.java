package com.settlebook.api.ingestion;

import java.time.Instant;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Normalizes COUPANG_EATS_SIM flat snake_case webhook payloads into canonical delivery commands.
 */
@Component
public class CoupangEatsSimNormalizer implements DeliveryPlatformNormalizer {

	@Override
	public String platformCode() {
		return "COUPANG_EATS_SIM";
	}

	@Override
	public NormalizedDeliveryCommand normalize(JsonNode payload) {
		String eventId = requireText(payload, "event_id");
		String action = requireText(payload, "action");
		String storeCode = requireText(payload, "merchant_store_id");
		String orderId = requireText(payload, "order_id");

		long epochMs = payload.path("created_at_epoch_ms").asLong(-1L);
		if (epochMs <= 0) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM payload missing valid created_at_epoch_ms");
		}
		Instant orderedAt = Instant.ofEpochMilli(epochMs);

		NormalizedDeliveryCommand.EventType eventType = switch (action.toUpperCase()) {
			case "DELIVERED", "ORDER_COMPLETED" -> NormalizedDeliveryCommand.EventType.ORDER_COMPLETED;
			case "CANCELLED", "ORDER_CANCELLED" -> NormalizedDeliveryCommand.EventType.ORDER_CANCELLED;
			default -> throw new IllegalArgumentException("Unsupported COUPANG_EATS_SIM action: " + action);
		};

		return new NormalizedDeliveryCommand(
			platformCode(),
			eventId,
			eventType,
			storeCode,
			orderId,
			orderedAt,
			payload.path("gross_krw").asLong(0L),
			payload.path("rider_fee_krw").asLong(0L),
			payload.path("platform_coupon_krw").asLong(0L),
			payload.path("brand_coupon_krw").asLong(0L),
			payload.path("store_coupon_krw").asLong(0L),
			payload.path("promo_shared_krw").asLong(0L),
			payload.path("tax_free_krw").asLong(0L)
		);
	}

	private static String requireText(JsonNode node, String field) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.asText().isBlank()) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM payload missing required field: " + field);
		}
		return child.asText();
	}
}
