// ---
// title: settlebook-api/security/application/WebhookCredentialResolver
// description: '웹훅 인증용 활성 테넌트·HMAC 비밀키(무중단 회전 유예 창 이전 키 포함) 조회와 복호화를 단일 읽기 전용 트랜잭션으로 묶는 보안 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2027-01-01'
// ---
// [왜] 서블릿 필터(WebhookSignatureVerificationFilter)가 JPA 리포지토리 2개를 직접 호출하면 요청당 커넥션을
//   2회 자동 커밋 취득하고 필터-영속 계층 경계가 흐려지므로 단일 읽기 전용 서비스로 캡슐화하며,
//   계획된 HMAC 키 회전 유예 창이 설정된 경우 직전 회전 키도 함께 검증해 무중단 전환을 지원해야 한다.
// [동작] @Transactional(readOnly = true) 경계 안에서 ACTIVE 테넌트와 활성 플랫폼 비밀키를 조회·복호화하고,
//   hmacRotationGraceWindow가 양수이면 유예 기간 내 직전 회전 키 1건을 후보 목록에 추가해 불변 ResolutionResult로 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest, AdminConsoleAndSecretRotationIntegrationTest, OwaspTop10AdversarialSecurityIntegrationTest로 검증한다.
// [한계] 유예 창이 0초(기본값)일 때는 즉시 절단(침해 대응) 모드로 동작하며, 복호화 마스터 키 회전은 WebhookSecretCipher가 담당한다.

package com.settlebook.api.security.application;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.kernel.LogSanitizer;
import com.settlebook.api.security.domain.SecuritySettings;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single read-only transactional lookup resolving an ACTIVE tenant and decrypted HMAC webhook secrets
 * (active key plus optional grace-window or buffered-envelope historical key) for
 * {@link com.settlebook.api.security.infra.filter.WebhookSignatureVerificationFilter} and
 * {@link WebhookSignatureVerifier}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebhookCredentialResolver {

	private final TenantRepository tenantRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final WebhookSecretProtector secretProtector;
	private final SecuritySettings securitySettings;
	private final Clock clock;

	@Transactional(readOnly = true)
	public ResolutionResult resolveActiveCredential(String tenantCode, String platformCode) {
		return resolveCredentialForBufferedEnvelope(tenantCode, platformCode, null);
	}

	@Transactional(readOnly = true)
	public ResolutionResult resolveCredentialForBufferedEnvelope(
		String tenantCode,
		String platformCode,
		@Nullable Instant edgeReceivedAt
	) {
		Optional<TenantEntity> tenantOption = tenantRepository.findByCode(tenantCode)
			.filter(tenantEntity -> "ACTIVE".equals(tenantEntity.getStatus()));
		if (tenantOption.isEmpty()) {
			return ResolutionResult.rejected("tenant_invalid", null);
		}
		TenantEntity tenant = tenantOption.get();
		Optional<TenantWebhookSecretEntity> secretOption =
			secretRepository.findByTenantIdAndPlatformCodeAndActiveTrue(tenant.getId(), platformCode);
		if (secretOption.isEmpty()) {
			return ResolutionResult.rejected("secret_missing", tenant.getId());
		}
		return decryptCandidateSecrets(tenant, platformCode, secretOption.get(), edgeReceivedAt);
	}

	private ResolutionResult decryptCandidateSecrets(
		TenantEntity tenant,
		String platformCode,
		TenantWebhookSecretEntity activeSecretEntity,
		@Nullable Instant edgeReceivedAt
	) {
		try {
			List<String> candidatePlaintextSecrets = new ArrayList<>(3);
			candidatePlaintextSecrets.add(secretProtector.decrypt(activeSecretEntity.getSecretKey()));
			appendGraceWindowSecretIfEligible(tenant.getId(), platformCode, candidatePlaintextSecrets);
			if (edgeReceivedAt != null) {
				appendHistoricalSecretsValidAtEdgeReceipt(
					tenant.getId(), platformCode, edgeReceivedAt, candidatePlaintextSecrets
				);
			}
			return ResolutionResult.verified(tenant.getId(), tenant.getCode(), List.copyOf(candidatePlaintextSecrets));
		} catch (RuntimeException decryptException) {
			log.error("Rejected webhook: failed to decrypt active webhook secret tenantId={} platform={}: {}",
				tenant.getId(), LogSanitizer.sanitize(platformCode), LogSanitizer.sanitize(decryptException.getMessage()));
			return ResolutionResult.rejected("decrypt_failed", tenant.getId());
		}
	}

	private void appendGraceWindowSecretIfEligible(
		UUID tenantId,
		String platformCode,
		List<String> candidatePlaintextSecrets
	) {
		Duration graceWindow = securitySettings.webhookHmacRotationGraceWindow();
		if (graceWindow == null || graceWindow.isZero() || graceWindow.isNegative()) {
			return;
		}
		Instant rotatedAfterThreshold = clock.instant().minus(graceWindow);
		secretRepository
			.findTopByTenantIdAndPlatformCodeAndActiveFalseAndRotatedAtAfterOrderByRotatedAtDesc(
				tenantId,
				platformCode,
				rotatedAfterThreshold
			)
			.ifPresent(previousEntity -> tryAppendPreviousSecret(tenantId, platformCode, previousEntity, candidatePlaintextSecrets));
	}

	private void appendHistoricalSecretsValidAtEdgeReceipt(
		UUID tenantId,
		String platformCode,
		Instant edgeReceivedAt,
		List<String> candidatePlaintextSecrets
	) {
		Instant receivedAtEnd = edgeReceivedAt.plusNanos(999_999_999L);
		List<TenantWebhookSecretEntity> rotatedSecrets = secretRepository.findRotatedSecretsValidAt(
			tenantId,
			platformCode,
			edgeReceivedAt,
			receivedAtEnd
		);
		for (TenantWebhookSecretEntity rotatedEntity : rotatedSecrets) {
			tryAppendPreviousSecret(tenantId, platformCode, rotatedEntity, candidatePlaintextSecrets);
		}
	}

	private void tryAppendPreviousSecret(
		UUID tenantId,
		String platformCode,
		TenantWebhookSecretEntity previousEntity,
		List<String> candidatePlaintextSecrets
	) {
		try {
			String decryptedPreviousSecret = secretProtector.decrypt(previousEntity.getSecretKey());
			if (!candidatePlaintextSecrets.contains(decryptedPreviousSecret)) {
				candidatePlaintextSecrets.add(decryptedPreviousSecret);
			}
		} catch (RuntimeException decryptException) {
			log.warn("Skipped previous webhook secret due to decryption failure tenantId={} platform={}: {}",
				tenantId, LogSanitizer.sanitize(platformCode), LogSanitizer.sanitize(decryptException.getMessage()));
		}
	}

	public record ResolutionResult(
		@Nullable UUID tenantId,
		@Nullable String tenantCode,
		List<String> plaintextSecrets,
		@Nullable String rejectionReason
	) {
		public ResolutionResult {
			plaintextSecrets = plaintextSecrets != null ? List.copyOf(plaintextSecrets) : List.of();
		}

		public boolean isVerified() {
			return rejectionReason == null && tenantId != null && tenantCode != null && !plaintextSecrets.isEmpty();
		}

		public @Nullable String plaintextSecret() {
			return plaintextSecrets.isEmpty() ? null : plaintextSecrets.getFirst();
		}

		static ResolutionResult verified(UUID tenantId, String tenantCode, List<String> plaintextSecrets) {
			return new ResolutionResult(tenantId, tenantCode, plaintextSecrets, null);
		}

		static ResolutionResult rejected(String reason, @Nullable UUID tenantId) {
			return new ResolutionResult(tenantId, null, List.of(), reason);
		}

		@Override
		public String toString() {
			return "ResolutionResult[tenantId=" + tenantId
				+ ", tenantCode=" + tenantCode
				+ ", plaintextSecrets=[REDACTED:" + plaintextSecrets.size() + "]"
				+ ", rejectionReason=" + rejectionReason + "]";
		}
	}
}
