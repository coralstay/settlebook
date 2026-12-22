// ---
// title: settlebook-api/ingestion/YogiyoSimNormalizer
// description: '요기요 시뮬레이터(YOGIYO_SIM) 봉투형(meta/shop/order) 웹훅 JSON을 표준 배달 주문 명령으로 정규화'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-22'
// ---
// [왜] 배민(중첩 camelCase)·쿠팡이츠(평면 snake_case)에 이어 3번째 배달 플랫폼 요기요의 봉투형 전문을
//   어댑터 경계에서 격리해 핵심 정산·원장 엔진을 변경 없이 재사용해야 한다.
// [동작] YOGIYO_SIM의 meta/shop/order 객체 존재 여부, ISO-8601 occurredAt 허용 창, 64비트 정수 원화 금액,
//   COMPLETED/CANCELLED 이벤트 유형을 검증해 NormalizedDeliveryCommand로 변환한다.
// [확인] YogiyoSimNormalizerPropertyAndUnitTest(QuickTheories 500회 + PIT 변이 테스트) 및 DailyBatchVoucherAndYogiyoIntegrationTest로 검증한다.
// [한계] COMPLETED/ORDER_COMPLETED와 CANCELLED/ORDER_CANCELLED 이벤트 유형만 지원한다.

package com.settlebook.api.ingestion;

import com.settlebook.api.kernel.ContractGuards;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Normalizes YOGIYO_SIM envelope (meta/shop/order) webhook payloads into canonical delivery commands.
 */
@Component
public class YogiyoSimNormalizer implements DeliveryPlatformNormalizer {

	@Override
	public String platformCode() {
		return "YOGIYO_SIM";
	}

	@Override
	public NormalizedDeliveryCommand normalize(JsonNode payload) {
		if (payload == null || !payload.isObject()) {
			throw new IllegalArgumentException("YOGIYO_SIM payload must be a JSON object");
		}
		JsonNode meta = requireObject(payload, "meta");
		JsonNode shop = requireObject(payload, "shop");
		JsonNode order = requireObject(payload, "order");

		String eventId = requireText(meta, "eventId");
		String eventTypeRaw = requireText(meta, "eventType");
		Instant occurredAt = parseInstant(requireText(meta, "occurredAt"));
		String storeCode = requireText(shop, "code");
		String orderId = requireText(order, "id");

		NormalizedDeliveryCommand.EventType eventType = switch (eventTypeRaw.toUpperCase(Locale.ROOT)) {
			case "COMPLETED", "ORDER_COMPLETED" -> NormalizedDeliveryCommand.EventType.ORDER_COMPLETED;
			case "CANCELLED", "ORDER_CANCELLED" -> NormalizedDeliveryCommand.EventType.ORDER_CANCELLED;
			default -> throw new IllegalArgumentException("Unsupported YOGIYO_SIM eventType: " + eventTypeRaw);
		};

		return new NormalizedDeliveryCommand(
			platformCode(),
			eventId,
			eventType,
			storeCode,
			orderId,
			occurredAt,
			optionalIntegralLong(order, "grossKrw"),
			optionalIntegralLong(order, "deliveryKrw"),
			optionalIntegralLong(order, "yogiyoDiscountKrw"),
			optionalIntegralLong(order, "franchiseDiscountKrw"),
			optionalIntegralLong(order, "shopDiscountKrw"),
			optionalIntegralLong(order, "coPromoDiscountKrw"),
			optionalIntegralLong(order, "nonTaxableKrw")
		);
	}

	private static JsonNode requireObject(JsonNode root, String field) {
		JsonNode node = root.path(field);
		if (node.isMissingNode() || !node.isObject()) {
			throw new IllegalArgumentException("YOGIYO_SIM payload missing '" + field + "' object");
		}
		return node;
	}

	private static Instant parseInstant(String value) {
		try {
			return ContractGuards.requireBusinessTimestampWindow(OffsetDateTime.parse(value).toInstant(), "occurredAt");
		} catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("YOGIYO_SIM payload has invalid ISO-8601 occurredAt");
		}
	}

	private static long optionalIntegralLong(JsonNode node, String field) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.isNull()) {
			return 0L;
		}
		if (!child.isIntegralNumber() || !child.canConvertToLong()) {
			throw new IllegalArgumentException("YOGIYO_SIM field '" + field + "' must be a 64-bit integer KRW amount");
		}
		return child.longValue();
	}

	private static String requireText(JsonNode node, String field) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.isNull() || !child.isString() || child.asString().isBlank()) {
			throw new IllegalArgumentException("YOGIYO_SIM payload missing required field: " + field);
		}
		return child.asString().trim();
	}
}
