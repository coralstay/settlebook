// ---
// title: settlebook-api/security/application/AuthService
// description: 'BCrypt 로그인 오케스트레이션, 2차 인증·세션 토큰 위임 및 로그인 도메인 이벤트 발행을 담당하는 핵심 인증 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 정산·회계 API의 무차별 대입·타이밍 기반 계정 열거·세션 탈취를 차단하면서, 로그인 오케스트레이션·
//   2차 인증 검증(SecondFactorVerificationService)·세션 토큰 회전(SessionTokenService)을 단일 책임으로 분리해
//   생성자 의존성과 인지부하를 낮추어야 한다.
// [동작] login()은 상수 시간 BCrypt 검증 후 잠금·활성·비밀번호·TOTP 검증을 거쳐 세션을 커밋하고
//   UserAuthenticatedEvent를 발행한다. refresh()와 logout()은 SessionTokenService에 위임한다.
// [확인] M2SecurityAndRulesIntegrationTest, ProductionResilienceIntegrationTest, ComplianceHardeningIntegrationTest,
//   ModularMonolithDomainEventTest 및 ArchitectureBoundaryTest(./gradlew check)로 검증한다.
// [한계] TOTP 비밀키는 SETTLEBOOK_SECURITY_WEBHOOK_ENCRYPTION_KEY_BASE64 설정 시 AES-256-GCM 봉투 암호화되며,
//   자가 보안 관리(비밀번호 변경·TOTP 등록/해제·다중 기기 세션 제어)는 AccountSecurityService가 담당한다.

package com.settlebook.api.security.application;

import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.event.UserAuthenticatedEvent;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Slim authentication orchestrator delegating MFA/lockout verification to SecondFactorVerificationService
 * and token issuance/refresh/logout to SessionTokenService (7 constructor dependencies).
 */
@Slf4j
@Service
public class AuthService {

	// Pre-computed BCrypt dummy hash preventing timing-based account enumeration (OWASP A07)
	private static final String DUMMY_BCRYPT_HASH = "$2a$10$7EqJtq98hPqEX7fNZaFWoOHi7q8x8o3kQ5uO9s8F3v1m2W3X4Y5Za";
	public static final int MAX_FAILED_LOGIN_ATTEMPTS = 5;
	public static final Duration ACCOUNT_LOCKOUT_DURATION = Duration.ofMinutes(15);
	public static final long PASSWORD_ROTATION_ADVISORY_DAYS = 90L;

	private final UserRepository userRepository;
	private final PasswordEncoder passwordEncoder;
	private final SessionTokenService sessionTokenService;
	private final SecondFactorVerificationService secondFactorService;
	private final TransactionTemplate transactionTemplate;
	private final ApplicationEventPublisher domainEventPublisher;
	private final Clock clock;

	public AuthService(
		UserRepository userRepository,
		PasswordEncoder passwordEncoder,
		SessionTokenService sessionTokenService,
		SecondFactorVerificationService secondFactorService,
		PlatformTransactionManager transactionManager,
		ApplicationEventPublisher domainEventPublisher,
		Clock clock
	) {
		this.userRepository = userRepository;
		this.passwordEncoder = passwordEncoder;
		this.sessionTokenService = sessionTokenService;
		this.secondFactorService = secondFactorService;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.domainEventPublisher = domainEventPublisher;
		this.clock = clock;
	}

	public AuthTokens login(String email, String rawPassword) {
		return login(email, rawPassword, null, null, null, null, null);
	}

	public AuthTokens login(
		String email,
		String rawPassword,
		@Nullable String totpCode,
		@Nullable String backupCode,
		@Nullable String clientIp,
		@Nullable String userAgentSummary
	) {
		return login(email, rawPassword, totpCode, backupCode, clientIp, userAgentSummary, null);
	}

	public AuthTokens login(
		String email,
		String rawPassword,
		@Nullable String totpCode,
		@Nullable String backupCode,
		@Nullable String clientIp,
		@Nullable String userAgentSummary,
		@Nullable String anonymousVisitorId
	) {
		// Read user outside a write transaction so CPU-intensive BCrypt (~100-250ms) never holds a DB connection
		Instant currentInstant = clock.instant();
		UserEntity user = userRepository.findByEmailIgnoreCase(email).orElse(null);
		if (user == null) {
			passwordEncoder.matches(rawPassword, DUMMY_BCRYPT_HASH);
			sessionTokenService.recordUnknownAccountFailure(email);
			throw new BadCredentialsException("Invalid credentials");
		}

		PasswordSnapshot verifiedPasswordSnapshot = new PasswordSnapshot(
			user.getPasswordHash(),
			user.getPasswordChangedAt()
		);
		verifyPrimaryCredentials(user, rawPassword, currentInstant);
		MfaVerificationOutcome mfaOutcome = secondFactorService.verifySecondFactorIfEnabled(
			user,
			totpCode,
			backupCode,
			currentInstant
		);
		UUID familyId = UUID.randomUUID();
		CommittedLoginResult committedLogin = commitSuccessfulLogin(
			user.getId(),
			familyId,
			verifiedPasswordSnapshot,
			mfaOutcome,
			clientIp,
			userAgentSummary,
			currentInstant
		);
		recordSuccessfulLoginAuditAndPublishEvent(
			user,
			familyId,
			committedLogin.remainingBackupCodeCount(),
			anonymousVisitorId,
			currentInstant
		);
		return committedLogin.tokens();
	}

	public AuthTokens refresh(String rawRefreshToken) {
		return refresh(rawRefreshToken, null, null);
	}

	public AuthTokens refresh(
		String rawRefreshToken,
		@Nullable String clientIp,
		@Nullable String userAgentSummary
	) {
		return sessionTokenService.refreshSession(rawRefreshToken, clientIp, userAgentSummary);
	}

	public void logout(String rawRefreshToken) {
		sessionTokenService.logoutSession(rawRefreshToken);
	}

	private void verifyPrimaryCredentials(UserEntity user, String rawPassword, Instant currentInstant) {
		// Always execute BCrypt BEFORE checking lockout/status/MFA to prevent timing-based account enumeration
		boolean passwordMatches = passwordEncoder.matches(rawPassword, user.getPasswordHash());
		boolean isTenantActive = sessionTokenService.isTenantActive(user.getTenantId());

		if (user.isLockedAt(currentInstant)) {
			recordLockedLoginAttempt(user);
			throw new BadCredentialsException("Invalid credentials");
		}
		if (!user.isEnabled() || !isTenantActive) {
			recordDisabledAccountFailure(user, isTenantActive);
			throw new BadCredentialsException("Invalid credentials");
		}
		if (!passwordMatches) {
			recordBadPasswordFailure(user, currentInstant);
			throw new BadCredentialsException("Invalid credentials");
		}
	}

	private CommittedLoginResult commitSuccessfulLogin(
		UUID userId,
		UUID familyId,
		PasswordSnapshot verifiedPasswordSnapshot,
		MfaVerificationOutcome mfaOutcome,
		@Nullable String clientIp,
		@Nullable String userAgentSummary,
		Instant currentInstant
	) {
		CommittedLoginResult committed = transactionTemplate.execute(status -> {
			sessionTokenService.acquireSharedUserSessionLock(userId);
			UserEntity lockedUser = userRepository.findForUpdateById(userId)
				.orElseThrow(() -> new BadCredentialsException("Invalid credentials"));
			assertUserEligibleAndCredentialsUnchanged(lockedUser, verifiedPasswordSnapshot, currentInstant);
			lockedUser.resetLoginLockout(currentInstant);
			Integer remainingBackupCodes = applyVerifiedMfaState(lockedUser, mfaOutcome, currentInstant);
			userRepository.saveAndFlush(lockedUser);
			AuthTokens tokens = sessionTokenService.issueSessionTokens(
				lockedUser,
				familyId,
				clientIp,
				userAgentSummary,
				currentInstant
			);
			return new CommittedLoginResult(tokens, remainingBackupCodes);
		});
		if (committed == null) {
			throw new IllegalStateException("Failed to persist session refresh token");
		}
		return committed;
	}

	private void assertUserEligibleAndCredentialsUnchanged(
		UserEntity lockedUser,
		PasswordSnapshot verifiedPasswordSnapshot,
		Instant currentInstant
	) {
		boolean isIneligible = lockedUser.isLockedAt(currentInstant)
			|| !lockedUser.isEnabled()
			|| !sessionTokenService.isTenantActive(lockedUser.getTenantId());
		boolean credentialsRotatedConcurrently = !Objects.equals(lockedUser.getPasswordHash(), verifiedPasswordSnapshot.passwordHash())
			|| !Objects.equals(lockedUser.getPasswordChangedAt(), verifiedPasswordSnapshot.passwordChangedAt());
		if (isIneligible || credentialsRotatedConcurrently) {
			throw new BadCredentialsException("Invalid credentials");
		}
	}

	private @Nullable Integer applyVerifiedMfaState(
		UserEntity lockedUser,
		MfaVerificationOutcome mfaOutcome,
		Instant currentInstant
	) {
		if (lockedUser.isTotpEnabled() && !mfaOutcome.isSecondFactorVerified()) {
			throw new MfaRequiredException("Two-factor authentication code is required");
		}
		if (mfaOutcome.verifiedStep() != null) {
			applyTotpStepUnderLock(lockedUser, mfaOutcome.verifiedStep(), currentInstant);
		}
		if (mfaOutcome.verifiedBackupCode() != null) {
			return secondFactorService.consumeBackupCodeOnLockedUser(
				lockedUser,
				mfaOutcome.verifiedBackupCode(),
				currentInstant
			);
		}
		return null;
	}

	private static void applyTotpStepUnderLock(UserEntity lockedUser, long verifiedStep, Instant currentInstant) {
		if (!lockedUser.isTotpEnabled()) {
			throw new BadCredentialsException("Invalid credentials");
		}
		if (lockedUser.getTotpLastUsedStep() != null && verifiedStep <= lockedUser.getTotpLastUsedStep()) {
			throw new BadCredentialsException("Invalid credentials");
		}
		lockedUser.recordTotpUse(verifiedStep, currentInstant);
	}

	private void recordSuccessfulLoginAuditAndPublishEvent(
		UserEntity user,
		UUID familyId,
		@Nullable Integer remainingBackupCodeCount,
		@Nullable String anonymousVisitorId,
		Instant currentInstant
	) {
		sessionTokenService.countAuthAttempt("success");
		sessionTokenService.auditForUser(
			user,
			"AUTH_LOGIN_SUCCESS",
			"USER",
			user.getId().toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"session_family=" + familyId + ",mfa=" + user.isTotpEnabled()
		);
		if (remainingBackupCodeCount != null) {
			sessionTokenService.auditForUser(
				user,
				"AUTH_MFA_BACKUP_USED",
				"USER",
				user.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"remaining_codes=" + remainingBackupCodeCount
			);
		}
		domainEventPublisher.publishEvent(new UserAuthenticatedEvent(
			user.getId(),
			user.getTenantId(),
			user.getRole(),
			familyId,
			user.isTotpEnabled(),
			anonymousVisitorId,
			currentInstant
		));
	}

	private void recordLockedLoginAttempt(UserEntity user) {
		sessionTokenService.countAuthAttempt("locked");
		log.warn("Authentication blocked: account temporarily locked userId={}", user.getId());
		sessionTokenService.auditForUser(
			user,
			"AUTH_LOGIN_LOCKED",
			"USER",
			user.getId().toString(),
			SecurityAuditService.OUTCOME_LOCKED,
			"account_locked_until=" + user.getLockedUntil()
		);
	}

	private void recordDisabledAccountFailure(UserEntity user, boolean isTenantActive) {
		sessionTokenService.countAuthAttempt("disabled");
		log.warn("Authentication failed: userId={} enabled={} tenantActive={}",
			user.getId(), user.isEnabled(), isTenantActive);
		sessionTokenService.auditForUser(
			user,
			"AUTH_LOGIN_FAILURE",
			"USER",
			user.getId().toString(),
			SecurityAuditService.OUTCOME_DENIED,
			!user.isEnabled() ? "account_disabled" : "tenant_inactive"
		);
	}

	private void recordBadPasswordFailure(UserEntity user, Instant currentInstant) {
		SecondFactorVerificationService.FailureLockoutOutcome lockout =
			secondFactorService.recordFailedLoginAttempt(user.getId(), currentInstant);
		sessionTokenService.countAuthAttempt(lockout.newlyLocked() ? "locked" : "failure");
		secondFactorService.recordLockoutMetricIfLocked(lockout.newlyLocked());
		log.warn("Authentication failed: userId={} attempts={} newlyLocked={}",
			user.getId(), lockout.attempts(), lockout.newlyLocked());
		sessionTokenService.auditForUser(
			user,
			lockout.newlyLocked() ? "AUTH_ACCOUNT_LOCKED" : "AUTH_LOGIN_FAILURE",
			"USER",
			user.getId().toString(),
			lockout.newlyLocked() ? SecurityAuditService.OUTCOME_LOCKED : SecurityAuditService.OUTCOME_FAILURE,
			"failed_attempts=" + lockout.attempts()
		);
	}

	private record PasswordSnapshot(String passwordHash, @Nullable Instant passwordChangedAt) {
	}

	private record CommittedLoginResult(AuthTokens tokens, @Nullable Integer remainingBackupCodeCount) {
	}

	record MfaVerificationOutcome(
		@Nullable Long verifiedStep,
		@Nullable String verifiedBackupCode
	) {
		boolean isSecondFactorVerified() {
			return verifiedStep != null || verifiedBackupCode != null;
		}

		static MfaVerificationOutcome notRequired() {
			return new MfaVerificationOutcome(null, null);
		}

		static MfaVerificationOutcome totpVerified(long step) {
			return new MfaVerificationOutcome(step, null);
		}

		static MfaVerificationOutcome backupVerified(String rawBackupCode) {
			return new MfaVerificationOutcome(null, rawBackupCode);
		}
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

	public record AccountSecurityProfileView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID userId,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"SUPER_ADMIN", "TENANT_ADMIN", "FINANCE_VIEWER"}
		) String role,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean totpEnabled,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) OffsetDateTime totpVerifiedAt,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) OffsetDateTime passwordChangedAt,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, minimum = "0") Long passwordAgeDays,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean passwordRotationRecommended,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int activeSessionCount
	) {
		public AccountSecurityProfileView {
			ContractGuards.requireNonBlank(email, "email");
			ContractGuards.requireNonBlank(role, "role");
			ContractGuards.requireNonNegative(activeSessionCount, "activeSessionCount");
		}
	}

	public record TotpSetupView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String secretBase32,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String otpauthUri,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String issuer,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountEmail
	) {
		public TotpSetupView {
			ContractGuards.requireNonBlank(secretBase32, "secretBase32");
			ContractGuards.requireNonBlank(otpauthUri, "otpauthUri");
			ContractGuards.requireNonBlank(issuer, "issuer");
			ContractGuards.requireNonBlank(accountEmail, "accountEmail");
		}

		@Override
		public String toString() {
			return "TotpSetupView[secretBase32=[REDACTED], otpauthUri=[REDACTED], issuer="
				+ issuer + ", accountEmail=" + accountEmail + "]";
		}
	}

	public record TotpActivationView(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean totpEnabled,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime verifiedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> backupCodesOnce
	) {
		public TotpActivationView {
			backupCodesOnce = ContractGuards.immutableList(backupCodesOnce, "backupCodesOnce");
		}

		@Override
		public String toString() {
			return "TotpActivationView[totpEnabled=" + totpEnabled
				+ ", verifiedAt=" + verifiedAt
				+ ", backupCodesOnce=[REDACTED:" + backupCodesOnce.size() + "]]";
		}
	}

	public record ActiveSessionView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID familyId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime issuedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime expiresAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clientIp,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String userAgentSummary,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean currentSession
	) {
		public ActiveSessionView {
			ContractGuards.requireNonBlank(clientIp, "clientIp");
			ContractGuards.requireNonBlank(userAgentSummary, "userAgentSummary");
		}
	}
}
