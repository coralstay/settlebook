// ---
// title: settlebook-api/ingestion/BaeminSimNormalizer
// description: '배달의민족 시뮬레이터 중첩 카멜케이스 웹훅 JSON을 표준 배달 주문 명령으로 정규화'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 플랫폼별 상이한 웹훅 JSON 구조가 정산·원장 핵심 파이프라인에 새지 않도록 어댑터 경계에서 격리해야 한다.
// [동작] BAEMIN_SIM의 중첩 amounts 객체와 ISO-8601 orderedAt, 이벤트 유형을 검증·파싱해 정수 원 단위
//   NormalizedDeliveryCommand로 변환한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest,
//   M3PubSubEmulatorIntegrationTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] ORDER_COMPLETED와 ORDER_CANCELLED 두 유형만 지원하며 상용 배달의민족 비공개 스키마 변동은 반영하지 않는다.

package com.settlebook.api.ingestion;

import java.time.Instant;
import java.util.Locale;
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

		NormalizedDeliveryCommand.EventType eventType = switch (eventTypeRaw.toUpperCase(Locale.ROOT)) {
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
		if (child.isMissingNode() || child.asString().isBlank()) {
			throw new IllegalArgumentException("BAEMIN_SIM payload missing required field: " + field);
		}
		return child.asString();
	}
}
