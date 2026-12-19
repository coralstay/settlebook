// ---
// title: settlebook-api/security/AuthService
// description: 'BCrypt 로그인, 리프레시 토큰 1회용 회전, 재사용 탐지 시 세션 패밀리 즉시 폐기 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-19'
// ---
// [왜] 정산·회계 API의 장기 세션 탈취 위험을 줄이기 위해 리프레시 토큰을 매 갱신마다 1회용으로 회전시키고,
//   이미 사용된 토큰이 재제출되면 탈취로 간주해 해당 세션 패밀리 전체를 즉시 무효화해야 했다.
// [동작] 입력: 이메일·평문 비밀번호 또는 원문 리프레시 토큰 → 처리: login은 계정·소속 고객사 ACTIVE 여부와 상수 시간 BCrypt 검증 후 새 familyId로
//   세션 발급, refresh는 SHA-256 해시 조회·폐기/만료/재사용/계정·고객사 활성 검사·기존 토큰 회전 표기 후 동일 패밀리 새 토큰 발급,
//   logout은 해당 패밀리 즉시 폐기 → 출력: AuthTokens 레코드 또는 BadCredentialsException.
// [확인] M2SecurityAndRulesIntegrationTest · M3HardeningAndEdgeCaseTest · ProductionResilienceIntegrationTest(./gradlew check, 2026-12-14).
// [한계] 로그인 실패 횟수 누적에 따른 계정 잠금 정책은 포함하지 않고 앞단 웹 방화벽 속도 제한에 의존한다.

package com.settlebook.api.security;

import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
public class AuthService {

	// Pre-computed BCrypt dummy hash used when email does not exist to prevent timing-based account enumeration (OWASP A07)
	private static final String DUMMY_BCRYPT_HASH = "$2a$10$7EqJtq98hPqEX7fNZaFWoOHi7q8x8o3kQ5uO9s8F3v1m2W3X4Y5Za";

	private final UserRepository userRepository;
	private final TenantRepository tenantRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final RefreshTokenRevocationService revocationService;
	private final PasswordEncoder passwordEncoder;
	private final JwtTokenService jwtTokenService;
	private final SecurityProperties securityProperties;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	public AuthService(
		UserRepository userRepository,
		TenantRepository tenantRepository,
		RefreshTokenRepository refreshTokenRepository,
		RefreshTokenRevocationService revocationService,
		PasswordEncoder passwordEncoder,
		JwtTokenService jwtTokenService,
		SecurityProperties securityProperties,
		PlatformTransactionManager transactionManager,
		Clock clock
	) {
		this.userRepository = userRepository;
		this.tenantRepository = tenantRepository;
		this.refreshTokenRepository = refreshTokenRepository;
		this.revocationService = revocationService;
		this.passwordEncoder = passwordEncoder;
		this.jwtTokenService = jwtTokenService;
		this.securityProperties = securityProperties;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	public AuthTokens login(String email, String rawPassword) {
		// Step 1: Read user outside a long transaction so CPU-intensive BCrypt (~100-250ms) never holds a HikariCP connection
		UserEntity user = userRepository.findByEmailIgnoreCase(email).orElse(null);
		if (user == null) {
			passwordEncoder.matches(rawPassword, DUMMY_BCRYPT_HASH);
			log.warn("Authentication failed: unknown account email={}", maskEmail(email));
			throw new BadCredentialsException("Invalid credentials");
		}

		// Always run BCrypt BEFORE checking account/tenant status to prevent disabled-account timing oracle
		boolean passwordMatches = passwordEncoder.matches(rawPassword, user.getPasswordHash());
		boolean tenantActive = isTenantActive(user.getTenantId());
		if (!passwordMatches || !user.isEnabled() || !tenantActive) {
			log.warn("Authentication failed: userId={} enabled={} tenantActive={}",
				user.getId(), user.isEnabled(), tenantActive);
			throw new BadCredentialsException("Invalid credentials");
		}

		Instant now = clock.instant();
		UUID familyId = UUID.randomUUID();
		// Step 2: Persist refresh token inside a short write transaction only after authentication succeeds
		AuthTokens tokens = transactionTemplate.execute(status -> issueSessionTokens(user, familyId, now));
		if (tokens == null) {
			throw new IllegalStateException("Failed to persist session refresh token");
		}
		return tokens;
	}

	public AuthTokens refresh(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			throw new BadCredentialsException("Missing refresh token");
		}

		Instant now = clock.instant();
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);

		// Look up immutable familyId outside the lock transaction so we always acquire locks in the exact
		// same order as RefreshTokenRevocationService: (1) family-scoped pg_advisory_xact_lock, then (2) row locks.
		// This closes the READ COMMITTED EvalPlanQual phantom-insert race where a concurrent refresh(T2) could
		// insert child T3 after revokeFamilyImmediately(F) scans existing rows, while remaining deadlock-free.
		UUID familyId = refreshTokenRepository.findByTokenHash(tokenHash)
			.map(RefreshTokenEntity::getFamilyId)
			.orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));

		// Lock and rotate inside a short transaction; if reuse is detected, exit and release both the advisory lock
		// and row lock BEFORE calling revokeFamilyImmediately() so REQUIRES_NEW never self-deadlocks.
		RefreshAttempt attempt = transactionTemplate.execute(status -> {
			refreshTokenRepository.lockFamilyForTransaction(familyId);
			RefreshTokenEntity existing = refreshTokenRepository.findForUpdateByTokenHash(tokenHash)
				.orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));

			if (existing.getRevokedAt() != null) {
				throw new BadCredentialsException("Refresh token expired or revoked");
			}
			if (existing.getRotatedAt() != null) {
				return RefreshAttempt.reuseDetected(existing.getFamilyId(), existing.getUserId());
			}
			if (existing.getExpiresAt().isBefore(now)) {
				throw new BadCredentialsException("Refresh token expired or revoked");
			}

			UserEntity user = userRepository.findById(existing.getUserId())
				.filter(UserEntity::isEnabled)
				.filter(u -> isTenantActive(u.getTenantId()))
				.orElseThrow(() -> new BadCredentialsException("User disabled or tenant inactive"));

			existing.markRotated(now);
			refreshTokenRepository.saveAndFlush(existing);
			return RefreshAttempt.rotated(issueSessionTokens(user, existing.getFamilyId(), now));
		});

		if (attempt != null && attempt.reuseFamilyId() != null) {
			int revoked = revocationService.revokeFamilyImmediately(attempt.reuseFamilyId(), now); // ---- 1
			log.warn("Refresh token reuse detected for familyId={} userId={}, revoked={}",
				attempt.reuseFamilyId(), attempt.reuseUserId(), revoked);
			throw new BadCredentialsException("Refresh token reuse detected; session revoked");
		}
		if (attempt == null || attempt.tokens() == null) {
			throw new BadCredentialsException("Invalid refresh token");
		}
		return attempt.tokens();
	}

	private boolean isTenantActive(UUID tenantId) {
		if (tenantId == null) {
			return true; // SUPER_ADMIN is platform-scoped
		}
		return tenantRepository.findById(tenantId)
			.filter(tenant -> "ACTIVE".equals(tenant.getStatus()))
			.isPresent();
	}

	private static String maskEmail(String email) {
		if (email == null || email.isBlank()) {
			return "***";
		}
		int atIndex = email.indexOf('@');
		if (atIndex <= 1) {
			return "***" + (atIndex >= 0 ? email.substring(atIndex) : "");
		}
		return email.charAt(0) + "***" + email.substring(atIndex);
	}

	private record RefreshAttempt(AuthTokens tokens, UUID reuseFamilyId, UUID reuseUserId) {
		static RefreshAttempt rotated(AuthTokens tokens) {
			return new RefreshAttempt(tokens, null, null);
		}

		static RefreshAttempt reuseDetected(UUID familyId, UUID userId) {
			return new RefreshAttempt(null, familyId, userId);
		}
	}

	public void logout(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			return;
		}
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);
		// Look up familyId first and release the read connection BEFORE calling REQUIRES_NEW revocation
		// so a single logout request never holds two simultaneous HikariCP connections (prevents pool starvation deadlock).
		UUID familyId = refreshTokenRepository.findByTokenHash(tokenHash)
			.map(RefreshTokenEntity::getFamilyId)
			.orElse(null);
		if (familyId != null) {
			revocationService.revokeFamilyImmediately(familyId, clock.instant());
		}
	}

	private AuthTokens issueSessionTokens(UserEntity user, UUID familyId, Instant now) {
		JwtTokenService.IssuedAccessToken access = jwtTokenService.issueAccessToken(user, now);
		String rawRefresh = jwtTokenService.generateOpaqueRefreshToken();
		String refreshHash = jwtTokenService.sha256Hex(rawRefresh);  // ---- 2
		Instant refreshExpiresAt = now.plus(securityProperties.jwt().refreshTokenTtl());

		refreshTokenRepository.save(new RefreshTokenEntity(
			UUID.randomUUID(),
			user.getId(),
			user.getTenantId(),
			familyId,
			refreshHash,
			now,
			refreshExpiresAt
		));

		return new AuthTokens(
			access.token(),
			access.expiresAt(),
			rawRefresh,
			refreshExpiresAt,
			user.getId(),
			user.getTenantId(),
			user.getEmail(),
			user.getRole()
		);
	}

	public record AuthTokens(
		String accessToken,
		Instant accessTokenExpiresAt,
		String refreshToken,
		Instant refreshTokenExpiresAt,
		UUID userId,
		UUID tenantId,
		String email,
		String role
	) {
		@Override
		public String toString() {
			return "AuthTokens[accessToken=[REDACTED], accessTokenExpiresAt=" + accessTokenExpiresAt
				+ ", refreshToken=[REDACTED], refreshTokenExpiresAt=" + refreshTokenExpiresAt
				+ ", userId=" + userId
				+ ", tenantId=" + tenantId
				+ ", email=" + email
				+ ", role=" + role + "]";
		}
	}
}

// ======== 노트 ========
// 1 재사용 탐지 시 독립 트랜잭션 세션 패밀리 폐기
//   설명: 이미 회전된 토큰(rotatedAt != null)이 재사용되면 직후 BadCredentialsException을 던져 현재 @Transactional을 롤백하므로,
//     폐기 결과를 영속화하려면 REQUIRES_NEW 전파의 RefreshTokenRevocationService로 먼저 커밋해야 한다.
//   관련: RefreshTokenRevocationService.java, M2SecurityAndRulesIntegrationTest.java
//   개념: 리프레시 토큰 회전 재사용 탐지(Refresh Token Reuse Detection), 트랜잭션 격리(REQUIRES_NEW)
// 2 리프레시 토큰 평문 비저장 불변식
//   설명: 불투명 리프레시 토큰의 원문은 클라이언트에 한 번만 전달하고 데이터베이스에는 SHA-256 16진수 해시만 저장해,
//     저장소 읽기 침해가 발생해도 유효 세션 토큰을 복원할 수 없도록 차단한다.
//   관련: JwtTokenService.java, RefreshTokenEntity.java
//   개념: 암호학적 해시 저장(Hashed Token Storage)
