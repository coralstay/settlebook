// ---
// title: settlebook-api/admin/AdminService
// description: '테넌트 범위 매장 CRUD·사용자 권한 관리(최후 활성 관리자 잠금 차단)·웹훅 HMAC 비밀키 로테이션·운영 상태 조회를 조율하는 응용 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-21'
// ---
// [왜] 매장·사용자·웹훅 비밀키 회전과 운영 상태 점검을 테넌트 격리(행 수준 보안 + 명시적 tenantId 필터)와
//   PostgreSQL 자문 잠금(pg_advisory_xact_lock) 아래 원자적으로 처리해 최후 관리자 잠금과 비밀키 중복 활성을 차단해야 한다.
// [동작] stores·users·tenant_webhook_secrets 쓰기는 JPA 단건 저장/갱신으로, 6개 테이블 운영 상태 집계는
//   AdminRepository(jOOQ)로 위임하며, 비밀키 목록 조회는 항상 마스킹 값만 반환하고 로테이션 응답만 1회 평문을 반환한다.
// [확인] AdminConsoleAndSecretRotationIntegrationTest(6스레드 최후 관리자 경합·구키 401/신키 202·타 테넌트 격리·RBAC 403),
//   DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 웹훅 비밀키 로테이션은 즉시 전환 방식이며 구키·신키 병행 유예 기간(dual-key grace window)은 추후 과제이다.

package com.settlebook.api.admin;

import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Application service governing tenant-scoped store CRUD, user RBAC administration with last-admin lockout guard,
 * atomic webhook HMAC secret rotation, and live operational status metrics.
 */
@Service
public class AdminService {

	private static final Set<String> ALLOWED_STORE_STATUSES = Set.of("ACTIVE", "INACTIVE", "CLOSED");
	private static final Set<String> ALLOWED_TENANT_ROLES = Set.of("TENANT_ADMIN", "FINANCE_VIEWER");

	private final StoreRepository storeRepository;
	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final AdminRepository adminRepository;
	private final TenantTransactionExecutor tenantTx;
	private final PasswordEncoder passwordEncoder;
	private final Clock clock;
	private final String runtimeRevision;

	public AdminService(
		StoreRepository storeRepository,
		UserRepository userRepository,
		RefreshTokenRepository refreshTokenRepository,
		TenantWebhookSecretRepository secretRepository,
		AdminRepository adminRepository,
		TenantTransactionExecutor tenantTx,
		PasswordEncoder passwordEncoder,
		Clock clock,
		@Value("${K_REVISION:local}") String runtimeRevision
	) {
		this.storeRepository = storeRepository;
		this.userRepository = userRepository;
		this.refreshTokenRepository = refreshTokenRepository;
		this.secretRepository = secretRepository;
		this.adminRepository = adminRepository;
		this.tenantTx = tenantTx;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
		this.runtimeRevision = (runtimeRevision == null || runtimeRevision.isBlank()) ? "local" : runtimeRevision.trim();
	}

	public List<AdminStoreView> listStores(@NonNull UUID tenantId) {
		return tenantTx.executeAsTenant(tenantId, () ->
			storeRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId).stream()
				.map(AdminStoreView::from)
				.toList()
		);
	}

	public AdminStoreView createStore(
		@NonNull UUID tenantId,
		@NonNull String storeCode,
		@NonNull String name,
		@NonNull String businessRegistrationNo
	) {
		String normalizedCode = AdminSecretMasker.normalizeAndValidateStoreCode(storeCode);
		String cleanName = ContractGuards.requireMaxLength(name.trim(), 200, "name");
		String cleanBizNo = ContractGuards.requireMaxLength(businessRegistrationNo.trim(), 32, "businessRegistrationNo");
		Instant now = clock.instant();

		return tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("admin-stores:" + tenantId);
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
			return AdminStoreView.from(saved);
		});
	}

	public AdminStoreView updateStore(
		@NonNull UUID tenantId,
		@NonNull UUID storeId,
		@NonNull String name,
		@NonNull String businessRegistrationNo,
		@NonNull String status
	) {
		String cleanName = ContractGuards.requireMaxLength(name.trim(), 200, "name");
		String cleanBizNo = ContractGuards.requireMaxLength(businessRegistrationNo.trim(), 32, "businessRegistrationNo");
		String cleanStatus = ContractGuards.requireAllowed(status.trim(), ALLOWED_STORE_STATUSES, "status");
		Instant now = clock.instant();

		return tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("admin-stores:" + tenantId);
			StoreEntity entity = storeRepository.findByIdAndTenantId(storeId, tenantId)
				.orElseThrow(() -> new NoSuchElementException("Store not found: " + storeId));
			entity.updateProfile(cleanName, cleanBizNo, cleanStatus, now);
			StoreEntity saved = storeRepository.saveAndFlush(entity);
			return AdminStoreView.from(saved);
		});
	}

	public List<AdminUserView> listUsers(@NonNull UUID tenantId) {
		return tenantTx.executeAsTenant(tenantId, () ->
			userRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId).stream()
				.map(AdminUserView::from)
				.toList()
		);
	}

	public AdminUserView createUser(
		@NonNull UUID tenantId,
		@NonNull String email,
		@NonNull String rawPassword,
		@NonNull String role
	) {
		String normalizedEmail = AdminSecretMasker.normalizeAndValidateEmail(email);
		AdminSecretMasker.validateStrongPassword(rawPassword);
		String cleanRole = ContractGuards.requireAllowed(role.trim(), ALLOWED_TENANT_ROLES, "role");
		String hashedPassword = passwordEncoder.encode(rawPassword);
		Instant now = clock.instant();

		return tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("admin-users:" + tenantId);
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
			return AdminUserView.from(saved);
		});
	}

	public AdminUserView updateUser(
		@NonNull UUID tenantId,
		@NonNull UUID userId,
		@NonNull String role,
		boolean enabled
	) {
		String cleanRole = ContractGuards.requireAllowed(role.trim(), ALLOWED_TENANT_ROLES, "role");
		Instant now = clock.instant();

		return tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("admin-users:" + tenantId);
			UserEntity entity = userRepository.findByIdAndTenantId(userId, tenantId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			boolean wasActiveAdmin = "TENANT_ADMIN".equals(entity.getRole()) && entity.isEnabled();
			boolean willRemainActiveAdmin = "TENANT_ADMIN".equals(cleanRole) && enabled;
			if (wasActiveAdmin && !willRemainActiveAdmin) {
				long activeAdmins = userRepository.countByTenantIdAndRoleAndEnabledTrue(tenantId, "TENANT_ADMIN");
				if (activeAdmins <= 1L) {
					throw new IllegalStateException("Cannot disable or demote the last active TENANT_ADMIN");
				}
			}
			boolean revokeSessions = !enabled || !entity.getRole().equals(cleanRole);
			entity.updateAccess(cleanRole, enabled, now);
			UserEntity saved = userRepository.saveAndFlush(entity);
			if (revokeSessions) {
				refreshTokenRepository.revokeAllActiveByUserId(userId, now);
			}
			return AdminUserView.from(saved);
		});
	}

	public List<WebhookSecretSummaryView> listWebhookSecrets(@NonNull UUID tenantId) {
		return tenantTx.executeAsTenant(tenantId, () ->
			secretRepository.findAllByTenantIdOrderByPlatformCodeAscCreatedAtDesc(tenantId).stream()
				.map(WebhookSecretSummaryView::from)
				.toList()
		);
	}

	public RotateWebhookSecretResponse rotateWebhookSecret(
		@NonNull UUID tenantId,
		@NonNull String platformCode
	) {
		String normalizedPlatform = AdminSecretMasker.normalizeAndValidatePlatformCode(platformCode);
		String rawSecret = AdminSecretMasker.generateHexSecret();
		String masked = AdminSecretMasker.maskSecret(rawSecret);
		Instant now = clock.instant();

		return tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("webhook-secret-rotate:" + tenantId + ":" + normalizedPlatform);
			secretRepository.findByTenantIdAndPlatformCodeAndActiveTrue(tenantId, normalizedPlatform)
				.ifPresent(existing -> {
					existing.markRotated(now);
					secretRepository.saveAndFlush(existing);
				});
			TenantWebhookSecretEntity created = secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
				UUID.randomUUID(),
				tenantId,
				normalizedPlatform,
				rawSecret,
				true,
				now
			));
			return new RotateWebhookSecretResponse(
				created.getId(),
				created.getPlatformCode(),
				masked,
				rawSecret,
				created.isActive(),
				OffsetDateTime.ofInstant(created.getCreatedAt(), ZoneOffset.UTC)
			);
		});
	}

	public OpsStatusView getOpsStatus(@NonNull UUID tenantId) {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		return tenantTx.executeAsTenant(tenantId, () -> adminRepository.fetchOpsStatus(tenantId, runtimeRevision, now));
	}

	public record AdminStoreView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String businessRegistrationNo,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"ACTIVE", "INACTIVE", "CLOSED"}
		) String status,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime updatedAt
	) {
		public AdminStoreView {
			ContractGuards.requireNonBlank(storeCode, "storeCode");
			ContractGuards.requireNonBlank(name, "name");
			ContractGuards.requireNonBlank(businessRegistrationNo, "businessRegistrationNo");
			ContractGuards.requireAllowed(status, ALLOWED_STORE_STATUSES, "status");
		}

		static AdminStoreView from(StoreEntity entity) {
			return new AdminStoreView(
				entity.getId(),
				entity.getStoreCode(),
				entity.getName(),
				entity.getBusinessRegistrationNo(),
				entity.getStatus(),
				OffsetDateTime.ofInstant(entity.getCreatedAt(), ZoneOffset.UTC),
				OffsetDateTime.ofInstant(entity.getUpdatedAt(), ZoneOffset.UTC)
			);
		}
	}

	public record AdminUserView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"TENANT_ADMIN", "FINANCE_VIEWER"}
		) String role,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime updatedAt
	) {
		public AdminUserView {
			ContractGuards.requireNonBlank(email, "email");
			ContractGuards.requireAllowed(role, ALLOWED_TENANT_ROLES, "role");
		}

		static AdminUserView from(UserEntity entity) {
			return new AdminUserView(
				entity.getId(),
				entity.getEmail(),
				entity.getRole(),
				entity.isEnabled(),
				OffsetDateTime.ofInstant(entity.getCreatedAt(), ZoneOffset.UTC),
				OffsetDateTime.ofInstant(entity.getUpdatedAt(), ZoneOffset.UTC)
			);
		}
	}

	public record WebhookSecretSummaryView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String maskedSecret,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean active,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) OffsetDateTime rotatedAt
	) {
		public WebhookSecretSummaryView {
			ContractGuards.requireNonBlank(platformCode, "platformCode");
			ContractGuards.requireNonBlank(maskedSecret, "maskedSecret");
		}

		static WebhookSecretSummaryView from(TenantWebhookSecretEntity entity) {
			return new WebhookSecretSummaryView(
				entity.getId(),
				entity.getPlatformCode(),
				AdminSecretMasker.maskSecret(entity.getSecretKey()),
				entity.isActive(),
				OffsetDateTime.ofInstant(entity.getCreatedAt(), ZoneOffset.UTC),
				entity.getRotatedAt() != null ? OffsetDateTime.ofInstant(entity.getRotatedAt(), ZoneOffset.UTC) : null
			);
		}
	}

	public record RotateWebhookSecretResponse(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String maskedSecret,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String rawSecretOnce,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean active,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt
	) {
		public RotateWebhookSecretResponse {
			ContractGuards.requireNonBlank(platformCode, "platformCode");
			ContractGuards.requireNonBlank(maskedSecret, "maskedSecret");
			ContractGuards.requireNonBlank(rawSecretOnce, "rawSecretOnce");
		}

		@Override
		public String toString() {
			return "RotateWebhookSecretResponse[id=" + id
				+ ", platformCode=" + platformCode
				+ ", maskedSecret=" + maskedSecret
				+ ", rawSecretOnce=[REDACTED]"
				+ ", active=" + active
				+ ", createdAt=" + createdAt + "]";
		}
	}

	public record OpsStatusView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String revision,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long activeStoreCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long activeUserCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long activeWebhookSecretCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long pendingVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long failedVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long deadLetterVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long pendingOutboxCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long deadLetterOutboxCount,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) LocalDate accountingClosedThroughDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime checkedAt
	) {
		public OpsStatusView {
			ContractGuards.requireNonBlank(revision, "revision");
			ContractGuards.requireNonNegative(activeStoreCount, "activeStoreCount");
			ContractGuards.requireNonNegative(activeUserCount, "activeUserCount");
			ContractGuards.requireNonNegative(activeWebhookSecretCount, "activeWebhookSecretCount");
			ContractGuards.requireNonNegative(pendingVoucherCount, "pendingVoucherCount");
			ContractGuards.requireNonNegative(failedVoucherCount, "failedVoucherCount");
			ContractGuards.requireNonNegative(deadLetterVoucherCount, "deadLetterVoucherCount");
			ContractGuards.requireNonNegative(pendingOutboxCount, "pendingOutboxCount");
			ContractGuards.requireNonNegative(deadLetterOutboxCount, "deadLetterOutboxCount");
		}
	}
}
