// ---
// title: settlebook-api/ingestion/infra/CoupangEatsSimNormalizer
// description: '쿠팡이츠 시뮬레이터 평면 스네이크케이스 웹훅 JSON을 표준 배달 주문 명령으로 정규화'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 배달의민족과 필드명·시각 형식이 다른 쿠팡이츠 시뮬레이터 전문을 동일 적재 파이프라인에 합류시켜야 한다.
// [동작] WebhookJsonExtractor로 COUPANG_EATS_SIM JSON 객체, 64비트 정수 범위, 밀리초 유닉스 시각, action 값을 검증해
//   정수 원 단위 NormalizedDeliveryCommand로 매핑한다.
// [확인] M3EndToEndPipelineIntegrationTest, FailurePointSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] DELIVERED/ORDER_COMPLETED와 CANCELLED/ORDER_CANCELLED만 허용하며 부분 취소 전문은 다루지 않는다.

package com.settlebook.api.ingestion.infra;

import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizer;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Normalizes COUPANG_EATS_SIM flat snake_case webhook payloads into canonical delivery commands.
 */
@Component
public class CoupangEatsSimNormalizer implements DeliveryPlatformNormalizer {

	private static final String PLATFORM_CODE = "COUPANG_EATS_SIM";
	private static final Map<String, NormalizedDeliveryCommand.EventType> ACTION_MAP = Map.of(
		"DELIVERED", NormalizedDeliveryCommand.EventType.ORDER_COMPLETED,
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
		String eventId = WebhookJsonExtractor.requireText(payload, "event_id", PLATFORM_CODE);
		String action = WebhookJsonExtractor.requireText(payload, "action", PLATFORM_CODE);
		String storeCode = WebhookJsonExtractor.requireText(payload, "merchant_store_id", PLATFORM_CODE);
		String orderId = WebhookJsonExtractor.requireText(payload, "order_id", PLATFORM_CODE);
		Instant orderedAt = WebhookJsonExtractor.parseEpochMillisInstant(
			payload, "created_at_epoch_ms", PLATFORM_CODE
		);
		NormalizedDeliveryCommand.EventType eventType = WebhookJsonExtractor.resolveEventType(
			action, ACTION_MAP, "Unsupported COUPANG_EATS_SIM action"
		);

		return new NormalizedDeliveryCommand(
			PLATFORM_CODE,
			eventId,
			eventType,
			storeCode,
			orderId,
			orderedAt,
			WebhookJsonExtractor.optionalIntegralLong(payload, "gross_krw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(payload, "rider_fee_krw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(payload, "platform_coupon_krw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(payload, "brand_coupon_krw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(payload, "store_coupon_krw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(payload, "promo_shared_krw", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(payload, "tax_free_krw", PLATFORM_CODE)
		);
	}
}
