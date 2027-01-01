// ---
// title: settlebook-api/experiment/api/CachingLabController
// description: '전 계층 캐싱 전략 실시간 관측(/api/v1/labs/caching/telemetry) 및 벤치마크(/benchmark) REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2027-01-01'
// ---
// [왜] /labs/caching 콘솔에서 L4a Caffeine·L4b Valkey·L6 PostgreSQL 버퍼 히트율·Key-Only 무효화 이력을
//   조회하고 관리자 권한으로 스탬피드·Key-Only 풀링·열린 금액 우회 벤치마크를 실행할 인가 API가 필요하다.
// [동작] GET /api/v1/labs/caching/telemetry와 POST /api/v1/labs/caching/benchmark를 @PreAuthorize 및
//   Cache-Control: no-store, private + CDN-Cache-Control: no-store로 보호해 CachingLabService에 위임한다.
// [확인] CachingStrategyIntegrationTest, OpenApiContractSnapshotTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 벤치마크 엔드포인트는 SUPER_ADMIN·TENANT_ADMIN 권한으로 제한된다.

package com.settlebook.api.experiment.api;

import com.settlebook.api.experiment.application.CachingLabService;
import com.settlebook.api.experiment.application.CachingLabViews.CacheBenchmarkResultView;
import com.settlebook.api.experiment.application.CachingLabViews.CachingTelemetryView;
import com.settlebook.api.experiment.application.CachingLabViews.RunCacheBenchmarkRequest;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.domain.FeatureDisabledException;
import com.settlebook.api.feature.domain.FeatureKey;
import com.settlebook.api.tenancy.domain.TenantContext;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for the Engineering Lab Caching Strategy telemetry and live benchmark console.
 */
@RestController
@RequestMapping("/api/v1/labs/caching")
public class CachingLabController {

	private final CachingLabService cachingLabService;
	private final FeatureFlagService featureFlagService;
	private final boolean benchmarkEnabledInProd;

	@Autowired
	public CachingLabController(
		CachingLabService cachingLabService,
		FeatureFlagService featureFlagService,
		@Value("${settlebook.caching.benchmark-enabled-in-prod:false}") boolean benchmarkEnabledInProd
	) {
		this.cachingLabService = cachingLabService;
		this.featureFlagService = featureFlagService;
		this.benchmarkEnabledInProd = benchmarkEnabledInProd;
	}

	@GetMapping("/telemetry")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<CachingTelemetryView> getTelemetry(Authentication authentication) {
		boolean isSuperAdmin = authentication != null && authentication.getAuthorities().stream()
			.anyMatch(authority -> "ROLE_SUPER_ADMIN".equals(authority.getAuthority()));
		UUID callerTenantId = TenantContext.get().orElse(null);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header("CDN-Cache-Control", "no-store")
			.body(cachingLabService.captureTelemetry(callerTenantId, isSuperAdmin));
	}

	@PostMapping("/benchmark")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<CacheBenchmarkResultView> runBenchmark(
		@Valid @RequestBody RunCacheBenchmarkRequest request,
		Authentication authentication
	) {
		UUID tenantId = TenantContext.resolveRequired(request.tenantId());
		if (featureFlagService.isProduction() && !benchmarkEnabledInProd) {
			throw new FeatureDisabledException(FeatureKey.CHAOS_SIMULATOR);
		}
		String role = featureFlagService.extractRole(authentication);
		featureFlagService.requireEnabled(FeatureKey.CHAOS_SIMULATOR, tenantId, role);
		CacheBenchmarkResultView result = cachingLabService.runBenchmark(
			tenantId,
			request.scenario(),
			request.concurrency()
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header("CDN-Cache-Control", "no-store")
			.body(result);
	}
}
