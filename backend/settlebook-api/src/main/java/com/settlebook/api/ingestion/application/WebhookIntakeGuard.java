// ---
// title: settlebook-api/ingestion/application/WebhookIntakeGuard
// description: '배달 웹훅 정규화 위임 및 중복 이벤트 페이로드 충돌 검증을 캡슐화하는 수집 게이트 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] DeliveryEventIngestionService에서 플랫폼 정규화·중복 이벤트 충돌 검증(9항 비교)을 분리해
//   수집 오케스트레이션의 순환 복잡도와 의존성을 낮추고 중복 폭풍 방어 규칙을 단일 책임으로 응집한다.
// [동작] 비공백 플랫폼 코드와 원문 JSON을 플랫폼 정규화기에 위임하고, 중복 externalEventId 재유입 시 저장된 원본 페이로드를
//   OrderCoreFingerprint 값 객체 equals()로 대조해 변조 재사용이면 409 충돌 예외를 발생시킨다.
// [확인] FailurePointSafeguardTest, SettlementIntegrityRegressionTest 및 M3EndToEndPipelineIntegrationTest로 검증한다.
// [한계] 중복 페이로드 대조는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.ingestion.application;

import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizerRegistry;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.infra.DeliveryEventIngestionRepository;
import com.settlebook.api.kernel.ContractGuards;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Delegates raw delivery webhook normalization and guards idempotent retries against conflicting payload reuse.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class WebhookIntakeGuard {

	private final DeliveryPlatformNormalizerRegistry normalizerRegistry;
	private final DeliveryEventIngestionRepository ingestionRepository;
	private final ObjectMapper objectMapper;

	NormalizedDeliveryCommand parseAndNormalize(String platformCode, String rawPayloadJson) {
		ContractGuards.requireNonBlank(platformCode, "platformCode");
		if (rawPayloadJson == null || rawPayloadJson.isBlank()) {
			throw new IllegalArgumentException("Malformed JSON request payload");
		}
		return normalizerRegistry.resolve(platformCode).normalize(rawPayloadJson);
	}

	void verifyDuplicateMatchesStoredEvent(NormalizedDeliveryCommand incoming, LocalDate businessDate) {
		ingestionRepository.findExistingRawEvent(incoming.platformCode(), incoming.externalEventId(), businessDate)
			.ifPresent(existing -> assertStoredPayloadMatches(incoming, existing));
	}

	boolean verifyDuplicateOrderMatchesStoredRawEvent(
		NormalizedDeliveryCommand incoming,
		UUID storedRawEventId,
		LocalDate storedBusinessDate
	) {
		Optional<DeliveryEventIngestionRepository.ExistingRawEvent> existingOption =
			ingestionRepository.findExistingRawEventById(storedRawEventId, storedBusinessDate);
		if (existingOption.isEmpty()) {
			return false;
		}
		NormalizedDeliveryCommand stored = parseStoredCommand(
			incoming.platformCode(), incoming.externalEventId(), existingOption.get().payloadJson()
		);
		if (!stored.coreFingerprint().equals(incoming.coreFingerprint())) {
			throw new IllegalStateException(
				"Conflicting payload for already-ingested order " + incoming.externalOrderId()
			);
		}
		return true;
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
		NormalizedDeliveryCommand stored = parseStoredCommand(
			incoming.platformCode(), incoming.externalEventId(), existing.payloadJson()
		);
		if (!stored.coreFingerprint().equals(incoming.coreFingerprint())) {
			throw new IllegalStateException(
				"Conflicting webhook payload reused existing externalEventId: " + incoming.externalEventId()
			);
		}
	}

	private NormalizedDeliveryCommand parseStoredCommand(
		String platformCode,
		String externalEventId,
		String payloadJson
	) {
		try {
			return normalizerRegistry.resolve(platformCode).normalize(payloadJson);
		} catch (Exception parseException) {
			throw new IllegalStateException(
				"Stored raw webhook payload corrupted for externalEventId: " + externalEventId,
				parseException
			);
		}
	}
}
