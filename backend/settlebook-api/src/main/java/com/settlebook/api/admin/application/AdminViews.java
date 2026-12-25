// ---
// title: settlebook-api/admin/application/AdminViews
// description: '운영 관리 콘솔·보안 상태·계약 종료 이식성 내보내기·오프보딩 영수증 불변 DTO 레코드 모음'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] AdminService 안에 9종 이상의 DTO 레코드가 혼재하면 파일 길이가 비대해지고 서비스 조율 흐름이 가려지므로
//   리팩터링 2판·굿 코드 배드 코드의 모듈 분리 원칙에 따라 불변 응답 계약을 전용 뷰 클래스로 분리한다.
// [동작] 매장·사용자(잠금·MFA·비밀번호 변경일 포함)·웹훅 비밀키·운영 상태·이식성 번들·오프보딩 영수증
//   레코드와 생성 시점 불변식 검증(ContractGuards)을 제공한다.
// [확인] DtoContractGuardTest, OpenApiContractSnapshotTest, AdminConsoleAndSecretRotationIntegrationTest 및
//   ComplianceHardeningIntegrationTest로 검증한다.
// [한계] OpenAPI 스키마 이름은 중첩 레코드의 단순 클래스명을 유지하므로 기존 클라이언트 계약과 1:1 호환된다.

package com.settlebook.api.admin.application;

import com.settlebook.api.admin.domain.AdminSecretMasker;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.security.application.WebhookSecretProtector;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Immutable response DTO records for Admin Console and SaaS Compliance endpoints.
 */
public final class AdminViews {

	static final Set<String> ALLOWED_STORE_STATUSES = Set.of("ACTIVE", "INACTIVE", "CLOSED");
	static final Set<String> ALLOWED_TENANT_ROLES = Set.of("TENANT_ADMIN", "FINANCE_VIEWER");
	static final Set<String> ALLOWED_TENANT_STATUSES = Set.of("ACTIVE", "SUSPENDED", "ARCHIVED");

	private AdminViews() {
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
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int failedLoginAttempts,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean locked,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) OffsetDateTime lockedUntil,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean totpEnabled,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) OffsetDateTime passwordChangedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime updatedAt
	) {
		public AdminUserView {
			ContractGuards.requireNonBlank(email, "email");
			ContractGuards.requireAllowed(role, ALLOWED_TENANT_ROLES, "role");
			ContractGuards.requireNonNegative(failedLoginAttempts, "failedLoginAttempts");
		}

		static AdminUserView from(UserEntity entity, Instant now) {
			return new AdminUserView(
				entity.getId(),
				entity.getEmail(),
				entity.getRole(),
				entity.isEnabled(),
				entity.getFailedLoginAttempts(),
				entity.isLockedAt(now),
				entity.getLockedUntil() != null ? OffsetDateTime.ofInstant(entity.getLockedUntil(), ZoneOffset.UTC) : null,
				entity.isTotpEnabled(),
				entity.getPasswordChangedAt() != null ? OffsetDateTime.ofInstant(entity.getPasswordChangedAt(), ZoneOffset.UTC) : null,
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

		static WebhookSecretSummaryView from(TenantWebhookSecretEntity entity, WebhookSecretProtector secretProtector) {
			String plaintext = secretProtector.decrypt(entity.getSecretKey());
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

	public record TenantOffboardingReceiptView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"ARCHIVED"}
		) String newTenantStatus,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime offboardedAt,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int disabledUserCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean userPiiAnonymized,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int revokedSessionCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int deactivatedWebhookSecretCount,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<StatutoryRetentionPolicyView> preservedStatutoryRecords
	) {
		public TenantOffboardingReceiptView {
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireAllowed(newTenantStatus, Set.of("ARCHIVED"), "newTenantStatus");
			ContractGuards.requireNonNegative(disabledUserCount, "disabledUserCount");
			ContractGuards.requireNonNegative(revokedSessionCount, "revokedSessionCount");
			ContractGuards.requireNonNegative(deactivatedWebhookSecretCount, "deactivatedWebhookSecretCount");
			preservedStatutoryRecords = ContractGuards.immutableList(preservedStatutoryRecords, "preservedStatutoryRecords");
		}
	}

	public record ProvisionedWebhookSecretView(
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM"}
		) String platformCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String maskedSecret,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String rawSecretOnce
	) {
		public ProvisionedWebhookSecretView {
			ContractGuards.requireNonBlank(platformCode, "platformCode");
			ContractGuards.requireNonBlank(maskedSecret, "maskedSecret");
			ContractGuards.requireNonBlank(rawSecretOnce, "rawSecretOnce");
		}

		@Override
		public String toString() {
			return "ProvisionedWebhookSecretView[platformCode=" + platformCode
				+ ", maskedSecret=" + maskedSecret
				+ ", rawSecretOnce=[REDACTED]]";
		}
	}

	public record OnboardTenantResponse(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantName,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"ACTIVE"}
		) String tenantStatus,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID adminUserId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String adminEmail,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID initialStoreId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int initialRuleVersion,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String dataResidencyRegion,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProvisionedWebhookSecretView> webhookSecretsOnce,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime onboardedAt
	) {
		public OnboardTenantResponse {
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireNonBlank(tenantName, "tenantName");
			ContractGuards.requireAllowed(tenantStatus, Set.of("ACTIVE"), "tenantStatus");
			ContractGuards.requireNonBlank(adminEmail, "adminEmail");
			ContractGuards.requirePositive(initialRuleVersion, "initialRuleVersion");
			ContractGuards.requireNonBlank(dataResidencyRegion, "dataResidencyRegion");
			webhookSecretsOnce = ContractGuards.immutableList(webhookSecretsOnce, "webhookSecretsOnce");
		}
	}

	public record TenantUsageMeterView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String billingMonth,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate periodStart,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate periodEnd,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String dataResidencyRegion,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long activeStoreCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long activeUserCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long monthlyOrderCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long monthlyPartialRefundCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long monthlyLedgerEntryCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long monthlySentVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long monthlyPendingOrFailedVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long monthlyDeadLetterVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long monthlyDailySettlementRowCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long monthlySecurityAuditLogCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long monthlyGrossSalesKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime measuredAt
	) {
		public TenantUsageMeterView {
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireNonBlank(billingMonth, "billingMonth");
			ContractGuards.requireNonBlank(dataResidencyRegion, "dataResidencyRegion");
			ContractGuards.requireNonNegative(activeStoreCount, "activeStoreCount");
			ContractGuards.requireNonNegative(activeUserCount, "activeUserCount");
			ContractGuards.requireNonNegative(monthlyOrderCount, "monthlyOrderCount");
			ContractGuards.requireNonNegative(monthlyPartialRefundCount, "monthlyPartialRefundCount");
			ContractGuards.requireNonNegative(monthlyLedgerEntryCount, "monthlyLedgerEntryCount");
			ContractGuards.requireNonNegative(monthlySentVoucherCount, "monthlySentVoucherCount");
			ContractGuards.requireNonNegative(monthlyPendingOrFailedVoucherCount, "monthlyPendingOrFailedVoucherCount");
			ContractGuards.requireNonNegative(monthlyDeadLetterVoucherCount, "monthlyDeadLetterVoucherCount");
			ContractGuards.requireNonNegative(monthlyDailySettlementRowCount, "monthlyDailySettlementRowCount");
			ContractGuards.requireNonNegative(monthlySecurityAuditLogCount, "monthlySecurityAuditLogCount");
		}
	}

	public record TenantUiProfileView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String displayName,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"indigo", "emerald", "sky", "amber", "rose"}
		) String brandAccentToken,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String landingHeadline,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String landingSubheadline,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"/", "/ledgers", "/orders", "/rules", "/reconciliation", "/vouchers"}
		) String defaultHomeRoute,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Boolean> featureEntitlements,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"DEFAULT_PROFILE", "TENANT_DB_PROFILE"}
		) String source,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String updatedBy,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long version
	) {
		public TenantUiProfileView {
			if (tenantId == null) {
				throw new IllegalArgumentException("tenantId must not be null");
			}
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireNonBlank(displayName, "displayName");
			ContractGuards.requireAllowed(
				brandAccentToken,
				Set.of("indigo", "emerald", "sky", "amber", "rose"),
				"brandAccentToken"
			);
			ContractGuards.requireNonBlank(landingHeadline, "landingHeadline");
			ContractGuards.requireNonBlank(landingSubheadline, "landingSubheadline");
			ContractGuards.requireAllowed(
				defaultHomeRoute,
				Set.of("/", "/ledgers", "/orders", "/rules", "/reconciliation", "/vouchers"),
				"defaultHomeRoute"
			);
			featureEntitlements = ContractGuards.immutableMap(featureEntitlements, "featureEntitlements", false);
			ContractGuards.requireAllowed(source, Set.of("DEFAULT_PROFILE", "TENANT_DB_PROFILE"), "source");
			ContractGuards.requireNonBlank(updatedBy, "updatedBy");
			ContractGuards.requireBusinessTimestampWindow(updatedAt, "updatedAt");
			ContractGuards.requireNonNegative(version, "version");
		}
	}
}
