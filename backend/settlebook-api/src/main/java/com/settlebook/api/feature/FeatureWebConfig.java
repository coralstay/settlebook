// ---
// title: settlebook-api/feature/FeatureWebConfig
// description: 'FeatureProperties 바인딩 활성화 및 /api/** 경로에 FeatureGuardInterceptor를 등록하는 웹 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] feature 모듈 내부에서 프로퍼티 바인딩과 인터셉터 등록을 자립적으로 처리해 config 패키지와의 순환 의존을 방지한다.
// [동작] @EnableConfigurationProperties(FeatureProperties.class)와 WebMvcConfigurer.addInterceptors()를 구성한다.
// [확인] ArchitectureBoundaryTest(무순환 규칙) 및 Spring Boot 통합 테스트로 검증한다.
// [한계] 정적 자원이나 /actuator 경로에는 개입하지 않고 /api/** 경로만 가로챈다.

package com.settlebook.api.feature;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableConfigurationProperties(FeatureProperties.class)
public class FeatureWebConfig implements WebMvcConfigurer {

	private final FeatureGuardInterceptor featureGuardInterceptor;

	public FeatureWebConfig(FeatureGuardInterceptor featureGuardInterceptor) {
		this.featureGuardInterceptor = featureGuardInterceptor;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(featureGuardInterceptor).addPathPatterns("/api/**");
	}
}
