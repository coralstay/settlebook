// ---
// title: settlebook-api/analytics/api/PublicAcquisitionController
// description: '비인증 공개 테넌트 진입 포털 메타데이터 조회(CDN Cache-Tag·SWR) 및 퍼스트파티 유입 수집 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 로그인 전 공개 진입 경로(/tenants/[tenantCode]?utm_source=...)에서 비민감 브랜드 메타데이터는
//   CDN 계층(Cache-Tag + stale-while-revalidate)에서 저지연으로 제공하되, 쓰기 유입 수집 POST는 캐싱을 금지해야 한다.
// [동작] GET /api/v1/public/tenants/{tenantCode}에 공개 SWR 캐시·RFC 9213 CDN-Cache-Control·Cache-Tag 헤더를 부여하고,
//   POST /api/v1/public/analytics/acquisition은 Cache-Control: no-store 및 CDN-Cache-Control: no-store로 응답한다.
// [확인] AcquisitionAttributionIntegrationTest, CachingStrategyIntegrationTest, OpenApiContractSnapshotTest로 검증한다.
// [한계] 공개 응답은 테넌트 코드·표시명·강조색 토큰만 반환하며 내부 UUID·금액·개인정보는 절대 포함하지 않는다.

package com.settlebook.api.analytics.api;

import com.settlebook.api.analytics.application.AcquisitionService;
import com.settlebook.api.analytics.application.AcquisitionViews;
import com.settlebook.api.caching.domain.CacheKeyPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/public")
@RequiredArgsConstructor
public class PublicAcquisitionController {

	private static final String PUBLIC_PORTAL_BROWSER_CACHE = "public, max-age=30, stale-while-revalidate=60";
	private static final String PUBLIC_PORTAL_CDN_CACHE =
		"public, max-age=300, stale-while-revalidate=60, stale-if-error=300";

	private final AcquisitionService acquisitionService;

	@GetMapping("/tenants/{tenantCode}")
	@PreAuthorize("permitAll()")
	public ResponseEntity<AcquisitionViews.PublicTenantPortalView> getPublicTenantPortal(
		@PathVariable("tenantCode") String tenantCode
	) {
		AcquisitionViews.PublicTenantPortalView portalView = acquisitionService.resolvePublicTenantPortal(tenantCode);
		String tenantCacheTag = CacheKeyPolicy.buildTenantPortalCdnTag(portalView.tenantCode());
		return ResponseEntity.ok()
			.header(HttpHeaders.CACHE_CONTROL, PUBLIC_PORTAL_BROWSER_CACHE)
			.header("CDN-Cache-Control", PUBLIC_PORTAL_CDN_CACHE)
			.header("Cache-Tag", tenantCacheTag + ", public-seo")
			.body(portalView);
	}

	@PostMapping("/analytics/acquisition")
	@PreAuthorize("permitAll()")
	public ResponseEntity<AcquisitionViews.RecordPublicAcquisitionResponse> recordPublicAcquisition(
		@RequestBody AcquisitionViews.RecordPublicAcquisitionRequest acquisitionRequest
	) {
		AcquisitionViews.RecordPublicAcquisitionResponse response =
			acquisitionService.recordPublicAcquisition(acquisitionRequest);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.header("CDN-Cache-Control", "no-store")
			.body(response);
	}
}
