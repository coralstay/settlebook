// ---
// title: settlebook-api/security/domain/SecuritySettings
// description: 'JWT·웹훅·쿠키 보안 설정 읽기를 Spring @ConfigurationProperties로부터 분리하는 순수 도메인 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2027-01-01'
// ---
// [왜] security.application 서비스가 Spring Boot @ConfigurationProperties 바인딩 객체(security.infra.config)에
//   직접 결합하지 않도록 읽기 전용 설정 접근 계약을 security.domain에 정의한다.
// [동작] JWT 발급자·토큰 만료 시간, 리프레시 쿠키 이름·보안 속성을 조회하는 인터페이스를 선언한다.
// [확인] M2SecurityAndRulesIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 프로퍼티 바인딩과 키 회전 PEM·AES 키 설정은 security.infra.config.SecurityProperties가 담당한다.

package com.settlebook.api.security.domain;

import java.time.Duration;

public interface SecuritySettings {

	String jwtIssuer();

	Duration accessTokenTtl();

	Duration refreshTokenTtl();

	String refreshCookieName();

	boolean refreshCookieSecure();

	String refreshCookieSameSite();

	Duration webhookMaxClockSkew();

	default Duration webhookHmacRotationGraceWindow() {
		return Duration.ZERO;
	}
}
