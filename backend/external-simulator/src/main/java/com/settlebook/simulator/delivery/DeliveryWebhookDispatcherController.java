// ---
// title: external-simulator/delivery/DeliveryWebhookDispatcherController
// description: '배민·쿠팡이츠 상이 스키마 페이로드에 HMAC-SHA256 서명을 붙여 settlebook-api로 발송하는 시뮬레이터 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 서로 다른 JSON 규격(BAEMIN_SIM 중첩 camelCase vs COUPANG_EATS_SIM 평면 snake_case)과 중복 전송 시나리오를
//   실제 HMAC-SHA256 서명 헤더와 함께 settlebook-api 웹훅 엔드포인트로 재현하되, 임의 호스트 서버 측 요청 위조(SSRF)와
//   대량 반복 발송 서비스 거부(DoS)를 원천 차단해야 했다.
// [동작] 입력: POST /sim/delivery/dispatch 요청(DispatchRequest) → 처리: allowCustomTargetUrl이 false(기본값)일 때
//   사용자 targetBaseUrl을 거부하고 고정 defaultTargetBaseUrl로만 제한하며, duplicateCount(1~5) 범위와 3초/5초 HTTP 타임아웃을
//   강제한 뒤 플랫폼별 JSON과 v1= HMAC-SHA256 서명을 전송 → 출력: 플랫폼·대상 경로·발송 횟수·응답 상태/본문(DispatchResult).
// [확인] AccountingErpSimulatorTests(임의 targetBaseUrl SSRF 400 거부 및 duplicateCount 초과 400 검증, ./gradlew check) 및
//   실운영 GKE 배포 시뮬레이터 연동으로 검증한다.
// [한계] BAEMIN_SIM과 COUPANG_EATS_SIM 두 플랫폼만 지원하며, 운영 데모 환경에서는 클러스터 내부 settlebook-api 대상
//   발송만 허용한다.

package com.settlebook.simulator.delivery;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Dispatches realistic, schema-divergent delivery platform webhooks (BAEMIN_SIM camelCase nested vs
 * COUPANG_EATS_SIM snake_case flat) signed with HMAC-SHA256 strictly to the configured settlebook-api target.
 */
@RestController
@RequestMapping("/sim/delivery")
public class DeliveryWebhookDispatcherController {

	private static final int MAX_DUPLICATE_COUNT = 5;

	private final RestClient restClient;
	private final ObjectMapper objectMapper;
	private final String defaultTargetBaseUrl;
	private final boolean allowCustomTargetUrl;

	public DeliveryWebhookDispatcherController(
		ObjectMapper objectMapper,
		@Value("${simulator.target-api-base-url:http://localhost:8080}") String defaultTargetBaseUrl,
		@Value("${simulator.allow-custom-target-url:false}") boolean allowCustomTargetUrl
	) {
		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(Duration.ofSeconds(3));
		requestFactory.setReadTimeout(Duration.ofSeconds(5));
		this.restClient = RestClient.builder().requestFactory(requestFactory).build();
		this.objectMapper = objectMapper;
		this.defaultTargetBaseUrl = defaultTargetBaseUrl.replaceAll("/+$", "");
		this.allowCustomTargetUrl = allowCustomTargetUrl;
	}

	@PostMapping("/dispatch")
	public DispatchResult dispatch(@Valid @RequestBody DispatchRequest request) {
		String platform = request.platformCode().toUpperCase();
		if (!"BAEMIN_SIM".equals(platform) && !"COUPANG_EATS_SIM".equals(platform)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported simulated delivery platform");
		}
		if (request.targetBaseUrl() != null && !request.targetBaseUrl().isBlank() && !allowCustomTargetUrl) {
			throw new ResponseStatusException(
				HttpStatus.BAD_REQUEST,
				"Custom targetBaseUrl is disabled to prevent Server-Side Request Forgery (SSRF)"
			);
		}
		String targetBase = (request.targetBaseUrl() != null && !request.targetBaseUrl().isBlank())
			? request.targetBaseUrl().replaceAll("/+$", "")
			: defaultTargetBaseUrl;

		Instant orderedAt = request.orderedAt() != null ? request.orderedAt() : Instant.now();
		String payloadJson = buildPlatformPayload(platform, request, orderedAt);
		byte[] bodyBytes = payloadJson.getBytes(StandardCharsets.UTF_8);

		long timestamp = Instant.now().getEpochSecond();
		String signature = signHmac(request.webhookSecret(), timestamp, bodyBytes);
		String endpoint = targetBase + "/webhooks/" + platform.toLowerCase() + "/events";

		int times = Math.max(1, Math.min(request.duplicateCount(), MAX_DUPLICATE_COUNT));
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
		@Min(0) @Max(MAX_DUPLICATE_COUNT) int duplicateCount,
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
