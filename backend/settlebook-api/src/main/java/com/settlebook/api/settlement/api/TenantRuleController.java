// ---
// title: settlebook-api/settlement/api/TenantRuleController
// description: '고객사별 버전 관리 정산 규칙의 조회·신규 버전 생성·정산 미리보기를 제공하는 REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 프랜차이즈 고객사가 기존 정산 이력을 훼손하지 않고 신규 규칙 버전을 등록·검증할 수 있는 인가 API가 필요하다.
// [동작] GET/POST /api/v1/rules와 /effective, /preview 요청을 @PreAuthorize로 제어하고,
//   JWT의 tenant_id 클레임(또는 SUPER_ADMIN 요청 tenantId)과 행위자 이메일을 해석해 TenantRuleService에 위임한다.
// [확인] M2SecurityAndRulesIntegrationTest(역할 기반 접근 제어·버전별 과거 시점 재현)와
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 이미 등록된 규칙 버전의 수정·삭제 엔드포인트는 의도적으로 제공하지 않으며 항상 새 버전 추가로만 변경한다.

package com.settlebook.api.settlement.api;

import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.engine.SettlementOrderInput;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.service.TenantRuleService;
import com.settlebook.api.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/rules")
public class TenantRuleController {

	private final TenantRuleService tenantRuleService;

	public TenantRuleController(TenantRuleService tenantRuleService) {
		this.tenantRuleService = tenantRuleService;
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public List<TenantRuleService.RuleSnapshot> listVersions(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		UUID tenantId = resolveTenantId(requestedTenantId);
		return tenantRuleService.listVersions(tenantId);
	}

	@GetMapping("/effective")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public TenantRuleService.RuleSnapshot getEffectiveRule(
		@RequestParam(name = "asOf", required = false) Instant asOf,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		UUID tenantId = resolveTenantId(requestedTenantId);
		return tenantRuleService.resolveEffectiveRule(tenantId, asOf);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public TenantRuleService.RuleSnapshot createVersion(
		@Valid @RequestBody CreateRuleVersionRequest request,
		@AuthenticationPrincipal Jwt jwt
	) {
		UUID tenantId = resolveTenantId(request.tenantId());
		String actor = jwt.getClaimAsString("email");
		return tenantRuleService.createNewVersion(
			tenantId,
			request.effectiveFrom(),
			request.ruleSpec(),
			actor != null ? actor : jwt.getSubject()
		);
	}

	@PostMapping("/preview")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public SettlementCalculationResult preview(@Valid @RequestBody PreviewSettlementRequest request) {
		UUID tenantId = resolveTenantId(request.tenantId());
		return tenantRuleService.preview(
			tenantId,
			request.sampleOrder(),
			request.overrideRuleSpec(),
			request.asOf()
		);
	}

	private UUID resolveTenantId(UUID requestedTenantId) {
		// Tenant-scoped users are strictly pinned to their JWT tenant_id claim
		return TenantContext.get().orElseGet(() -> {
			if (requestedTenantId == null) {
				throw new IllegalArgumentException("tenantId is required for SUPER_ADMIN requests");
			}
			return requestedTenantId;
		});
	}

	public record CreateRuleVersionRequest(
		UUID tenantId,
		Instant effectiveFrom,
		@NotNull @Valid SettlementRuleSpec ruleSpec
	) {
	}

	public record PreviewSettlementRequest(
		UUID tenantId,
		Instant asOf,
		@Valid SettlementRuleSpec overrideRuleSpec,
		@NotNull @Valid SettlementOrderInput sampleOrder
	) {
	}
}
