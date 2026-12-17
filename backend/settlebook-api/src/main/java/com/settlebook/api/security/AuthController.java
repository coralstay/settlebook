// ---
// title: settlebook-api/security/AuthController
// description: '로그인·토큰 갱신·로그아웃 HTTP 엔드포인트와 HttpOnly 리프레시 쿠키 관리 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] 웹 콘솔이 JavaScript에서 접근 불가능한 HttpOnly 쿠키로 리프레시 토큰을 안전하게 보관하면서
//   단기 수명 RS256 액세스 토큰을 발급·회전·폐기할 인증 REST API 경계가 필요했다.
// [동작] 입력: /api/v1/auth/{login,refresh,logout} HTTP 요청(자격 증명 JSON 또는 리프레시 쿠키) →
//   처리: AuthService에 인증·회전·패밀리 폐기를 위임하고 쿠키 경로(/api/v1/auth)·HttpOnly·SameSite·Secure 속성을 조합 →
//   출력: 200 OK + AuthResponse(Set-Cookie 갱신) 또는 로그아웃 시 204 No Content(Max-Age=0 쿠키 삭제).
// [확인] M2SecurityAndRulesIntegrationTest · M3EndToEndPipelineIntegrationTest ·
//   M3HardeningAndEdgeCaseTest · M4ReconciliationAndQueryOptimizationTest · DtoContractGuardTest ·
//   OpenApiContractSnapshotTest · ArchitectureBoundaryTest(./gradlew check, 2026-12-17).
// [한계] /api/v1/auth/logout 경로 자체의 쿠키 만료(Max-Age=0) 동작은 별도 통합 테스트로 검증하지 않았으며,
//   다중 디바이스 세션 선택 로그아웃이나 로그인 속도 제한(Rate Limiting)은 포함하지 않는다.

package com.settlebook.api.security;

import com.settlebook.api.kernel.ContractGuards;
import io.swagger.v3.oas.annotations.media.Schema;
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
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

	private final AuthService authService;
	private final SecurityProperties securityProperties;
	private final Clock clock;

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
	@ResponseStatus(HttpStatus.NO_CONTENT)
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
		@NonNull @NotBlank @Email @Size(max = 254) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email,
		@NonNull @NotBlank @Size(max = 128) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String password
	) {
		public LoginRequest {
			ContractGuards.requireNonBlank(email, "email");
			ContractGuards.requireNonBlank(password, "password");
			if (email.length() > 254) {
				throw new IllegalArgumentException("email length must be <= 254");
			}
			if (password.length() > 128) {
				throw new IllegalArgumentException("password length must be <= 128");
			}
		}

		@Override
		public String toString() {
			return "LoginRequest[email=" + email + ", password=[REDACTED]]";
		}
	}

	public record AuthResponse(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accessToken,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"Bearer"}) String tokenType,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant expiresAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID userId,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"SUPER_ADMIN", "TENANT_ADMIN", "FINANCE_VIEWER"}
		) String role
	) {
		private static final Set<String> ALLOWED_TOKEN_TYPES = Set.of("Bearer");
		private static final Set<String> ALLOWED_ROLES = Set.of("SUPER_ADMIN", "TENANT_ADMIN", "FINANCE_VIEWER");

		public AuthResponse {
			ContractGuards.requireNonBlank(accessToken, "accessToken");
			ContractGuards.requireAllowed(tokenType, ALLOWED_TOKEN_TYPES, "tokenType");
			ContractGuards.requireNonBlank(email, "email");
			ContractGuards.requireAllowed(role, ALLOWED_ROLES, "role");
			if ("SUPER_ADMIN".equals(role) && tenantId != null) {
				throw new IllegalArgumentException("tenantId must be null for SUPER_ADMIN");
			}
			if (!"SUPER_ADMIN".equals(role) && tenantId == null) {
				throw new IllegalArgumentException("tenantId must not be null for role: " + role);
			}
		}

		@Override
		public String toString() {
			return "AuthResponse[accessToken=[REDACTED], tokenType=" + tokenType
				+ ", expiresAt=" + expiresAt
				+ ", userId=" + userId
				+ ", tenantId=" + tenantId
				+ ", email=" + email
				+ ", role=" + role + "]";
		}
	}
}
