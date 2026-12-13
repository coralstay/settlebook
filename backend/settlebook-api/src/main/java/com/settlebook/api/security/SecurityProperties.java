// ---
// title: settlebook-api/security/SecurityProperties
// description: 'JWT·웹훅 허용 시각 오차·리프레시 쿠키 보안 설정을 바인딩하는 타입 안전 프로퍼티 레코드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 인증 토큰 수명, PEM 키, 웹훅 재전송 허용 창, 쿠키 보안 속성을 여러 클래스에 문자열로 흩뿌리지 않고
//   settlebook.security 네임스페이스 아래 안전한 기본값과 함께 단일 불변 객체로 관리해야 했다.
// [동작] 입력: application.yml·환경 변수의 settlebook.security.* 속성 → 처리: 레코드 컴팩트 생성자에서
//   null·공백 항목을 안전한 기본값(액세스 15분, 리프레시 7일, 웹훅 오차 5분, SameSite=Strict)으로 보정 →
//   출력: 불변 SecurityProperties 스프링 설정 빈.
// [확인] M2SecurityAndRulesIntegrationTest · SettlebookApiApplicationTests(./gradlew check, 2026-12-13).
// [한계] 음수·0 Duration이나 잘못된 SameSite 문자열에 대한 Bean Validation 검증은 두지 않았으며,
//   운영 배포 시 cookie.secure=true 및 PEM 키 주입은 외부 환경 설정에 의존한다.

package com.settlebook.api.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "settlebook.security")
public record SecurityProperties(
	JwtProperties jwt,
	WebhookProperties webhook,
	CookieProperties cookie
) {
	public SecurityProperties {
		if (jwt == null) {
			jwt = new JwtProperties("settlebook-settlement-api", Duration.ofMinutes(15), Duration.ofDays(7), null, null);
		}
		if (webhook == null) {
			webhook = new WebhookProperties(Duration.ofMinutes(5));
		}
		if (cookie == null) {
			cookie = new CookieProperties("settlebook_refresh_token", false, "Strict");
		}
	}

	public record JwtProperties(
		String issuer,
		Duration accessTokenTtl,
		Duration refreshTokenTtl,
		String publicKeyPem,
		String privateKeyPem
	) {
		public JwtProperties {
			if (issuer == null || issuer.isBlank()) {
				issuer = "settlebook-settlement-api";
			}
			if (accessTokenTtl == null) {
				accessTokenTtl = Duration.ofMinutes(15);
			}
			if (refreshTokenTtl == null) {
				refreshTokenTtl = Duration.ofDays(7);
			}
		}
	}

	public record WebhookProperties(Duration maxClockSkew) {
		public WebhookProperties {
			if (maxClockSkew == null) {
				maxClockSkew = Duration.ofMinutes(5);
			}
		}
	}

	public record CookieProperties(String refreshCookieName, boolean secure, String sameSite) {
		public CookieProperties {
			if (refreshCookieName == null || refreshCookieName.isBlank()) {
				refreshCookieName = "settlebook_refresh_token";
			}
			if (sameSite == null || sameSite.isBlank()) {
				sameSite = "Strict";
			}
		}
	}
}
