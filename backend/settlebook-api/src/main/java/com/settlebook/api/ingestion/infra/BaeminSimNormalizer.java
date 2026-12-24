// ---
// title: settlebook-api/ingestion/infra/BaeminSimNormalizer
// description: '배달의민족 시뮬레이터 중첩 카멜케이스 웹훅 JSON을 표준 배달 주문 명령으로 정규화'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 플랫폼별 상이한 웹훅 JSON 구조가 정산·원장 핵심 파이프라인에 새지 않도록 어댑터 경계에서 격리해야 한다.
// [동작] WebhookJsonExtractor로 BAEMIN_SIM JSON 객체, 64비트 정수 금액, ISO-8601 orderedAt 허용 창, 이벤트 유형을 검증해
//   정수 원 단위 NormalizedDeliveryCommand로 변환한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, FailurePointSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] ORDER_COMPLETED와 ORDER_CANCELLED 두 유형만 지원하며 상용 배달의민족 비공개 스키마 변동은 반영하지 않는다.

package com.settlebook.api.ingestion.infra;

import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizer;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Normalizes BAEMIN_SIM nested camelCase webhook payloads into canonical delivery commands.
 */
@Component
public class BaeminSimNormalizer implements DeliveryPlatformNormalizer {

	private static final String PLATFORM_CODE = "BAEMIN_SIM";
	private static final Map<String, NormalizedDeliveryCommand.EventType> EVENT_TYPE_MAP = Map.of(
		"ORDER_COMPLETED", NormalizedDeliveryCommand.EventType.ORDER_COMPLETED,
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
		String eventId = WebhookJsonExtractor.requireText(payload, "eventId", PLATFORM_CODE);
		String eventTypeRaw = WebhookJsonExtractor.requireText(payload, "eventType", PLATFORM_CODE);
		String storeCode = WebhookJsonExtractor.requireText(payload, "storeCode", PLATFORM_CODE);
		String orderNo = WebhookJsonExtractor.requireText(payload, "orderNo", PLATFORM_CODE);
		Instant orderedAt = WebhookJsonExtractor.parseIsoInstant(
			WebhookJsonExtractor.requireText(payload, "orderedAt", PLATFORM_CODE),
			"orderedAt",
			PLATFORM_CODE
		);
		JsonNode amounts = WebhookJsonExtractor.requireChildObject(payload, "amounts", PLATFORM_CODE);
		NormalizedDeliveryCommand.EventType eventType = WebhookJsonExtractor.resolveEventType(
			eventTypeRaw, EVENT_TYPE_MAP, "Unsupported BAEMIN_SIM eventType"
		);

		return new NormalizedDeliveryCommand(
			PLATFORM_CODE,
			eventId,
			eventType,
			storeCode,
			orderNo,
			orderedAt,
			WebhookJsonExtractor.optionalIntegralLong(amounts, "foodAmount", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(amounts, "deliveryTip", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(amounts, "baeminCoupon", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(amounts, "brandCoupon", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(amounts, "storeCoupon", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(amounts, "sharedPromoCoupon", PLATFORM_CODE),
			WebhookJsonExtractor.optionalIntegralLong(amounts, "vatExemptAmount", PLATFORM_CODE)
		);
	}
}
