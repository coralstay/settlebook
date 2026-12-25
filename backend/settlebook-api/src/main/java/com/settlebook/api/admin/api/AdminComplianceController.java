// ---
// title: settlebook-api/admin/api/AdminComplianceController
// description: '보안 감사 로그 조회·월간 점검·CSV 내보내기·테넌트 사용량 계량·데이터 이식성 반환·오프보딩 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 개인정보 보호법 제8조 접속기록 점검·CSV 내보내기 및 클라우드컴퓨팅법 이식성 반환·오프보딩 엔드포인트를
//   일반 매장·사용자 운영 컨트롤러(AdminController)에서 분리해 파일 크기와 책임을 명확히 나누어야 한다.
// [동작] /api/v1/admin 아래 감사·규제 준수 엔드포인트 7종을 @PreAuthorize와 Cache-Control: no-store, private로
//   보호하고 TenantComplianceService에 위임한다.
// [확인] ComplianceHardeningIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] OpenAPI 계약 호환성을 위해 기존 admin-controller 태그와 요청 레코드 스키마를 그대로 유지한다.

package com.settlebook.api.admin.api;

import com.settlebook.api.admin.application.AdminViews;
import com.settlebook.api.admin.application.TenantComplianceService;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.tenancy.domain.TenantContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Compliance, PIPA Art. 8(2) audit inspection, usage metering, portability export, and offboarding REST controller.
 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "admin-controller")
@RequiredArgsConstructor
public class AdminComplianceController {

	private static final CacheControl NO_STORE_PRIVATE = CacheControl.noStore().cachePrivate();

	private final TenantComplianceService complianceService;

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
		@Valid @RequestBody AdminController.RecordAuditInspectionRequest request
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
		@Valid @RequestBody AdminController.OffboardTenantRequest request
	) {
		return noStoreOk(complianceService.offboardTenant(
			TenantContext.resolveRequired(request.tenantId()),
			request.confirmationPhrase(),
			request.anonymizeUserPii(),
			request.reason()
		));
	}

	private static <T> ResponseEntity<T> noStoreOk(T body) {
		return ResponseEntity.ok().cacheControl(NO_STORE_PRIVATE).body(body);
	}
}
