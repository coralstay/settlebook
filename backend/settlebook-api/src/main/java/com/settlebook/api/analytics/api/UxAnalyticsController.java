// ---
// title: settlebook-api/analytics/api/UxAnalyticsController
// description: '퍼스트파티 UX 태깅 이벤트 배치 수집과 OpenFeature A/B 실험 통계 리포트(JSON·CSV) 조회 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 프론트엔드 UX 태깅 배치 전송과 A/B 실험 통계 리포트 열람·CSV 내보내기를 역할 기반 인증과
//   테넌트 행 수준 보안 경계 아래 단일 REST API로 제공해야 한다.
// [동작] POST /api/v1/analytics/events, GET /api/v1/analytics/reports/ab-summary,
//   GET /api/v1/analytics/reports/ab-summary.csv 등을 @PreAuthorize로 보호하고 analytics 서비스들에 위임한다.
// [확인] UxAnalyticsIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 미인증 공개 방문자의 익명 수집은 제외하며 로그인된 테넌트 세션 기준으로만 집계한다.

package com.settlebook.api.analytics.api;

import com.settlebook.api.analytics.application.AcquisitionService;
import com.settlebook.api.analytics.application.AcquisitionViews;
import com.settlebook.api.analytics.application.ExperimentRolloutControlService;
import com.settlebook.api.analytics.application.TenantExperimentRegistryService;
import com.settlebook.api.analytics.application.UxAnalyticsService;
import com.settlebook.api.analytics.application.UxAnalyticsViews;
import com.settlebook.api.feature.api.CapabilitiesController;
import com.settlebook.api.tenancy.domain.AuthenticatedActor;
import com.settlebook.api.tenancy.application.AuthenticatedActorResolver;
import com.settlebook.api.tenancy.domain.TenantContext;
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

	private static final CacheControl NO_STORE_PRIVATE = CacheControl.noStore().cachePrivate();
	private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);

	private final UxAnalyticsService analyticsService;
	private final AcquisitionService acquisitionService;
	private final TenantExperimentRegistryService experimentRegistryService;
	private final ExperimentRolloutControlService rolloutControlService;

	@PostMapping("/events")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<UxAnalyticsViews.IngestUxTelemetryResponse> ingestEvents(
		Authentication authentication,
		@RequestHeader(name = CapabilitiesController.COHORT_HEADER, required = false) @Nullable String cohortHeader,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId,
		@RequestBody UxAnalyticsViews.IngestUxTelemetryRequest request
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		AuthenticatedActor actor = AuthenticatedActorResolver.resolve(authentication, "tenant-admin", "ANONYMOUS");
		return noStoreOk(analyticsService.ingestBatch(tenantId, actor.userId(), actor.role(), cohortHeader, request));
	}

	@GetMapping("/reports/ab-summary")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<UxAnalyticsViews.UxAbReportView> getAbReport(
		@RequestParam(name = "experimentKey", required = false) @Nullable String experimentKey,
		@RequestParam(name = "days", defaultValue = "14") int days,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		return noStoreOk(analyticsService.generateAbReport(tenantId, experimentKey, days));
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
			.cacheControl(NO_STORE_PRIVATE)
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
		return noStoreOk(acquisitionService.generateAcquisitionSummary(tenantId, days));
	}

	@GetMapping("/tenants")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<List<UxAnalyticsViews.AnalyticsTenantScopeView>> listAccessibleTenants(
		Authentication authentication
	) {
		boolean superAdmin = AuthenticatedActorResolver.isSuperAdmin(authentication);
		UUID actorTenantId = TenantContext.get().orElse(null);
		return noStoreOk(analyticsService.listAccessibleTenants(superAdmin, actorTenantId));
	}

	@GetMapping("/reports/tenant-bundle")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<UxAnalyticsViews.TenantUxReportBundleView> getTenantReportBundle(
		@RequestParam(name = "days", defaultValue = "14") int days,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		return noStoreOk(analyticsService.generateTenantReportBundle(tenantId, days));
	}

	@GetMapping("/experiments")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<List<UxAnalyticsViews.TenantAbExperimentView>> listExperiments(
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		return noStoreOk(experimentRegistryService.listExperiments(tenantId));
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
		AuthenticatedActor actor = AuthenticatedActorResolver.resolve(authentication, "tenant-admin", "ANONYMOUS");
		UxAnalyticsViews.TenantAbExperimentView created = experimentRegistryService.createExperiment(
			tenantId, actor.userId(), actor.label(), actor.role(), request
		);
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE_PRIVATE).body(created);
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
		AuthenticatedActor actor = AuthenticatedActorResolver.resolve(authentication, "tenant-admin", "ANONYMOUS");
		return noStoreOk(experimentRegistryService.updateExperiment(
			tenantId, actor.userId(), actor.label(), actor.role(), experimentKey, updateRequest
		));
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
		AuthenticatedActor actor = AuthenticatedActorResolver.resolve(authentication, "tenant-admin", "ANONYMOUS");
		return noStoreOk(experimentRegistryService.archiveExperiment(
			tenantId, actor.userId(), actor.label(), actor.role(), experimentKey, lifecycleRequest
		));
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
		AuthenticatedActor actor = AuthenticatedActorResolver.resolve(authentication, "tenant-admin", "ANONYMOUS");
		return noStoreOk(experimentRegistryService.restoreExperiment(
			tenantId, actor.userId(), actor.label(), actor.role(), experimentKey, lifecycleRequest
		));
	}

	@GetMapping("/experiments/{experimentKey}/control")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<UxAnalyticsViews.ExperimentRolloutControlView> getExperimentControl(
		@PathVariable("experimentKey") String experimentKey,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		return noStoreOk(rolloutControlService.getControl(tenantId, experimentKey));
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
		AuthenticatedActor actor = AuthenticatedActorResolver.resolve(authentication, "tenant-admin", "ANONYMOUS");
		return noStoreOk(rolloutControlService.updateControl(
			tenantId, actor.userId(), actor.label(), actor.role(), experimentKey, request
		));
	}

	private static <T> ResponseEntity<T> noStoreOk(T body) {
		return ResponseEntity.ok().cacheControl(NO_STORE_PRIVATE).body(body);
	}
}
