// ---
// title: settlebook-api/security/infra/filter/JwtTenantContextFilter
// description: '검증된 JWT의 사용자·역할·세션 패밀리·비밀번호 세대·테넌트 활성 상태를 실시간 검증하고 tenant_id를 TenantContext에 반영하는 보안 필터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 서명만 유효한 RS256 JWT를 그대로 통과시키면 비활성화·권한 강등·비밀번호 변경·로그아웃·테넌트 오프보딩
//   직후 최대 15분간 탈취·회수 토큰이 악용될 수 있고, 요청 종료 시 TenantContext 정리가 누락되면 테넌트 격리가 무너진다.
// [동작] JwtAuthenticationToken의 subject·role·tenant_id·sid·pwd_ver 클레임을 파싱하고 AccessTokenPrincipalVerifier로
//   실시간 활성 상태를 검증한다. 회수·불일치 시 401(no-store), DB 풀 포화 시 503(Retry-After: 2)을 반환하고,
//   유효한 경우에만 TenantContext.set 후 하위 체인을 실행하며 finally 블록에서 반드시 TenantContext.clear를 호출한다.
// [확인] M2SecurityAndRulesIntegrationTest, SecurityAndFinancialHardeningCycle2IntegrationTest,
//   ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 시스템 관리자(SUPER_ADMIN, tenant_id 미보유 토큰)의 테넌트 스코프 미설정 동작은 하위 서비스·RLS에 위임한다.

package com.settlebook.api.security.infra.filter;

import com.settlebook.api.kernel.DatabaseSaturationDetector;
import com.settlebook.api.kernel.LogSanitizer;
import com.settlebook.api.security.application.AccessTokenPrincipalVerifier;
import com.settlebook.api.tenancy.domain.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Verifies live principal/session revocation status for RS256 JWTs and mirrors tenant_id into TenantContext.
 */
@Slf4j
public class JwtTenantContextFilter extends OncePerRequestFilter {

	private final AccessTokenPrincipalVerifier principalVerifier;
	private final MeterRegistry meterRegistry;

	public JwtTenantContextFilter(
		AccessTokenPrincipalVerifier principalVerifier,
		@Nullable MeterRegistry meterRegistry
	) {
		this.principalVerifier = principalVerifier;
		this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
	}

	@Override
	protected void doFilterInternal(
		HttpServletRequest request,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
			ParsedTokenClaims claims = parseTokenClaims(jwtAuthentication.getToken(), response);
			if (claims == null) {
				return;
			}
			if (!verifyLivePrincipalOrReject(claims, request, response)) {
				return;
			}
			if (claims.tenantId() != null) {
				TenantContext.set(claims.tenantId());
			}
		}
		try {
			filterChain.doFilter(request, response);
		} finally {
			TenantContext.clear();
		}
	}

	private @Nullable ParsedTokenClaims parseTokenClaims(Jwt jwt, HttpServletResponse response) throws IOException {
		try {
			UUID userId = UUID.fromString(jwt.getSubject());
			UUID tenantId = parseOptionalUuid(jwt.getClaimAsString("tenant_id"));
			UUID sessionFamilyId = parseOptionalUuid(jwt.getClaimAsString("sid"));
			String role = jwt.getClaimAsString("role");
			Long passwordVersionMillis = parseOptionalLong(jwt.getClaim("pwd_ver"));
			return new ParsedTokenClaims(userId, tenantId, sessionFamilyId, role, passwordVersionMillis);
		} catch (IllegalArgumentException parseException) {
			rejectUnauthorized(response, "malformed_claims", "Access token claims are invalid");
			return null;
		}
	}

	private boolean verifyLivePrincipalOrReject(
		ParsedTokenClaims claims,
		HttpServletRequest request,
		HttpServletResponse response
	) throws IOException {
		boolean bypassCache = shouldBypassPrincipalCache(request);
		AccessTokenPrincipalVerifier.VerificationResult verification;
		try {
			verification = principalVerifier.verifyActivePrincipal(
				claims.userId(),
				claims.tenantId(),
				claims.sessionFamilyId(),
				claims.role(),
				claims.passwordVersionMillis(),
				bypassCache
			);
		} catch (RuntimeException lookupException) {
			if (DatabaseSaturationDetector.isDatabaseSaturation(lookupException)) {
				SecurityContextHolder.clearContext();
				meterRegistry.counter("settlebook.api.shed.total", "reason", "db_saturation_503").increment();
				log.warn("Shedding JWT verification during database saturation path={}",
					LogSanitizer.sanitize(request.getRequestURI()));
				response.setHeader(HttpHeaders.RETRY_AFTER, "2");
				writeProblem(
					response,
					HttpServletResponse.SC_SERVICE_UNAVAILABLE,
					"Service Temporarily Unavailable",
					"Database temporarily busy; please retry shortly"
				);
				return false;
			}
			throw lookupException;
		}
		if (!verification.active()) {
			String reason = verification.rejectionReason() != null ? verification.rejectionReason() : "revoked";
			log.warn("Rejected revoked/stale JWT userId={} reason={} path={}",
				claims.userId(), LogSanitizer.sanitize(reason), LogSanitizer.sanitize(request.getRequestURI()));
			rejectUnauthorized(response, reason, "Access token is no longer active");
			return false;
		}
		return true;
	}

	private void rejectUnauthorized(HttpServletResponse response, String reason, String detail) throws IOException {
		SecurityContextHolder.clearContext();
		meterRegistry.counter("settlebook.auth.token_revoked.total", "reason", reason).increment();
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store, private");
		response.setHeader(HttpHeaders.PRAGMA, "no-cache");
		writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized", detail);
	}

	private static boolean shouldBypassPrincipalCache(HttpServletRequest request) {
		String method = request.getMethod();
		if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
			return true;
		}
		String normalizedPath = SecurityRequestPathNormalizer.normalizeApplicationPath(request);
		return !normalizedPath.isEmpty() && isHighSensitivityReadPath(normalizedPath);
	}

	private static boolean isHighSensitivityReadPath(String path) {
		if (path.startsWith("/api/v1/admin/") || path.equals("/api/v1/auth/me") || path.startsWith("/api/v1/auth/sessions")) {
			return true;
		}
		return path.endsWith(".csv")
			|| path.startsWith("/v3/api-docs")
			|| path.startsWith("/swagger-ui");
	}

	private static @Nullable UUID parseOptionalUuid(@Nullable String rawUuid) {
		if (rawUuid == null || rawUuid.isBlank()) {
			return null;
		}
		return UUID.fromString(rawUuid.trim());
	}

	private static @Nullable Long parseOptionalLong(@Nullable Object rawValue) {
		if (rawValue instanceof Number numericValue) {
			return numericValue.longValue();
		}
		if (rawValue instanceof String stringValue && !stringValue.isBlank()) {
			return Long.parseLong(stringValue.trim());
		}
		return null;
	}

	private static void writeProblem(HttpServletResponse response, int status, String title, String detail)
		throws IOException {
		response.setStatus(status);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		String body = """
			{"title":"%s","status":%d,"detail":"%s"}
			""".formatted(title.replace("\"", "\\\""), status, detail.replace("\"", "\\\""));
		response.getWriter().write(body);
	}

	private record ParsedTokenClaims(
		UUID userId,
		@Nullable UUID tenantId,
		@Nullable UUID sessionFamilyId,
		@Nullable String role,
		@Nullable Long passwordVersionMillis
	) {
	}
}
