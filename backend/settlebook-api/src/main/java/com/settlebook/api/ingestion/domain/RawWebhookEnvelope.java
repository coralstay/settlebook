// ---
// title: settlebook-api/ingestion/domain/RawWebhookEnvelope
// description: '무상태 엣지가 Google Cloud Pub/Sub에 보존하는 원시 배달 웹훅 봉투 불변 도메인 모델'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2026-12-28'
// ---
// [왜] 데이터베이스나 settlebook-api 장애 시에도 배달 플랫폼 웹훅 원문 바이트와 수신 시각 증빙을
//   무손실 보존하고 복구 후 재전송 창·보존 기간·최대 크기 불변식을 순수 도메인 규칙으로 판정해야 한다.
// [동작] 스키마 버전·필수 헤더·256 KiB 상한 Base64 원문 디코딩, 엣지 수신 시점 타임스탬프 오차 검증,
//   최대 버퍼 보존 기간 검증 메서드를 외부 프레임워크 의존성 없이 순수 Java 레코드로 제공한다.
// [확인] OutageResilienceAndPubSubRawBufferIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 HMAC-SHA256 비밀 키 검증과 영속성 멱등 적재는 상위 응용 계층(BufferedWebhookConsumerService)이 수행한다.

package com.settlebook.api.ingestion.domain;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;

public record RawWebhookEnvelope(
	int schemaVersion,
	String edgeReceiptId,
	String platformCode,
	String tenantCode,
	long timestampSeconds,
	long receivedAtEpochSeconds,
	String signatureHeader,
	String rawBodyBase64
) {
	public static final int SUPPORTED_SCHEMA_VERSION = 1;
	public static final int MAX_RAW_BODY_BYTES = 262_144;

	public boolean hasValidStructure() {
		return hasRequiredIdentityFields() && hasRequiredPayloadAndTimestamps();
	}

	private boolean hasRequiredIdentityFields() {
		return schemaVersion == SUPPORTED_SCHEMA_VERSION
			&& isNonBlank(edgeReceiptId)
			&& isNonBlank(platformCode)
			&& isNonBlank(tenantCode);
	}

	private boolean hasRequiredPayloadAndTimestamps() {
		return isNonBlank(signatureHeader)
			&& isNonBlank(rawBodyBase64)
			&& timestampSeconds > 0L
			&& receivedAtEpochSeconds > 0L;
	}

	public String normalizedPlatformCode() {
		return platformCode.trim().toUpperCase(Locale.ROOT);
	}

	public String normalizedTenantCode() {
		return tenantCode.trim();
	}

	public boolean isTimestampFreshAtEdge(Duration maxClockSkew) {
		Duration edgeSkew = Duration.between(
			Instant.ofEpochSecond(timestampSeconds),
			Instant.ofEpochSecond(receivedAtEpochSeconds)
		).abs();
		return edgeSkew.compareTo(maxClockSkew) <= 0;
	}

	public boolean isWithinBufferRetention(Instant currentTime, Duration maxClockSkew, Duration maxBufferRetention) {
		Instant receivedAt = Instant.ofEpochSecond(receivedAtEpochSeconds);
		Duration elapsedSinceReceipt = Duration.between(receivedAt, currentTime);
		if (elapsedSinceReceipt.isNegative()) {
			return elapsedSinceReceipt.abs().compareTo(maxClockSkew) <= 0;
		}
		return elapsedSinceReceipt.compareTo(maxBufferRetention) <= 0;
	}

	public byte[] decodeRawBodyBytes() {
		byte[] decodedBytes = Base64.getDecoder().decode(rawBodyBase64);
		if (decodedBytes.length == 0 || decodedBytes.length > MAX_RAW_BODY_BYTES) {
			throw new IllegalArgumentException(
				"Decoded raw webhook payload size out of bounds: " + decodedBytes.length
			);
		}
		return decodedBytes;
	}

	public String decodeRawBodyUtf8(byte[] rawBodyBytes) {
		return new String(rawBodyBytes, StandardCharsets.UTF_8);
	}

	private static boolean isNonBlank(String value) {
		return value != null && !value.isBlank();
	}
}
