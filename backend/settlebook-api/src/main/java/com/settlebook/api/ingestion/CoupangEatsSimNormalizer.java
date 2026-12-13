// ---
// title: settlebook-api/ingestion/CoupangEatsSimNormalizer
// description: '쿠팡이츠 시뮬레이터 평면 스네이크케이스 웹훅 JSON을 표준 배달 주문 명령으로 정규화'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 배달의민족과 필드명·시각 형식이 다른 쿠팡이츠 시뮬레이터 전문을 동일 적재 파이프라인에 합류시켜야 한다.
// [동작] COUPANG_EATS_SIM의 평면 스네이크케이스 필드와 밀리초 유닉스 시각, action 값을 검증해
//   정수 원 단위 NormalizedDeliveryCommand로 매핑한다.
// [확인] M3EndToEndPipelineIntegrationTest의 이중 플랫폼 정규화·취소 역분개 시나리오와
//   ArchitectureBoundaryTest로 검증했다.
// [한계] DELIVERED/ORDER_COMPLETED와 CANCELLED/ORDER_CANCELLED만 허용하며 부분 취소 전문은 다루지 않는다.

package com.settlebook.api.ingestion;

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
		String eventId = requireText(payload, "event_id");
		String action = requireText(payload, "action");
		String storeCode = requireText(payload, "merchant_store_id");
		String orderId = requireText(payload, "order_id");

		long epochMs = payload.path("created_at_epoch_ms").asLong(-1L);
		if (epochMs <= 0) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM payload missing valid created_at_epoch_ms");
		}
		Instant orderedAt = Instant.ofEpochMilli(epochMs);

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
		if (child.isMissingNode() || child.asString().isBlank()) {
			throw new IllegalArgumentException("COUPANG_EATS_SIM payload missing required field: " + field);
		}
		return child.asString();
	}
}
