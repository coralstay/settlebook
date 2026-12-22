// ---
// title: settlebook-api/ingestion/BaeminSimNormalizer
// description: '배달의민족 시뮬레이터 중첩 카멜케이스 웹훅 JSON을 표준 배달 주문 명령으로 정규화'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 플랫폼별 상이한 웹훅 JSON 구조가 정산·원장 핵심 파이프라인에 새지 않도록 어댑터 경계에서 격리해야 한다.
// [동작] BAEMIN_SIM의 JSON 객체 여부, 64비트 정수 범위(canConvertToLong), ISO-8601 orderedAt 허용 창, 이벤트 유형을 검증해
//   정수 원 단위 NormalizedDeliveryCommand로 변환한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest,
//   M3PubSubEmulatorIntegrationTest, M4ReconciliationAndQueryOptimizationTest, FailurePointSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] ORDER_COMPLETED와 ORDER_CANCELLED 두 유형만 지원하며 상용 배달의민족 비공개 스키마 변동은 반영하지 않는다.

package com.settlebook.api.ingestion;

import com.settlebook.api.kernel.ContractGuards;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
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
		if (payload == null || !payload.isObject()) {
			throw new IllegalArgumentException("BAEMIN_SIM payload must be a JSON object");
		}
		String eventId = requireText(payload, "eventId");
		String eventTypeRaw = requireText(payload, "eventType");
		String storeCode = requireText(payload, "storeCode");
		String orderNo = requireText(payload, "orderNo");
		Instant orderedAt = parseInstant(requireText(payload, "orderedAt"));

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
			optionalIntegralLong(amounts, "foodAmount"),
			optionalIntegralLong(amounts, "deliveryTip"),
			optionalIntegralLong(amounts, "baeminCoupon"),
			optionalIntegralLong(amounts, "brandCoupon"),
			optionalIntegralLong(amounts, "storeCoupon"),
			optionalIntegralLong(amounts, "sharedPromoCoupon"),
			optionalIntegralLong(amounts, "vatExemptAmount")
		);
	}

	private static Instant parseInstant(String value) {
		try {
			return ContractGuards.requireBusinessTimestampWindow(OffsetDateTime.parse(value).toInstant(), "orderedAt");
		} catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("BAEMIN_SIM payload has invalid ISO-8601 orderedAt");
		}
	}

	private static long optionalIntegralLong(JsonNode node, String field) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.isNull()) {
			return 0L;
		}
		if (!child.isIntegralNumber() || !child.canConvertToLong()) {
			throw new IllegalArgumentException("BAEMIN_SIM field '" + field + "' must be a 64-bit integer KRW amount");
		}
		return child.longValue();
	}

	private static String requireText(JsonNode node, String field) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.isNull() || !child.isString() || child.asString().isBlank()) {
			throw new IllegalArgumentException("BAEMIN_SIM payload missing required field: " + field);
		}
		return child.asString().trim();
	}
}
