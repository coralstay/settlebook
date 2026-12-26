// ---
// title: settlebook-api/security/application/SessionTokenService
// description: 'JWT 액세스 토큰·불투명 리프레시 토큰 발급, 1회용 회전·재사용 패밀리 폐기, 로그아웃 및 인증 감사 기록 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] AuthService의 과도한 생성자 의존성(15개)과 673줄 집중도를 해소하기 위해, 로그인 자격 검증과
//   세션 토큰 발급·1회용 리프레시 회전·재사용 탐지·로그아웃 책임을 단일 응집 서비스로 분리한다.
// [동작] issueSessionTokens()는 SHA-256 해시만 저장하며 세션 토큰 쌍을 발급하고, refreshSession()은
//   전역 자문 락 순서(user-sessions 공유 -> refresh-family 배타 -> 행 잠금)로 1회용 회전과 재사용 패밀리 폐기를 수행한다.
// [확인] M2SecurityAndRulesIntegrationTest, ProductionResilienceIntegrationTest, ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 기기 활성 세션 목록 조회와 자가 비밀번호 변경은 AccountSecurityService가 담당한다.

package com.settlebook.api.security.application;

import com.settlebook.api.security.domain.SecuritySettings;
import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.event.PrincipalAccessChangedEvent;
import com.settlebook.api.tenancy.domain.TenantDirectoryLookup;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Cohesive session-token lifecycle service handling JWT + opaque refresh issuance,
 * single-use refresh rotation with reuse detection, logout revocation, and auth audit logging.
 */
@Slf4j
@Service
public class SessionTokenService {

	private final UserRepository userRepository;
	private final TenantDirectoryLookup tenantDirectoryLookup;
	private final RefreshTokenRepository refreshTokenRepository;
	private final RefreshTokenRevocationService revocationService;
	private final JwtTokenService jwtTokenService;
	private final SecuritySettings securitySettings;
	private final SecurityAuditService securityAuditService;
	private final MeterRegistry meterRegistry;
	private final ApplicationEventPublisher eventPublisher;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	public SessionTokenService(
		SecurityPersistenceCollaborators persistence,
		SecurityRuntimeCollaborators runtime,
		JwtTokenService jwtTokenService,
		SecuritySettings securitySettings
	) {
		this.userRepository = persistence.userRepository();
		this.tenantDirectoryLookup = persistence.tenantDirectoryLookup();
		this.refreshTokenRepository = persistence.refreshTokenRepository();
		this.revocationService = persistence.revocationService();
		this.jwtTokenService = jwtTokenService;
		this.securitySettings = securitySettings;
		this.securityAuditService = runtime.securityAuditService();
		this.meterRegistry = runtime.meterRegistry();
		this.eventPublisher = runtime.eventPublisher();
		this.tenantTransactionExecutor = runtime.tenantTransactionExecutor();
		this.transactionTemplate = runtime.transactionTemplate();
		this.clock = runtime.clock();
	}

	public AuthService.AuthTokens refreshSession(
		String rawRefreshToken,
		@Nullable String clientIp,
		@Nullable String userAgentSummary
	) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			throw new BadCredentialsException("Missing refresh token");
		}
		Instant currentInstant = clock.instant();
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);

		// Look up familyId and userId before locking so lock acquisition order stays deadlock-free:
		// (1) shared user-sessions lock (serializes against bulk user revocation), (2) family lock, (3) row lock.
		RefreshTokenEntity preflightToken = refreshTokenRepository.findByTokenHash(tokenHash)
			.orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));
		UUID familyId = preflightToken.getFamilyId();
		UUID userId = preflightToken.getUserId();

		RefreshAttempt attempt = transactionTemplate.execute(
			status -> rotateRefreshTokenLocked(userId, familyId, tokenHash, clientIp, userAgentSummary, currentInstant)
		);
		if (attempt != null && attempt.reuseFamilyId() != null) {
			handleRefreshTokenReuse(attempt, currentInstant);
			throw new BadCredentialsException("Refresh token reuse detected; session revoked");
		}
		if (attempt == null || attempt.tokens() == null) {
			throw new BadCredentialsException("Invalid refresh token");
		}
		return attempt.tokens();
	}

	public void logoutSession(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			return;
		}
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);
		RefreshTokenEntity existingToken = refreshTokenRepository.findByTokenHash(tokenHash).orElse(null);
		if (existingToken == null) {
			return;
		}
		int revokedCount = revocationService.revokeFamilyImmediately(
			existingToken.getUserId(),
			existingToken.getFamilyId(),
			clock.instant()
		);
		eventPublisher.publishEvent(
			PrincipalAccessChangedEvent.forUserAccessChange(existingToken.getUserId(), existingToken.getTenantId())
		);
		securityAuditService.recordCommitted(existingToken.getTenantId(), AuditEventCommand.withActor(
			AuditEventCommand.AuditActor.of(existingToken.getUserId(), "session:" + existingToken.getUserId(), "USER"),
			SecurityAuditService.CATEGORY_AUTH,
			"AUTH_LOGOUT",
			"REFRESH_FAMILY",
			existingToken.getFamilyId().toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"revoked_tokens=" + revokedCount
		));
	}

	AuthService.AuthTokens issueSessionTokens(
		UserEntity user,
		UUID familyId,
		@Nullable String clientIp,
		@Nullable String userAgentSummary,
		Instant currentInstant
	) {
		JwtTokenService.IssuedAccessToken accessToken = jwtTokenService.issueAccessToken(user, familyId, currentInstant);
		String rawRefreshToken = jwtTokenService.generateOpaqueRefreshToken();
		String refreshTokenHash = jwtTokenService.sha256Hex(rawRefreshToken); // ---- 1
		Instant refreshExpiresAt = currentInstant.plus(securitySettings.refreshTokenTtl());

		refreshTokenRepository.save(new RefreshTokenEntity(
			UUID.randomUUID(),
			user.getId(),
			user.getTenantId(),
			familyId,
			refreshTokenHash,
			currentInstant,
			refreshExpiresAt,
			truncateNullable(clientIp, 64),
			truncateNullable(userAgentSummary, 128)
		));

		return new AuthService.AuthTokens(
			accessToken.token(),
			accessToken.expiresAt(),
			rawRefreshToken,
			refreshExpiresAt,
			user.getId(),
			user.getTenantId(),
			user.getEmail(),
			user.getRole()
		);
	}

	void acquireSharedUserSessionLock(UUID userId) {
		tenantTransactionExecutor.acquireSharedAdvisoryXactLock("user-sessions:" + userId);
	}

	boolean isTenantActive(@Nullable UUID tenantId) {
		if (tenantId == null) {
			return true; // SUPER_ADMIN is platform-scoped
		}
		return tenantDirectoryLookup.findByIdParticipating(tenantId)
			.filter(TenantDirectoryLookup.TenantSummary::isActive)
			.isPresent();
	}

	void auditForUser(
		UserEntity user,
		String action,
		String targetType,
		String targetId,
		String outcome,
		String detail
	) {
		securityAuditService.recordCommitted(user.getTenantId(), AuditEventCommand.withActor(
			AuditEventCommand.AuditActor.of(user.getId(), user.getEmail(), user.getRole()),
			SecurityAuditService.CATEGORY_AUTH,
			action,
			targetType,
			targetId,
			outcome,
			detail
		));
	}

	void recordUnknownAccountFailure(String email) {
		countAuthAttempt("unknown_account");
		log.warn("Authentication failed: unknown account email={}", SecurityAuditService.maskEmail(email));
		securityAuditService.recordCommitted(null, AuditEventCommand.withActor(
			AuditEventCommand.AuditActor.of(null, email, "ANONYMOUS"),
			SecurityAuditService.CATEGORY_AUTH,
			"AUTH_LOGIN_FAILURE",
			"USER",
			SecurityAuditService.maskEmail(email),
			SecurityAuditService.OUTCOME_FAILURE,
			"unknown_account"
		));
	}

	void countAuthAttempt(String outcome) {
		meterRegistry.counter("settlebook.auth.attempts.total", "outcome", outcome).increment();
	}

	private RefreshAttempt rotateRefreshTokenLocked(
		UUID userId,
		UUID familyId,
		String tokenHash,
		@Nullable String clientIp,
		@Nullable String userAgentSummary,
		Instant currentInstant
	) {
		tenantTransactionExecutor.acquireSharedAdvisoryXactLock("user-sessions:" + userId);
		tenantTransactionExecutor.acquireAdvisoryXactLock("refresh-family:" + familyId);
		RefreshTokenEntity existingToken = refreshTokenRepository.findForUpdateByTokenHash(tokenHash)
			.orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));

		if (existingToken.getRevokedAt() != null) {
			throw new BadCredentialsException("Refresh token expired or revoked");
		}
		if (existingToken.getRotatedAt() != null) {
			return RefreshAttempt.reuseDetected(
				existingToken.getFamilyId(),
				existingToken.getUserId(),
				existingToken.getTenantId()
			);
		}
		if (existingToken.getExpiresAt().isBefore(currentInstant)) {
			throw new BadCredentialsException("Refresh token expired or revoked");
		}

		UserEntity user = userRepository.findById(existingToken.getUserId())
			.filter(UserEntity::isEnabled)
			.filter(candidateUser -> !candidateUser.isLockedAt(currentInstant))
			.filter(candidateUser -> isTenantActive(candidateUser.getTenantId()))
			.orElseThrow(() -> new BadCredentialsException("User disabled or tenant inactive"));

		existingToken.markRotated(currentInstant);
		refreshTokenRepository.saveAndFlush(existingToken);
		String resolvedIp = clientIp != null ? clientIp : existingToken.getClientIp();
		String resolvedUserAgent = userAgentSummary != null ? userAgentSummary : existingToken.getUserAgentSummary();
		return RefreshAttempt.rotated(
			issueSessionTokens(user, existingToken.getFamilyId(), resolvedIp, resolvedUserAgent, currentInstant)
		);
	}

	private void handleRefreshTokenReuse(RefreshAttempt attempt, Instant currentInstant) {
		int revokedCount = revocationService.revokeFamilyImmediately( // ---- 2
			attempt.reuseUserId(),
			attempt.reuseFamilyId(),
			currentInstant
		);
		eventPublisher.publishEvent(
			PrincipalAccessChangedEvent.forUserAccessChange(attempt.reuseUserId(), attempt.reuseTenantId())
		);
		meterRegistry.counter("settlebook.auth.refresh_reuse.total").increment();
		log.warn(
			"Refresh token reuse detected for familyId={} userId={}, revoked={}",
			attempt.reuseFamilyId(),
			attempt.reuseUserId(),
			revokedCount
		);
		securityAuditService.recordCommitted(attempt.reuseTenantId(), AuditEventCommand.withActor(
			AuditEventCommand.AuditActor.of(attempt.reuseUserId(), "session:" + attempt.reuseUserId(), "USER"),
			SecurityAuditService.CATEGORY_AUTH,
			"AUTH_REFRESH_REUSE_DETECTED",
			"REFRESH_FAMILY",
			attempt.reuseFamilyId().toString(),
			SecurityAuditService.OUTCOME_DENIED,
			"revoked_tokens=" + revokedCount
		));
	}

	private static @Nullable String truncateNullable(@Nullable String value, int maxLength) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
	}

	private record RefreshAttempt(
		AuthService.@Nullable AuthTokens tokens,
		@Nullable UUID reuseFamilyId,
		@Nullable UUID reuseUserId,
		@Nullable UUID reuseTenantId
	) {
		static RefreshAttempt rotated(AuthService.AuthTokens tokens) {
			return new RefreshAttempt(tokens, null, null, null);
		}

		static RefreshAttempt reuseDetected(UUID familyId, UUID userId, UUID tenantId) {
			return new RefreshAttempt(null, familyId, userId, tenantId);
		}
	}
}

// ======== 노트 ========
// 1 리프레시 토큰 평문 비저장 불변식
//   설명: 불투명 리프레시 토큰의 원문은 클라이언트에 한 번만 전달하고 데이터베이스에는 SHA-256 16진수 해시만 저장해,
//     저장소 읽기 침해가 발생해도 유효 세션 토큰을 복원할 수 없도록 차단한다.
//   관련: JwtTokenService.java, RefreshTokenEntity.java
//   개념: 암호학적 해시 저장(Hashed Token Storage)
// 2 재사용 탐지 시 독립 트랜잭션 세션 패밀리 폐기
//   설명: 이미 회전된 토큰(rotatedAt != null)이 재사용되면 직후 BadCredentialsException을 던져 현재 트랜잭션을 롤백하므로,
//     폐기 결과를 영속화하려면 REQUIRES_NEW 전파의 RefreshTokenRevocationService로 먼저 커밋해야 한다.
//   관련: RefreshTokenRevocationService.java, M2SecurityAndRulesIntegrationTest.java
//   개념: 리프레시 토큰 회전 재사용 탐지(Refresh Token Reuse Detection), 트랜잭션 격리(REQUIRES_NEW)
