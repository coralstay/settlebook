// ---
// title: settlebook-api/admin/application/TenantComplianceService
// description: '클라우드컴퓨팅법 제26~27조 데이터 이식성 내보내기·계약 종료 오프보딩(개인정보 파기·법정 장부 보존) 및 개인정보 보호법 제8조 접속기록 월간 점검·이상행위 분석·CSV 내보내기 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-26'
// ---
// [왜] 일반 운영 관리(매장·사용자 CRUD)와 법령 준수 워크플로(이식성 내보내기·오프보딩 비식별화·접속기록 월간 점검)를
//   분리해 각 서비스가 단일 책임과 얕은 추상화 계층을 유지하도록 설계해야 한다(리팩터링 2판 클래스 추출).
// [동작] 테넌트 격리 트랜잭션 안에서 계약 종료 이식성 번들 생성, 테넌트 ARCHIVED 전환·세션/비밀키 전량 폐기·
//   가변 사용자 개인정보 비식별화(상법 10년·세법 5년·감사 3년 불변 원장은 보존), 접속기록 요약·월간 점검 서명·CSV 출력을 수행한다.
// [확인] ComplianceHardeningIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 백업 스냅샷의 물리적 소거는 Cloud SQL 7일 PITR 만료 정책에 따라 별도 법인 파기 확인서로 관리한다.

package com.settlebook.api.admin.application;

import com.settlebook.api.admin.domain.AdminSecretMasker;
import com.settlebook.api.admin.infra.AdminRepository;
import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.event.PrincipalAccessChangedEvent;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Dedicated SaaS compliance service governing tenant data portability export (Cloud Computing Act Art. 26 & 27(3)),
 * confirmed tenant offboarding with mutable PII anonymization while preserving statutory immutable ledgers (PIPA Art. 21),
 * and PIPA Art. 8(2) monthly access-log inspection, anomaly detection, and formula-safe CSV export.
 */
@Service
public class TenantComplianceService {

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
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final PasswordEncoder passwordEncoder;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;
	private final String dataResidencyRegion;

	public TenantComplianceService(
		AdminPersistenceCollaborators persistence,
		AdminRuntimeContext runtimeContext,
		SecurityAuditService securityAuditService,
		TenantTransactionExecutor tenantTransactionExecutor
	) {
		this.tenantRepository = persistence.tenantRepository();
		this.storeRepository = persistence.storeRepository();
		this.userRepository = persistence.userRepository();
		this.refreshTokenRepository = persistence.refreshTokenRepository();
		this.secretRepository = persistence.secretRepository();
		this.ruleRepository = persistence.ruleRepository();
		this.adminRepository = persistence.adminRepository();
		this.securityAuditService = securityAuditService;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.passwordEncoder = runtimeContext.passwordEncoder();
		this.eventPublisher = runtimeContext.eventPublisher();
		this.clock = runtimeContext.clock();
		this.dataResidencyRegion = runtimeContext.dataResidencyRegion();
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

	public SecurityAuditService.SecurityAuditSummaryView summarizeAuditLogs(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to
	) {
		return securityAuditService.summarizeAuditLogs(tenantId, from, to);
	}

	public SecurityAuditService.SecurityAuditLogView recordMonthlyInspection(
		@NonNull UUID tenantId,
		@NonNull String inspectionPeriod,
		@Nullable String reviewerNote
	) {
		return securityAuditService.recordMonthlyInspection(tenantId, inspectionPeriod, reviewerNote);
	}

	public byte[] exportAuditLogsCsv(
		@NonNull UUID tenantId,
		@Nullable String category,
		@Nullable String outcome,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		int limit
	) {
		return securityAuditService.exportAuditLogsCsv(tenantId, category, outcome, from, to, limit);
	}

	/**
	 * Aggregates monthly billable and SLA-relevant tenant usage metrics inside a read-only RLS transaction.
	 */
	public AdminViews.TenantUsageMeterView getUsageMeter(
		@NonNull UUID tenantId,
		@Nullable String requestedBillingMonth
	) {
		Instant now = clock.instant();
		YearMonth billingMonth = resolveBillingMonth(requestedBillingMonth, now);
		TenantEntity tenant = tenantRepository.findById(tenantId)
			.orElseThrow(() -> new NoSuchElementException("Tenant not found: " + tenantId));
		OffsetDateTime measuredAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
		return tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> adminRepository.fetchTenantUsageMeter(
				tenantId, tenant.getCode(), billingMonth, dataResidencyRegion, measuredAt
			)
		);
	}

	private static YearMonth resolveBillingMonth(@Nullable String requestedBillingMonth, Instant now) {
		if (requestedBillingMonth == null || requestedBillingMonth.isBlank()) {
			return YearMonth.from(now.atZone(ZoneId.of("Asia/Seoul")));
		}
		try {
			YearMonth parsed = YearMonth.parse(requestedBillingMonth.trim());
			if (parsed.getYear() < 2020 || parsed.getYear() > 2035) {
				throw new IllegalArgumentException("billingMonth must be between 2020-01 and 2035-12");
			}
			return parsed;
		} catch (DateTimeParseException exception) {
			throw new IllegalArgumentException("billingMonth must use YYYY-MM format");
		}
	}

	/**
	 * Produces a tenant-isolated portability bundle aligned with Cloud Computing Act Art. 26 & 27(3),
	 * strictly excluding password hashes, TOTP secrets, and raw webhook secrets.
	 */
	public AdminViews.TenantComplianceExportView exportTenantComplianceBundle(@NonNull UUID tenantId) {
		Instant now = clock.instant();
		OffsetDateTime exportedAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
		TenantEntity tenant = tenantRepository.findById(tenantId)
			.orElseThrow(() -> new NoSuchElementException("Tenant not found: " + tenantId));

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			List<AdminViews.AdminStoreView> stores = storeRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId).stream()
				.map(AdminViews.AdminStoreView::from)
				.toList();
			List<AdminViews.AdminUserView> users = userRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId).stream()
				.map(user -> AdminViews.AdminUserView.from(user, now))
				.toList();
			List<AdminViews.TenantExportRuleSummaryView> rules = ruleRepository.findTop100ByTenantIdOrderByVersionDesc(tenantId).stream()
				.map(AdminViews.TenantExportRuleSummaryView::from)
				.toList();
			List<SecurityAuditService.SecurityAuditLogView> auditLogs =
				securityAuditService.listRecentAuditLogsWithinCurrentTenantTx(tenantId, EXPORT_AUDIT_LOG_LIMIT);
			AdminViews.TenantExportCountsView counts = adminRepository.fetchTenantExportCounts(tenantId);

			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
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
			));

			return new AdminViews.TenantComplianceExportView(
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
	}

	/**
	 * Executes confirmed SaaS contract termination offboarding (Cloud Computing Act Art. 27(3)-(4), PIPA Art. 21):
	 * transitions tenant to ARCHIVED, disables and optionally anonymizes all tenant users, revokes all active sessions
	 * and webhook secrets, while preserving immutable statutory accounting, tax, and audit records.
	 */
	public AdminViews.TenantOffboardingReceiptView offboardTenant(
		@NonNull UUID tenantId,
		@NonNull String confirmationPhrase,
		boolean anonymizeUserPii,
		@Nullable String reason
	) {
		Instant now = clock.instant();
		TenantEntity tenant = tenantRepository.findById(tenantId)
			.orElseThrow(() -> new NoSuchElementException("Tenant not found: " + tenantId));
		validateOffboardingPreconditions(tenant, confirmationPhrase);

		// Pre-encode an unusable random BCrypt hash outside the DB lock
		String unusableHash = passwordEncoder.encode(AdminSecretMasker.generateHexSecret());
		String cleanReason = (reason == null || reason.isBlank()) ? "contract_termination" : reason.trim();

		return tenantTransactionExecutor.executeAsTenant(
			tenantId,
			() -> executeOffboardingWithinTenantTx(tenantId, unusableHash, anonymizeUserPii, cleanReason, now)
		);
	}

	private static void validateOffboardingPreconditions(TenantEntity tenant, String confirmationPhrase) {
		String expectedConfirmation = "OFFBOARD-" + tenant.getCode();
		if (!expectedConfirmation.equals(confirmationPhrase.trim())) {
			throw new IllegalArgumentException("Confirmation phrase must exactly match: " + expectedConfirmation);
		}
		if ("ARCHIVED".equals(tenant.getStatus())) {
			throw new IllegalStateException("Tenant is already archived: " + tenant.getCode());
		}
	}

	private AdminViews.TenantOffboardingReceiptView executeOffboardingWithinTenantTx(
		UUID tenantId,
		String unusableHash,
		boolean anonymizeUserPii,
		String cleanReason,
		Instant now
	) {
		// Global lock order: tenant-offboard -> admin-users -> user-sessions(id ASC) -> users(id ASC) -> refresh_tokens
		tenantTransactionExecutor.acquireAdvisoryXactLock("tenant-offboard:" + tenantId);
		tenantTransactionExecutor.acquireAdvisoryXactLock("admin-users:" + tenantId);
		TenantEntity lockedTenant = tenantRepository.findById(tenantId)
			.orElseThrow(() -> new NoSuchElementException("Tenant not found: " + tenantId));
		if ("ARCHIVED".equals(lockedTenant.getStatus())) {
			throw new IllegalStateException("Tenant is already archived: " + lockedTenant.getCode());
		}
		userRepository.findIdsByTenantIdOrderByIdAsc(tenantId)
			.forEach(userId -> tenantTransactionExecutor.acquireAdvisoryXactLock("user-sessions:" + userId));
		lockedTenant.transitionStatus("ARCHIVED", now);
		tenantRepository.saveAndFlush(lockedTenant);

		int disabledUserCount = offboardTenantUsers(tenantId, unusableHash, anonymizeUserPii, now);
		int deactivatedSecretCount = rotateAllActiveSecrets(tenantId, now);
		// Run @Modifying(clearAutomatically = true) AFTER all JPA entity writes so L1 cache stays coherent
		int revokedSessions = refreshTokenRepository.revokeAllActiveByTenantId(tenantId, now);
		eventPublisher.publishEvent(
			PrincipalAccessChangedEvent.forTenantOffboarding(tenantId, lockedTenant.getCode())
		);

		securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
			SecurityAuditService.CATEGORY_ACCESS_CONTROL,
			"TENANT_OFFBOARDED",
			"TENANT",
			tenantId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"tenantCode=" + lockedTenant.getCode()
				+ ",disabledUsers=" + disabledUserCount
				+ ",anonymizedPii=" + anonymizeUserPii
				+ ",revokedSessions=" + revokedSessions
				+ ",deactivatedSecrets=" + deactivatedSecretCount
				+ ",reason=" + cleanReason
		));

		return new AdminViews.TenantOffboardingReceiptView(
			lockedTenant.getId(),
			lockedTenant.getCode(),
			lockedTenant.getStatus(),
			OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
			disabledUserCount,
			anonymizeUserPii,
			revokedSessions,
			deactivatedSecretCount,
			defaultStatutoryRetentionPolicies()
		);
	}

	private int offboardTenantUsers(UUID tenantId, String unusableHash, boolean anonymizeUserPii, Instant now) {
		List<UserEntity> tenantUsers = userRepository.findAllForUpdateByTenantId(tenantId);
		tenantUsers.forEach(user -> user.offboardAndAnonymize(unusableHash, anonymizeUserPii, now));
		userRepository.saveAllAndFlush(tenantUsers);
		return tenantUsers.size();
	}

	private int rotateAllActiveSecrets(UUID tenantId, Instant now) {
		List<TenantWebhookSecretEntity> activeSecrets = secretRepository.findAllActiveForUpdateByTenantId(tenantId);
		activeSecrets.forEach(secret -> secret.markRotated(now));
		secretRepository.saveAllAndFlush(activeSecrets);
		return activeSecrets.size();
	}

	static List<AdminViews.StatutoryRetentionPolicyView> defaultStatutoryRetentionPolicies() {
		return List.of(
			new AdminViews.StatutoryRetentionPolicyView(
				"COMMERCIAL_ACCOUNTING_BOOKS",
				"상법 제33조 (상업장부 및 영업 중요서류 10년 보존)",
				10,
				"PostgreSQL V5/V8 immutable trigger + REVOKE UPDATE/DELETE on ledger_entries, ledger_lines, accounting_periods"
			),
			new AdminViews.StatutoryRetentionPolicyView(
				"TAX_AND_ELECTRONIC_FINANCE_RECORDS",
				"국세기본법 제85조의3 · 전자금융거래법 제22조 (장부·증거서류·전자금융거래기록 5년 보존)",
				5,
				"Append-only accounting_vouchers, reconciliation_runs, tenant_settlement_rules excluded from operational purge"
			),
			new AdminViews.StatutoryRetentionPolicyView(
				"ACCESS_PRIVILEGE_AUDIT_RECORDS",
				"개인정보의 안전성 확보조치 기준 제5조 제3항 (접근권한 부여·변경·말소 내역 최소 3년 보관)",
				3,
				"PostgreSQL V10 immutable trigger + REVOKE UPDATE/DELETE + FORCE RLS on security_audit_logs"
			),
			new AdminViews.StatutoryRetentionPolicyView(
				"SYSTEM_ACCESS_AND_EXPORT_LOGS",
				"개인정보의 안전성 확보조치 기준 제8조 제1~3항 (접속기록 1~2년 보관 및 위·변조 방지)",
				2,
				"PostgreSQL V10 immutable trigger + 5-field PIPA access logging (actor, timestamp, client_ip, target, action)"
			)
		);
	}
}
