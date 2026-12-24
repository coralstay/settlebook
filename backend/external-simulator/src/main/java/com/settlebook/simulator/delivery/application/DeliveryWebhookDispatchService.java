// ---
// title: external-simulator/delivery/application/DeliveryWebhookDispatchService
// description: 'SSRF·플랫폼·발송 횟수 상한을 검증하고 페이로드 생성·서명·웹훅 전송 포트를 조율하는 응용 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] DeliveryWebhookDispatcherController에서 SSRF 정책 검증·서명 조율·반복 발송 루프를 분리해
//   컨트롤러를 순수 HTTP 경계로 축소하고 아웃바운드 HTTP I/O를 포트로 역전시킨다.
// [동작] 허용 플랫폼과 targetBaseUrl 정책을 검사한 뒤 WebhookPayloadBuilder로 JSON·HMAC 서명을 생성하고
//   WebhookHttpDispatcher로 1~5회 전송해 상태 코드와 응답 본문을 집계한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] BAEMIN_SIM, COUPANG_EATS_SIM, YOGIYO_SIM 세 플랫폼만 허용한다.

package com.settlebook.simulator.delivery.application;

import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.DispatchCommand;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.DispatchOutcome;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.WebhookHttpDeliveryResponse;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.WebhookHttpDispatcher;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.WebhookPayloadBuilder;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class DeliveryWebhookDispatchService {

	private final WebhookPayloadBuilder payloadBuilder;
	private final WebhookHttpDispatcher httpDispatcher;
	private final String defaultTargetBaseUrl;
	private final boolean allowCustomTargetUrl;

	public DeliveryWebhookDispatchService(
		WebhookPayloadBuilder payloadBuilder,
		WebhookHttpDispatcher httpDispatcher,
		@Value("${simulator.target-api-base-url:http://localhost:8080}") String defaultTargetBaseUrl,
		@Value("${simulator.allow-custom-target-url:false}") boolean allowCustomTargetUrl
	) {
		this.payloadBuilder = payloadBuilder;
		this.httpDispatcher = httpDispatcher;
		this.defaultTargetBaseUrl = defaultTargetBaseUrl.replaceAll("/+$", "");
		this.allowCustomTargetUrl = allowCustomTargetUrl;
	}

	public DispatchOutcome dispatch(DispatchCommand dispatchCommand) {
		String platformCode = validatePlatform(dispatchCommand.platformCode());
		String targetBaseUrl = resolveTargetBaseUrl(dispatchCommand.targetBaseUrl());

		Instant orderedAt = dispatchCommand.orderedAt() != null ? dispatchCommand.orderedAt() : Instant.now();
		byte[] bodyBytes = payloadBuilder.buildPlatformPayload(platformCode, dispatchCommand, orderedAt)
			.getBytes(StandardCharsets.UTF_8);

		long timestampSeconds = Instant.now().getEpochSecond();
		String signatureHeader = payloadBuilder.signHmac(dispatchCommand.webhookSecret(), timestampSeconds, bodyBytes);
		String endpointUrl = targetBaseUrl + "/webhooks/" + platformCode.toLowerCase(Locale.ROOT) + "/events";

		int dispatchCount = Math.clamp(dispatchCommand.duplicateCount(), 1, DeliveryWebhookModels.MAX_DUPLICATE_COUNT);
		List<Integer> statusCodes = new ArrayList<>(dispatchCount);
		List<String> responses = new ArrayList<>(dispatchCount);
		for (int i = 0; i < dispatchCount; i++) {
			WebhookHttpDeliveryResponse deliveryResponse = httpDispatcher.sendWebhook(
				endpointUrl, dispatchCommand.tenantCode(), timestampSeconds, signatureHeader, bodyBytes
			);
			statusCodes.add(deliveryResponse.statusCode());
			responses.add(deliveryResponse.responseBody());
		}
		return new DispatchOutcome(platformCode, endpointUrl, dispatchCount, statusCodes, responses);
	}

	private String validatePlatform(String rawPlatformCode) {
		String platformCode = rawPlatformCode.toUpperCase(Locale.ROOT);
		if (!"BAEMIN_SIM".equals(platformCode)
			&& !"COUPANG_EATS_SIM".equals(platformCode)
			&& !"YOGIYO_SIM".equals(platformCode)) {
			throw new IllegalArgumentException("Unsupported simulated delivery platform");
		}
		return platformCode;
	}

	private String resolveTargetBaseUrl(String requestedTargetBaseUrl) {
		if (requestedTargetBaseUrl == null || requestedTargetBaseUrl.isBlank()) {
			return defaultTargetBaseUrl;
		}
		if (!allowCustomTargetUrl) {
			throw new IllegalArgumentException(
				"Custom targetBaseUrl is disabled to prevent Server-Side Request Forgery (SSRF)"
			);
		}
		return requestedTargetBaseUrl.replaceAll("/+$", "");
	}
}
