// ---
// title: settlebook-api/settlement/api/TenantRuleController
// description: '고객사별 버전 관리 정산 규칙의 조회·신규 버전 생성·정산 미리보기를 제공하는 REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 프랜차이즈 고객사가 기존 정산 이력을 훼손하지 않고 신규 규칙 버전을 등록·검증할 수 있는 인가 API가 필요하다.
// [동작] GET/POST /api/v1/rules와 /effective, /preview 요청을 @PreAuthorize로 제어하고,
//   JWT의 tenant_id 클레임(또는 SUPER_ADMIN 요청 tenantId)과 행위자 이메일을 해석해 TenantRuleService에 위임한다.
// [확인] M2SecurityAndRulesIntegrationTest(역할 기반 접근 제어·버전별 과거 시점 재현)와
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 이미 등록된 규칙 버전의 수정·삭제 엔드포인트는 의도적으로 제공하지 않으며 항상 새 버전 추가로만 변경한다.

package com.settlebook.api.settlement.api;

import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.settlement.api.SettlementApiModels.RuleSnapshotDto;
import com.settlebook.api.settlement.api.SettlementApiModels.SettlementCalculationResultDto;
import com.settlebook.api.settlement.api.SettlementApiModels.SettlementOrderInputDto;
import com.settlebook.api.settlement.api.SettlementApiModels.SettlementRuleSpecDto;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.domain.TenantContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/rules")
@RequiredArgsConstructor
public class TenantRuleController {

	private final TenantRuleService tenantRuleService;

	@GetMapping
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<List<RuleSnapshotDto>> listVersions(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId,
		@RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		CacheLookupResult<List<TenantRuleService.RuleSnapshot>> lookupResult =
			tenantRuleService.listVersionsWithCacheMetadata(tenantId);
		List<TenantRuleService.RuleSnapshot> versions = lookupResult != null && lookupResult.value() != null
			? lookupResult.value()
			: tenantRuleService.listVersions(tenantId);
		int latestVersion = versions.isEmpty() ? 0 : versions.get(0).version();
		String eTag = "\"rules-" + tenantId + "-v" + latestVersion + "\"";
		String cacheStatus = lookupResult != null
			? lookupResult.toRfc9211CacheStatusHeader()
			: "settlebook-l4a; fwd=miss; detail=\"l6-db\"";
		String serverTiming = lookupResult != null ? lookupResult.toServerTimingHeader() : "l6-db;dur=0.00";
		if (eTag.equals(ifNoneMatch)) {
			return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
				.cacheControl(CacheControl.noStore().cachePrivate())
				.header("CDN-Cache-Control", "no-store")
				.header("Cache-Status", cacheStatus)
				.header("Server-Timing", serverTiming)
				.eTag(eTag)
				.build();
		}
		List<RuleSnapshotDto> responseBody = versions.stream().map(RuleSnapshotDto::fromDomain).toList();
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header("CDN-Cache-Control", "no-store")
			.header("Cache-Status", cacheStatus)
			.header("Server-Timing", serverTiming)
			.eTag(eTag)
			.body(responseBody);
	}

	@GetMapping("/effective")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public RuleSnapshotDto getEffectiveRule(
		@RequestParam(name = "asOf", required = false) Instant asOf,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		return RuleSnapshotDto.fromDomain(tenantRuleService.resolveEffectiveRule(tenantId, asOf));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<RuleSnapshotDto> createVersion(
		@Valid @RequestBody CreateRuleVersionRequest request,
		@AuthenticationPrincipal Jwt jwt
	) {
		UUID tenantId = TenantContext.resolveRequired(request.tenantId());
		String actor = jwt.getClaimAsString("email");
		TenantRuleService.RuleSnapshot created = tenantRuleService.createNewVersion(
			tenantId,
			request.effectiveFrom(),
			request.ruleSpec().toDomain(),
			actor != null ? actor : jwt.getSubject()
		);
		return ResponseEntity.created(URI.create("/api/v1/rules?version=" + created.version()))
			.eTag("\"rule-" + tenantId + "-v" + created.version() + "\"")
			.body(RuleSnapshotDto.fromDomain(created));
	}

	@PostMapping("/preview")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public SettlementCalculationResultDto preview(@Valid @RequestBody PreviewSettlementRequest request) {
		UUID tenantId = TenantContext.resolveRequired(request.tenantId());
		return SettlementCalculationResultDto.fromDomain(tenantRuleService.preview(
			tenantId,
			request.sampleOrder().toDomain(),
			request.overrideRuleSpec() != null ? request.overrideRuleSpec().toDomain() : null,
			request.asOf()
		));
	}

	public record CreateRuleVersionRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@Nullable @Schema(nullable = true) Instant effectiveFrom,
		@NonNull @NotNull @Valid @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SettlementRuleSpecDto ruleSpec
	) {
	}

	public record PreviewSettlementRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@Nullable @Schema(nullable = true) Instant asOf,
		@Nullable @Valid @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) SettlementRuleSpecDto overrideRuleSpec,
		@NonNull @NotNull @Valid @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SettlementOrderInputDto sampleOrder
	) {
	}
}
