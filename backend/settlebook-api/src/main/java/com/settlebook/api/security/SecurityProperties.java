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
