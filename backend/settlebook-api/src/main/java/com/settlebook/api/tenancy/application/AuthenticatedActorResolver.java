// ---
// title: settlebook-api/tenancy/application/AuthenticatedActorResolver
// description: 'Spring Security Authentication과 JWT 클레임에서 사용자 ID·이메일·역할을 일관 추출하는 순환 무의존 공용 리졸버'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 9개 컨트롤러·서비스에 복제된 extractActor/extractRole 로직을 모듈 순환 의존(ArchitectureBoundaryTest 규칙 12) 없이
//   단일 정본으로 통합하고 Spring Security 7 FACTOR_* 보조 권한을 일관 필터링해야 한다.
// [동작] Authentication 또는 Jwt에서 userId(UUID)·label(email 우선)·role(ROLE_ 우선, FACTOR_ 제외)을 추출하며,
//   시스템 호출 시 기본값(system/SYSTEM)을 안전하게 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest, AccountingPeriodAndExternalReconIntegrationTest, ArchitectureBoundaryTest로 검증한다.
// [한계] JWT 서명 검증은 수행하지 않으며 Spring Security 필터 체인이 검증한 Authentication만 해석한다.

package com.settlebook.api.tenancy.application;

import com.settlebook.api.tenancy.domain.AuthenticatedActor;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Zero-cycle shared resolver extracting actor identity and normalized role from Spring Security Authentication.
 */
public final class AuthenticatedActorResolver {

	private static final String ROLE_PREFIX = "ROLE_";
	private static final String FACTOR_PREFIX = "FACTOR_";

	private AuthenticatedActorResolver() {
	}

	public static AuthenticatedActor resolve(
		@Nullable Authentication authentication,
		String fallbackLabel,
		String fallbackRole
	) {
		if (authentication == null) {
			return new AuthenticatedActor(null, fallbackLabel, fallbackRole);
		}
		UUID userId = extractUserId(authentication);
		String label = extractLabel(authentication, fallbackLabel);
		String role = extractRole(authentication).orElse(fallbackRole);
		return new AuthenticatedActor(userId, label, role);
	}

	public static String extractLabel(@Nullable Authentication authentication, String fallback) {
		if (authentication == null) {
			return fallback;
		}
		String jwtEmail = extractJwtClaim(authentication, "email");
		if (jwtEmail != null) {
			return jwtEmail;
		}
		String principalName = authentication.getName();
		return (principalName == null || principalName.isBlank()) ? fallback : principalName;
	}

	public static @Nullable UUID extractUserId(@Nullable Authentication authentication) {
		if (authentication == null) {
			return null;
		}
		String subject = extractJwtClaim(authentication, "sub");
		if (subject != null) {
			return parseUuidOrNull(subject);
		}
		return parseUuidOrNull(authentication.getName());
	}

	public static UUID requireUserId(@Nullable Jwt jwt) {
		if (jwt == null || jwt.getSubject() == null || jwt.getSubject().isBlank()) {
			throw new IllegalArgumentException("Authenticated JWT subject is missing");
		}
		return UUID.fromString(jwt.getSubject());
	}

	public static Optional<String> extractRole(@Nullable Authentication authentication) {
		if (authentication == null || authentication.getAuthorities() == null) {
			return Optional.empty();
		}
		String roleCandidate = findRolePrefixedAuthority(authentication);
		if (roleCandidate != null) {
			return Optional.of(roleCandidate);
		}
		return findNonFactorAuthority(authentication);
	}

	public static boolean isSuperAdmin(@Nullable Authentication authentication) {
		return "SUPER_ADMIN".equals(extractRole(authentication).orElse(null));
	}

	public static @Nullable UUID parseUuidOrNull(@Nullable String rawValue) {
		if (rawValue == null || rawValue.isBlank()) {
			return null;
		}
		try {
			return UUID.fromString(rawValue.trim());
		} catch (IllegalArgumentException ignored) {
			return null;
		}
	}

	private static @Nullable String extractJwtClaim(Authentication authentication, String claimName) {
		Jwt jwt = unwrapJwt(authentication);
		if (jwt == null) {
			return null;
		}
		String claimValue = jwt.getClaimAsString(claimName);
		return (claimValue == null || claimValue.isBlank()) ? null : claimValue.trim();
	}

	private static @Nullable Jwt unwrapJwt(Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			return jwtAuth.getToken();
		}
		if (authentication.getPrincipal() instanceof Jwt jwt) {
			return jwt;
		}
		return null;
	}

	private static @Nullable String findRolePrefixedAuthority(Authentication authentication) {
		for (GrantedAuthority authority : authentication.getAuthorities()) {
			String value = authority.getAuthority();
			if (value != null && value.startsWith(ROLE_PREFIX)) {
				return value.substring(ROLE_PREFIX.length());
			}
		}
		return null;
	}

	private static Optional<String> findNonFactorAuthority(Authentication authentication) {
		for (GrantedAuthority authority : authentication.getAuthorities()) {
			String value = authority.getAuthority();
			if (value != null && !value.isBlank() && !value.startsWith(FACTOR_PREFIX)) {
				return Optional.of(value);
			}
		}
		return Optional.empty();
	}
}
