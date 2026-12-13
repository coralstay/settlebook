package com.settlebook.api.security;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.tenancy.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates external delivery platform callbacks on /webhooks/{platform}/** using
 * per-tenant HMAC-SHA256 signatures and a bounded timestamp replay window.
 */
public class WebhookSignatureVerificationFilter extends OncePerRequestFilter {

	private final TenantRepository tenantRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final SecurityProperties securityProperties;
	private final Clock clock;

	public WebhookSignatureVerificationFilter(
		TenantRepository tenantRepository,
		TenantWebhookSecretRepository secretRepository,
		SecurityProperties securityProperties
	) {
		this.tenantRepository = tenantRepository;
		this.secretRepository = secretRepository;
		this.securityProperties = securityProperties;
		this.clock = Clock.systemUTC();
	}

	@Override
	protected void doFilterInternal(
		HttpServletRequest request,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		String platformCode = extractPlatformCode(request.getRequestURI());
		String tenantCode = request.getHeader(WebhookHmacSigner.HEADER_TENANT_CODE);
		String timestampHeader = request.getHeader(WebhookHmacSigner.HEADER_TIMESTAMP);
		String signatureHeader = request.getHeader(WebhookHmacSigner.HEADER_SIGNATURE);

		if (platformCode == null || isBlank(tenantCode) || isBlank(timestampHeader) || isBlank(signatureHeader)) {
			writeUnauthorized(response, "Missing required webhook authentication headers");
			return;
		}

		long timestampSeconds;
		try {
			timestampSeconds = Long.parseLong(timestampHeader.trim());
		} catch (NumberFormatException e) {
			writeUnauthorized(response, "Invalid webhook timestamp header");
			return;
		}

		Duration skew = Duration.between(Instant.ofEpochSecond(timestampSeconds), clock.instant()).abs();
		if (skew.compareTo(securityProperties.webhook().maxClockSkew()) > 0) {
			writeUnauthorized(response, "Webhook timestamp outside allowed replay window");
			return;
		}

		Optional<TenantEntity> tenantOpt = tenantRepository.findByCode(tenantCode.trim())
			.filter(t -> "ACTIVE".equals(t.getStatus()));
		if (tenantOpt.isEmpty()) {
			writeUnauthorized(response, "Unknown or inactive tenant");
			return;
		}

		TenantEntity tenant = tenantOpt.get();
		Optional<TenantWebhookSecretEntity> secretOpt =
			secretRepository.findByTenantIdAndPlatformCodeAndActiveTrue(tenant.getId(), platformCode);
		if (secretOpt.isEmpty()) {
			writeUnauthorized(response, "Webhook secret not configured for platform");
			return;
		}

		CachedBodyHttpServletRequest wrappedRequest = new CachedBodyHttpServletRequest(request);
		boolean valid = WebhookHmacSigner.verify(
			secretOpt.get().getSecretKey(),
			timestampSeconds,
			wrappedRequest.getCachedBody(),
			signatureHeader.trim()
		);
		if (!valid) {
			writeUnauthorized(response, "Invalid webhook HMAC signature");
			return;
		}

		var principal = new WebhookAuthenticationToken.WebhookPrincipal(tenant.getId(), tenant.getCode(), platformCode);
		SecurityContextHolder.getContext().setAuthentication(new WebhookAuthenticationToken(principal));
		TenantContext.set(tenant.getId());
		try {
			filterChain.doFilter(wrappedRequest, response);
		} finally {
			TenantContext.clear();
		}
	}

	private static String extractPlatformCode(String uri) {
		// Expected path: /webhooks/{platform}/...
		String[] segments = uri.split("/");
		if (segments.length < 3 || !"webhooks".equals(segments[1]) || segments[2].isBlank()) {
			return null;
		}
		return segments[2].toUpperCase();
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private static void writeUnauthorized(HttpServletResponse response, String detail) throws IOException {
		response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		String body = """
			{"title":"Unauthorized Webhook","status":401,"detail":"%s"}
			""".formatted(detail.replace("\"", "\\\""));
		response.getWriter().write(body);
	}
}
