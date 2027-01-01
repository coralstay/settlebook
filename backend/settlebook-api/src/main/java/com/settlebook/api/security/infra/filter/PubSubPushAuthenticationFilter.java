// ---
// title: settlebook-api/security/infra/filter/PubSubPushAuthenticationFilter
// description: 'Google Cloud Pub/Sub 푸시 구독 엔드포인트(/internal/pubsub/**)의 OIDC JWT 또는 공유 토큰을 상수 시간 검증하는 보안 필터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-01'
// ---
// [왜] Cloud Run 서버리스(min=0) 환경에서 Pub/Sub 푸시 구독이 settlebook-api의 내부 수신 엔드포인트를 호출할 때,
//   미인증 호출을 기본 차단(Fail-Closed)하고 Google 서명 OIDC JWT 또는 로컬 전용 상수 시간 공유 토큰만 ROLE_PUBSUB_PUSH로 인증해야 한다.
// [동작] authMode=disabled면 항상 401을 반환하고, shared_token이면 X-Settlebook-PubSub-Token 헤더를 상수 시간 비교하며,
//   google_oidc면 Bearer JWT의 서명·발급자(accounts.google.com)·대상(audience)·검증된 서비스 계정 이메일을 대조해 ROLE_PUBSUB_PUSH를 부여한다.
// [확인] OutageResilienceAndPubSubRawBufferIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] google_oidc 모드의 실시간 JWKS 공개키 조회는 Google OAuth2 JWKS 엔드포인트 도달 가능성을 전제한다.

package com.settlebook.api.security.infra.filter;

import com.settlebook.api.kernel.LogSanitizer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.filter.OncePerRequestFilter;

@Slf4j
public class PubSubPushAuthenticationFilter extends OncePerRequestFilter {

	public static final String HEADER_SHARED_TOKEN = "X-Settlebook-PubSub-Token";
	private static final Set<String> GOOGLE_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

	private final String authMode;
	private final String sharedVerificationToken;
	private final String expectedServiceAccountEmail;
	private final String expectedAudience;
	private final @Nullable JwtDecoder oidcJwtDecoder;

	public PubSubPushAuthenticationFilter(
		String authMode,
		String sharedVerificationToken,
		String expectedServiceAccountEmail,
		String expectedAudience,
		String googleJwksUri
	) {
		this(
			authMode,
			sharedVerificationToken,
			expectedServiceAccountEmail,
			expectedAudience,
			createDecoderIfOidc(authMode, googleJwksUri)
		);
	}

	public PubSubPushAuthenticationFilter(
		String authMode,
		String sharedVerificationToken,
		String expectedServiceAccountEmail,
		String expectedAudience,
		@Nullable JwtDecoder oidcJwtDecoder
	) {
		this.authMode = authMode != null ? authMode.trim().toLowerCase(Locale.ROOT) : "disabled";
		this.sharedVerificationToken = sharedVerificationToken != null ? sharedVerificationToken.trim() : "";
		this.expectedServiceAccountEmail = expectedServiceAccountEmail != null ? expectedServiceAccountEmail.trim() : "";
		this.expectedAudience = expectedAudience != null ? expectedAudience.trim() : "";
		this.oidcJwtDecoder = oidcJwtDecoder;
	}

	@Override
	protected void doFilterInternal(
		HttpServletRequest request,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		String authenticatedPrincipal = authenticateRequest(request);
		if (authenticatedPrincipal == null) {
			writeUnauthorizedProblem(response);
			return;
		}
		var authentication = new UsernamePasswordAuthenticationToken(
			authenticatedPrincipal,
			null,
			List.of(new SimpleGrantedAuthority("ROLE_PUBSUB_PUSH"))
		);
		SecurityContextHolder.getContext().setAuthentication(authentication);
		filterChain.doFilter(request, response);
	}

	private @Nullable String authenticateRequest(HttpServletRequest request) {
		if ("shared_token".equals(authMode)) {
			return verifySharedToken(request);
		}
		if ("google_oidc".equals(authMode)) {
			return verifyGoogleOidcToken(request);
		}
		return null;
	}

	private @Nullable String verifySharedToken(HttpServletRequest request) {
		if (sharedVerificationToken.isBlank()) {
			return null;
		}
		String providedToken = request.getHeader(HEADER_SHARED_TOKEN);
		if (providedToken == null || providedToken.isBlank()) {
			return null;
		}
		boolean matches = MessageDigest.isEqual(
			sharedVerificationToken.getBytes(StandardCharsets.UTF_8),
			providedToken.trim().getBytes(StandardCharsets.UTF_8)
		);
		return matches ? "pubsub-push-shared-token" : null;
	}

	private @Nullable String verifyGoogleOidcToken(HttpServletRequest request) {
		if (oidcJwtDecoder == null || expectedServiceAccountEmail.isBlank() || expectedAudience.isBlank()) {
			return null;
		}
		String bearerToken = extractBearerToken(request.getHeader(HttpHeaders.AUTHORIZATION));
		if (bearerToken == null) {
			return null;
		}
		try {
			Jwt decodedJwt = oidcJwtDecoder.decode(bearerToken);
			return validateOidcClaims(decodedJwt) ? expectedServiceAccountEmail : null;
		} catch (JwtException jwtException) {
			log.warn("Rejected Pub/Sub push OIDC JWT: {}", LogSanitizer.sanitize(jwtException.getMessage()));
			return null;
		}
	}

	private boolean validateOidcClaims(Jwt decodedJwt) {
		String issuer = decodedJwt.getClaimAsString("iss");
		boolean issuerValid = issuer != null && GOOGLE_ISSUERS.contains(issuer);
		Boolean emailVerified = decodedJwt.getClaim("email_verified");
		String email = decodedJwt.getClaimAsString("email");
		boolean emailMatches = Boolean.TRUE.equals(emailVerified) && expectedServiceAccountEmail.equalsIgnoreCase(email);
		if (!issuerValid || !emailMatches || expectedAudience.isBlank()) {
			return false;
		}
		List<String> audiences = decodedJwt.getAudience();
		return audiences != null && audiences.contains(expectedAudience);
	}

	private static @Nullable String extractBearerToken(@Nullable String authorizationHeader) {
		if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
			return null;
		}
		String candidateToken = authorizationHeader.substring(7).trim();
		return candidateToken.isBlank() ? null : candidateToken;
	}

	private static @Nullable JwtDecoder createDecoderIfOidc(String authMode, String googleJwksUri) {
		if (authMode == null || !"google_oidc".equalsIgnoreCase(authMode.trim())) {
			return null;
		}
		String effectiveUri = googleJwksUri != null && !googleJwksUri.isBlank()
			? googleJwksUri.trim()
			: "https://www.googleapis.com/oauth2/v3/certs";
		return NimbusJwtDecoder.withJwkSetUri(effectiveUri).build();
	}

	private static void writeUnauthorizedProblem(HttpServletResponse response) throws IOException {
		response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.getWriter().write(
			"{\"title\":\"Unauthorized Pub/Sub Push\",\"status\":401,\"detail\":\"Pub/Sub push authentication failed\"}"
		);
	}
}
