// ---
// title: settlebook-api/security/api/AuthController
// description: '로그인·토큰 갱신·로그아웃·자가 비밀번호 변경·TOTP 2차 인증·다중 디바이스 세션 제어 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 웹 콘솔이 HttpOnly 리프레시 쿠키로 단기 RS256 액세스 토큰을 안전하게 회전하면서, 사용자가 직접
//   비밀번호 변경, RFC 6238 TOTP 2차 인증 등록·해제, 다중 디바이스 활성 세션 조회·개별/전체 로그아웃을 수행할
//   인증 REST API 경계가 필요하다.
// [동작] 공개 경로(/login, /refresh, /logout)는 AuthService에, 인증 보호 자가 보안 경로(/me, /change-password,
//   /mfa/totp/*, /sessions, /logout-all)는 AccountSecurityService에 위임하고 모든 응답에 Cache-Control: no-store, private 헤더를 강제한다.
// [확인] M2SecurityAndRulesIntegrationTest, ComplianceHardeningIntegrationTest, DtoContractGuardTest,
//   OpenApiContractSnapshotTest 및 ArchitectureBoundaryTest(./gradlew check)로 검증한다.
// [한계] 로그인 IP 속도 제한은 앞단 ApiRateLimitFilter가 담당하며, 본 컨트롤러는 요청 메타데이터 추출과
//   HttpOnly 쿠키 속성에 집중한다.

package com.settlebook.api.security.api;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.security.application.AccountSecurityService;
import com.settlebook.api.security.application.AuthService;
import com.settlebook.api.security.application.SecurityProperties;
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
import java.util.List;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

	public static final String VISITOR_HEADER = "X-Settlebook-Visitor";
	private static final java.util.regex.Pattern SAFE_VISITOR_ID_PATTERN =
		java.util.regex.Pattern.compile("^[A-Za-z0-9._-]{4,64}$");

	private final AuthService authService;
	private final AccountSecurityService accountSecurityService;
	private final SecurityProperties securityProperties;
	private final Clock clock;

	@PostMapping("/login")
	public ResponseEntity<AuthResponse> login(
		@Valid @RequestBody LoginRequest request,
		@org.springframework.web.bind.annotation.RequestHeader(name = VISITOR_HEADER, required = false) @Nullable String rawVisitorHeader,
		HttpServletRequest servletRequest
	) {
		AuthService.AuthTokens tokens = authService.login(
			request.email(),
			request.password(),
			request.totpCode(),
			request.backupCode(),
			extractClientIp(servletRequest),
			extractUserAgentSummary(servletRequest),
			sanitizeVisitorHeader(rawVisitorHeader)
		);
		return buildAuthResponse(tokens);
	}

	private static @Nullable String sanitizeVisitorHeader(@Nullable String rawVisitorHeader) {
		if (rawVisitorHeader == null) {
			return null;
		}
		String trimmedVisitorId = rawVisitorHeader.trim();
		return SAFE_VISITOR_ID_PATTERN.matcher(trimmedVisitorId).matches() ? trimmedVisitorId : null;
	}

	@PostMapping("/refresh")
	public ResponseEntity<AuthResponse> refresh(HttpServletRequest request) {
		String rawRefresh = extractRefreshCookie(request);
		AuthService.AuthTokens tokens = authService.refresh(
			rawRefresh,
			extractClientIp(request),
			extractUserAgentSummary(request)
		);
		return buildAuthResponse(tokens);
	}

	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public ResponseEntity<Void> logout(HttpServletRequest request) {
		String rawRefresh = extractRefreshCookie(request);
		authService.logout(rawRefresh);
		return noContentClearingCookie();
	}

	@GetMapping("/me")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<AuthService.AccountSecurityProfileView> getSecurityProfile(Authentication authentication) {
		UUID userId = requireAuthenticatedUserId(authentication);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(accountSecurityService.getSecurityProfile(userId));
	}

	@PostMapping("/change-password")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<AuthResponse> changePassword(
		@Valid @RequestBody ChangePasswordRequest request,
		Authentication authentication,
		HttpServletRequest servletRequest
	) {
		UUID userId = requireAuthenticatedUserId(authentication);
		AuthService.AuthTokens freshTokens = accountSecurityService.changePassword(
			userId,
			request.currentPassword(),
			request.newPassword(),
			extractClientIp(servletRequest),
			extractUserAgentSummary(servletRequest)
		);
		return buildAuthResponse(freshTokens);
	}

	@PostMapping("/mfa/totp/setup")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<AuthService.TotpSetupView> beginTotpSetup(Authentication authentication) {
		UUID userId = requireAuthenticatedUserId(authentication);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(accountSecurityService.beginTotpSetup(userId));
	}

	@PostMapping("/mfa/totp/verify")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<AuthService.TotpActivationView> confirmTotpSetup(
		@Valid @RequestBody VerifyTotpRequest request,
		Authentication authentication
	) {
		UUID userId = requireAuthenticatedUserId(authentication);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(accountSecurityService.confirmTotpSetup(userId, request.totpCode()));
	}

	@PostMapping("/mfa/totp/disable")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<Void> disableTotp(
		@Valid @RequestBody DisableTotpRequest request,
		Authentication authentication
	) {
		UUID userId = requireAuthenticatedUserId(authentication);
		accountSecurityService.disableTotp(userId, request.currentPassword(), request.totpCode(), request.backupCode());
		return ResponseEntity.noContent()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.build();
	}

	@GetMapping("/sessions")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<List<AuthService.ActiveSessionView>> listActiveSessions(
		Authentication authentication,
		HttpServletRequest servletRequest
	) {
		UUID userId = requireAuthenticatedUserId(authentication);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(accountSecurityService.listActiveSessions(userId, extractRefreshCookie(servletRequest)));
	}

	@DeleteMapping("/sessions/{familyId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<Void> revokeSession(
		@PathVariable("familyId") UUID familyId,
		Authentication authentication,
		HttpServletRequest servletRequest
	) {
		UUID userId = requireAuthenticatedUserId(authentication);
		boolean revokedCurrent = accountSecurityService.revokeSessionFamily(userId, familyId, extractRefreshCookie(servletRequest));
		if (revokedCurrent) {
			return noContentClearingCookie();
		}
		return ResponseEntity.noContent()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.build();
	}

	@PostMapping("/logout-all")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<LogoutAllSessionsResponse> logoutAllSessions(Authentication authentication) {
		UUID userId = requireAuthenticatedUserId(authentication);
		int revokedCount = accountSecurityService.logoutAllSessions(userId);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.PRAGMA, "no-cache")
			.header(HttpHeaders.SET_COOKIE, buildClearedCookie().toString())
			.body(new LogoutAllSessionsResponse(revokedCount));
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
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.PRAGMA, "no-cache")
			.header(HttpHeaders.SET_COOKIE, refreshCookie.toString())
			.body(body);
	}

	private ResponseEntity<Void> noContentClearingCookie() {
		return ResponseEntity.noContent()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.PRAGMA, "no-cache")
			.header(HttpHeaders.SET_COOKIE, buildClearedCookie().toString())
			.build();
	}

	private ResponseCookie buildClearedCookie() {
		return ResponseCookie.from(securityProperties.cookie().refreshCookieName(), "")
			.httpOnly(true)
			.secure(securityProperties.cookie().secure())
			.sameSite(securityProperties.cookie().sameSite())
			.path("/api/v1/auth")
			.maxAge(0)
			.build();
	}

	private UUID requireAuthenticatedUserId(Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			return UUID.fromString(jwtAuth.getToken().getSubject());
		}
		throw new IllegalStateException("Authenticated JWT principal with user subject is required");
	}

	private @Nullable String extractRefreshCookie(HttpServletRequest request) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			return null;
		}
		String cookieName = securityProperties.cookie().refreshCookieName();
		return Arrays.stream(cookies)
			.filter(cookie -> cookieName.equals(cookie.getName()))
			.map(Cookie::getValue)
			.findFirst()
			.orElse(null);
	}

	private static @Nullable String extractClientIp(HttpServletRequest request) {
		String remoteAddr = request.getRemoteAddr();
		return (remoteAddr == null || remoteAddr.isBlank()) ? null : remoteAddr.trim();
	}

	private static @Nullable String extractUserAgentSummary(HttpServletRequest request) {
		String ua = request.getHeader(HttpHeaders.USER_AGENT);
		if (ua == null || ua.isBlank()) {
			return null;
		}
		String clean = ua.replace('\r', ' ').replace('\n', ' ').trim();
		return clean.length() <= 128 ? clean : clean.substring(0, 128);
	}

	public record LoginRequest(
		@NonNull @NotBlank @Email @Size(max = 254) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email,
		@NonNull @NotBlank @Size(max = 128) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String password,
		@Nullable @Size(max = 16) @Schema(nullable = true) String totpCode,
		@Nullable @Size(max = 32) @Schema(nullable = true) String backupCode
	) {
		public LoginRequest(String email, String password) {
			this(email, password, null, null);
		}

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
			return "LoginRequest[email=" + email + ", password=[REDACTED], totpCode=[REDACTED], backupCode=[REDACTED]]";
		}
	}

	public record ChangePasswordRequest(
		@NonNull @NotBlank @Size(max = 128) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currentPassword,
		@NonNull @NotBlank @Size(max = 128) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String newPassword
	) {
		public ChangePasswordRequest {
			ContractGuards.requireNonBlank(currentPassword, "currentPassword");
			ContractGuards.requireNonBlank(newPassword, "newPassword");
		}

		@Override
		public String toString() {
			return "ChangePasswordRequest[currentPassword=[REDACTED], newPassword=[REDACTED]]";
		}
	}

	public record VerifyTotpRequest(
		@NonNull @NotBlank @Size(max = 16) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String totpCode
	) {
		public VerifyTotpRequest {
			ContractGuards.requireNonBlank(totpCode, "totpCode");
		}

		@Override
		public String toString() {
			return "VerifyTotpRequest[totpCode=[REDACTED]]";
		}
	}

	public record DisableTotpRequest(
		@NonNull @NotBlank @Size(max = 128) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currentPassword,
		@Nullable @Size(max = 16) @Schema(nullable = true) String totpCode,
		@Nullable @Size(max = 32) @Schema(nullable = true) String backupCode
	) {
		public DisableTotpRequest {
			ContractGuards.requireNonBlank(currentPassword, "currentPassword");
		}

		@Override
		public String toString() {
			return "DisableTotpRequest[currentPassword=[REDACTED], totpCode=[REDACTED], backupCode=[REDACTED]]";
		}
	}

	public record LogoutAllSessionsResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int revokedSessionCount
	) {
		public LogoutAllSessionsResponse {
			ContractGuards.requireNonNegative(revokedSessionCount, "revokedSessionCount");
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
