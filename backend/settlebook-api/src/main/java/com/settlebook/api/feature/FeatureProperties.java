// ---
// title: settlebook-api/feature/FeatureProperties
// description: 'settlebook.features.* 환경·전역 오버라이드·역할별·테넌트별 기능 권한 설정 바인딩 모델'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 단일 수동 배포 산출물 위에서 코드 수정 없이 환경 변수나 Helm values 오버라이드만으로
//   운영·개발 노출 및 테넌트·역할별 맞춤 기능을 제어해야 한다.
// [동작] @ConfigurationProperties(prefix = "settlebook.features")로 환경명, 전역 오버라이드,
//   역할별 권한 맵, 테넌트별 권한 맵을 null-safe 불변 컬렉션으로 바인딩한다.
// [확인] FeatureFlagServiceTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실시간 데이터베이스 기반 콘솔 토글은 추후 테넌트 설정 테이블 확장 시 병합 계층으로 추가한다.

package com.settlebook.api.feature;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "settlebook.features")
public record FeatureProperties(
	String environment,
	Map<String, Boolean> overrides,
	Map<String, Map<String, Boolean>> roleEntitlements,
	Map<String, Map<String, Boolean>> tenantEntitlements
) {
	public FeatureProperties {
		environment = (environment == null || environment.isBlank()) ? "prod" : environment.trim();
		overrides = overrides == null ? Map.of() : Map.copyOf(overrides);
		roleEntitlements = roleEntitlements == null ? Map.of() : Map.copyOf(roleEntitlements);
		tenantEntitlements = tenantEntitlements == null ? Map.of() : Map.copyOf(tenantEntitlements);
	}
}
