// ---
// title: settlebook-api/ingestion/application/BufferedWebhookConsumerService
// description: 'Google Cloud Pub/Sub 원시 웹훅 봉투의 시각·보존·HMAC 서명을 검증하고 멱등 정산 파이프라인으로 소비하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-01'
// ---
// [왜] Database 또는 settlebook-api 장애 중 settlebook-web 무상태 엣지가 Pub/Sub에 보존한 원시 웹훅을
//   장애 복구 직후 안전하게 드레인하되, 위조 서명은 폐기하고 실제 DB 일시 장애는 NACK 재시도, 서명된 기형 전문은 DLT로 격리해야 한다.
// [동작] 입력: RawWebhookEnvelope 및 브로커 메시지 ID ->
//   처리: 구조·엣지 수신 시각 오차(±5분)·최대 버퍼 보존(7일)·256 KiB 원문 디코딩 -> WebhookSignatureVerifier 원문 바이트 HMAC 재검증 ->
//   DeliveryEventIngestionService 멱등 원장/아웃박스 적재 ->
//   출력: ConsumptionResult(ACCEPTED · PERMANENT_REJECT_UNAUTHENTICATED · POISON_DEAD_LETTER · RETRYABLE_TRANSIENT).
// [확인] OutageResilienceAndPubSubRawBufferIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 외부 브로커의 최소 1회(At-Least-Once) 중복 전달은 DeliveryEventIngestionService의 DB 복합 유니크 멱등 키로 흡수한다.

package com.settlebook.api.ingestion.application;

import com.settlebook.api.ingestion.domain.RawWebhookEnvelope;
import com.settlebook.api.kernel.DatabaseSaturationDetector;
import com.settlebook.api.kernel.LogSanitizer;
import com.settlebook.api.security.application.WebhookSignatureVerifier;
import com.settlebook.api.security.domain.SecuritySettings;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class BufferedWebhookConsumerService {

	private static final Duration UNKNOWN_TENANT_NEGATIVE_TTL = Duration.ofSeconds(10);
	private static final int MAX_UNKNOWN_TENANT_CACHE_ENTRIES = 2_048;

	private final WebhookSignatureVerifier signatureVerifier;
	private final DeliveryEventIngestionService ingestionService;
	private final SecuritySettings securitySettings;
	private final Clock clock;
	private final MeterRegistry meterRegistry;
	private final Duration maxBufferRetention;
	private final Map<String, Instant> unknownTenantNegativeCache = new ConcurrentHashMap<>();

	public BufferedWebhookConsumerService(
		WebhookSignatureVerifier signatureVerifier,
		DeliveryEventIngestionService ingestionService,
		SecuritySettings securitySettings,
		Clock clock,
		MeterRegistry meterRegistry,
		@Value("${settlebook.pubsub.max-buffer-retention-hours:168}") long maxBufferRetentionHours
	) {
		this.signatureVerifier = signatureVerifier;
		this.ingestionService = ingestionService;
		this.securitySettings = securitySettings;
		this.clock = clock;
		this.meterRegistry = meterRegistry;
		this.maxBufferRetention = Duration.ofHours(Math.max(1L, maxBufferRetentionHours));
	}

	public ConsumptionResult consume(@Nullable RawWebhookEnvelope envelope, String brokerMessageId) {
		ConsumptionResult preflightFailure = validateEnvelopePreflight(envelope, brokerMessageId);
		if (preflightFailure != null) {
			return preflightFailure;
		}
		byte[] rawBodyBytes = decodeBodyOrNull(envelope, brokerMessageId);
		if (rawBodyBytes == null) {
			return rejectUnauthenticated("invalid_body_encoding", brokerMessageId);
		}
		return verifyAndIngest(envelope, rawBodyBytes, brokerMessageId);
	}

	private @Nullable ConsumptionResult validateEnvelopePreflight(
		@Nullable RawWebhookEnvelope envelope,
		String brokerMessageId
	) {
		if (envelope == null || !envelope.hasValidStructure()) {
			return rejectUnauthenticated("invalid_envelope_structure", brokerMessageId);
		}
		Duration maxClockSkew = securitySettings.webhookMaxClockSkew();
		if (!envelope.isTimestampFreshAtEdge(maxClockSkew)) {
			return rejectUnauthenticated("edge_clock_skew", brokerMessageId);
		}
		if (!envelope.isWithinBufferRetention(clock.instant(), maxClockSkew, maxBufferRetention)) {
			return rejectUnauthenticated("buffer_retention_expired", brokerMessageId);
		}
		return null;
	}

	private byte @Nullable [] decodeBodyOrNull(RawWebhookEnvelope envelope, String brokerMessageId) {
		try {
			return envelope.decodeRawBodyBytes();
		} catch (IllegalArgumentException decodeException) {
			log.warn(
				"Rejected buffered webhook messageId={} edgeReceiptId={}: invalid rawBodyBase64 ({})",
				LogSanitizer.sanitize(brokerMessageId),
				LogSanitizer.sanitize(envelope.edgeReceiptId()),
				LogSanitizer.sanitize(decodeException.getMessage())
			);
			return null;
		}
	}

	private ConsumptionResult verifyAndIngest(
		RawWebhookEnvelope envelope,
		byte[] rawBodyBytes,
		String brokerMessageId
	) {
		String normalizedTenantCode = envelope.normalizedTenantCode();
		String normalizedPlatformCode = envelope.normalizedPlatformCode();
		String negativeCacheKey = normalizedTenantCode + ":" + normalizedPlatformCode;
		if (isCachedUnknownTenant(negativeCacheKey)) {
			return rejectUnauthenticated("tenant_not_found_cached", brokerMessageId);
		}
		WebhookSignatureVerifier.VerificationResult verification;
		try {
			verification = signatureVerifier.verify(
				normalizedTenantCode,
				normalizedPlatformCode,
				envelope.timestampSeconds(),
				rawBodyBytes,
				envelope.signatureHeader().trim(),
				Instant.ofEpochSecond(envelope.receivedAtEpochSeconds())
			);
		} catch (RuntimeException lookupException) {
			return classifyRuntimeException("credential_lookup", envelope, brokerMessageId, lookupException);
		}
		if (!verification.isVerified()) {
			String rejectionReason = verification.rejectionReason() != null ? verification.rejectionReason() : "auth_failed";
			if ("tenant_not_found".equals(rejectionReason)) {
				recordUnknownTenantNegativeCache(negativeCacheKey);
			}
			return rejectUnauthenticated(rejectionReason, brokerMessageId);
		}
		unknownTenantNegativeCache.remove(negativeCacheKey);
		if (verification.matchedGraceWindowKey()) {
			meterRegistry.counter("settlebook.webhook.auth.grace_key.total", "platform", normalizedPlatformCode).increment();
		}
		return ingestVerifiedWebhook(envelope, rawBodyBytes, verification, brokerMessageId);
	}

	private boolean isCachedUnknownTenant(String negativeCacheKey) {
		Instant expiresAt = unknownTenantNegativeCache.get(negativeCacheKey);
		if (expiresAt == null) {
			return false;
		}
		if (clock.instant().isBefore(expiresAt)) {
			return true;
		}
		unknownTenantNegativeCache.remove(negativeCacheKey, expiresAt);
		return false;
	}

	private void recordUnknownTenantNegativeCache(String negativeCacheKey) {
		Instant now = clock.instant();
		if (unknownTenantNegativeCache.size() >= MAX_UNKNOWN_TENANT_CACHE_ENTRIES
			&& !unknownTenantNegativeCache.containsKey(negativeCacheKey)) {
			unknownTenantNegativeCache.entrySet().removeIf(entry -> !now.isBefore(entry.getValue()));
			if (unknownTenantNegativeCache.size() >= MAX_UNKNOWN_TENANT_CACHE_ENTRIES) {
				unknownTenantNegativeCache.clear();
			}
		}
		unknownTenantNegativeCache.put(negativeCacheKey, now.plus(UNKNOWN_TENANT_NEGATIVE_TTL));
	}

	private ConsumptionResult ingestVerifiedWebhook(
		RawWebhookEnvelope envelope,
		byte[] rawBodyBytes,
		WebhookSignatureVerifier.VerificationResult verification,
		String brokerMessageId
	) {
		try {
			DeliveryEventIngestionService.IngestionOutcome outcome = ingestionService.ingest(
				verification.tenantId(),
				envelope.normalizedPlatformCode(),
				envelope.signatureHeader().trim(),
				envelope.decodeRawBodyUtf8(rawBodyBytes)
			);
			recordOutcome("accepted_" + outcome.status().toLowerCase());
			return new ConsumptionResult(ConsumptionDisposition.ACCEPTED, outcome.status(), outcome);
		} catch (IllegalStateException stateException) {
			if (isRetryableOutOfOrderCancellation(stateException)) {
				recordOutcome("retryable_out_of_order");
				log.warn(
					"Out-of-order cancellation arrived before completed order messageId={} edgeReceiptId={} tenantId={}; NACKing for convergence",
					LogSanitizer.sanitize(brokerMessageId),
					LogSanitizer.sanitize(envelope.edgeReceiptId()),
					verification.tenantId()
				);
				return new ConsumptionResult(
					ConsumptionDisposition.RETRYABLE_TRANSIENT,
					"out_of_order_cancellation_pending_original_order",
					null
				);
			}
			return routeToPoisonDeadLetter(envelope, verification, brokerMessageId, stateException);
		} catch (IllegalArgumentException | NoSuchElementException domainException) {
			return routeToPoisonDeadLetter(envelope, verification, brokerMessageId, domainException);
		} catch (RuntimeException runtimeException) {
			return classifyRuntimeException("ingestion", envelope, brokerMessageId, runtimeException);
		}
	}

	private ConsumptionResult routeToPoisonDeadLetter(
		RawWebhookEnvelope envelope,
		WebhookSignatureVerifier.VerificationResult verification,
		String brokerMessageId,
		RuntimeException domainException
	) {
		recordOutcome("poison_dead_letter");
		log.error(
			"Verified buffered webhook failed domain ingestion messageId={} edgeReceiptId={} tenantId={} reason={}; routing to DLT",
			LogSanitizer.sanitize(brokerMessageId),
			LogSanitizer.sanitize(envelope.edgeReceiptId()),
			verification.tenantId(),
			LogSanitizer.sanitize(domainException.getMessage())
		);
		return new ConsumptionResult(ConsumptionDisposition.POISON_DEAD_LETTER, domainException.getMessage(), null);
	}

	private static boolean isRetryableOutOfOrderCancellation(IllegalStateException stateException) {
		String message = stateException.getMessage();
		return message != null && message.startsWith("Original order not found for cancellation:");
	}

	private ConsumptionResult classifyRuntimeException(
		String stage,
		RawWebhookEnvelope envelope,
		String brokerMessageId,
		RuntimeException exception
	) {
		if (isTransientInfrastructureFailure(exception)) {
			recordOutcome("retryable_transient");
			log.warn(
				"Transient database/infrastructure outage during buffered webhook {} messageId={} edgeReceiptId={}; NACKing for backoff retry: {}",
				stage,
				LogSanitizer.sanitize(brokerMessageId),
				LogSanitizer.sanitize(envelope.edgeReceiptId()),
				LogSanitizer.sanitize(exception.getMessage())
			);
			return new ConsumptionResult(ConsumptionDisposition.RETRYABLE_TRANSIENT, stage + "_transient_failure", null);
		}
		recordOutcome("retryable_unexpected");
		log.error(
			"Unexpected error during buffered webhook {} messageId={} edgeReceiptId={}; NACKing for safety",
			stage,
			LogSanitizer.sanitize(brokerMessageId),
			LogSanitizer.sanitize(envelope.edgeReceiptId()),
			exception
		);
		return new ConsumptionResult(ConsumptionDisposition.RETRYABLE_TRANSIENT, stage + "_unexpected_failure", null);
	}

	private ConsumptionResult rejectUnauthenticated(String reason, String brokerMessageId) {
		recordOutcome("rejected_" + reason);
		log.warn(
			"Rejected buffered webhook messageId={} reason={}; ACKing without DLT storm",
			LogSanitizer.sanitize(brokerMessageId),
			LogSanitizer.sanitize(reason)
		);
		return new ConsumptionResult(ConsumptionDisposition.PERMANENT_REJECT_UNAUTHENTICATED, reason, null);
	}

	private void recordOutcome(String outcomeTag) {
		meterRegistry.counter("settlebook.webhook.buffered.total", "outcome", outcomeTag).increment();
	}

	private static boolean isTransientInfrastructureFailure(Throwable throwable) {
		if (DatabaseSaturationDetector.isDatabaseSaturation(throwable)) {
			return true;
		}
		Throwable cursor = throwable;
		while (cursor != null) {
			if (cursor instanceof DataAccessException) {
				return true;
			}
			cursor = cursor.getCause();
		}
		return false;
	}

	public enum ConsumptionDisposition {
		ACCEPTED,
		PERMANENT_REJECT_UNAUTHENTICATED,
		POISON_DEAD_LETTER,
		RETRYABLE_TRANSIENT;

		public boolean shouldAckBroker() {
			return this == ACCEPTED || this == PERMANENT_REJECT_UNAUTHENTICATED;
		}
	}

	public record ConsumptionResult(
		ConsumptionDisposition disposition,
		String reason,
		DeliveryEventIngestionService.@Nullable IngestionOutcome ingestionOutcome
	) {
	}
}
