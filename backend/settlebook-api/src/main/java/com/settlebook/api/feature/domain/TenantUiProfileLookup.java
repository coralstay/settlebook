// ---
// title: settlebook-api/feature/domain/TenantUiProfileLookup
// description: 'feature·analytics 계층이 admin 영속성에 의존하지 않고 테넌트 UI 프로필과 기능 권한을 조회하는 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 모듈러 모놀리스 4개 경계(ArchUnit 규칙 38~42)를 위반하지 않으면서 FeatureFlagService가 테넌트별 메뉴 권한을
//   반영하고 AcquisitionService가 공개 진입 포털(/tenants/[tenantCode]) 브랜드 설정을 조회해야 한다.
// [동작] tenantId로 TenantUiProfileSnapshot(표시명·강조색 토큰·헤드라인·서브헤드라인·기본 홈 경로·메뉴 권한 맵)을
//   Optional로 반환하는 함수형 포트를 정의한다.
// [확인] TenantUiProfileIntegrationTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 캐시 전파 지연은 구현체의 2초 TTL 범위로 제한된다.

package com.settlebook.api.feature.domain;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@FunctionalInterface
public interface TenantUiProfileLookup {

	record TenantUiProfileSnapshot(
		String displayName,
		String brandAccentToken,
		String landingHeadline,
		String landingSubheadline,
		String defaultHomeRoute,
		Map<String, Boolean> featureEntitlements
	) {
	}

	TenantUiProfileLookup NONE = tenantId -> Optional.empty();

	Optional<TenantUiProfileSnapshot> findUiProfileForTenant(UUID tenantId);
}
