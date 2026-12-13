package com.settlebook.api.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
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

	public AuthController(AuthService authService, SecurityProperties securityProperties) {
		this.authService = authService;
		this.securityProperties = securityProperties;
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
		long maxAgeSeconds = Math.max(0, Duration.between(Instant.now(), tokens.refreshTokenExpiresAt()).toSeconds());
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
		@NotBlank @Email String email,
		@NotBlank String password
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
