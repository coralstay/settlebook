// ---
// title: settlebook-api/analytics/UxAnalyticsController
// description: '퍼스트파티 UX 태깅 이벤트 배치 수집과 OpenFeature A/B 실험 통계 리포트(JSON·CSV) 조회 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 프론트엔드 UX 태깅 배치 전송과 A/B 실험 통계 리포트 열람·CSV 내보내기를 역할 기반 인증과
//   테넌트 행 수준 보안 경계 아래 단일 REST API로 제공해야 한다.
// [동작] POST /api/v1/analytics/events, GET /api/v1/analytics/reports/ab-summary,
//   GET /api/v1/analytics/reports/ab-summary.csv를 @PreAuthorize로 보호하고 UxAnalyticsService에 위임한다.
// [확인] UxAnalyticsIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 미인증 공개 방문자의 익명 수집은 제외하며 로그인된 테넌트 세션 기준으로만 집계한다.

package com.settlebook.api.analytics;

import com.settlebook.api.feature.CapabilitiesController;
import com.settlebook.api.feature.FeatureFlagService;
import com.settlebook.api.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
public class UxAnalyticsController {

	private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);

	private final UxAnalyticsService analyticsService;
	private final AcquisitionService acquisitionService;
	private final TenantExperimentRegistryService experimentRegistryService;
	private final ExperimentRolloutControlService rolloutControlService;
	private final FeatureFlagService featureFlagService;

	@PostMapping("/events")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<UxAnalyticsViews.IngestUxTelemetryResponse> ingestEvents(
		Authentication authentication,
		@RequestHeader(name = CapabilitiesController.COHORT_HEADER, required = false) @Nullable String cohortHeader,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId,
		@RequestBody UxAnalyticsViews.IngestUxTelemetryRequest request
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UUID actorUserId = extractActorUserId(authentication);
		String role = featureFlagService.extractRole(authentication);
		UxAnalyticsViews.IngestUxTelemetryResponse response = analyticsService.ingestBatch(
			tenantId, actorUserId, role, cohortHeader, request
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(response);
	}

	@GetMapping("/reports/ab-summary")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<UxAnalyticsViews.UxAbReportView> getAbReport(
		@RequestParam(name = "experimentKey", required = false) @Nullable String experimentKey,
		@RequestParam(name = "days", defaultValue = "14") int days,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UxAnalyticsViews.UxAbReportView report = analyticsService.generateAbReport(tenantId, experimentKey, days);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(report);
	}

	@GetMapping(value = "/reports/ab-summary.csv", produces = "text/csv;charset=UTF-8")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<byte[]> exportAbReportCsv(
		@RequestParam(name = "experimentKey", required = false) @Nullable String experimentKey,
		@RequestParam(name = "days", defaultValue = "14") int days,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		byte[] csv = analyticsService.exportAbReportCsv(tenantId, experimentKey, days);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.contentType(TEXT_CSV_UTF8)
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("ux-ab-report.csv").build().toString())
			.body(csv);
	}

	@GetMapping("/reports/acquisition-summary")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<AcquisitionViews.AcquisitionFunnelSummaryView> getAcquisitionSummary(
		@RequestParam(name = "days", defaultValue = "14") int days,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		AcquisitionViews.AcquisitionFunnelSummaryView funnelSummary =
			acquisitionService.generateAcquisitionSummary(tenantId, days);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(funnelSummary);
	}

	@GetMapping("/tenants")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<List<UxAnalyticsViews.AnalyticsTenantScopeView>> listAccessibleTenants(
		Authentication authentication
	) {
		boolean superAdmin = authentication != null && authentication.getAuthorities().stream()
			.anyMatch(authority -> "ROLE_SUPER_ADMIN".equals(authority.getAuthority()));
		UUID actorTenantId = TenantContext.get().orElse(null);
		List<UxAnalyticsViews.AnalyticsTenantScopeView> tenants = analyticsService.listAccessibleTenants(superAdmin, actorTenantId);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(tenants);
	}

	@GetMapping("/reports/tenant-bundle")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<UxAnalyticsViews.TenantUxReportBundleView> getTenantReportBundle(
		@RequestParam(name = "days", defaultValue = "14") int days,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UxAnalyticsViews.TenantUxReportBundleView bundle = analyticsService.generateTenantReportBundle(tenantId, days);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(bundle);
	}

	@GetMapping("/experiments")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<List<UxAnalyticsViews.TenantAbExperimentView>> listExperiments(
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		List<UxAnalyticsViews.TenantAbExperimentView> experiments = experimentRegistryService.listExperiments(tenantId);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(experiments);
	}

	@PostMapping("/experiments")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<UxAnalyticsViews.TenantAbExperimentView> createExperiment(
		Authentication authentication,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId,
		@RequestBody UxAnalyticsViews.CreateTenantExperimentRequest request
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UUID actorUserId = extractActorUserId(authentication);
		String actorRole = featureFlagService.extractRole(authentication);
		String actorLabel = extractActorLabel(authentication);
		UxAnalyticsViews.TenantAbExperimentView created = experimentRegistryService.createExperiment(
			tenantId, actorUserId, actorLabel, actorRole, request
		);
		return ResponseEntity.status(HttpStatus.CREATED)
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(created);
	}

	@PatchMapping("/experiments/{experimentKey}")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<UxAnalyticsViews.TenantAbExperimentView> updateExperiment(
		Authentication authentication,
		@PathVariable("experimentKey") String experimentKey,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId,
		@RequestBody UxAnalyticsViews.UpdateTenantExperimentRequest updateRequest
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UUID actorUserId = extractActorUserId(authentication);
		String actorRole = featureFlagService.extractRole(authentication);
		String actorLabel = extractActorLabel(authentication);
		UxAnalyticsViews.TenantAbExperimentView updatedExperiment = experimentRegistryService.updateExperiment(
			tenantId, actorUserId, actorLabel, actorRole, experimentKey, updateRequest
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(updatedExperiment);
	}

	@PostMapping("/experiments/{experimentKey}/archive")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<UxAnalyticsViews.TenantAbExperimentView> archiveExperiment(
		Authentication authentication,
		@PathVariable("experimentKey") String experimentKey,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId,
		@RequestBody(required = false) UxAnalyticsViews.@Nullable ExperimentLifecycleRequest lifecycleRequest
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UUID actorUserId = extractActorUserId(authentication);
		String actorRole = featureFlagService.extractRole(authentication);
		String actorLabel = extractActorLabel(authentication);
		UxAnalyticsViews.TenantAbExperimentView archivedExperiment = experimentRegistryService.archiveExperiment(
			tenantId, actorUserId, actorLabel, actorRole, experimentKey, lifecycleRequest
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(archivedExperiment);
	}

	@PostMapping("/experiments/{experimentKey}/restore")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<UxAnalyticsViews.TenantAbExperimentView> restoreExperiment(
		Authentication authentication,
		@PathVariable("experimentKey") String experimentKey,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId,
		@RequestBody(required = false) UxAnalyticsViews.@Nullable ExperimentLifecycleRequest lifecycleRequest
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UUID actorUserId = extractActorUserId(authentication);
		String actorRole = featureFlagService.extractRole(authentication);
		String actorLabel = extractActorLabel(authentication);
		UxAnalyticsViews.TenantAbExperimentView restoredExperiment = experimentRegistryService.restoreExperiment(
			tenantId, actorUserId, actorLabel, actorRole, experimentKey, lifecycleRequest
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(restoredExperiment);
	}

	@GetMapping("/experiments/{experimentKey}/control")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<UxAnalyticsViews.ExperimentRolloutControlView> getExperimentControl(
		@PathVariable("experimentKey") String experimentKey,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UxAnalyticsViews.ExperimentRolloutControlView control = rolloutControlService.getControl(tenantId, experimentKey);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(control);
	}

	@PutMapping("/experiments/{experimentKey}/control")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<UxAnalyticsViews.ExperimentRolloutControlView> updateExperimentControl(
		Authentication authentication,
		@PathVariable("experimentKey") String experimentKey,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId,
		@RequestBody UxAnalyticsViews.UpdateExperimentRolloutRequest request
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		UUID actorUserId = extractActorUserId(authentication);
		String actorRole = featureFlagService.extractRole(authentication);
		String actorLabel = extractActorLabel(authentication);
		UxAnalyticsViews.ExperimentRolloutControlView updated = rolloutControlService.updateControl(
			tenantId, actorUserId, actorLabel, actorRole, experimentKey, request
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(updated);
	}

	private static String extractActorLabel(@Nullable Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			String email = jwtAuth.getToken().getClaimAsString("email");
			if (email != null && !email.isBlank()) {
				return email.trim();
			}
			String sub = jwtAuth.getToken().getSubject();
			if (sub != null && !sub.isBlank()) {
				return sub.trim();
			}
		}
		return authentication != null && authentication.getName() != null ? authentication.getName() : "tenant-admin";
	}

	private static @Nullable UUID extractActorUserId(@Nullable Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			String sub = jwtAuth.getToken().getSubject();
			if (sub != null && !sub.isBlank()) {
				try {
					return UUID.fromString(sub);
				} catch (IllegalArgumentException ignored) {
					return null;
				}
			}
		}
		return null;
	}
}
