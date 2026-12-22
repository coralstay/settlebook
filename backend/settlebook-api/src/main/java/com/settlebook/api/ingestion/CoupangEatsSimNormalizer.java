// ---
// title: settlebook-api/ingestion/CoupangEatsSimNormalizer
// description: '쿠팡이츠 시뮬레이터 평면 스네이크케이스 웹훅 JSON을 표준 배달 주문 명령으로 정규화'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 배달의민족과 필드명·시각 형식이 다른 쿠팡이츠 시뮬레이터 전문을 동일 적재 파이프라인에 합류시켜야 한다.
// [동작] COUPANG_EATS_SIM의 JSON 객체 여부, 64비트 정수 범위(canConvertToLong), 밀리초 유닉스 시각 허용 창, action 값을 검증해
//   정수 원 단위 NormalizedDeliveryCommand로 매핑한다.
// [확인] M3EndToEndPipelineIntegrationTest의 이중 플랫폼 정규화·취소 역분개 시나리오, FailurePointSafeguardTest,
//   ArchitectureBoundaryTest로 검증했다.
// [한계] DELIVERED/ORDER_COMPLETED와 CANCELLED/ORDER_CANCELLED만 허용하며 부분 취소 전문은 다루지 않는다.

package com.settlebook.api.ingestion;

import com.settlebook.api.kernel.ContractGuards;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Locale;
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
		if (payload == null || !payload.isObject()) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM payload must be a JSON object");
		}
		String eventId = requireText(payload, "event_id");
		String action = requireText(payload, "action");
		String storeCode = requireText(payload, "merchant_store_id");
		String orderId = requireText(payload, "order_id");

		JsonNode epochNode = payload.path("created_at_epoch_ms");
		if (epochNode.isMissingNode() || !epochNode.isIntegralNumber() || !epochNode.canConvertToLong() || epochNode.longValue() <= 0L) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM payload missing valid created_at_epoch_ms");
		}
		Instant orderedAt;
		try {
			orderedAt = ContractGuards.requireBusinessTimestampWindow(
				Instant.ofEpochMilli(epochNode.longValue()),
				"created_at_epoch_ms"
			);
		} catch (DateTimeException ex) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM payload has out-of-range created_at_epoch_ms");
		}

		NormalizedDeliveryCommand.EventType eventType = switch (action.toUpperCase(Locale.ROOT)) {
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
			optionalIntegralLong(payload, "gross_krw"),
			optionalIntegralLong(payload, "rider_fee_krw"),
			optionalIntegralLong(payload, "platform_coupon_krw"),
			optionalIntegralLong(payload, "brand_coupon_krw"),
			optionalIntegralLong(payload, "store_coupon_krw"),
			optionalIntegralLong(payload, "promo_shared_krw"),
			optionalIntegralLong(payload, "tax_free_krw")
		);
	}

	private static long optionalIntegralLong(JsonNode node, String field) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.isNull()) {
			return 0L;
		}
		if (!child.isIntegralNumber() || !child.canConvertToLong()) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM field '" + field + "' must be a 64-bit integer KRW amount");
		}
		return child.longValue();
	}

	private static String requireText(JsonNode node, String field) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.isNull() || !child.isString() || child.asString().isBlank()) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM payload missing required field: " + field);
		}
		return child.asString().trim();
	}
}
