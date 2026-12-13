package com.settlebook.api.ingestion;

import java.time.Instant;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Normalizes BAEMIN_SIM nested camelCase webhook payloads into canonical delivery commands.
 */
@Component
public class BaeminSimNormalizer implements DeliveryPlatformNormalizer {

	@Override
	public String platformCode() {
		return "BAEMIN_SIM";
	}

	@Override
	public NormalizedDeliveryCommand normalize(JsonNode payload) {
		String eventId = requireText(payload, "eventId");
		String eventTypeRaw = requireText(payload, "eventType");
		String storeCode = requireText(payload, "storeCode");
		String orderNo = requireText(payload, "orderNo");
		Instant orderedAt = Instant.parse(requireText(payload, "orderedAt"));

		JsonNode amounts = payload.path("amounts");
		if (amounts.isMissingNode() || !amounts.isObject()) {
			throw new IllegalArgumentException("BAEMIN_SIM payload missing 'amounts' object");
		}

		NormalizedDeliveryCommand.EventType eventType = switch (eventTypeRaw.toUpperCase()) {
			case "ORDER_COMPLETED" -> NormalizedDeliveryCommand.EventType.ORDER_COMPLETED;
			case "ORDER_CANCELLED" -> NormalizedDeliveryCommand.EventType.ORDER_CANCELLED;
			default -> throw new IllegalArgumentException("Unsupported BAEMIN_SIM eventType: " + eventTypeRaw);
		};

		return new NormalizedDeliveryCommand(
			platformCode(),
			eventId,
			eventType,
			storeCode,
			orderNo,
			orderedAt,
			amounts.path("foodAmount").asLong(0L),
			amounts.path("deliveryTip").asLong(0L),
			amounts.path("baeminCoupon").asLong(0L),
			amounts.path("brandCoupon").asLong(0L),
			amounts.path("storeCoupon").asLong(0L),
			amounts.path("sharedPromoCoupon").asLong(0L),
			amounts.path("vatExemptAmount").asLong(0L)
		);
	}

	private static String requireText(JsonNode node, String field) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.asText().isBlank()) {
			throw new IllegalArgumentException("BAEMIN_SIM payload missing required field: " + field);
		}
		return child.asText();
	}
}
