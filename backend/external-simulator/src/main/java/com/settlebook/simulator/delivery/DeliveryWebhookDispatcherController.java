// ---
// title: external-simulator/delivery/DeliveryWebhookDispatcherController
// description: '배민·쿠팡이츠 상이 스키마 페이로드에 HMAC-SHA256 서명을 붙여 settlebook-api로 발송하는 시뮬레이터 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 서로 다른 JSON 규격(BAEMIN_SIM 중첩 camelCase vs COUPANG_EATS_SIM 평면 snake_case)과 중복 전송 시나리오를
//   실제 HMAC-SHA256 서명 헤더와 함께 settlebook-api 웹훅 엔드포인트로 재현할 발송 도구가 필요했다.
// [동작] 입력: POST /sim/delivery/dispatch 요청(DispatchRequest) → 처리: 플랫폼별 JSON 직렬화 후
//   "<epochSecond>.<rawBody>"에 v1= HMAC-SHA256 서명을 생성해 duplicateCount 횟수만큼 RestClient로 전송 →
//   출력: 플랫폼·대상 URL·발송 횟수·각 응답 HTTP 상태 코드와 본문을 담은 DispatchResult.
// [확인] ExternalSimulatorApplicationTests(./gradlew check) 및 로컬 전체 스택 실기동에서 BAEMIN_SIM(2회 중복)과
//   COUPANG_EATS_SIM 서명 웹훅을 settlebook-api(8080)로 발송해 HTTP 202 및 멱등 처리를 확인했다(2026-12-13).
// [한계] BAEMIN_SIM과 COUPANG_EATS_SIM 두 플랫폼만 지원하며, targetBaseUrl 허용 목록 검증이나
//   요청 타임아웃 설정을 두지 않은 로컬 시뮬레이션 전용 구현이다.

package com.settlebook.simulator.delivery;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * Dispatches realistic, schema-divergent delivery platform webhooks (BAEMIN_SIM camelCase nested vs
 * COUPANG_EATS_SIM snake_case flat) signed with HMAC-SHA256 to settlebook-api.
 */
@RestController
@RequestMapping("/sim/delivery")
public class DeliveryWebhookDispatcherController {

	private final RestClient restClient;
	private final ObjectMapper objectMapper;
	private final String defaultTargetBaseUrl;

	public DeliveryWebhookDispatcherController(
		ObjectMapper objectMapper,
		@Value("${simulator.target-api-base-url:http://localhost:8080}") String defaultTargetBaseUrl
	) {
		this.restClient = RestClient.create();
		this.objectMapper = objectMapper;
		this.defaultTargetBaseUrl = defaultTargetBaseUrl;
	}

	@PostMapping("/dispatch")
	public DispatchResult dispatch(@Valid @RequestBody DispatchRequest request) {
		String platform = request.platformCode().toUpperCase();
		String targetBase = (request.targetBaseUrl() != null && !request.targetBaseUrl().isBlank())
			? request.targetBaseUrl()
			: defaultTargetBaseUrl;

		Instant orderedAt = request.orderedAt() != null ? request.orderedAt() : Instant.now();
		String payloadJson = buildPlatformPayload(platform, request, orderedAt);
		byte[] bodyBytes = payloadJson.getBytes(StandardCharsets.UTF_8);

		long timestamp = Instant.now().getEpochSecond();
		String signature = signHmac(request.webhookSecret(), timestamp, bodyBytes);
		String endpoint = targetBase + "/webhooks/" + platform.toLowerCase() + "/events";

		int times = Math.max(1, request.duplicateCount());
		List<Integer> statusCodes = new ArrayList<>();
		List<String> responses = new ArrayList<>();

		for (int i = 0; i < times; i++) {
			ResponseEntity<String> resp = restClient.post()
				.uri(endpoint)
				.contentType(MediaType.APPLICATION_JSON)
				.header("X-Settlebook-Tenant-Code", request.tenantCode())
				.header("X-Settlebook-Timestamp", String.valueOf(timestamp))
				.header("X-Settlebook-Signature", signature)
				.body(bodyBytes)
				.retrieve()
				.onStatus(status -> true, (req, res) -> {
					// Capture status without throwing so caller sees exact webhook HTTP status
				})
				.toEntity(String.class);
			statusCodes.add(resp.getStatusCode().value());
			responses.add(resp.getBody() != null ? resp.getBody() : "");
		}

		return new DispatchResult(platform, endpoint, times, statusCodes, responses);
	}

	private String buildPlatformPayload(String platform, DispatchRequest req, Instant orderedAt) {
		if ("BAEMIN_SIM".equals(platform)) {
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
		if ("COUPANG_EATS_SIM".equals(platform)) {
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
		throw new IllegalArgumentException("Unsupported simulated delivery platform: " + platform);
	}

	private static String signHmac(String secret, long timestamp, byte[] body) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
			return "v1=" + HexFormat.of().formatHex(mac.doFinal(body));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC computation failed", e);
		}
	}

	public record DispatchRequest(
		@NotBlank String platformCode,
		@NotBlank String tenantCode,
		@NotBlank String webhookSecret,
		@NotBlank String storeCode,
		@NotBlank String eventId,
		@NotBlank String orderId,
		@NotBlank String eventType,
		Instant orderedAt,
		@Min(1) long grossAmountKrw,
		@Min(0) long deliveryFeeKrw,
		@Min(0) long platformCouponKrw,
		@Min(0) long hqCouponKrw,
		@Min(0) long storeCouponKrw,
		@Min(0) long sharedPromoCouponKrw,
		@Min(0) long vatExemptKrw,
		int duplicateCount,
		String targetBaseUrl
	) {
	}

	public record DispatchResult(
		String platformCode,
		String endpoint,
		int dispatchedCount,
		List<Integer> statusCodes,
		List<String> responses
	) {
	}
}
