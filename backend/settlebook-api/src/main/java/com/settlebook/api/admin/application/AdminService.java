// ---
// title: settlebook-api/admin/application/AdminService
// description: '테넌트 범위 매장 CRUD·사용자 권한 관리(최후 관리자 잠금 차단·잠금 해제·MFA 초기화)·웹훅 비밀키 회전·운영 상태 조회 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-26'
// ---
// [왜] 운영 관리자의 일상 관리 업무(매장·사용자·잠금 해제·MFA 초기화·웹훅 비밀키 회전·운영 상태 점검)를
//   테넌트 격리와 자문 잠금 아래 원자적으로 처리하고, DTO와 규제 이식성·오프보딩은 AdminViews·TenantComplianceService로
//   분리해 가독성과 단일 책임을 확보해야 한다.
// [동작] 매장·사용자·웹훅 비밀키 쓰기는 JPA 단건 저장/갱신 + 동일 트랜잭션 불변 감사 로그 기록으로,
//   운영 상태 집계는 AdminRepository(jOOQ)로 위임한다.
// [확인] AdminConsoleAndSecretRotationIntegrationTest, ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 웹훅 비밀키 로테이션은 즉시 전환 방식이며, 규제 이식성·오프보딩·월간 감사 점검은 TenantComplianceService가 담당한다.

package com.settlebook.api.admin.application;

import com.settlebook.api.admin.domain.AdminSecretMasker;
import com.settlebook.api.admin.infra.AdminRepository;
import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.event.PrincipalAccessChangedEvent;
import com.settlebook.api.security.application.WebhookSecretProtector;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import lombok.NonNull;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Application service governing tenant-scoped store CRUD, user RBAC administration with last-admin guard,
 * lockout unlock, MFA reset, atomic webhook HMAC secret rotation, and live operational status metrics.
 */
@Service
public class AdminService {

	private final StoreRepository storeRepository;
	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final AdminRepository adminRepository;
	private final SecurityAuditService securityAuditService;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final PasswordEncoder passwordEncoder;
	private final ApplicationEventPublisher eventPublisher;
	private final WebhookSecretProtector webhookSecretCipher;
	private final Clock clock;
	private final String runtimeRevision;

	public AdminService(
		AdminPersistenceCollaborators persistence,
		AdminRuntimeContext runtimeContext,
		SecurityAuditService securityAuditService,
		TenantTransactionExecutor tenantTransactionExecutor,
		WebhookSecretProtector webhookSecretCipher
	) {
		this.storeRepository = persistence.storeRepository();
		this.userRepository = persistence.userRepository();
		this.refreshTokenRepository = persistence.refreshTokenRepository();
		this.secretRepository = persistence.secretRepository();
		this.adminRepository = persistence.adminRepository();
		this.securityAuditService = securityAuditService;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.passwordEncoder = runtimeContext.passwordEncoder();
		this.eventPublisher = runtimeContext.eventPublisher();
		this.webhookSecretCipher = webhookSecretCipher;
		this.clock = runtimeContext.clock();
		this.runtimeRevision = runtimeContext.runtimeRevision();
	}

	public List<AdminViews.AdminStoreView> listStores(@NonNull UUID tenantId) {
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () ->
			storeRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId).stream()
				.map(AdminViews.AdminStoreView::from)
				.toList()
		);
	}

	public AdminViews.AdminStoreView createStore(
		@NonNull UUID tenantId,
		@NonNull String storeCode,
		@NonNull String name,
		@NonNull String businessRegistrationNo
	) {
		String normalizedCode = AdminSecretMasker.normalizeAndValidateStoreCode(storeCode);
		String cleanName = ContractGuards.requireMaxLength(name.trim(), 200, "name");
		String cleanBizNo = ContractGuards.requireMaxLength(businessRegistrationNo.trim(), 32, "businessRegistrationNo");
		Instant now = clock.instant();

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("admin-stores:" + tenantId);
			if (storeRepository.findByTenantIdAndStoreCodeIgnoreCase(tenantId, normalizedCode).isPresent()) {
				throw new IllegalStateException("Store code already exists for tenant: " + normalizedCode);
			}
			StoreEntity saved = storeRepository.saveAndFlush(new StoreEntity(
				UUID.randomUUID(),
				tenantId,
				normalizedCode,
				cleanName,
				cleanBizNo,
				"ACTIVE",
				now,
				now
			));
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"STORE_CREATED",
				"STORE",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"storeCode=" + normalizedCode
			));
			return AdminViews.AdminStoreView.from(saved);
		});
	}

	public AdminViews.AdminStoreView updateStore(
		@NonNull UUID tenantId,
		@NonNull UUID storeId,
		@NonNull String name,
		@NonNull String businessRegistrationNo,
		@NonNull String status
	) {
		String cleanName = ContractGuards.requireMaxLength(name.trim(), 200, "name");
		String cleanBizNo = ContractGuards.requireMaxLength(businessRegistrationNo.trim(), 32, "businessRegistrationNo");
		String cleanStatus = ContractGuards.requireAllowed(status.trim(), AdminViews.ALLOWED_STORE_STATUSES, "status");
		Instant now = clock.instant();

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("admin-stores:" + tenantId);
			StoreEntity entity = storeRepository.findForUpdateByIdAndTenantId(storeId, tenantId)
				.orElseThrow(() -> new NoSuchElementException("Store not found: " + storeId));
			entity.updateProfile(cleanName, cleanBizNo, cleanStatus, now);
			StoreEntity saved = storeRepository.saveAndFlush(entity);
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"STORE_UPDATED",
				"STORE",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"storeCode=" + saved.getStoreCode() + ",status=" + cleanStatus
			));
			return AdminViews.AdminStoreView.from(saved);
		});
	}

	public List<AdminViews.AdminUserView> listUsers(@NonNull UUID tenantId) {
		Instant now = clock.instant();
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () ->
			userRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId).stream()
				.map(user -> AdminViews.AdminUserView.from(user, now))
				.toList()
		);
	}

	public AdminViews.AdminUserView createUser(
		@NonNull UUID tenantId,
		@NonNull String email,
		@NonNull String rawPassword,
		@NonNull String role
	) {
		String normalizedEmail = AdminSecretMasker.normalizeAndValidateEmail(email);
		AdminSecretMasker.validateStrongPassword(rawPassword, normalizedEmail);
		String cleanRole = ContractGuards.requireAllowed(role.trim(), AdminViews.ALLOWED_TENANT_ROLES, "role");
		String hashedPassword = passwordEncoder.encode(rawPassword);
		Instant now = clock.instant();

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("admin-users:" + tenantId);
			if (userRepository.findByEmailIgnoreCase(normalizedEmail).isPresent()) {
				throw new IllegalStateException("User email is not available");
			}
			UserEntity saved = userRepository.saveAndFlush(new UserEntity(
				UUID.randomUUID(),
				tenantId,
				normalizedEmail,
				hashedPassword,
				cleanRole,
				true,
				now,
				now
			));
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"USER_CREATED",
				"USER",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"targetEmail=" + SecurityAuditService.maskEmail(normalizedEmail) + ",role=" + cleanRole
			));
			return AdminViews.AdminUserView.from(saved, now);
		});
	}

	public AdminViews.AdminUserView updateUser(
		@NonNull UUID tenantId,
		@NonNull UUID userId,
		@NonNull String role,
		boolean enabled
	) {
		String cleanRole = ContractGuards.requireAllowed(role.trim(), AdminViews.ALLOWED_TENANT_ROLES, "role");
		Instant now = clock.instant();

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("admin-users:" + tenantId);
			tenantTransactionExecutor.acquireAdvisoryXactLock("user-sessions:" + userId);
			UserEntity entity = userRepository.findForUpdateByIdAndTenantId(userId, tenantId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			String previousRole = entity.getRole();
			boolean previousEnabled = entity.isEnabled();
			guardLastActiveAdmin(tenantId, previousRole, previousEnabled, cleanRole, enabled);

			boolean revokeSessions = !enabled || !previousRole.equals(cleanRole);
			entity.updateAccess(cleanRole, enabled, now);
			UserEntity saved = userRepository.saveAndFlush(entity);
			if (revokeSessions) {
				refreshTokenRepository.revokeAllActiveByUserId(userId, now);
				eventPublisher.publishEvent(PrincipalAccessChangedEvent.forUserAccessChange(userId, tenantId));
			}
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"USER_ACCESS_UPDATED",
				"USER",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"role=" + previousRole + "->" + cleanRole
					+ ",enabled=" + previousEnabled + "->" + enabled
					+ ",sessionsRevoked=" + revokeSessions
			));
			return AdminViews.AdminUserView.from(saved, now);
		});
	}

	public AdminViews.AdminUserView unlockUser(@NonNull UUID tenantId, @NonNull UUID userId) {
		Instant now = clock.instant();
		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("admin-users:" + tenantId);
			UserEntity entity = userRepository.findForUpdateByIdAndTenantId(userId, tenantId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			int priorFailures = entity.getFailedLoginAttempts();
			Instant priorLockedUntil = entity.getLockedUntil();
			entity.clearLockoutOnly(now);
			UserEntity saved = userRepository.saveAndFlush(entity);
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"USER_LOCKOUT_CLEARED",
				"USER",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"priorFailedAttempts=" + priorFailures + ",priorLockedUntil=" + priorLockedUntil
			));
			return AdminViews.AdminUserView.from(saved, now);
		});
	}

	/**
	 * Resets TOTP MFA for a locked-out tenant operator after identity verification and revokes all active sessions.
	 */
	public AdminViews.AdminUserView resetUserMfa(@NonNull UUID tenantId, @NonNull UUID userId) {
		Instant now = clock.instant();
		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("admin-users:" + tenantId);
			tenantTransactionExecutor.acquireAdvisoryXactLock("user-sessions:" + userId);
			UserEntity entity = userRepository.findForUpdateByIdAndTenantId(userId, tenantId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			boolean wasEnabled = entity.isTotpEnabled();
			entity.disableTotp(now);
			UserEntity saved = userRepository.saveAndFlush(entity);
			int revokedSessions = refreshTokenRepository.revokeAllActiveByUserId(userId, now);
			eventPublisher.publishEvent(PrincipalAccessChangedEvent.forUserAccessChange(userId, tenantId));
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"USER_MFA_RESET",
				"USER",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"wasEnabled=" + wasEnabled + ",revokedSessions=" + revokedSessions
			));
			return AdminViews.AdminUserView.from(saved, now);
		});
	}

	public List<AdminViews.WebhookSecretSummaryView> listWebhookSecrets(@NonNull UUID tenantId) {
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () ->
			secretRepository.findAllByTenantIdOrderByPlatformCodeAscCreatedAtDesc(tenantId).stream()
				.map(entity -> AdminViews.WebhookSecretSummaryView.from(entity, webhookSecretCipher))
				.toList()
		);
	}

	public AdminViews.RotateWebhookSecretResponse rotateWebhookSecret(
		@NonNull UUID tenantId,
		@NonNull String platformCode
	) {
		String normalizedPlatform = AdminSecretMasker.normalizeAndValidatePlatformCode(platformCode);
		String rawSecret = AdminSecretMasker.generateHexSecret();
		String storedSecret = webhookSecretCipher.encrypt(rawSecret);
		String masked = AdminSecretMasker.maskSecret(rawSecret);
		Instant now = clock.instant();

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("webhook-secret-rotate:" + tenantId + ":" + normalizedPlatform);
			secretRepository.findForUpdateByTenantIdAndPlatformCodeAndActiveTrue(tenantId, normalizedPlatform)
				.ifPresent(existing -> {
					existing.markRotated(now);
					secretRepository.saveAndFlush(existing);
				});
			TenantWebhookSecretEntity created = secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
				UUID.randomUUID(),
				tenantId,
				normalizedPlatform,
				storedSecret,
				true,
				now
			));
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
				SecurityAuditService.CATEGORY_SECRET_MANAGEMENT,
				"WEBHOOK_SECRET_ROTATED",
				"WEBHOOK_SECRET",
				created.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"platformCode=" + normalizedPlatform + ",masked=" + masked
			));
			return new AdminViews.RotateWebhookSecretResponse(
				created.getId(),
				created.getPlatformCode(),
				masked,
				rawSecret,
				created.isActive(),
				OffsetDateTime.ofInstant(created.getCreatedAt(), ZoneOffset.UTC)
			);
		});
	}

	public AdminViews.OpsStatusView getOpsStatus(@NonNull UUID tenantId) {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> adminRepository.fetchOpsStatus(tenantId, runtimeRevision, now));
	}

	private void guardLastActiveAdmin(
		UUID tenantId,
		String previousRole,
		boolean previousEnabled,
		String nextRole,
		boolean nextEnabled
	) {
		boolean wasActiveAdmin = "TENANT_ADMIN".equals(previousRole) && previousEnabled;
		boolean willRemainActiveAdmin = "TENANT_ADMIN".equals(nextRole) && nextEnabled;
		if (wasActiveAdmin && !willRemainActiveAdmin) {
			long activeAdmins = userRepository.countByTenantIdAndRoleAndEnabledTrue(tenantId, "TENANT_ADMIN");
			if (activeAdmins <= 1L) {
				throw new IllegalStateException("Cannot disable or demote the last active TENANT_ADMIN");
			}
		}
	}
}
