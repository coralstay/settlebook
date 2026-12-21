// ---
// title: settlebook-api/security/AuthService
// description: 'BCrypt 로그인, 리프레시 토큰 1회용 회전, 재사용 탐지 시 세션 패밀리 즉시 폐기 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] 정산·회계 API의 장기 세션 탈취와 무차별 대입 공격을 차단하기 위해 연속 로그인 실패 5회 시 15분 계정
//   잠금(안전성 확보조치 기준 제5조 제6항), 1회용 리프레시 토큰 회전·재사용 패밀리 폐기, 불변 보안 감사
//   접속기록(제8조) 영속화를 함께 강제해야 한다.
// [동작] 입력: 이메일·평문 비밀번호 또는 원문 리프레시 토큰 → 처리: login은 상수 시간 BCrypt 검증 후 잠금·비활성·
//   비밀번호 불일치 시 실패 횟수 누적·잠금 갱신 및 불변 감사 로그 커밋, 성공 시 잠금 초기화·세션 발급·감사 로그 기록,
//   refresh는 잠금/비활성/재사용 검증 후 회전 또는 재사용 패밀리 폐기 및 감사 로그 기록, logout은 패밀리 폐기 및 감사 기록 →
//   출력: AuthTokens 레코드 또는 BadCredentialsException.
// [확인] M2SecurityAndRulesIntegrationTest · M3HardeningAndEdgeCaseTest · ProductionResilienceIntegrationTest ·
//   ComplianceHardeningIntegrationTest(./gradlew check).
// [한계] 다중 인증(TOTP/OTP) 외부 접속 2차 인증은 상용 Enterprise 티어 확장 대상이며, 현재는 BCrypt+계정 잠금+
//   IP 속도 제한+RS256 단기 JWT+1회용 회전 리프레시 쿠키로 방어한다.

package com.settlebook.api.security;

import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import java.time.Clock;
import java.time.Duration;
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
	public static final int MAX_FAILED_LOGIN_ATTEMPTS = 5;
	public static final Duration ACCOUNT_LOCKOUT_DURATION = Duration.ofMinutes(15);

	private final UserRepository userRepository;
	private final TenantRepository tenantRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final RefreshTokenRevocationService revocationService;
	private final SecurityAuditService securityAuditService;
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
		SecurityAuditService securityAuditService,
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
		this.securityAuditService = securityAuditService;
		this.passwordEncoder = passwordEncoder;
		this.jwtTokenService = jwtTokenService;
		this.securityProperties = securityProperties;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	public AuthTokens login(String email, String rawPassword) {
		// Step 1: Read user outside a long transaction so CPU-intensive BCrypt (~100-250ms) never holds a HikariCP connection
		Instant now = clock.instant();
		UserEntity user = userRepository.findByEmailIgnoreCase(email).orElse(null);
		if (user == null) {
			passwordEncoder.matches(rawPassword, DUMMY_BCRYPT_HASH);
			log.warn("Authentication failed: unknown account email={}", maskEmail(email));
			securityAuditService.recordCommitted(
				null,
				null,
				email,
				"ANONYMOUS",
				SecurityAuditService.CATEGORY_AUTH,
				"AUTH_LOGIN_FAILURE",
				"USER",
				maskEmail(email),
				SecurityAuditService.OUTCOME_FAILURE,
				"unknown_account"
			);
			throw new BadCredentialsException("Invalid credentials");
		}

		// Always run BCrypt BEFORE checking lockout/account/tenant status to prevent timing-based account enumeration
		boolean passwordMatches = passwordEncoder.matches(rawPassword, user.getPasswordHash());
		boolean tenantActive = isTenantActive(user.getTenantId());
		if (user.isLockedAt(now)) {
			log.warn("Authentication blocked: account temporarily locked userId={}", user.getId());
			securityAuditService.recordCommitted(
				user.getTenantId(),
				user.getId(),
				user.getEmail(),
				user.getRole(),
				SecurityAuditService.CATEGORY_AUTH,
				"AUTH_LOGIN_LOCKED",
				"USER",
				user.getId().toString(),
				SecurityAuditService.OUTCOME_LOCKED,
				"account_locked_until=" + user.getLockedUntil()
			);
			throw new BadCredentialsException("Invalid credentials");
		}
		if (!user.isEnabled() || !tenantActive) {
			log.warn("Authentication failed: userId={} enabled={} tenantActive={}",
				user.getId(), user.isEnabled(), tenantActive);
			securityAuditService.recordCommitted(
				user.getTenantId(),
				user.getId(),
				user.getEmail(),
				user.getRole(),
				SecurityAuditService.CATEGORY_AUTH,
				"AUTH_LOGIN_FAILURE",
				"USER",
				user.getId().toString(),
				SecurityAuditService.OUTCOME_DENIED,
				!user.isEnabled() ? "account_disabled" : "tenant_inactive"
			);
			throw new BadCredentialsException("Invalid credentials");
		}
		if (!passwordMatches) {
			FailureLockoutOutcome lockoutOutcome = recordFailedLoginAttempt(user.getId(), now);
			log.warn(
				"Authentication failed: userId={} attempts={} newlyLocked={}",
				user.getId(),
				lockoutOutcome.attempts(),
				lockoutOutcome.newlyLocked()
			);
			securityAuditService.recordCommitted(
				user.getTenantId(),
				user.getId(),
				user.getEmail(),
				user.getRole(),
				SecurityAuditService.CATEGORY_AUTH,
				lockoutOutcome.newlyLocked() ? "AUTH_ACCOUNT_LOCKED" : "AUTH_LOGIN_FAILURE",
				"USER",
				user.getId().toString(),
				lockoutOutcome.newlyLocked() ? SecurityAuditService.OUTCOME_LOCKED : SecurityAuditService.OUTCOME_FAILURE,
				"failed_attempts=" + lockoutOutcome.attempts()
			);
			throw new BadCredentialsException("Invalid credentials");
		}

		UUID familyId = UUID.randomUUID();
		// Step 2: Reset failed login counter and persist refresh token inside a short write transaction
		AuthTokens tokens = transactionTemplate.execute(status -> {
			UserEntity locked = userRepository.findForUpdateById(user.getId())
				.orElseThrow(() -> new BadCredentialsException("Invalid credentials"));
			if (locked.isLockedAt(now) || !locked.isEnabled()) {
				throw new BadCredentialsException("Invalid credentials");
			}
			locked.resetLoginLockout(now);
			userRepository.saveAndFlush(locked);
			return issueSessionTokens(locked, familyId, now);
		});
		if (tokens == null) {
			throw new IllegalStateException("Failed to persist session refresh token");
		}
		securityAuditService.recordCommitted(
			user.getTenantId(),
			user.getId(),
			user.getEmail(),
			user.getRole(),
			SecurityAuditService.CATEGORY_AUTH,
			"AUTH_LOGIN_SUCCESS",
			"USER",
			user.getId().toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"session_family=" + familyId
		);
		return tokens;
	}

	private FailureLockoutOutcome recordFailedLoginAttempt(UUID userId, Instant now) {
		FailureLockoutOutcome outcome = transactionTemplate.execute(status -> {
			UserEntity locked = userRepository.findForUpdateById(userId).orElse(null);
			if (locked == null) {
				return new FailureLockoutOutcome(0, false);
			}
			boolean newlyLocked = locked.recordFailedLogin(MAX_FAILED_LOGIN_ATTEMPTS, ACCOUNT_LOCKOUT_DURATION, now);
			userRepository.saveAndFlush(locked);
			return new FailureLockoutOutcome(locked.getFailedLoginAttempts(), newlyLocked);
		});
		return outcome != null ? outcome : new FailureLockoutOutcome(0, false);
	}

	private record FailureLockoutOutcome(int attempts, boolean newlyLocked) {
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
				return RefreshAttempt.reuseDetected(existing.getFamilyId(), existing.getUserId(), existing.getTenantId());
			}
			if (existing.getExpiresAt().isBefore(now)) {
				throw new BadCredentialsException("Refresh token expired or revoked");
			}

			UserEntity user = userRepository.findById(existing.getUserId())
				.filter(UserEntity::isEnabled)
				.filter(u -> !u.isLockedAt(now))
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
			securityAuditService.recordCommitted(
				attempt.reuseTenantId(),
				attempt.reuseUserId(),
				"session:" + attempt.reuseUserId(),
				"USER",
				SecurityAuditService.CATEGORY_AUTH,
				"AUTH_REFRESH_REUSE_DETECTED",
				"REFRESH_FAMILY",
				attempt.reuseFamilyId().toString(),
				SecurityAuditService.OUTCOME_DENIED,
				"revoked_tokens=" + revoked
			);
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

	private record RefreshAttempt(AuthTokens tokens, UUID reuseFamilyId, UUID reuseUserId, UUID reuseTenantId) {
		static RefreshAttempt rotated(AuthTokens tokens) {
			return new RefreshAttempt(tokens, null, null, null);
		}

		static RefreshAttempt reuseDetected(UUID familyId, UUID userId, UUID tenantId) {
			return new RefreshAttempt(null, familyId, userId, tenantId);
		}
	}

	public void logout(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			return;
		}
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);
		// Look up familyId first and release the read connection BEFORE calling REQUIRES_NEW revocation
		// so a single logout request never holds two simultaneous HikariCP connections (prevents pool starvation deadlock).
		RefreshTokenEntity token = refreshTokenRepository.findByTokenHash(tokenHash).orElse(null);
		if (token != null) {
			int revoked = revocationService.revokeFamilyImmediately(token.getFamilyId(), clock.instant());
			securityAuditService.recordCommitted(
				token.getTenantId(),
				token.getUserId(),
				"session:" + token.getUserId(),
				"USER",
				SecurityAuditService.CATEGORY_AUTH,
				"AUTH_LOGOUT",
				"REFRESH_FAMILY",
				token.getFamilyId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"revoked_tokens=" + revoked
			);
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
