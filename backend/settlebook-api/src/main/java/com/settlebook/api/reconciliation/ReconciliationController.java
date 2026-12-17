// ---
// title: settlebook-api/reconciliation/ReconciliationController
// description: '영업일별 3자 정산 대사 실행과 실행 이력 조회를 역할 기반 인가로 제공하는 REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] 운영자·재무 담당자가 테넌트별 영업일 정산 대사를 수동 실행하고 불일치 이력을 조회할 안전한 API 진입점이 필요하다.
// [동작] POST /api/v1/reconciliations/run과 GET /api/v1/reconciliations 요청을 @PreAuthorize로 인가하고,
//   TenantContext 또는 SUPER_ADMIN 요청 파라미터의 tenantId를 확정해 ReconciliationService에 위임한다.
// [확인] M4ReconciliationAndQueryOptimizationTest와 ArchitectureBoundaryTest(@PreAuthorize 및 계층 경계)로 검증했다.
// [한계] 실행 이력 조회는 서비스 측 최대 100건 제한을 따르며 일괄 다중 영업일 대사 예약 기능은 제공하지 않는다.

package com.settlebook.api.reconciliation;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.reconciliation.ExternalReconciliationEvaluator.ExternalPlatformOrderItem;
import com.settlebook.api.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reconciliations")
@RequiredArgsConstructor
public class ReconciliationController {

	private final ReconciliationService reconciliationService;

	@PostMapping("/run")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ReconciliationService.ReconciliationRunView runReconciliation(
		@Valid @RequestBody RunReconciliationRequest request
	) {
		return reconciliationService.runReconciliation(resolveTenantId(request.tenantId()), request.businessDate());
	}

	@PostMapping("/verify-external")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ExternalReconciliationEvaluator.ExternalGroundTruthReport verifyExternalGroundTruth(
		@Valid @RequestBody VerifyExternalReconciliationRequest request
	) {
		return reconciliationService.verifyExternalGroundTruth(
			resolveTenantId(request.tenantId()),
			request.businessDate(),
			request.externalPlatformOrders()
		);
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public List<ReconciliationService.ReconciliationRunView> listRuns(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return reconciliationService.listRuns(resolveTenantId(requestedTenantId), from, to);
	}

	private UUID resolveTenantId(UUID requestedTenantId) {
		return TenantContext.get().orElseGet(() -> {
			if (requestedTenantId == null) {
				throw new IllegalArgumentException("tenantId is required for SUPER_ADMIN requests");
			}
			return requestedTenantId;
		});
	}

	public record RunReconciliationRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate
	) {
	}

	public record VerifyExternalReconciliationRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Size(max = 5_000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<@NotNull @Valid ExternalPlatformOrderItem> externalPlatformOrders
	) {
		public VerifyExternalReconciliationRequest {
			externalPlatformOrders = ContractGuards.immutableList(externalPlatformOrders, "externalPlatformOrders");
			if (externalPlatformOrders.size() > 5_000) {
				throw new IllegalArgumentException(
					"externalPlatformOrders size must be <= 5000, got " + externalPlatformOrders.size()
				);
			}
		}
	}
}
