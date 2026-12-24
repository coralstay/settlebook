// ---
// title: settlebook-api/feature/domain/RequiresFeature
// description: '컨트롤러 또는 엔드포인트 메서드에 특정 기능 권한을 선언적으로 강제하는 애노테이션'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] 신규 백엔드 엔드포인트마다 수동 if 분기를 중복 작성하지 않고 애노테이션 1줄로 기능 차단을 강제한다.
// [동작] FeatureGuardInterceptor가 핸들러 메서드·클래스의 @RequiresFeature를 읽어 실행 전 FeatureFlagService로 검증한다.
// [확인] FeatureFlagServiceTest 슬라이스 테스트 및 ArchitectureBoundaryTest로 검증한다.
// [한계] Spring MVC 핸들러 경로(/api/**) 요청에만 적용되며 스케줄러·비동기 워커는 FeatureFlagService.isEnabled를 직접 호출한다.

package com.settlebook.api.feature.domain;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresFeature {
	FeatureKey value();
}
