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
