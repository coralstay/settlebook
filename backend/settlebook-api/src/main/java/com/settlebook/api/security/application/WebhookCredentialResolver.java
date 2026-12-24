// ---
// title: settlebook-api/security/application/WebhookCredentialResolver
// description: '웹훅 인증용 활성 테넌트·HMAC 비밀키 조회와 복호화를 단일 읽기 전용 트랜잭션으로 묶는 보안 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 서블릿 필터(WebhookSignatureVerificationFilter)가 JPA 리포지토리 2개를 직접 호출하면 요청당 커넥션을
//   2회 자동 커밋 취득하고 필터-영속 계층 경계가 흐려지므로 단일 읽기 전용 서비스로 캡슐화해야 한다.
// [동작] @Transactional(readOnly = true) 경계 안에서 ACTIVE 테넌트와 활성 플랫폼 비밀키를 조회하고
//   WebhookSecretCipher로 복호화해 불변 ResolvedWebhookCredential(또는 실패 사유 코드)을 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3HardeningAndEdgeCaseTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 복호화 키 회전은 WebhookSecretCipher 설정(active/previous key)에 위임한다.

package com.settlebook.api.security.application;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.security.infra.filter.WebhookSignatureVerificationFilter;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single read-only transactional lookup resolving an ACTIVE tenant and decrypted active HMAC webhook secret
 * for {@link WebhookSignatureVerificationFilter}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebhookCredentialResolver {

	private final TenantRepository tenantRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final WebhookSecretCipher secretCipher;

	@Transactional(readOnly = true)
	public ResolutionResult resolveActiveCredential(String tenantCode, String platformCode) {
		Optional<TenantEntity> tenantOpt = tenantRepository.findByCode(tenantCode)
			.filter(t -> "ACTIVE".equals(t.getStatus()));
		if (tenantOpt.isEmpty()) {
			return ResolutionResult.rejected("tenant_invalid", null);
		}
		TenantEntity tenant = tenantOpt.get();
		Optional<TenantWebhookSecretEntity> secretOpt =
			secretRepository.findByTenantIdAndPlatformCodeAndActiveTrue(tenant.getId(), platformCode);
		if (secretOpt.isEmpty()) {
			return ResolutionResult.rejected("secret_missing", tenant.getId());
		}
		try {
			String plaintextSecret = secretCipher.decrypt(secretOpt.get().getSecretKey());
			return ResolutionResult.verified(tenant.getId(), tenant.getCode(), plaintextSecret);
		} catch (RuntimeException ex) {
			log.error("Rejected webhook: failed to decrypt active webhook secret tenantId={} platform={}: {}",
				tenant.getId(), platformCode, ex.getMessage());
			return ResolutionResult.rejected("decrypt_failed", tenant.getId());
		}
	}

	public record ResolutionResult(
		@Nullable UUID tenantId,
		@Nullable String tenantCode,
		@Nullable String plaintextSecret,
		@Nullable String rejectionReason
	) {
		public boolean isVerified() {
			return rejectionReason == null && tenantId != null && tenantCode != null && plaintextSecret != null;
		}

		static ResolutionResult verified(UUID tenantId, String tenantCode, String plaintextSecret) {
			return new ResolutionResult(tenantId, tenantCode, plaintextSecret, null);
		}

		static ResolutionResult rejected(String reason, @Nullable UUID tenantId) {
			return new ResolutionResult(tenantId, null, null, reason);
		}

		@Override
		public String toString() {
			return "ResolutionResult[tenantId=" + tenantId
				+ ", tenantCode=" + tenantCode
				+ ", plaintextSecret=[REDACTED]"
				+ ", rejectionReason=" + rejectionReason + "]";
		}
	}
}
