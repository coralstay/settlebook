// ---
// title: settlebook-api/security/application/SecretEnvelopeReencryptionService
// description: 'AES-256-GCM 마스터 키 회전(k0 -> k1) 시 활성 웹훅 비밀키와 TOTP 비밀 봉투를 무중단 재암호화하는 보안 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] AES-256-GCM 마스터 키를 k1에서 k2로 교체한 뒤 구 키(k1)를 안전하게 폐기하려면 DB에 저장된
//   웹훅 HMAC 비밀키와 사용자 TOTP 비밀키 봉투를 현재 활성 키로 무중단 재암호화해야 한다.
// [동작] 테넌트 트랜잭션 경계 안에서 활성 웹훅 비밀키와 TOTP 비밀키를 결정적 순서로 잠금 조회하고,
//   needsReencryption()이 참인 행만 activeKeyId로 재암호화한 뒤 불변 보안 감사 로그를 남긴다.
// [확인] OwaspTop10AdversarialSecurityIntegrationTest 및 WebhookSecretCipherTest로 검증한다.
// [한계] 마스터 암호화 키가 비활성화된 로컬·데모 프로필에서는 재암호화 0건으로 안전하게 종료한다.

package com.settlebook.api.security.application;

import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SecretEnvelopeReencryptionService {

	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final TenantWebhookSecretRepository webhookSecretRepository;
	private final UserRepository userRepository;
	private final WebhookSecretProtector secretProtector;
	private final SecurityAuditService securityAuditService;
	private final Clock clock;

	public ReencryptionSummary reencryptTenantSecrets(@NonNull UUID tenantId) {
		return reencryptTenantSecrets(tenantId, this.secretProtector);
	}

	public ReencryptionSummary reencryptTenantSecrets(
		@NonNull UUID tenantId,
		@NonNull WebhookSecretProtector targetProtector
	) {
		if (!targetProtector.isEncryptionEnabled()) {
			return new ReencryptionSummary(0, 0);
		}
		Instant executedAt = clock.instant();
		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			// Match TenantComplianceService global lock order:
			// tenant-offboard -> admin-users -> users (ORDER BY id) -> tenant_webhook_secrets (ORDER BY createdAt, id)
			// Prevents AB-BA 40P01 deadlock during concurrent tenant offboarding & key rotation.
			tenantTransactionExecutor.acquireAdvisoryXactLock("tenant-offboard:" + tenantId);
			tenantTransactionExecutor.acquireAdvisoryXactLock("admin-users:" + tenantId);
			int reencryptedTotpSecrets = rewrapUserTotpSecrets(tenantId, targetProtector, executedAt);
			int reencryptedWebhookSecrets = rewrapAllTenantWebhookSecrets(tenantId, targetProtector);
			recordAuditIfChanged(tenantId, reencryptedWebhookSecrets, reencryptedTotpSecrets);
			return new ReencryptionSummary(reencryptedWebhookSecrets, reencryptedTotpSecrets);
		});
	}

	public int reencryptPlatformSuperAdminTotpSecrets(@NonNull WebhookSecretProtector targetProtector) {
		if (!targetProtector.isEncryptionEnabled()) {
			return 0;
		}
		Instant executedAt = clock.instant();
		return tenantTransactionExecutor.executeSystemTransaction(() -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("platform-super-admin-totp");
			List<UserEntity> superAdmins = userRepository.findAllPlatformAdminsWithTotpForUpdate();
			int updatedCount = 0;
			for (UserEntity superAdmin : superAdmins) {
				String currentEnvelope = superAdmin.getTotpSecretEncrypted();
				if (currentEnvelope != null && targetProtector.needsReencryption(currentEnvelope)) {
					superAdmin.rewrapTotpSecret(targetProtector.reencrypt(currentEnvelope), executedAt);
					updatedCount += 1;
				}
			}
			if (updatedCount > 0) {
				userRepository.saveAllAndFlush(superAdmins);
			}
			return updatedCount;
		});
	}

	private int rewrapAllTenantWebhookSecrets(UUID tenantId, WebhookSecretProtector targetProtector) {
		List<TenantWebhookSecretEntity> allSecrets = webhookSecretRepository.findAllForUpdateByTenantId(tenantId);
		int updatedCount = 0;
		for (TenantWebhookSecretEntity secretEntity : allSecrets) {
			if (targetProtector.needsReencryption(secretEntity.getSecretKey())) {
				secretEntity.rewrapSecretKey(targetProtector.reencrypt(secretEntity.getSecretKey()));
				updatedCount += 1;
			}
		}
		if (updatedCount > 0) {
			webhookSecretRepository.saveAllAndFlush(allSecrets);
		}
		return updatedCount;
	}

	private int rewrapUserTotpSecrets(UUID tenantId, WebhookSecretProtector targetProtector, Instant executedAt) {
		List<UserEntity> tenantUsers = userRepository.findAllForUpdateByTenantId(tenantId);
		int updatedCount = 0;
		for (UserEntity userEntity : tenantUsers) {
			String currentTotpEnvelope = userEntity.getTotpSecretEncrypted();
			if (currentTotpEnvelope != null && targetProtector.needsReencryption(currentTotpEnvelope)) {
				userEntity.rewrapTotpSecret(targetProtector.reencrypt(currentTotpEnvelope), executedAt);
				updatedCount += 1;
			}
		}
		if (updatedCount > 0) {
			userRepository.saveAllAndFlush(tenantUsers);
		}
		return updatedCount;
	}

	private void recordAuditIfChanged(UUID tenantId, int webhookSecretCount, int totpSecretCount) {
		if (webhookSecretCount == 0 && totpSecretCount == 0) {
			return;
		}
		securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
			SecurityAuditService.CATEGORY_SECRET_MANAGEMENT,
			"SECRET_ENVELOPES_REENCRYPTED",
			"TENANT",
			tenantId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"webhookSecrets=" + webhookSecretCount + ",totpSecrets=" + totpSecretCount
		));
	}

	public record ReencryptionSummary(int webhookSecretsReencrypted, int totpSecretsReencrypted) {
		public int totalReencrypted() {
			return webhookSecretsReencrypted + totpSecretsReencrypted;
		}
	}
}
