// ---
// title: settlebook-api/reconciliation/ReconciliationController
// description: '영업일별 3자 정산 대사 실행과 실행 이력 조회를 역할 기반 인가로 제공하는 REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 운영자·재무 담당자가 테넌트별 영업일 1계층·2계층 정산 대사를 수동 실행하고 영속 불일치 이력을 조회할 안전한 API 진입점이 필요하다.
// [동작] POST /api/v1/reconciliations/run, POST /api/v1/reconciliations/verify-external, GET /api/v1/reconciliations,
//   GET /api/v1/reconciliations/external-history 요청을 @PreAuthorize로 인가하고 ReconciliationService에 위임한다.
// [확인] M4ReconciliationAndQueryOptimizationTest, AccountingPeriodAndExternalReconIntegrationTest와 ArchitectureBoundaryTest로 검증했다.
// [한계] 1계층 이력은 최근 100건, 2계층 외부 차집합 이력은 최근 50건 제한을 따른다.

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
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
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
		return reconciliationService.runReconciliation(TenantContext.resolveRequired(request.tenantId()), request.businessDate());
	}

	@PostMapping("/verify-external")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ExternalReconciliationEvaluator.ExternalGroundTruthReport verifyExternalGroundTruth(
		Authentication authentication,
		@Valid @RequestBody VerifyExternalReconciliationRequest request
	) {
		boolean verifyPlatform = request.verifyPlatformStatement() != null
			? request.verifyPlatformStatement()
			: !request.externalPlatformOrders().isEmpty();
		return reconciliationService.verifyExternalGroundTruth(
			TenantContext.resolveRequired(request.tenantId()),
			request.businessDate(),
			request.externalPlatformOrders(),
			verifyPlatform,
			extractActorEmail(authentication)
		);
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public List<ReconciliationService.ReconciliationRunView> listRuns(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return reconciliationService.listRuns(TenantContext.resolveRequired(requestedTenantId), from, to);
	}

	@GetMapping("/external-history")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public List<ReconciliationService.ExternalReconciliationDiffView> listExternalHistory(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return reconciliationService.listExternalDiffs(TenantContext.resolveRequired(requestedTenantId), from, to);
	}

	private String extractActorEmail(Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			String email = jwtAuth.getToken().getClaimAsString("email");
			if (email != null && !email.isBlank()) {
				return email;
			}
		}
		if (authentication != null && authentication.getName() != null && !authentication.getName().isBlank()) {
			return authentication.getName();
		}
		return "admin@settlebook.local";
	}

	public record RunReconciliationRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate
	) {
	}

	public record VerifyExternalReconciliationRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Size(max = 5_000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<@NotNull @Valid ExternalPlatformOrderItem> externalPlatformOrders,
		@Nullable @Schema(nullable = true) Boolean verifyPlatformStatement
	) {
		public VerifyExternalReconciliationRequest(
			@Nullable UUID tenantId,
			@NonNull LocalDate businessDate,
			@NonNull List<ExternalPlatformOrderItem> externalPlatformOrders
		) {
			this(tenantId, businessDate, externalPlatformOrders, null);
		}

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
