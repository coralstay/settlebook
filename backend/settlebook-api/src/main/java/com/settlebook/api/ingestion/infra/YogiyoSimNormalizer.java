// ---
// title: settlebook-api/ingestion/infra/YogiyoSimNormalizer
// description: '요기요 시뮬레이터(YOGIYO_SIM) 봉투형(meta/shop/order) 웹훅 JSON을 표준 배달 주문 명령으로 정규화'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 배민(중첩 camelCase)·쿠팡이츠(평면 snake_case)에 이어 3번째 배달 플랫폼 요기요의 봉투형 전문을
//   어댑터 경계에서 격리해 핵심 정산·원장 엔진을 변경 없이 재사용해야 한다.
// [동작] WebhookJsonExtractor로 YOGIYO_SIM의 meta/shop/order 객체, ISO-8601 occurredAt, 64비트 정수 원화 금액,
//   COMPLETED/CANCELLED 이벤트 유형을 검증해 NormalizedDeliveryCommand로 변환한다.
// [확인] YogiyoSimNormalizerPropertyAndUnitTest(QuickTheories 500회 + PIT 변이 테스트) 및 DailyBatchVoucherAndYogiyoIntegrationTest로 검증한다.
// [한계] COMPLETED/ORDER_COMPLETED와 CANCELLED/ORDER_CANCELLED 이벤트 유형만 지원한다.

package com.settlebook.api.ingestion.infra;

import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizer;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Normalizes YOGIYO_SIM envelope (meta/shop/order) webhook payloads into canonical delivery commands.
 */
@Component
public class YogiyoSimNormalizer implements DeliveryPlatformNormalizer {

	private static final String PLATFORM_CODE = "YOGIYO_SIM";
	private static final Map<String, NormalizedDeliveryCommand.EventType> EVENT_TYPE_MAP = Map.of(
		"COMPLETED", NormalizedDeliveryCommand.EventType.ORDER_COMPLETED,
		"ORDER_COMPLETED", NormalizedDeliveryCommand.EventType.ORDER_COMPLETED,
		"CANCELLED", NormalizedDeliveryCommand.EventType.ORDER_CANCELLED,
		"ORDER_CANCELLED", NormalizedDeliveryCommand.EventType.ORDER_CANCELLED
	);

	@Override
	public String platformCode() {
		return PLATFORM_CODE;
	}

	@Override
	public NormalizedDeliveryCommand normalize(String rawPayloadJson) {
		return normalize(WebhookJsonExtractor.parseJsonObject(rawPayloadJson));
	}

	public NormalizedDeliveryCommand normalize(JsonNode payload) {
		WebhookJsonExtractor.requireRootObject(payload, PLATFORM_CODE);
		JsonNode meta = WebhookJsonExtractor.requireChildObject(payload, "meta", PLATFORM_CODE);
		JsonNode shop = WebhookJsonExtractor.requireChildObject(payload, "shop", PLATFORM_CODE);
		JsonNode order = WebhookJsonExtractor.requireChildObject(payload, "order", PLATFORM_CODE);

		String eventId = WebhookJsonExtractor.requireText(meta, "eventId", PLATFORM_CODE);
		String eventTypeRaw = WebhookJsonExtractor.requireText(meta, "eventType", PLATFORM_CODE);
		Instant occurredAt = WebhookJsonExtractor.parseIsoInstant(
			WebhookJsonExtractor.requireText(meta, "occurredAt", PLATFORM_CODE),
			"occurredAt",
			PLATFORM_CODE
		);
		String storeCode = WebhookJsonExtractor.requireText(shop, "code", PLATFORM_CODE);
		String orderId = WebhookJsonExtractor.requireText(order, "id", PLATFORM_CODE);
		NormalizedDeliveryCommand.EventType eventType = WebhookJsonExtractor.resolveEventType(
			eventTypeRaw, EVENT_TYPE_MAP, "Unsupported YOGIYO_SIM eventType"
		);

		return new NormalizedDeliveryCommand(
			PLATFORM_CODE,
			eventId,
			eventType,
			storeCode,
			orderId,
			occurredAt,
			WebhookJsonExtractor.optionalIntegralLong(order, "grossKrw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(order, "deliveryKrw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(order, "yogiyoDiscountKrw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(order, "franchiseDiscountKrw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(order, "shopDiscountKrw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(order, "coPromoDiscountKrw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(order, "nonTaxableKrw", PLATFORM_CODE)
		);
	}
}
