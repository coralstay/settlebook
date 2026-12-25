// ---
// title: external-simulator/delivery/infra/SimulatedWebhookPayloadFactory
// description: '배민·쿠팡이츠·요기요 상이 스키마 JSON 페이로드 조립과 HMAC-SHA256 서명 계산을 담당하는 인프라 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 플랫폼별 JSON 직렬화와 javax.crypto HMAC-SHA256 서명 구현을 delivery.infra 어댑터로 격리해
//   응용 서비스와 도메인의 프레임워크·암호화 의존을 제거한다.
// [동작] BAEMIN_SIM 중첩 camelCase, COUPANG_EATS_SIM 평면 snake_case, YOGIYO_SIM 봉투형 JSON 직렬화 및
//   v1= HMAC-SHA256 서명 헤더 생성을 수행한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] BAEMIN_SIM, COUPANG_EATS_SIM, YOGIYO_SIM 세 플랫폼 형식만 생성한다.

package com.settlebook.simulator.delivery.infra;

import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.DispatchCommand;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.WebhookPayloadBuilder;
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
public class SimulatedWebhookPayloadFactory implements WebhookPayloadBuilder {

	private final ObjectMapper objectMapper;

	@Override
	public String buildPlatformPayload(String platformCode, DispatchCommand dispatchCommand, Instant orderedAt) {
		return switch (platformCode) {
			case "BAEMIN_SIM" -> buildBaeminPayload(dispatchCommand, orderedAt);
			case "COUPANG_EATS_SIM" -> buildCoupangEatsPayload(dispatchCommand, orderedAt);
			case "YOGIYO_SIM" -> buildYogiyoPayload(dispatchCommand, orderedAt);
			default -> throw new IllegalArgumentException("Unsupported simulated delivery platform: " + platformCode);
		};
	}

	@Override
	public String signHmac(String webhookSecret, long timestampSeconds, byte[] bodyBytes) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			mac.update((timestampSeconds + ".").getBytes(StandardCharsets.UTF_8));
			return "v1=" + HexFormat.of().formatHex(mac.doFinal(bodyBytes));
		} catch (GeneralSecurityException cryptoException) {
			throw new IllegalStateException("HMAC computation failed", cryptoException);
		}
	}

	private String buildBaeminPayload(DispatchCommand dispatchCommand, Instant orderedAt) {
		Map<String, Object> amounts = new LinkedHashMap<>();
		amounts.put("foodAmount", dispatchCommand.grossAmountKrw());
		amounts.put("deliveryTip", dispatchCommand.deliveryFeeKrw());
		amounts.put("baeminCoupon", dispatchCommand.platformCouponKrw());
		amounts.put("brandCoupon", dispatchCommand.hqCouponKrw());
		amounts.put("storeCoupon", dispatchCommand.storeCouponKrw());
		amounts.put("sharedPromoCoupon", dispatchCommand.sharedPromoCouponKrw());
		amounts.put("vatExemptAmount", dispatchCommand.vatExemptKrw());

		Map<String, Object> body = new LinkedHashMap<>();
		body.put("eventId", dispatchCommand.eventId());
		body.put("eventType", dispatchCommand.eventType());
		body.put("storeCode", dispatchCommand.storeCode());
		body.put("orderNo", dispatchCommand.orderId());
		body.put("orderedAt", orderedAt.toString());
		body.put("amounts", amounts);
		return objectMapper.writeValueAsString(body);
	}

	private String buildCoupangEatsPayload(DispatchCommand dispatchCommand, Instant orderedAt) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("event_id", dispatchCommand.eventId());
		body.put("action", "ORDER_CANCELLED".equals(dispatchCommand.eventType()) ? "CANCELLED" : "DELIVERED");
		body.put("merchant_store_id", dispatchCommand.storeCode());
		body.put("order_id", dispatchCommand.orderId());
		body.put("created_at_epoch_ms", orderedAt.toEpochMilli());
		body.put("gross_krw", dispatchCommand.grossAmountKrw());
		body.put("rider_fee_krw", dispatchCommand.deliveryFeeKrw());
		body.put("platform_coupon_krw", dispatchCommand.platformCouponKrw());
		body.put("brand_coupon_krw", dispatchCommand.hqCouponKrw());
		body.put("store_coupon_krw", dispatchCommand.storeCouponKrw());
		body.put("promo_shared_krw", dispatchCommand.sharedPromoCouponKrw());
		body.put("tax_free_krw", dispatchCommand.vatExemptKrw());
		return objectMapper.writeValueAsString(body);
	}

	private String buildYogiyoPayload(DispatchCommand dispatchCommand, Instant orderedAt) {
		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put("eventId", dispatchCommand.eventId());
		meta.put("eventType", "ORDER_CANCELLED".equals(dispatchCommand.eventType()) ? "CANCELLED" : "COMPLETED");
		meta.put("occurredAt", orderedAt.toString());

		Map<String, Object> shop = new LinkedHashMap<>();
		shop.put("code", dispatchCommand.storeCode());

		Map<String, Object> order = new LinkedHashMap<>();
		order.put("id", dispatchCommand.orderId());
		order.put("grossKrw", dispatchCommand.grossAmountKrw());
		order.put("deliveryKrw", dispatchCommand.deliveryFeeKrw());
		order.put("yogiyoDiscountKrw", dispatchCommand.platformCouponKrw());
		order.put("franchiseDiscountKrw", dispatchCommand.hqCouponKrw());
		order.put("shopDiscountKrw", dispatchCommand.storeCouponKrw());
		order.put("coPromoDiscountKrw", dispatchCommand.sharedPromoCouponKrw());
		order.put("nonTaxableKrw", dispatchCommand.vatExemptKrw());

		Map<String, Object> envelope = new LinkedHashMap<>();
		envelope.put("meta", meta);
		envelope.put("shop", shop);
		envelope.put("order", order);
		return objectMapper.writeValueAsString(envelope);
	}
}
