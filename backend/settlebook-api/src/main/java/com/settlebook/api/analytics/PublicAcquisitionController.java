// ---
// title: settlebook-api/analytics/PublicAcquisitionController
// description: '비인증 공개 테넌트 진입 포털 메타데이터 조회 및 퍼스트파티 유입(UTM·Referrer) 수집 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 로그인 전 공개 진입 경로(/tenants/[tenantCode]?utm_source=...)에서 테넌트 브랜드 메타데이터를 불러오고
//   유입 경로 매개변수를 서버에 안전하게 적재할 비인증 공개 API 경계가 필요하다.
// [동작] @PreAuthorize("permitAll()")과 앞단 ApiRateLimitFilter(public_acquisition 티어) 아래에서
//   GET /api/v1/public/tenants/{tenantCode} 및 POST /api/v1/public/analytics/acquisition을 제공한다.
// [확인] AcquisitionAttributionIntegrationTest, OpenApiContractSnapshotTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 공개 응답은 테넌트 코드·표시명·강조색 토큰만 반환하며 내부 UUID나 운영 수치는 노출하지 않는다.

package com.settlebook.api.analytics;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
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

	private final AcquisitionService acquisitionService;

	@GetMapping("/tenants/{tenantCode}")
	@PreAuthorize("permitAll()")
	public ResponseEntity<AcquisitionViews.PublicTenantPortalView> getPublicTenantPortal(
		@PathVariable("tenantCode") String tenantCode
	) {
		AcquisitionViews.PublicTenantPortalView portalView = acquisitionService.resolvePublicTenantPortal(tenantCode);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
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
			.body(response);
	}
}
