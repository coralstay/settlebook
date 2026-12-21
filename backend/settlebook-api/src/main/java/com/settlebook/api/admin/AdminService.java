// ---
// title: settlebook-api/admin/AdminService
// description: '테넌트 범위 매장 CRUD·사용자 권한 관리(최후 활성 관리자 잠금 차단·계정 잠금 해제)·웹훅 HMAC 비밀키 로테이션·불변 감사 로그 조회·테넌트 이식성 내보내기·운영 상태 조회를 조율하는 응용 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-21'
// ---
// [왜] 매장·사용자·웹훅 비밀키 회전·계정 잠금 해제·테넌트 계약 종료 데이터 이식 내보내기와 운영 상태 점검을
//   테넌트 격리(행 수준 보안 + 명시적 tenantId 필터)와 자문 잠금 아래 원자적으로 처리하고, 개인정보 안전성
//   확보조치 기준 제5조·제8조 및 클라우드컴퓨팅법 제26~27조 요구사항을 불변 감사 로그와 함께 집행해야 한다.
// [동작] stores·users·tenant_webhook_secrets 쓰기는 JPA 단건 저장/갱신 및 동일 트랜잭션 불변 감사 로그 기록으로,
//   운영 상태·감사 로그·이식성 건수 집계는 jOOQ 읽기 어댑터로 위임하며, 이식성 내보내기에는 passwordHash·원문 비밀키를
//   원천 제외한다.
// [확인] AdminConsoleAndSecretRotationIntegrationTest, ComplianceHardeningIntegrationTest,
//   DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 웹훅 비밀키 로테이션은 즉시 전환 방식이며, 테넌트 이식성 내보내기는 최근 감사 로그 500건과
//   정산 규칙 100버전 상한을 두고 원장·주문 전체 내보내기는 CSV/키셋 페이지네이션 API와 병행한다.

package com.settlebook.api.admin;

import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.security.WebhookSecretCipher;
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
 * account lockout unlock, atomic webhook HMAC secret rotation, immutable security audit log review,
 * SaaS contract termination data portability export, and live operational status metrics.
 */
@Service
public class AdminService {

	private static final Set<String> ALLOWED_STORE_STATUSES = Set.of("ACTIVE", "INACTIVE", "CLOSED");
	private static final Set<String> ALLOWED_TENANT_ROLES = Set.of("TENANT_ADMIN", "FINANCE_VIEWER");
	private static final Set<String> ALLOWED_TENANT_STATUSES = Set.of("ACTIVE", "SUSPENDED", "ARCHIVED");
	private static final String EXPORT_SCHEMA_VERSION = "1.0";
	private static final int EXPORT_AUDIT_LOG_LIMIT = 500;

	private final TenantRepository tenantRepository;
	private final StoreRepository storeRepository;
	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final TenantSettlementRuleRepository ruleRepository;
	private final AdminRepository adminRepository;
	private final SecurityAuditService securityAuditService;
	private final TenantTransactionExecutor tenantTx;
	private final PasswordEncoder passwordEncoder;
	private final WebhookSecretCipher webhookSecretCipher;
	private final Clock clock;
	private final String runtimeRevision;
	private final String dataResidencyRegion;

	public AdminService(
		TenantRepository tenantRepository,
		StoreRepository storeRepository,
		UserRepository userRepository,
		RefreshTokenRepository refreshTokenRepository,
		TenantWebhookSecretRepository secretRepository,
		TenantSettlementRuleRepository ruleRepository,
		AdminRepository adminRepository,
		SecurityAuditService securityAuditService,
		TenantTransactionExecutor tenantTx,
		PasswordEncoder passwordEncoder,
		WebhookSecretCipher webhookSecretCipher,
		Clock clock,
		@Value("${K_REVISION:local}") String runtimeRevision,
		@Value("${settlebook.compliance.data-residency-region:asia-northeast3}") String dataResidencyRegion
	) {
		this.tenantRepository = tenantRepository;
		this.storeRepository = storeRepository;
		this.userRepository = userRepository;
		this.refreshTokenRepository = refreshTokenRepository;
		this.secretRepository = secretRepository;
		this.ruleRepository = ruleRepository;
		this.adminRepository = adminRepository;
		this.securityAuditService = securityAuditService;
		this.tenantTx = tenantTx;
		this.passwordEncoder = passwordEncoder;
		this.webhookSecretCipher = webhookSecretCipher;
		this.clock = clock;
		this.runtimeRevision = (runtimeRevision == null || runtimeRevision.isBlank()) ? "local" : runtimeRevision.trim();
		this.dataResidencyRegion = (dataResidencyRegion == null || dataResidencyRegion.isBlank())
			? "asia-northeast3"
			: dataResidencyRegion.trim();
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
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				null,
				null,
				null,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"STORE_CREATED",
				"STORE",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"storeCode=" + normalizedCode
			);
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
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				null,
				null,
				null,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"STORE_UPDATED",
				"STORE",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"storeCode=" + saved.getStoreCode() + ",status=" + cleanStatus
			);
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
		AdminSecretMasker.validateStrongPassword(rawPassword, normalizedEmail);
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
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				null,
				null,
				null,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"USER_CREATED",
				"USER",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"targetEmail=" + SecurityAuditService.maskEmail(normalizedEmail) + ",role=" + cleanRole
			);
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
			String previousRole = entity.getRole();
			boolean previousEnabled = entity.isEnabled();
			boolean wasActiveAdmin = "TENANT_ADMIN".equals(previousRole) && previousEnabled;
			boolean willRemainActiveAdmin = "TENANT_ADMIN".equals(cleanRole) && enabled;
			if (wasActiveAdmin && !willRemainActiveAdmin) {
				long activeAdmins = userRepository.countByTenantIdAndRoleAndEnabledTrue(tenantId, "TENANT_ADMIN");
				if (activeAdmins <= 1L) {
					throw new IllegalStateException("Cannot disable or demote the last active TENANT_ADMIN");
				}
			}
			boolean revokeSessions = !enabled || !previousRole.equals(cleanRole);
			entity.updateAccess(cleanRole, enabled, now);
			UserEntity saved = userRepository.saveAndFlush(entity);
			if (revokeSessions) {
				refreshTokenRepository.revokeAllActiveByUserId(userId, now);
			}
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				null,
				null,
				null,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"USER_ACCESS_UPDATED",
				"USER",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"role=" + previousRole + "->" + cleanRole
					+ ",enabled=" + previousEnabled + "->" + enabled
					+ ",sessionsRevoked=" + revokeSessions
			);
			return AdminUserView.from(saved);
		});
	}

	public AdminUserView unlockUser(@NonNull UUID tenantId, @NonNull UUID userId) {
		Instant now = clock.instant();
		return tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("admin-users:" + tenantId);
			UserEntity entity = userRepository.findByIdAndTenantId(userId, tenantId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			int priorFailures = entity.getFailedLoginAttempts();
			Instant priorLockedUntil = entity.getLockedUntil();
			entity.clearLockoutOnly(now);
			UserEntity saved = userRepository.saveAndFlush(entity);
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				null,
				null,
				null,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"USER_LOCKOUT_CLEARED",
				"USER",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"priorFailedAttempts=" + priorFailures + ",priorLockedUntil=" + priorLockedUntil
			);
			return AdminUserView.from(saved);
		});
	}

	public List<WebhookSecretSummaryView> listWebhookSecrets(@NonNull UUID tenantId) {
		return tenantTx.executeAsTenant(tenantId, () ->
			secretRepository.findAllByTenantIdOrderByPlatformCodeAscCreatedAtDesc(tenantId).stream()
				.map(entity -> WebhookSecretSummaryView.from(entity, webhookSecretCipher))
				.toList()
		);
	}

	public RotateWebhookSecretResponse rotateWebhookSecret(
		@NonNull UUID tenantId,
		@NonNull String platformCode
	) {
		String normalizedPlatform = AdminSecretMasker.normalizeAndValidatePlatformCode(platformCode);
		String rawSecret = AdminSecretMasker.generateHexSecret();
		String storedSecret = webhookSecretCipher.encrypt(rawSecret);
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
				storedSecret,
				true,
				now
			));
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				null,
				null,
				null,
				SecurityAuditService.CATEGORY_SECRET_MANAGEMENT,
				"WEBHOOK_SECRET_ROTATED",
				"WEBHOOK_SECRET",
				created.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"platformCode=" + normalizedPlatform + ",masked=" + masked
			);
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

	public List<SecurityAuditService.SecurityAuditLogView> listAuditLogs(
		@NonNull UUID tenantId,
		@Nullable String category,
		@Nullable String outcome,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		int limit
	) {
		return securityAuditService.listAuditLogs(tenantId, category, outcome, from, to, limit);
	}

	/**
	 * Produces a structured, tenant-isolated portability bundle aligned with Korean Cloud Computing Act
	 * Article 26 (data residency disclosure) and Article 27(3) (termination data return),
	 * strictly excluding password hashes and raw webhook secrets, while persisting an immutable audit entry.
	 */
	public TenantComplianceExportView exportTenantComplianceBundle(@NonNull UUID tenantId) {
		OffsetDateTime exportedAt = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		TenantEntity tenant = tenantRepository.findById(tenantId)
			.orElseThrow(() -> new NoSuchElementException("Tenant not found: " + tenantId));

		TenantComplianceExportView bundle = tenantTx.executeAsTenant(tenantId, () -> {
			List<AdminStoreView> stores = storeRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId).stream()
				.map(AdminStoreView::from)
				.toList();
			List<AdminUserView> users = userRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId).stream()
				.map(AdminUserView::from)
				.toList();
			List<TenantExportRuleSummaryView> rules = ruleRepository.findTop100ByTenantIdOrderByVersionDesc(tenantId).stream()
				.map(TenantExportRuleSummaryView::from)
				.toList();
			List<SecurityAuditService.SecurityAuditLogView> auditLogs =
				securityAuditService.listRecentAuditLogsWithinCurrentTenantTx(tenantId, EXPORT_AUDIT_LOG_LIMIT);
			TenantExportCountsView counts = adminRepository.fetchTenantExportCounts(tenantId);

			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				null,
				null,
				null,
				SecurityAuditService.CATEGORY_DATA_EXPORT,
				"TENANT_PORTABILITY_EXPORT",
				"TENANT",
				tenantId.toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"stores=" + counts.storeCount()
					+ ",users=" + counts.userCount()
					+ ",orders=" + counts.normalizedOrderCount()
					+ ",ledgers=" + counts.ledgerEntryCount()
					+ ",region=" + dataResidencyRegion
			);

			return new TenantComplianceExportView(
				EXPORT_SCHEMA_VERSION,
				exportedAt,
				dataResidencyRegion,
				tenant.getId(),
				tenant.getCode(),
				tenant.getName(),
				tenant.getStatus(),
				counts,
				defaultStatutoryRetentionPolicies(),
				stores,
				users,
				rules,
				auditLogs
			);
		});
		return bundle;
	}

	private static List<StatutoryRetentionPolicyView> defaultStatutoryRetentionPolicies() {
		return List.of(
			new StatutoryRetentionPolicyView(
				"COMMERCIAL_ACCOUNTING_BOOKS",
				"상법 제33조 (상업장부 및 영업 중요서류 10년 보존)",
				10,
				"PostgreSQL V5/V8 immutable trigger + REVOKE UPDATE/DELETE on ledger_entries, ledger_lines, accounting_periods"
			),
			new StatutoryRetentionPolicyView(
				"TAX_AND_ELECTRONIC_FINANCE_RECORDS",
				"국세기본법 제85조의3 · 전자금융거래법 제22조 (장부·증거서류·전자금융거래기록 5년 보존)",
				5,
				"Append-only accounting_vouchers, reconciliation_runs, tenant_settlement_rules excluded from operational purge"
			),
			new StatutoryRetentionPolicyView(
				"ACCESS_PRIVILEGE_AUDIT_RECORDS",
				"개인정보의 안전성 확보조치 기준 제5조 제3항 (접근권한 부여·변경·말소 내역 최소 3년 보관)",
				3,
				"PostgreSQL V10 immutable trigger + REVOKE UPDATE/DELETE + FORCE RLS on security_audit_logs"
			),
			new StatutoryRetentionPolicyView(
				"SYSTEM_ACCESS_AND_EXPORT_LOGS",
				"개인정보의 안전성 확보조치 기준 제8조 제1~3항 (접속기록 1~2년 보관 및 위·변조 방지)",
				2,
				"PostgreSQL V10 immutable trigger + 5-field PIPA access logging (actor, timestamp, client_ip, target, action)"
			)
		);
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

		static WebhookSecretSummaryView from(TenantWebhookSecretEntity entity, WebhookSecretCipher cipher) {
			String plaintext = cipher.decrypt(entity.getSecretKey());
			return new WebhookSecretSummaryView(
				entity.getId(),
				entity.getPlatformCode(),
				AdminSecretMasker.maskSecret(plaintext),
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

	public record TenantExportCountsView(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long storeCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long userCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long settlementRuleCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long normalizedOrderCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long ledgerEntryCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long accountingVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long reconciliationRunCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long accountingPeriodCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long securityAuditLogCount
	) {
		public TenantExportCountsView {
			ContractGuards.requireNonNegative(storeCount, "storeCount");
			ContractGuards.requireNonNegative(userCount, "userCount");
			ContractGuards.requireNonNegative(settlementRuleCount, "settlementRuleCount");
			ContractGuards.requireNonNegative(normalizedOrderCount, "normalizedOrderCount");
			ContractGuards.requireNonNegative(ledgerEntryCount, "ledgerEntryCount");
			ContractGuards.requireNonNegative(accountingVoucherCount, "accountingVoucherCount");
			ContractGuards.requireNonNegative(reconciliationRunCount, "reconciliationRunCount");
			ContractGuards.requireNonNegative(accountingPeriodCount, "accountingPeriodCount");
			ContractGuards.requireNonNegative(securityAuditLogCount, "securityAuditLogCount");
		}
	}

	public record StatutoryRetentionPolicyView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String dataCategory,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String legalBasis,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int minimumRetentionYears,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String enforcementMechanism
	) {
		public StatutoryRetentionPolicyView {
			ContractGuards.requireNonBlank(dataCategory, "dataCategory");
			ContractGuards.requireNonBlank(legalBasis, "legalBasis");
			if (minimumRetentionYears < 1) {
				throw new IllegalArgumentException("minimumRetentionYears must be >= 1");
			}
			ContractGuards.requireNonBlank(enforcementMechanism, "enforcementMechanism");
		}
	}

	public record TenantExportRuleSummaryView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int version,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime effectiveFrom,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String createdBy,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt
	) {
		public TenantExportRuleSummaryView {
			if (version < 1) {
				throw new IllegalArgumentException("version must be >= 1");
			}
			ContractGuards.requireNonBlank(createdBy, "createdBy");
		}

		static TenantExportRuleSummaryView from(TenantSettlementRuleEntity entity) {
			return new TenantExportRuleSummaryView(
				entity.getId(),
				entity.getVersion(),
				OffsetDateTime.ofInstant(entity.getEffectiveFrom(), ZoneOffset.UTC),
				entity.getCreatedBy(),
				OffsetDateTime.ofInstant(entity.getCreatedAt(), ZoneOffset.UTC)
			);
		}
	}

	public record TenantComplianceExportView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String schemaVersion,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime exportedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String dataResidencyRegion,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantName,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"ACTIVE", "SUSPENDED", "ARCHIVED"}
		) String tenantStatus,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TenantExportCountsView recordCounts,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<StatutoryRetentionPolicyView> statutoryRetentionPolicies,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<AdminStoreView> stores,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<AdminUserView> users,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TenantExportRuleSummaryView> settlementRules,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<SecurityAuditService.SecurityAuditLogView> recentAuditLogs
	) {
		public TenantComplianceExportView {
			ContractGuards.requireNonBlank(schemaVersion, "schemaVersion");
			ContractGuards.requireNonBlank(dataResidencyRegion, "dataResidencyRegion");
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireNonBlank(tenantName, "tenantName");
			ContractGuards.requireAllowed(tenantStatus, ALLOWED_TENANT_STATUSES, "tenantStatus");
			statutoryRetentionPolicies = ContractGuards.immutableList(statutoryRetentionPolicies, "statutoryRetentionPolicies");
			stores = ContractGuards.immutableList(stores, "stores");
			users = ContractGuards.immutableList(users, "users");
			settlementRules = ContractGuards.immutableList(settlementRules, "settlementRules");
			recentAuditLogs = ContractGuards.immutableList(recentAuditLogs, "recentAuditLogs");
		}
	}
}
