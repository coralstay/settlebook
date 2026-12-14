// ---
// title: settlebook-api/security/AuthController
// description: '로그인·토큰 갱신·로그아웃 HTTP 엔드포인트와 HttpOnly 리프레시 쿠키 관리 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 웹 콘솔이 JavaScript에서 접근 불가능한 HttpOnly 쿠키로 리프레시 토큰을 안전하게 보관하면서
//   단기 수명 RS256 액세스 토큰을 발급·회전·폐기할 인증 REST API 경계가 필요했다.
// [동작] 입력: /api/v1/auth/{login,refresh,logout} HTTP 요청(자격 증명 JSON 또는 리프레시 쿠키) →
//   처리: AuthService에 인증·회전·패밀리 폐기를 위임하고 쿠키 경로(/api/v1/auth)·HttpOnly·SameSite·Secure 속성을 조합 →
//   출력: 200 OK + AuthResponse(Set-Cookie 갱신) 또는 로그아웃 시 204 No Content(Max-Age=0 쿠키 삭제).
// [확인] M2SecurityAndRulesIntegrationTest · M3EndToEndPipelineIntegrationTest ·
//   M3HardeningAndEdgeCaseTest · M4ReconciliationAndQueryOptimizationTest · ArchitectureBoundaryTest(./gradlew check, 2026-12-13).
// [한계] /api/v1/auth/logout 경로 자체의 쿠키 만료(Max-Age=0) 동작은 별도 통합 테스트로 검증하지 않았으며,
//   다중 디바이스 세션 선택 로그아웃이나 로그인 속도 제한(Rate Limiting)은 포함하지 않는다.

package com.settlebook.api.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

	private final AuthService authService;
	private final SecurityProperties securityProperties;
	private final Clock clock;

	public AuthController(AuthService authService, SecurityProperties securityProperties, Clock clock) {
		this.authService = authService;
		this.securityProperties = securityProperties;
		this.clock = clock;
	}

	@PostMapping("/login")
	public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
		AuthService.AuthTokens tokens = authService.login(request.email(), request.password());
		return buildAuthResponse(tokens);
	}

	@PostMapping("/refresh")
	public ResponseEntity<AuthResponse> refresh(HttpServletRequest request) {
		String rawRefresh = extractRefreshCookie(request);
		AuthService.AuthTokens tokens = authService.refresh(rawRefresh);
		return buildAuthResponse(tokens);
	}

	@PostMapping("/logout")
	public ResponseEntity<Void> logout(HttpServletRequest request) {
		String rawRefresh = extractRefreshCookie(request);
		authService.logout(rawRefresh);
		ResponseCookie cleared = ResponseCookie.from(securityProperties.cookie().refreshCookieName(), "")
			.httpOnly(true)
			.secure(securityProperties.cookie().secure())
			.sameSite(securityProperties.cookie().sameSite())
			.path("/api/v1/auth")
			.maxAge(0)
			.build();
		return ResponseEntity.noContent()
			.header(HttpHeaders.SET_COOKIE, cleared.toString())
			.build();
	}

	private ResponseEntity<AuthResponse> buildAuthResponse(AuthService.AuthTokens tokens) {
		long maxAgeSeconds = Math.max(0, Duration.between(clock.instant(), tokens.refreshTokenExpiresAt()).toSeconds());
		ResponseCookie refreshCookie = ResponseCookie.from(
				securityProperties.cookie().refreshCookieName(),
				tokens.refreshToken()
			)
			.httpOnly(true)
			.secure(securityProperties.cookie().secure())
			.sameSite(securityProperties.cookie().sameSite())
			.path("/api/v1/auth")
			.maxAge(maxAgeSeconds)
			.build();

		AuthResponse body = new AuthResponse(
			tokens.accessToken(),
			"Bearer",
			tokens.accessTokenExpiresAt(),
			tokens.userId(),
			tokens.tenantId(),
			tokens.email(),
			tokens.role()
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.header(HttpHeaders.PRAGMA, "no-cache")
			.header(HttpHeaders.SET_COOKIE, refreshCookie.toString())
			.body(body);
	}

	private String extractRefreshCookie(HttpServletRequest request) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			return null;
		}
		String cookieName = securityProperties.cookie().refreshCookieName();
		return Arrays.stream(cookies)
			.filter(c -> cookieName.equals(c.getName()))
			.map(Cookie::getValue)
			.findFirst()
			.orElse(null);
	}

	public record LoginRequest(
		@NotBlank @Email @Size(max = 254) String email,
		@NotBlank @Size(max = 128) String password
	) {
	}

	public record AuthResponse(
		String accessToken,
		String tokenType,
		Instant expiresAt,
		UUID userId,
		UUID tenantId,
		String email,
		String role
	) {
	}
}
