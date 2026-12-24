// ---
// title: settlebook-api/feature/api/CapabilitiesController
// description: '인증된 사용자·테넌트별 활성 기능 맵(/api/v1/capabilities) 및 개발 전용 기능 가드 검증 엔드포인트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] Next.js 콘솔이 하드코딩된 분기 대신 서버 단일 정본 capabilities 응답을 받아 유저·테넌트별 화면을
//   안전하게 조립하고, 개발 전용 기능 엔드포인트가 운영에서 403으로 차단됨을 계약 수준에서 보장한다.
// [동작] GET /api/v1/capabilities로 현재 테넌트·역할·선택적 X-Settlebook-Cohort 헤더 기준 CapabilitiesView
//   (기능 맵·실험 변형·Cloud Run K_REVISION)를 X-Settlebook-Revision 헤더와 함께 반환(Cache-Control: no-store, private)하고,
//   GET /api/v1/capabilities/preview-probe는 @RequiresFeature(DEV_BETA_ANALYTICS)로 서버 측 403 차단을 강제한다.
// [확인] FeatureFlagServiceTest, OpenFeatureOopTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 로그인 전 화면의 공개 플래그 조회는 필요 시 별도 익명 공개 엔드포인트로 분리 확장한다.

package com.settlebook.api.feature.api;

import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.application.FeatureStrategyRouter;
import com.settlebook.api.feature.domain.FeatureKey;
import com.settlebook.api.feature.domain.RequiresFeature;
import com.settlebook.api.tenancy.TenantContext;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/capabilities")
@RequiredArgsConstructor
public class CapabilitiesController {

	public static final String COHORT_HEADER = "X-Settlebook-Cohort";
	public static final String REVISION_HEADER = "X-Settlebook-Revision";

	private final FeatureFlagService featureFlagService;

	@GetMapping
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<FeatureFlagService.CapabilitiesView> getCapabilities(
		Authentication authentication,
		@RequestHeader(name = COHORT_HEADER, required = false) @Nullable String cohortHeader,
		@RequestParam(name = "tenantId", required = false) @Nullable UUID requestedTenantId
	) {
		String role = featureFlagService.extractRole(authentication);
		UUID tenantId = TenantContext.get()
			.orElseGet(() -> "SUPER_ADMIN".equals(role) ? requestedTenantId : null);
		FeatureFlagService.CapabilitiesView view = featureFlagService.resolveFor(tenantId, role, cohortHeader);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.VARY, HttpHeaders.AUTHORIZATION + ", " + COHORT_HEADER)
			.header(REVISION_HEADER, view.revision())
			.body(view);
	}

	@GetMapping("/preview-probe")
	@PreAuthorize("isAuthenticated()")
	@RequiresFeature(FeatureKey.DEV_BETA_ANALYTICS)
	public ResponseEntity<Map<String, Object>> previewProbe(
		Authentication authentication,
		@RequestHeader(name = COHORT_HEADER, required = false) @Nullable String cohortHeader
	) {
		UUID tenantId = TenantContext.get().orElse(null);
		String role = featureFlagService.extractRole(authentication);
		FeatureFlagService.CapabilitiesView view = featureFlagService.resolveFor(tenantId, role, cohortHeader);
		FeatureStrategyRouter.PreviewProbePayloadStrategy strategy = featureFlagService
			.previewProbeStrategyRouter()
			.resolve(featureFlagService.buildContext(tenantId, role, cohortHeader, Map.of()));
		Map<String, Object> body = strategy.buildPayload(
			view,
			featureFlagService.provider().getMetadata().getName()
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.VARY, HttpHeaders.AUTHORIZATION + ", " + COHORT_HEADER)
			.header(REVISION_HEADER, view.revision())
			.body(body);
	}
}
