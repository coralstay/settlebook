// ---
// title: settlebook-api/ingestion/application/WebhookIntakeGuard
// description: '배달 웹훅 JSON 파싱·플랫폼 정규화·중복 이벤트 페이로드 충돌 검증을 캡슐화하는 수집 게이트 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] DeliveryEventIngestionService에서 JSON 파싱·정규화·중복 이벤트 충돌 검증(9항 비교)을 분리해
//   수집 오케스트레이션의 순환 복잡도와 의존성을 낮추고 중복 폭풍 방어 규칙을 단일 책임으로 응집한다.
// [동작] 비공백 JSON 객체를 파싱해 플랫폼 정규화기에 위임하고, 중복 externalEventId 재유입 시 저장된 원본 페이로드를
//   OrderCoreFingerprint 값 객체 equals()로 대조해 변조 재사용이면 409 충돌 예외를 발생시킨다.
// [확인] FailurePointSafeguardTest, SettlementIntegrityRegressionTest 및 M3EndToEndPipelineIntegrationTest로 검증한다.
// [한계] 중복 페이로드 대조는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.ingestion.application;

import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizerRegistry;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.infra.DeliveryEventIngestionRepository;
import com.settlebook.api.kernel.ContractGuards;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Parses raw delivery webhook payloads and guards idempotent retries against conflicting payload reuse.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class WebhookIntakeGuard {

	private final DeliveryPlatformNormalizerRegistry normalizerRegistry;
	private final DeliveryEventIngestionRepository ingestionRepository;
	private final ObjectMapper objectMapper;

	NormalizedDeliveryCommand parseAndNormalize(String platformCode, String rawPayloadJson) {
		ContractGuards.requireNonBlank(platformCode, "platformCode");
		JsonNode payloadNode = parseJsonObject(rawPayloadJson);
		return normalizerRegistry.resolve(platformCode).normalize(payloadNode);
	}

	void verifyDuplicateMatchesStoredEvent(NormalizedDeliveryCommand incoming, LocalDate businessDate) {
		ingestionRepository.findExistingRawEvent(incoming.platformCode(), incoming.externalEventId(), businessDate)
			.ifPresent(existing -> assertStoredPayloadMatches(incoming, existing));
	}

	private JsonNode parseJsonObject(String rawPayloadJson) {
		if (rawPayloadJson.isBlank()) {
			throw new IllegalArgumentException("Malformed JSON request payload");
		}
		JsonNode payloadNode;
		try {
			payloadNode = objectMapper.readTree(rawPayloadJson);
		} catch (JacksonException ex) {
			throw new IllegalArgumentException("Malformed JSON request payload");
		}
		if (payloadNode == null || !payloadNode.isObject()) {
			throw new IllegalArgumentException("Malformed JSON request payload: expected JSON object");
		}
		return payloadNode;
	}

	private void assertStoredPayloadMatches(
		NormalizedDeliveryCommand incoming,
		DeliveryEventIngestionRepository.ExistingRawEvent existing
	) {
		if (!incoming.eventType().name().equals(existing.eventType())) {
			throw new IllegalStateException(
				"Conflicting eventType reused existing externalEventId: " + incoming.externalEventId()
			);
		}
		NormalizedDeliveryCommand stored = parseStoredCommand(incoming.platformCode(), incoming.externalEventId(), existing.payloadJson());
		if (!stored.coreFingerprint().equals(incoming.coreFingerprint())) {
			throw new IllegalStateException(
				"Conflicting webhook payload reused existing externalEventId: " + incoming.externalEventId()
			);
		}
	}

	private NormalizedDeliveryCommand parseStoredCommand(String platformCode, String externalEventId, String payloadJson) {
		try {
			JsonNode existingNode = objectMapper.readTree(payloadJson);
			return normalizerRegistry.resolve(platformCode).normalize(existingNode);
		} catch (Exception ex) {
			throw new IllegalStateException(
				"Stored raw webhook payload corrupted for externalEventId: " + externalEventId
			);
		}
	}
}
