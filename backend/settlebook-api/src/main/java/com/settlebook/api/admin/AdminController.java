// ---
// title: settlebook-api/admin/AdminController
// description: '매장·사용자·잠금해제·MFA 초기화·웹훅 비밀키 회전·보안 감사 월간 점검/CSV·이식성 내보내기·오프보딩 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 프랜차이즈 운영자가 매장·사용자·계정 잠금 해제·MFA 초기화·웹훅 비밀키 회전·접속기록 월간 점검과
//   이상행위 요약/CSV 내보내기·계약 종료 데이터 이식성 반환·오프보딩을 관리자 권한과 테넌트 격리 아래 안전하게
//   수행할 수 있어야 한다.
// [동작] /api/v1/admin 아래 모든 엔드포인트를 @PreAuthorize로 보호하고, 모든 응답에 Cache-Control: no-store, private를
//   일관 적용하며, 일반 운영은 AdminService로, 규제 준수·감사 점검·오프보딩은 TenantComplianceService로 위임한다.
// [확인] AdminConsoleAndSecretRotationIntegrationTest, ComplianceHardeningIntegrationTest,
//   DtoContractGuardTest, OpenApiContractSnapshotTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 신규 테넌트 원자적 온보딩(POST /api/v1/admin/tenants/onboard)은 SUPER_ADMIN 전용이며 일반 매장·사용자·규칙 운영은 현재 테넌트 범위 내 자원만 관리한다.

package com.settlebook.api.admin;

import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.feature.FeatureFlagService;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant-admin REST controller for stores, users, webhook HMAC secrets, operational status,
 * PIPA Art. 8(2) audit inspection, and Cloud Computing Act data portability/offboarding.
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminController {

	private static final CacheControl NO_STORE_PRIVATE = CacheControl.noStore().cachePrivate();

	private final AdminService adminService;
	private final TenantComplianceService complianceService;
	private final TenantOnboardingService onboardingService;
	private final TenantUiProfileService uiProfileService;
	private final FeatureFlagService featureFlagService;

	@GetMapping("/ui-profile")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.TenantUiProfileView> getTenantUiProfile(
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		return noStoreOk(uiProfileService.getProfile(TenantContext.resolveRequired(requestedTenantId)));
	}

	@PutMapping("/ui-profile")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.TenantUiProfileView> updateTenantUiProfile(
		Authentication authentication,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId,
		@Valid @RequestBody UpdateTenantUiProfileRequest updateRequest
	) {
		UUID resolvedTenantId = TenantContext.resolveRequired(
			updateRequest.tenantId() != null ? updateRequest.tenantId() : requestedTenantId
		);
		UUID actorUserId = extractActorUserId(authentication);
		String actorRole = featureFlagService.extractRole(authentication);
		String actorLabel = extractActorLabel(authentication);
		return noStoreOk(uiProfileService.upsertProfile(
			resolvedTenantId,
			new TenantUiProfileService.ActorMetadata(actorUserId, actorLabel, actorRole),
			new TenantUiProfileService.UpsertTenantUiProfileCommand(
				updateRequest.displayName(),
				updateRequest.brandAccentToken(),
				updateRequest.landingHeadline(),
				updateRequest.landingSubheadline(),
				updateRequest.defaultHomeRoute(),
				updateRequest.featureEntitlements()
			)
		));
	}

	@PostMapping("/tenants/onboard")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasRole('SUPER_ADMIN')")
	public ResponseEntity<AdminViews.OnboardTenantResponse> onboardTenant(
		@Valid @RequestBody OnboardTenantRequest request
	) {
		AdminViews.OnboardTenantResponse created = onboardingService.onboardTenant(
			new TenantOnboardingService.OnboardTenantCommand(
				request.tenantCode(),
				request.tenantName(),
				request.adminEmail(),
				request.adminPassword(),
				request.initialStoreCode(),
				request.initialStoreName(),
				request.initialBusinessRegistrationNo()
			)
		);
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE_PRIVATE).body(created);
	}

	@GetMapping("/compliance/usage-meter")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.TenantUsageMeterView> getTenantUsageMeter(
		@RequestParam(name = "billingMonth", required = false) String billingMonth,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(complianceService.getUsageMeter(
			TenantContext.resolveRequired(requestedTenantId),
			billingMonth
		));
	}

	@GetMapping("/stores")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<List<AdminViews.AdminStoreView>> listStores(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(adminService.listStores(TenantContext.resolveRequired(requestedTenantId)));
	}

	@PostMapping("/stores")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.AdminStoreView> createStore(@Valid @RequestBody CreateStoreRequest request) {
		AdminViews.AdminStoreView created = adminService.createStore(
			TenantContext.resolveRequired(request.tenantId()),
			request.storeCode(),
			request.name(),
			request.businessRegistrationNo()
		);
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE_PRIVATE).body(created);
	}

	@PatchMapping("/stores/{storeId}")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.AdminStoreView> updateStore(
		@PathVariable("storeId") UUID storeId,
		@Valid @RequestBody UpdateStoreRequest request
	) {
		return noStoreOk(adminService.updateStore(
			TenantContext.resolveRequired(request.tenantId()),
			storeId,
			request.name(),
			request.businessRegistrationNo(),
			request.status()
		));
	}

	@GetMapping("/users")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<List<AdminViews.AdminUserView>> listUsers(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(adminService.listUsers(TenantContext.resolveRequired(requestedTenantId)));
	}

	@PostMapping("/users")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.AdminUserView> createUser(@Valid @RequestBody CreateUserRequest request) {
		AdminViews.AdminUserView created = adminService.createUser(
			TenantContext.resolveRequired(request.tenantId()),
			request.email(),
			request.password(),
			request.role()
		);
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE_PRIVATE).body(created);
	}

	@PatchMapping("/users/{userId}")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.AdminUserView> updateUser(
		@PathVariable("userId") UUID userId,
		@Valid @RequestBody UpdateUserRequest request
	) {
		return noStoreOk(adminService.updateUser(
			TenantContext.resolveRequired(request.tenantId()),
			userId,
			request.role(),
			request.enabled()
		));
	}

	@PostMapping("/users/{userId}/unlock")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.AdminUserView> unlockUser(
		@PathVariable("userId") UUID userId,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(adminService.unlockUser(TenantContext.resolveRequired(requestedTenantId), userId));
	}

	@PostMapping("/users/{userId}/reset-mfa")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.AdminUserView> resetUserMfa(
		@PathVariable("userId") UUID userId,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(adminService.resetUserMfa(TenantContext.resolveRequired(requestedTenantId), userId));
	}

	@GetMapping("/audit-logs")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<List<SecurityAuditService.SecurityAuditLogView>> listAuditLogs(
		@RequestParam(name = "category", required = false) String category,
		@RequestParam(name = "outcome", required = false) String outcome,
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "limit", defaultValue = "100") int limit,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(complianceService.listAuditLogs(
			TenantContext.resolveRequired(requestedTenantId), category, outcome, from, to, limit
		));
	}

	@GetMapping("/audit-logs/summary")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<SecurityAuditService.SecurityAuditSummaryView> summarizeAuditLogs(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(complianceService.summarizeAuditLogs(
			TenantContext.resolveRequired(requestedTenantId), from, to
		));
	}

	@PostMapping("/audit-logs/inspections")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<SecurityAuditService.SecurityAuditLogView> recordMonthlyInspection(
		@Valid @RequestBody RecordAuditInspectionRequest request
	) {
		SecurityAuditService.SecurityAuditLogView created = complianceService.recordMonthlyInspection(
			TenantContext.resolveRequired(request.tenantId()),
			request.inspectionPeriod(),
			request.reviewerNote()
		);
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE_PRIVATE).body(created);
	}

	@GetMapping(value = "/audit-logs/export.csv", produces = "text/csv")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<byte[]> exportAuditLogsCsv(
		@RequestParam(name = "category", required = false) String category,
		@RequestParam(name = "outcome", required = false) String outcome,
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "limit", defaultValue = "500") int limit,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		byte[] csvBytes = complianceService.exportAuditLogsCsv(
			TenantContext.resolveRequired(requestedTenantId), category, outcome, from, to, limit
		);
		return ResponseEntity.ok()
			.cacheControl(NO_STORE_PRIVATE)
			.contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
			.header(
				HttpHeaders.CONTENT_DISPOSITION,
				ContentDisposition.attachment().filename("settlebook-security-audit-logs.csv").build().toString()
			)
			.body(csvBytes);
	}

	@GetMapping("/compliance/tenant-export")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.TenantComplianceExportView> exportTenantComplianceBundle(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		AdminViews.TenantComplianceExportView bundle = complianceService.exportTenantComplianceBundle(
			TenantContext.resolveRequired(requestedTenantId)
		);
		return ResponseEntity.ok()
			.cacheControl(NO_STORE_PRIVATE)
			.header(
				HttpHeaders.CONTENT_DISPOSITION,
				ContentDisposition.attachment().filename("settlebook-tenant-export.json").build().toString()
			)
			.body(bundle);
	}

	@PostMapping("/compliance/offboard")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.TenantOffboardingReceiptView> offboardTenant(
		@Valid @RequestBody OffboardTenantRequest request
	) {
		return noStoreOk(complianceService.offboardTenant(
			TenantContext.resolveRequired(request.tenantId()),
			request.confirmationPhrase(),
			request.anonymizeUserPii(),
			request.reason()
		));
	}

	@GetMapping("/webhook-secrets")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<List<AdminViews.WebhookSecretSummaryView>> listWebhookSecrets(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(adminService.listWebhookSecrets(TenantContext.resolveRequired(requestedTenantId)));
	}

	@PostMapping("/webhook-secrets/rotate")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.RotateWebhookSecretResponse> rotateWebhookSecret(
		@Valid @RequestBody RotateWebhookSecretRequest request
	) {
		return noStoreOk(adminService.rotateWebhookSecret(
			TenantContext.resolveRequired(request.tenantId()),
			request.platformCode()
		));
	}

	@GetMapping("/ops/status")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminViews.OpsStatusView> getOpsStatus(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return noStoreOk(adminService.getOpsStatus(TenantContext.resolveRequired(requestedTenantId)));
	}

	private static <T> ResponseEntity<T> noStoreOk(T body) {
		return ResponseEntity.ok().cacheControl(NO_STORE_PRIVATE).body(body);
	}

	public record CreateStoreRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeCode,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String businessRegistrationNo
	) {
		public CreateStoreRequest {
			ContractGuards.requireNonBlank(storeCode, "storeCode");
			ContractGuards.requireNonBlank(name, "name");
			ContractGuards.requireNonBlank(businessRegistrationNo, "businessRegistrationNo");
		}
	}

	public record UpdateStoreRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String businessRegistrationNo,
		@NonNull @NotBlank @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"ACTIVE", "INACTIVE", "CLOSED"}
		) String status
	) {
		public UpdateStoreRequest {
			ContractGuards.requireNonBlank(name, "name");
			ContractGuards.requireNonBlank(businessRegistrationNo, "businessRegistrationNo");
			ContractGuards.requireNonBlank(status, "status");
		}
	}

	public record CreateUserRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String password,
		@NonNull @NotBlank @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"TENANT_ADMIN", "FINANCE_VIEWER"}
		) String role
	) {
		public CreateUserRequest {
			ContractGuards.requireNonBlank(email, "email");
			ContractGuards.requireNonBlank(password, "password");
			ContractGuards.requireNonBlank(role, "role");
		}

		@Override
		public String toString() {
			return "CreateUserRequest[tenantId=" + tenantId
				+ ", email=" + email
				+ ", password=[REDACTED]"
				+ ", role=" + role + "]";
		}
	}

	public record UpdateUserRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotBlank @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"TENANT_ADMIN", "FINANCE_VIEWER"}
		) String role,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled
	) {
		public UpdateUserRequest {
			ContractGuards.requireNonBlank(role, "role");
		}
	}

	public record RotateWebhookSecretRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotBlank @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM"}
		) String platformCode
	) {
		public RotateWebhookSecretRequest {
			ContractGuards.requireNonBlank(platformCode, "platformCode");
		}
	}

	public record RecordAuditInspectionRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotBlank @Size(max = 32) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String inspectionPeriod,
		@Nullable @Size(max = 300) @Schema(nullable = true) String reviewerNote
	) {
		public RecordAuditInspectionRequest {
			ContractGuards.requireNonBlank(inspectionPeriod, "inspectionPeriod");
		}
	}

	public record OffboardTenantRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotBlank @Size(max = 128) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String confirmationPhrase,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean anonymizeUserPii,
		@Nullable @Size(max = 200) @Schema(nullable = true) String reason
	) {
		public OffboardTenantRequest {
			ContractGuards.requireNonBlank(confirmationPhrase, "confirmationPhrase");
		}
	}

	public record OnboardTenantRequest(
		@NonNull @NotBlank @Size(max = 64) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @NotBlank @Size(max = 200) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantName,
		@NonNull @NotBlank @Size(max = 200) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String adminEmail,
		@NonNull @NotBlank @Size(max = 128) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String adminPassword,
		@Nullable @Size(max = 64) @Schema(nullable = true) String initialStoreCode,
		@Nullable @Size(max = 200) @Schema(nullable = true) String initialStoreName,
		@Nullable @Size(max = 32) @Schema(nullable = true) String initialBusinessRegistrationNo
	) {
		public OnboardTenantRequest {
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireNonBlank(tenantName, "tenantName");
			ContractGuards.requireNonBlank(adminEmail, "adminEmail");
			ContractGuards.requireNonBlank(adminPassword, "adminPassword");
		}

		@Override
		public String toString() {
			return "OnboardTenantRequest[tenantCode=" + tenantCode
				+ ", tenantName=" + tenantName
				+ ", adminEmail=" + adminEmail
				+ ", adminPassword=[REDACTED]]";
		}
	}

	public record UpdateTenantUiProfileRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotBlank @Size(max = 120) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String displayName,
		@NonNull @NotBlank @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"indigo", "emerald", "sky", "amber", "rose"}
		) String brandAccentToken,
		@NonNull @NotBlank @Size(max = 160) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String landingHeadline,
		@NonNull @NotBlank @Size(max = 320) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String landingSubheadline,
		@NonNull @NotBlank @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"/", "/ledgers", "/orders", "/rules", "/reconciliation", "/vouchers"}
		) String defaultHomeRoute,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Boolean> featureEntitlements
	) {
		public UpdateTenantUiProfileRequest {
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
		}
	}

	private static String extractActorLabel(@Nullable Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			String email = jwtAuth.getToken().getClaimAsString("email");
			if (email != null && !email.isBlank()) {
				return email.trim();
			}
		}
		return authentication != null && authentication.getName() != null ? authentication.getName() : "tenant-admin";
	}

	private static @Nullable UUID extractActorUserId(@Nullable Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			String subject = jwtAuth.getToken().getSubject();
			if (subject != null && !subject.isBlank()) {
				try {
					return UUID.fromString(subject);
				} catch (IllegalArgumentException ignored) {
					return null;
				}
			}
		}
		return null;
	}
}
