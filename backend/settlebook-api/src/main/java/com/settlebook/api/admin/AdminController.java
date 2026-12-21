// ---
// title: settlebook-api/admin/AdminController
// description: '매장 CRUD·사용자 권한 관리·웹훅 HMAC 비밀키 마스킹 조회/로테이션·운영 상태 점검을 제공하는 관리자 전용 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-21'
// ---
// [왜] 프랜차이즈 운영자가 매장·계정·계정 잠금 해제·웹훅 비밀키 회전·불변 보안 감사 로그 점검·
//   계약 종료 데이터 이식 내보내기와 실시간 운영 상태를 SQL 직접 조작 없이 관리자 권한과 테넌트 격리
//   아래 안전하게 관리할 수 있어야 한다.
// [동작] /api/v1/admin 아래 모든 엔드포인트를 @PreAuthorize로 보호하고, 민감 관리·감사·비밀키·내보내기
//   응답에 Cache-Control: no-store, private 헤더를 강제해 프록시·브라우저 캐시 저장을 차단한다.
// [확인] AdminConsoleAndSecretRotationIntegrationTest, ComplianceHardeningIntegrationTest,
//   DtoContractGuardTest, OpenApiContractSnapshotTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 신규 테넌트 자체 생성(온보딩)은 포함하지 않으며 현재 테넌트 범위 내 자원만 관리한다.

package com.settlebook.api.admin;

import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant-admin REST controller for stores, users, webhook HMAC secret rotation, and operational status.
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminController {

	private final AdminService adminService;

	@GetMapping("/stores")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public List<AdminService.AdminStoreView> listStores(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return adminService.listStores(resolveTenantId(requestedTenantId));
	}

	@PostMapping("/stores")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public AdminService.AdminStoreView createStore(@Valid @RequestBody CreateStoreRequest request) {
		return adminService.createStore(
			resolveTenantId(request.tenantId()),
			request.storeCode(),
			request.name(),
			request.businessRegistrationNo()
		);
	}

	@PatchMapping("/stores/{storeId}")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public AdminService.AdminStoreView updateStore(
		@PathVariable("storeId") UUID storeId,
		@Valid @RequestBody UpdateStoreRequest request
	) {
		return adminService.updateStore(
			resolveTenantId(request.tenantId()),
			storeId,
			request.name(),
			request.businessRegistrationNo(),
			request.status()
		);
	}

	@GetMapping("/users")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public List<AdminService.AdminUserView> listUsers(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return adminService.listUsers(resolveTenantId(requestedTenantId));
	}

	@PostMapping("/users")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public AdminService.AdminUserView createUser(@Valid @RequestBody CreateUserRequest request) {
		return adminService.createUser(
			resolveTenantId(request.tenantId()),
			request.email(),
			request.password(),
			request.role()
		);
	}

	@PatchMapping("/users/{userId}")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public AdminService.AdminUserView updateUser(
		@PathVariable("userId") UUID userId,
		@Valid @RequestBody UpdateUserRequest request
	) {
		return adminService.updateUser(
			resolveTenantId(request.tenantId()),
			userId,
			request.role(),
			request.enabled()
		);
	}

	@PostMapping("/users/{userId}/unlock")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminService.AdminUserView> unlockUser(
		@PathVariable("userId") UUID userId,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(adminService.unlockUser(resolveTenantId(requestedTenantId), userId));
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
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(adminService.listAuditLogs(
				resolveTenantId(requestedTenantId), category, outcome, from, to, limit
			));
	}

	@GetMapping("/compliance/tenant-export")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminService.TenantComplianceExportView> exportTenantComplianceBundle(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		AdminService.TenantComplianceExportView bundle = adminService.exportTenantComplianceBundle(
			resolveTenantId(requestedTenantId)
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(
				HttpHeaders.CONTENT_DISPOSITION,
				ContentDisposition.attachment().filename("settlebook-tenant-export.json").build().toString()
			)
			.body(bundle);
	}

	@GetMapping("/webhook-secrets")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public List<AdminService.WebhookSecretSummaryView> listWebhookSecrets(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return adminService.listWebhookSecrets(resolveTenantId(requestedTenantId));
	}

	@PostMapping("/webhook-secrets/rotate")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AdminService.RotateWebhookSecretResponse> rotateWebhookSecret(
		@Valid @RequestBody RotateWebhookSecretRequest request
	) {
		AdminService.RotateWebhookSecretResponse response = adminService.rotateWebhookSecret(
			resolveTenantId(request.tenantId()),
			request.platformCode()
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(response);
	}

	@GetMapping("/ops/status")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public AdminService.OpsStatusView getOpsStatus(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return adminService.getOpsStatus(resolveTenantId(requestedTenantId));
	}

	private UUID resolveTenantId(UUID requestedTenantId) {
		return TenantContext.get().orElseGet(() -> {
			if (requestedTenantId == null) {
				throw new IllegalArgumentException("tenantId is required for SUPER_ADMIN requests");
			}
			return requestedTenantId;
		});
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
}
