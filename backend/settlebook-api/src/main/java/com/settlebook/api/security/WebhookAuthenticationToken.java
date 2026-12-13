package com.settlebook.api.security;

import java.util.List;
import java.util.UUID;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

public final class WebhookAuthenticationToken extends AbstractAuthenticationToken {

	private final WebhookPrincipal principal;

	public WebhookAuthenticationToken(WebhookPrincipal principal) {
		super(List.of(new SimpleGrantedAuthority("ROLE_WEBHOOK")));
		this.principal = principal;
		setAuthenticated(true);
	}

	@Override
	public Object getCredentials() {
		return "";
	}

	@Override
	public WebhookPrincipal getPrincipal() {
		return principal;
	}

	public record WebhookPrincipal(UUID tenantId, String tenantCode, String platformCode) {
	}
}
