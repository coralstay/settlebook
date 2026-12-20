// ---
// title: external-simulator/delivery/DeliveryWebhookDispatcherController
// description: 'SSRF·발송 횟수 검증 후 SimulatedWebhookPayloadFactory로 서명된 배달 웹훅을 발송하는 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-20'
// ---
// [왜] 임의 호스트 SSRF와 대량 반복 발송 DoS를 차단하면서 SimulatedWebhookPayloadFactory에 페이로드·서명 책임을 위임해 컨트롤러 가독성을 높인다.
// [동작] 플랫폼·targetBaseUrl·duplicateCount(1~5)를 검증한 뒤 서명된 웹훅을 3초/5초 타임아웃 RestClient로 전송하고 상태·응답을 반환한다.
// [확인] AccountingErpSimulatorTests(SSRF 400·duplicateCount 400·YOGIYO_SIM 봉투형 스키마)와 실운영 Cloud Run 시뮬레이터 연동으로 검증한다.
// [한계] BAEMIN_SIM, COUPANG_EATS_SIM, YOGIYO_SIM 세 플랫폼만 지원하며, 운영 데모 환경에서는 클러스터 내부 settlebook-api 대상 발송만 허용한다.

package com.settlebook.simulator.delivery;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

/**
 * Thin controller validating SSRF/amplification bounds and dispatching signed simulated delivery webhooks.
 */
@RestController
@RequestMapping("/sim/delivery")
public class DeliveryWebhookDispatcherController {

	private static final int MAX_DUPLICATE_COUNT = 5;

	private final RestClient restClient;
	private final SimulatedWebhookPayloadFactory payloadFactory;
	private final String defaultTargetBaseUrl;
	private final boolean allowCustomTargetUrl;

	public DeliveryWebhookDispatcherController(
		SimulatedWebhookPayloadFactory payloadFactory,
		@Value("${simulator.target-api-base-url:http://localhost:8080}") String defaultTargetBaseUrl,
		@Value("${simulator.allow-custom-target-url:false}") boolean allowCustomTargetUrl
	) {
		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(Duration.ofSeconds(3));
		requestFactory.setReadTimeout(Duration.ofSeconds(5));
		this.restClient = RestClient.builder().requestFactory(requestFactory).build();
		this.payloadFactory = payloadFactory;
		this.defaultTargetBaseUrl = defaultTargetBaseUrl.replaceAll("/+$", "");
		this.allowCustomTargetUrl = allowCustomTargetUrl;
	}

	@PostMapping("/dispatch")
	public DispatchResult dispatch(@Valid @RequestBody DispatchRequest request) {
		String platform = validatePlatform(request.platformCode());
		String targetBase = resolveTargetBaseUrl(request.targetBaseUrl());

		Instant orderedAt = request.orderedAt() != null ? request.orderedAt() : Instant.now();
		byte[] bodyBytes = payloadFactory.buildPlatformPayload(platform, request, orderedAt)
			.getBytes(StandardCharsets.UTF_8);

		long timestamp = Instant.now().getEpochSecond();
		String signature = payloadFactory.signHmac(request.webhookSecret(), timestamp, bodyBytes);
		String endpoint = targetBase + "/webhooks/" + platform.toLowerCase(Locale.ROOT) + "/events";

		int times = Math.clamp(request.duplicateCount(), 1, MAX_DUPLICATE_COUNT);
		List<Integer> statusCodes = new ArrayList<>(times);
		List<String> responses = new ArrayList<>(times);
		for (int i = 0; i < times; i++) {
			ResponseEntity<String> resp = sendWebhook(endpoint, request.tenantCode(), timestamp, signature, bodyBytes);
			statusCodes.add(resp.getStatusCode().value());
			responses.add(resp.getBody() != null ? resp.getBody() : "");
		}
		return new DispatchResult(platform, endpoint, times, statusCodes, responses);
	}

	private String validatePlatform(String rawPlatform) {
		String platform = rawPlatform.toUpperCase(Locale.ROOT);
		if (!"BAEMIN_SIM".equals(platform) && !"COUPANG_EATS_SIM".equals(platform) && !"YOGIYO_SIM".equals(platform)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported simulated delivery platform");
		}
		return platform;
	}

	private String resolveTargetBaseUrl(String requestedTargetBaseUrl) {
		if (requestedTargetBaseUrl == null || requestedTargetBaseUrl.isBlank()) {
			return defaultTargetBaseUrl;
		}
		if (!allowCustomTargetUrl) {
			throw new ResponseStatusException(
				HttpStatus.BAD_REQUEST,
				"Custom targetBaseUrl is disabled to prevent Server-Side Request Forgery (SSRF)"
			);
		}
		return requestedTargetBaseUrl.replaceAll("/+$", "");
	}

	private ResponseEntity<String> sendWebhook(
		String endpoint,
		String tenantCode,
		long timestamp,
		String signature,
		byte[] bodyBytes
	) {
		return restClient.post()
			.uri(endpoint)
			.contentType(MediaType.APPLICATION_JSON)
			.header("X-Settlebook-Tenant-Code", tenantCode)
			.header("X-Settlebook-Timestamp", String.valueOf(timestamp))
			.header("X-Settlebook-Signature", signature)
			.body(bodyBytes)
			.retrieve()
			.onStatus(status -> true, (req, res) -> {
				// Capture exact downstream HTTP status without throwing
			})
			.toEntity(String.class);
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
