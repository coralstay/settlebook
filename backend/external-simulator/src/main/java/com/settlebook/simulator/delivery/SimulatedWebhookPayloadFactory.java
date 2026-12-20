// ---
// title: external-simulator/delivery/SimulatedWebhookPayloadFactory
// description: '배민·쿠팡이츠·요기요 상이 스키마 JSON 페이로드 조립과 HMAC-SHA256 서명 계산을 담당하는 팩터리 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-20'
// ---
// [왜] DeliveryWebhookDispatcherController에서 플랫폼별 JSON 포맷 조립과 암호학적 서명 코드를 분리해 컨트롤러가 검증·전송 조율에만 집중하게 한다.
// [동작] BAEMIN_SIM 중첩 camelCase, COUPANG_EATS_SIM 평면 snake_case, YOGIYO_SIM 봉투형(meta/shop/order) JSON 직렬화 및 v1= HMAC-SHA256 서명 헤더 생성을 수행한다.
// [확인] AccountingErpSimulatorTests와 실운영 Cloud Run 웹훅 연동으로 검증한다.
// [한계] BAEMIN_SIM, COUPANG_EATS_SIM, YOGIYO_SIM 세 플랫폼 형식만 생성한다.

package com.settlebook.simulator.delivery;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Builds platform-divergent simulated delivery webhook payloads and computes HMAC-SHA256 signatures.
 */
@Component
@RequiredArgsConstructor
public class SimulatedWebhookPayloadFactory {

	private final ObjectMapper objectMapper;

	public String buildPlatformPayload(String platform, DeliveryWebhookDispatcherController.DispatchRequest req, Instant orderedAt) {
		return switch (platform) {
			case "BAEMIN_SIM" -> buildBaeminPayload(req, orderedAt);
			case "COUPANG_EATS_SIM" -> buildCoupangEatsPayload(req, orderedAt);
			case "YOGIYO_SIM" -> buildYogiyoPayload(req, orderedAt);
			default -> throw new IllegalArgumentException("Unsupported simulated delivery platform: " + platform);
		};
	}

	String signHmac(String secret, long timestamp, byte[] body) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
			return "v1=" + HexFormat.of().formatHex(mac.doFinal(body));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC computation failed", e);
		}
	}

	private String buildBaeminPayload(DeliveryWebhookDispatcherController.DispatchRequest req, Instant orderedAt) {
		Map<String, Object> amounts = new LinkedHashMap<>();
		amounts.put("foodAmount", req.grossAmountKrw());
		amounts.put("deliveryTip", req.deliveryFeeKrw());
		amounts.put("baeminCoupon", req.platformCouponKrw());
		amounts.put("brandCoupon", req.hqCouponKrw());
		amounts.put("storeCoupon", req.storeCouponKrw());
		amounts.put("sharedPromoCoupon", req.sharedPromoCouponKrw());
		amounts.put("vatExemptAmount", req.vatExemptKrw());

		Map<String, Object> body = new LinkedHashMap<>();
		body.put("eventId", req.eventId());
		body.put("eventType", req.eventType());
		body.put("storeCode", req.storeCode());
		body.put("orderNo", req.orderId());
		body.put("orderedAt", orderedAt.toString());
		body.put("amounts", amounts);
		return objectMapper.writeValueAsString(body);
	}

	private String buildCoupangEatsPayload(DeliveryWebhookDispatcherController.DispatchRequest req, Instant orderedAt) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("event_id", req.eventId());
		body.put("action", "ORDER_CANCELLED".equals(req.eventType()) ? "CANCELLED" : "DELIVERED");
		body.put("merchant_store_id", req.storeCode());
		body.put("order_id", req.orderId());
		body.put("created_at_epoch_ms", orderedAt.toEpochMilli());
		body.put("gross_krw", req.grossAmountKrw());
		body.put("rider_fee_krw", req.deliveryFeeKrw());
		body.put("platform_coupon_krw", req.platformCouponKrw());
		body.put("brand_coupon_krw", req.hqCouponKrw());
		body.put("store_coupon_krw", req.storeCouponKrw());
		body.put("promo_shared_krw", req.sharedPromoCouponKrw());
		body.put("tax_free_krw", req.vatExemptKrw());
		return objectMapper.writeValueAsString(body);
	}

	private String buildYogiyoPayload(DeliveryWebhookDispatcherController.DispatchRequest req, Instant orderedAt) {
		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put("eventId", req.eventId());
		meta.put("eventType", "ORDER_CANCELLED".equals(req.eventType()) ? "CANCELLED" : "COMPLETED");
		meta.put("occurredAt", orderedAt.toString());

		Map<String, Object> shop = new LinkedHashMap<>();
		shop.put("code", req.storeCode());

		Map<String, Object> order = new LinkedHashMap<>();
		order.put("id", req.orderId());
		order.put("grossKrw", req.grossAmountKrw());
		order.put("deliveryKrw", req.deliveryFeeKrw());
		order.put("yogiyoDiscountKrw", req.platformCouponKrw());
		order.put("franchiseDiscountKrw", req.hqCouponKrw());
		order.put("shopDiscountKrw", req.storeCouponKrw());
		order.put("coPromoDiscountKrw", req.sharedPromoCouponKrw());
		order.put("nonTaxableKrw", req.vatExemptKrw());

		Map<String, Object> envelope = new LinkedHashMap<>();
		envelope.put("meta", meta);
		envelope.put("shop", shop);
		envelope.put("order", order);
		return objectMapper.writeValueAsString(envelope);
	}
}
