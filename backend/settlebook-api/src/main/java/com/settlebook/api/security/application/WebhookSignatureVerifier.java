// ---
// title: settlebook-api/security/application/WebhookSignatureVerifier
// description: 'Pub/Sub 버퍼에서 소비되는 원시 웹훅의 테넌트 자격 조회 및 원문 바이트 HMAC-SHA256 서명 검증 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-01'
// ---
// [왜] settlebook-web 무상태 엣지는 데이터베이스와 테넌트 HMAC 비밀 키를 보유하지 않으므로,
//   Google Cloud Pub/Sub에서 원시 웹훅을 소비하는 settlebook-api가 장애 복구 후 원문 바이트 기준 서명을 반드시 재검증해야 한다.
// [동작] WebhookCredentialResolver로 활성 테넌트·복호화 비밀 키를 조회하고 WebhookHmacValidator로 원문 바이트 서명을 대조해
//   불변 VerificationResult(성공 시 tenantId/tenantCode, 실패 시 표준 거부 사유 코드)를 반환한다.
// [확인] OutageResilienceAndPubSubRawBufferIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 데이터베이스 연결 장애나 풀 포화 시 발생한 예외는 호출자(BufferedWebhookConsumerService)가 일시 재시도(NACK)로 분류한다.

package com.settlebook.api.security.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class WebhookSignatureVerifier {

	private final WebhookCredentialResolver credentialResolver;
	private final WebhookHmacValidator hmacValidator;

	public VerificationResult verify(
		String tenantCode,
		String platformCode,
		long timestampSeconds,
		byte[] rawBodyBytes,
		String providedSignature
	) {
		return verify(tenantCode, platformCode, timestampSeconds, rawBodyBytes, providedSignature, null);
	}

	public VerificationResult verify(
		String tenantCode,
		String platformCode,
		long timestampSeconds,
		byte[] rawBodyBytes,
		String providedSignature,
		@Nullable Instant edgeReceivedAt
	) {
		WebhookCredentialResolver.ResolutionResult resolved = edgeReceivedAt != null
			? credentialResolver.resolveCredentialForBufferedEnvelope(tenantCode, platformCode, edgeReceivedAt)
			: credentialResolver.resolveActiveCredential(tenantCode, platformCode);
		if (!resolved.isVerified()) {
			String reason = resolved.rejectionReason() != null ? resolved.rejectionReason() : "auth_failed";
			return VerificationResult.rejected(reason, resolved.tenantId());
		}
		List<String> candidateSecrets = resolved.plaintextSecrets();
		for (int keyIndex = 0; keyIndex < candidateSecrets.size(); keyIndex++) {
			boolean isSignatureValid = hmacValidator.verifySignature(
				candidateSecrets.get(keyIndex),
				timestampSeconds,
				rawBodyBytes,
				providedSignature
			);
			if (isSignatureValid) {
				return VerificationResult.verified(resolved.tenantId(), resolved.tenantCode(), keyIndex > 0);
			}
		}
		return VerificationResult.rejected("invalid_signature", resolved.tenantId());
	}

	public record VerificationResult(
		boolean isVerified,
		@Nullable UUID tenantId,
		@Nullable String tenantCode,
		@Nullable String rejectionReason,
		boolean matchedGraceWindowKey
	) {
		public VerificationResult(
			boolean isVerified,
			@Nullable UUID tenantId,
			@Nullable String tenantCode,
			@Nullable String rejectionReason
		) {
			this(isVerified, tenantId, tenantCode, rejectionReason, false);
		}

		static VerificationResult verified(UUID tenantId, String tenantCode, boolean matchedGraceWindowKey) {
			return new VerificationResult(true, tenantId, tenantCode, null, matchedGraceWindowKey);
		}

		static VerificationResult rejected(String rejectionReason, @Nullable UUID tenantId) {
			return new VerificationResult(false, tenantId, null, rejectionReason, false);
		}
	}
}
