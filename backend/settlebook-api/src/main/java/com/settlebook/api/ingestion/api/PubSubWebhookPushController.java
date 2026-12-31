// ---
// title: settlebook-api/ingestion/api/PubSubWebhookPushController
// description: 'Cloud Run 서버리스(min=0) 환경에서 Google Cloud Pub/Sub 푸시 구독의 원시 웹훅 봉투를 수신하는 내부 전용 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2026-12-28'
// ---
// [왜] Cloud Run scale-to-zero 환경에서는 상시 Pull 스트림 대신 Google Cloud Pub/Sub Push 구독이
//   메시지 도착 시 settlebook-api를 자동 기동해 원시 웹훅을 드레인해야 월 $0 비용 한도와 장애 무손실을 동시에 만족한다.
// [동작] ROLE_PUBSUB_PUSH 인증을 통과한 POST /internal/pubsub/webhooks/raw 요청의 Base64 봉투를 디코딩해
//   BufferedWebhookConsumerService에 위임하고, ACK(204)·일시 재시도(503 Retry-After: 2)·DLT 격리(422)를 반환한다.
// [확인] OutageResilienceAndPubSubRawBufferIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 내부 브로커 전송 전용이므로 @Hidden으로 공개 OpenAPI 계약에서 제외하며, 인증은 PubSubPushAuthenticationFilter에 위임한다.

package com.settlebook.api.ingestion.api;

import com.settlebook.api.ingestion.application.BufferedWebhookConsumerService;
import com.settlebook.api.ingestion.domain.RawWebhookEnvelope;
import io.swagger.v3.oas.annotations.Hidden;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Hidden
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/pubsub/webhooks")
public class PubSubWebhookPushController {

	private final BufferedWebhookConsumerService consumerService;
	private final ObjectMapper objectMapper;

	@PostMapping("/raw")
	@PreAuthorize("hasRole('PUBSUB_PUSH')")
	public ResponseEntity<Void> receivePushMessage(@RequestBody PubSubPushPayload pushPayload) {
		if (pushPayload == null || pushPayload.message() == null || pushPayload.message().data() == null) {
			return ResponseEntity.noContent().build();
		}
		String messageId = resolveMessageId(pushPayload.message().messageId());
		RawWebhookEnvelope envelope = decodeEnvelopeOrNull(pushPayload.message().data());
		if (envelope == null) {
			return ResponseEntity.noContent().build();
		}
		BufferedWebhookConsumerService.ConsumptionResult result = consumerService.consume(envelope, messageId);
		return mapDispositionToHttpResponse(result.disposition());
	}

	private @Nullable RawWebhookEnvelope decodeEnvelopeOrNull(String base64Data) {
		try {
			byte[] decodedBytes = Base64.getDecoder().decode(base64Data.trim());
			String jsonString = new String(decodedBytes, StandardCharsets.UTF_8);
			return objectMapper.readValue(jsonString, RawWebhookEnvelope.class);
		} catch (IllegalArgumentException | JacksonException decodeException) {
			return null;
		}
	}

	private static ResponseEntity<Void> mapDispositionToHttpResponse(
		BufferedWebhookConsumerService.ConsumptionDisposition disposition
	) {
		return switch (disposition) {
			case ACCEPTED, PERMANENT_REJECT_UNAUTHENTICATED -> ResponseEntity.noContent().build();
			case POISON_DEAD_LETTER -> ResponseEntity.status(422).build();
			case RETRYABLE_TRANSIENT -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.header(HttpHeaders.RETRY_AFTER, "2")
				.build();
		};
	}

	private static String resolveMessageId(@Nullable String messageId) {
		return messageId != null && !messageId.isBlank() ? messageId : "push-unknown";
	}

	public record PubSubPushPayload(@Nullable PubSubPushMessage message, @Nullable String subscription) {
	}

	public record PubSubPushMessage(@Nullable String data, @Nullable String messageId) {
	}
}
