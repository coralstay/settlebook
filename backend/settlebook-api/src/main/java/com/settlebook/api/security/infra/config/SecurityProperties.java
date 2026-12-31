// ---
// title: settlebook-api/security/infra/config/SecurityProperties
// description: 'JWT(다중 JWKS 키 회전 포함)·웹훅(허용 시각 오차·AES-256-GCM 봉투 암호화 키 회전)·리프레시 쿠키 보안 설정 프로퍼티 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 인증 토큰 수명, RS256 현재/이전 공개키(JWKS 회전), 웹훅 재전송 창 및 비밀 키 봉투 암호화 마스터 키,
//   쿠키 보안 속성을 단일 불변 객체(settlebook.security)로 관리해야 무중단 키 회전과 안전한 기본값을 보장한다.
// [동작] application.yaml·환경 변수의 settlebook.security.* 속성을 바인딩하고, null·공백 항목을 안전한 기본값
//   (액세스 15분, 리프레시 7일, 웹훅 오차 5분, 암호화 키 ID k1/k0, SameSite=Strict)으로 보정한다.
// [확인] JwtKeyConfigTest, WebhookSecretCipherTest, M2SecurityAndRulesIntegrationTest, WebMvcSliceTest로 검증한다.
// [한계] 운영 환경의 PEM·AES 마스터 키 주입과 cookie.secure=true 활성화는 외부 Secret Manager 및 환경 변수에 의존한다.

package com.settlebook.api.security.infra.config;

import com.settlebook.api.security.domain.SecuritySettings;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "settlebook.security")
public record SecurityProperties(
	JwtProperties jwt,
	WebhookProperties webhook,
	CookieProperties cookie
) implements SecuritySettings {

	@Override
	public String jwtIssuer() {
		return jwt.issuer();
	}

	@Override
	public Duration accessTokenTtl() {
		return jwt.accessTokenTtl();
	}

	@Override
	public Duration refreshTokenTtl() {
		return jwt.refreshTokenTtl();
	}

	@Override
	public String refreshCookieName() {
		return cookie.refreshCookieName();
	}

	@Override
	public boolean refreshCookieSecure() {
		return cookie.secure();
	}

	@Override
	public String refreshCookieSameSite() {
		return cookie.sameSite();
	}

	@Override
	public Duration webhookMaxClockSkew() {
		return webhook.maxClockSkew();
	}

	@Override
	public Duration webhookHmacRotationGraceWindow() {
		return webhook.hmacRotationGraceWindow();
	}
	public SecurityProperties {
		if (jwt == null) {
			jwt = new JwtProperties(
				"settlebook-settlement-api",
				Duration.ofMinutes(15),
				Duration.ofDays(7),
				null,
				null,
				null,
				null,
				null
			);
		}
		if (webhook == null) {
			webhook = new WebhookProperties(Duration.ofMinutes(5), null, "k1", null, "k0", Duration.ZERO);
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
		String privateKeyPem,
		String keyId,
		String previousPublicKeyPem,
		String previousKeyId
	) {
		@ConstructorBinding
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

		public JwtProperties(
			String issuer,
			Duration accessTokenTtl,
			Duration refreshTokenTtl,
			String publicKeyPem,
			String privateKeyPem
		) {
			this(issuer, accessTokenTtl, refreshTokenTtl, publicKeyPem, privateKeyPem, null, null, null);
		}
	}

	public record WebhookProperties(
		Duration maxClockSkew,
		String encryptionKeyBase64,
		String encryptionKeyId,
		String previousEncryptionKeyBase64,
		String previousEncryptionKeyId,
		Duration hmacRotationGraceWindow
	) {
		@ConstructorBinding
		public WebhookProperties {
			maxClockSkew = maxClockSkew != null ? maxClockSkew : Duration.ofMinutes(5);
			encryptionKeyId = defaultKeyId(encryptionKeyId, "k1");
			previousEncryptionKeyId = defaultKeyId(previousEncryptionKeyId, "k0");
			hmacRotationGraceWindow = defaultNonNegative(hmacRotationGraceWindow);
		}

		private static String defaultKeyId(String candidate, String fallback) {
			return (candidate == null || candidate.isBlank()) ? fallback : candidate;
		}

		private static Duration defaultNonNegative(Duration candidate) {
			return (candidate == null || candidate.isNegative()) ? Duration.ZERO : candidate;
		}

		public WebhookProperties(
			Duration maxClockSkew,
			String encryptionKeyBase64,
			String encryptionKeyId,
			String previousEncryptionKeyBase64,
			String previousEncryptionKeyId
		) {
			this(
				maxClockSkew,
				encryptionKeyBase64,
				encryptionKeyId,
				previousEncryptionKeyBase64,
				previousEncryptionKeyId,
				Duration.ZERO
			);
		}

		public WebhookProperties(Duration maxClockSkew) {
			this(maxClockSkew, null, "k1", null, "k0", Duration.ZERO);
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
