// ---
// title: settlebook-api/security/application/AccountSecurityService
// description: '인증된 사용자의 자가 비밀번호 변경, RFC 6238 TOTP 2차 인증 등록·활성화·해제, 다중 기기 활성 세션 조회·폐기 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-26'
// ---
// [왜] AuthService에서 로그인·토큰 회전 책임과 인증 완료 후 자가 보안 관리(비밀번호 변경·TOTP 등록/해제·
//   다중 기기 세션 통제) 책임을 분리해 단일 책임 원칙과 가독성을 확보해야 한다.
// [동작] 보안 프로필 조회(90일 비밀번호 변경 권고), 현재 비밀번호 검증 후 비밀번호 변경 및 기존 세션 전량 폐기,
//   TOTP 등록/검증/1회성 복구 코드 발급/해제, 활성 리프레시 세션 패밀리 조회·개별 폐기·전체 로그아웃을 수행하고
//   모든 보안 이벤트를 불변 감사 로그(security_audit_logs)에 기록한다.
// [확인] ComplianceHardeningIntegrationTest, TotpAuthenticatorTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 로그인 실패 잠금 해제와 관리자 강제 MFA 초기화는 테넌트 관리자 권한 경계인 AdminService가 담당한다.

package com.settlebook.api.security.application;

import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.PasswordPolicyValidator;
import com.settlebook.api.kernel.event.PrincipalAccessChangedEvent;
import com.settlebook.api.security.infra.crypto.TotpAuthenticator;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Self-service authenticated account security lifecycle: password rotation, RFC 6238 TOTP MFA
 * enrollment/activation/disablement, and multi-device active session visibility and revocation.
 */
@Service
public class AccountSecurityService {

	private static final String TOTP_ISSUER = "Settlebook";

	private final SessionTokenService sessionTokenService;
	private final SecondFactorVerificationService secondFactorService;
	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final RefreshTokenRevocationService revocationService;
	private final PasswordEncoder passwordEncoder;
	private final JwtTokenService jwtTokenService;
	private final WebhookSecretProtector secretCipher;
	private final ApplicationEventPublisher eventPublisher;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	public AccountSecurityService(
		SessionTokenService sessionTokenService,
		SecondFactorVerificationService secondFactorService,
		SecurityPersistenceCollaborators persistence,
		SecurityRuntimeCollaborators runtime,
		PasswordEncoder passwordEncoder,
		JwtTokenService jwtTokenService,
		WebhookSecretProtector secretCipher
	) {
		this.sessionTokenService = sessionTokenService;
		this.secondFactorService = secondFactorService;
		this.userRepository = persistence.userRepository();
		this.refreshTokenRepository = persistence.refreshTokenRepository();
		this.revocationService = persistence.revocationService();
		this.passwordEncoder = passwordEncoder;
		this.jwtTokenService = jwtTokenService;
		this.secretCipher = secretCipher;
		this.eventPublisher = runtime.eventPublisher();
		this.tenantTransactionExecutor = runtime.tenantTransactionExecutor();
		this.transactionTemplate = runtime.transactionTemplate();
		this.clock = runtime.clock();
	}

	@Transactional(readOnly = true)
	public AuthService.AccountSecurityProfileView getSecurityProfile(@NonNull UUID userId) {
		Instant now = clock.instant();
		UserEntity user = userRepository.findById(userId)
			.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
		List<RefreshTokenEntity> activeSessions = refreshTokenRepository.findActiveSessionsByUserId(userId, now);
		Instant changedAt = user.getPasswordChangedAt();
		Long ageDays = changedAt != null ? Math.max(0L, Duration.between(changedAt, now).toDays()) : null;
		boolean rotationRecommended = ageDays != null && ageDays >= AuthService.PASSWORD_ROTATION_ADVISORY_DAYS;
		return new AuthService.AccountSecurityProfileView(
			user.getId(),
			user.getTenantId(),
			user.getEmail(),
			user.getRole(),
			user.isTotpEnabled(),
			user.getTotpVerifiedAt() != null ? OffsetDateTime.ofInstant(user.getTotpVerifiedAt(), ZoneOffset.UTC) : null,
			changedAt != null ? OffsetDateTime.ofInstant(changedAt, ZoneOffset.UTC) : null,
			ageDays,
			rotationRecommended,
			activeSessions.size()
		);
	}

	/**
	 * Verifies the caller's current password, enforces KISA/NIST composition rules, rotates the password hash,
	 * revokes all existing active sessions across devices, and issues a fresh session token pair.
	 */
	public AuthService.AuthTokens changePassword(
		@NonNull UUID userId,
		@NonNull String currentPassword,
		@NonNull String newPassword,
		@Nullable String clientIp,
		@Nullable String userAgentSummary
	) {
		UserEntity existing = userRepository.findById(userId)
			.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
		if (!existing.isEnabled() || !sessionTokenService.isTenantActive(existing.getTenantId())) {
			throw new BadCredentialsException("Account is not active");
		}
		if (!passwordEncoder.matches(currentPassword, existing.getPasswordHash())) {
			sessionTokenService.auditForUser(existing, "AUTH_PASSWORD_CHANGE_FAILURE", "USER", userId.toString(),
				SecurityAuditService.OUTCOME_FAILURE, "current_password_mismatch");
			throw new BadCredentialsException("Current password does not match");
		}
		if (currentPassword.equals(newPassword)) {
			throw new IllegalArgumentException("New password must differ from current password");
		}
		PasswordPolicyValidator.validateStrongPassword(newPassword, existing.getEmail());

		PasswordChangeCommitContext commitContext = new PasswordChangeCommitContext(
			userId,
			existing.getPasswordHash(),
			existing.getPasswordChangedAt(),
			passwordEncoder.encode(newPassword),
			UUID.randomUUID(),
			clientIp,
			userAgentSummary,
			clock.instant()
		);
		int[] revokedHolder = {0};

		AuthService.AuthTokens freshTokens = transactionTemplate.execute(
			status -> persistPasswordChangeLocked(commitContext, revokedHolder)
		);
		if (freshTokens == null) {
			throw new IllegalStateException("Failed to persist password change");
		}
		sessionTokenService.auditForUser(existing, "AUTH_PASSWORD_CHANGED", "USER", userId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "revoked_prior_sessions=" + revokedHolder[0]);
		return freshTokens;
	}

	private AuthService.AuthTokens persistPasswordChangeLocked(
		PasswordChangeCommitContext commitContext,
		int[] revokedHolder
	) {
		UUID userId = commitContext.userId();
		Instant now = commitContext.occurredAt();
		tenantTransactionExecutor.acquireAdvisoryXactLock("user-sessions:" + userId);
		UserEntity locked = userRepository.findForUpdateById(userId)
			.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
		assertAccountActiveAndPasswordUnchanged(
			locked, commitContext.expectedPasswordHash(), commitContext.expectedPasswordChangedAt()
		);
		Instant previousChangedAt = locked.getPasswordChangedAt();
		Instant effectiveChangedAt = (previousChangedAt != null && !now.isAfter(previousChangedAt))
			? previousChangedAt.plusMillis(1L)
			: now;
		locked.changePassword(commitContext.encodedNewPassword(), effectiveChangedAt);
		userRepository.saveAndFlush(locked);
		revokedHolder[0] = refreshTokenRepository.revokeAllActiveByUserId(userId, now);
		eventPublisher.publishEvent(PrincipalAccessChangedEvent.forUserAccessChange(userId, locked.getTenantId()));
		return sessionTokenService.issueSessionTokens(
			locked, commitContext.newFamilyId(), commitContext.clientIp(), commitContext.userAgentSummary(), now
		);
	}

	private void assertAccountActiveAndPasswordUnchanged(
		UserEntity locked,
		String expectedPasswordHash,
		@Nullable Instant expectedPasswordChangedAt
	) {
		if (!locked.isEnabled() || !sessionTokenService.isTenantActive(locked.getTenantId())) {
			throw new BadCredentialsException("Account is not active");
		}
		boolean passwordChangedConcurrently = !Objects.equals(locked.getPasswordHash(), expectedPasswordHash)
			|| !Objects.equals(locked.getPasswordChangedAt(), expectedPasswordChangedAt);
		if (passwordChangedConcurrently) {
			throw new BadCredentialsException("Credentials changed concurrently; please re-authenticate");
		}
	}

	public AuthService.TotpSetupView beginTotpSetup(@NonNull UUID userId) {
		Instant now = clock.instant();
		String rawSecret = TotpAuthenticator.generateSecretBase32();
		String encryptedSecret = secretCipher.encrypt(rawSecret);

		UserEntity saved = transactionTemplate.execute(status -> {
			UserEntity locked = userRepository.findForUpdateById(userId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			if (locked.isTotpEnabled()) {
				throw new IllegalStateException("TOTP MFA is already enabled; disable it before re-enrolling");
			}
			locked.beginTotpEnrollment(encryptedSecret, now);
			return userRepository.saveAndFlush(locked);
		});
		if (saved == null) {
			throw new IllegalStateException("Failed to initialize TOTP setup");
		}
		sessionTokenService.auditForUser(saved, "AUTH_MFA_SETUP", "USER", userId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "issuer=" + TOTP_ISSUER);
		return new AuthService.TotpSetupView(
			rawSecret,
			TotpAuthenticator.buildOtpAuthUri(TOTP_ISSUER, saved.getEmail(), rawSecret),
			TOTP_ISSUER,
			saved.getEmail()
		);
	}

	public AuthService.TotpActivationView confirmTotpSetup(@NonNull UUID userId, @NonNull String totpCode) {
		Instant now = clock.instant();
		List<String> plaintextBackupCodes = TotpAuthenticator.generateBackupCodes(TotpAuthenticator.DEFAULT_BACKUP_CODE_COUNT);
		List<String> hashedBackupCodes = plaintextBackupCodes.stream()
			.map(TotpAuthenticator::hashBackupCode)
			.toList();
		String backupCodesJson = secondFactorService.serializeBackupCodeHashes(hashedBackupCodes);

		TotpActivationAttempt activationAttempt = transactionTemplate.execute(
			status -> tryConfirmTotpSetupLocked(userId, totpCode, backupCodesJson, now)
		);
		if (activationAttempt == null) {
			throw new IllegalStateException("Failed to activate TOTP MFA");
		}
		if (!activationAttempt.verified()) {
			recordTotpSetupVerificationFailure(activationAttempt.user(), now);
			throw new BadCredentialsException("Invalid TOTP verification code");
		}
		secondFactorService.countMfaOutcome("enabled");
		sessionTokenService.auditForUser(activationAttempt.user(), "AUTH_MFA_ENABLED", "USER", userId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "backup_codes=" + plaintextBackupCodes.size());
		return new AuthService.TotpActivationView(
			true,
			OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
			plaintextBackupCodes
		);
	}

	private TotpActivationAttempt tryConfirmTotpSetupLocked(
		UUID userId,
		String totpCode,
		String backupCodesJson,
		Instant now
	) {
		UserEntity locked = userRepository.findForUpdateById(userId)
			.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
		if (!locked.isEnabled() || !sessionTokenService.isTenantActive(locked.getTenantId())) {
			throw new BadCredentialsException("Account is not active");
		}
		if (locked.isTotpEnabled()) {
			throw new IllegalStateException("TOTP MFA is already enabled; disable it before re-enrolling");
		}
		if (locked.getTotpSecretEncrypted() == null || locked.getTotpSecretEncrypted().isBlank()) {
			throw new IllegalStateException("TOTP setup has not been initialized");
		}
		String rawSecret = secretCipher.decrypt(locked.getTotpSecretEncrypted());
		OptionalLong matchedStep = TotpAuthenticator.verifyCode(rawSecret, totpCode, now, locked.getTotpLastUsedStep());
		if (matchedStep.isEmpty()) {
			return new TotpActivationAttempt(false, locked);
		}
		locked.activateTotp(matchedStep.getAsLong(), backupCodesJson, now);
		return new TotpActivationAttempt(true, userRepository.saveAndFlush(locked));
	}

	private void recordTotpSetupVerificationFailure(UserEntity user, Instant now) {
		SecondFactorVerificationService.FailureLockoutOutcome lockout =
			secondFactorService.recordFailedLoginAttempt(user.getId(), now);
		secondFactorService.countMfaOutcome("setup_failure");
		secondFactorService.recordLockoutMetricIfLocked(lockout.newlyLocked());
		sessionTokenService.auditForUser(
			user,
			lockout.newlyLocked() ? "AUTH_ACCOUNT_LOCKED" : "AUTH_MFA_SETUP_FAILURE",
			"USER",
			user.getId().toString(),
			lockout.newlyLocked() ? SecurityAuditService.OUTCOME_LOCKED : SecurityAuditService.OUTCOME_FAILURE,
			"mfa_setup_failed_attempts=" + lockout.attempts()
		);
	}

	public void disableTotp(
		@NonNull UUID userId,
		@NonNull String currentPassword,
		@Nullable String totpCode,
		@Nullable String backupCode
	) {
		Instant now = clock.instant();
		UserEntity existing = userRepository.findById(userId)
			.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
		if (!existing.isTotpEnabled()) {
			throw new IllegalStateException("TOTP MFA is not enabled for this account");
		}
		String expectedPasswordHash = existing.getPasswordHash();
		Instant expectedPasswordChangedAt = existing.getPasswordChangedAt();
		if (!passwordEncoder.matches(currentPassword, expectedPasswordHash)) {
			sessionTokenService.auditForUser(existing, "AUTH_MFA_DISABLE_FAILURE", "USER", userId.toString(),
				SecurityAuditService.OUTCOME_FAILURE, "password_mismatch");
			throw new BadCredentialsException("Invalid credentials");
		}
		AuthService.MfaVerificationOutcome mfaOutcome =
			secondFactorService.verifySecondFactorIfEnabled(existing, totpCode, backupCode, now);

		transactionTemplate.executeWithoutResult(
			status -> applyDisableTotpUnderLock(
				userId, expectedPasswordHash, expectedPasswordChangedAt, mfaOutcome, now
			)
		);
		secondFactorService.countMfaOutcome("disabled");
		sessionTokenService.auditForUser(existing, "AUTH_MFA_DISABLED", "USER", userId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "self_service_disabled");
	}

	private void applyDisableTotpUnderLock(
		UUID userId,
		String expectedPasswordHash,
		@Nullable Instant expectedPasswordChangedAt,
		AuthService.MfaVerificationOutcome mfaOutcome,
		Instant now
	) {
		tenantTransactionExecutor.acquireAdvisoryXactLock("user-sessions:" + userId);
		UserEntity locked = userRepository.findForUpdateById(userId)
			.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
		assertAccountActiveAndPasswordUnchanged(locked, expectedPasswordHash, expectedPasswordChangedAt);
		if (!locked.isTotpEnabled()) {
			throw new IllegalStateException("TOTP MFA is not enabled for this account");
		}
		verifyDisableMfaProofUnderLock(locked, mfaOutcome, now);
		locked.disableTotp(now);
		userRepository.saveAndFlush(locked);
	}

	private void verifyDisableMfaProofUnderLock(
		UserEntity locked,
		AuthService.MfaVerificationOutcome mfaOutcome,
		Instant now
	) {
		if (mfaOutcome.verifiedStep() != null
			&& locked.getTotpLastUsedStep() != null
			&& mfaOutcome.verifiedStep() <= locked.getTotpLastUsedStep()) {
			throw new BadCredentialsException("Invalid credentials");
		}
		if (mfaOutcome.verifiedBackupCode() != null) {
			secondFactorService.consumeBackupCodeOnLockedUser(locked, mfaOutcome.verifiedBackupCode(), now);
		}
	}

	@Transactional(readOnly = true)
	public List<AuthService.ActiveSessionView> listActiveSessions(
		@NonNull UUID userId,
		@Nullable String currentRawRefreshToken
	) {
		Instant now = clock.instant();
		UUID currentFamilyId = resolveCurrentFamilyId(currentRawRefreshToken);
		return refreshTokenRepository.findActiveSessionsByUserId(userId, now).stream()
			.map(token -> new AuthService.ActiveSessionView(
				token.getFamilyId(),
				OffsetDateTime.ofInstant(token.getIssuedAt(), ZoneOffset.UTC),
				OffsetDateTime.ofInstant(token.getExpiresAt(), ZoneOffset.UTC),
				token.getClientIp() != null ? token.getClientIp() : "unknown",
				token.getUserAgentSummary() != null ? token.getUserAgentSummary() : "unknown",
				token.getFamilyId().equals(currentFamilyId)
			))
			.toList();
	}

	public boolean revokeSessionFamily(
		@NonNull UUID userId,
		@NonNull UUID familyId,
		@Nullable String currentRawRefreshToken
	) {
		Instant now = clock.instant();
		List<RefreshTokenEntity> owned = refreshTokenRepository.findActiveByUserIdAndFamilyId(userId, familyId);
		if (owned.isEmpty()) {
			throw new NoSuchElementException("Active session not found: " + familyId);
		}
		int revoked = revocationService.revokeFamilyImmediately(userId, familyId, now);
		UserEntity user = userRepository.findById(userId).orElse(null);
		eventPublisher.publishEvent(
			PrincipalAccessChangedEvent.forUserAccessChange(userId, user != null ? user.getTenantId() : null)
		);
		if (user != null) {
			sessionTokenService.auditForUser(user, "AUTH_SESSION_REVOKED", "REFRESH_FAMILY", familyId.toString(),
				SecurityAuditService.OUTCOME_SUCCESS, "revoked_tokens=" + revoked);
		}
		UUID currentFamilyId = resolveCurrentFamilyId(currentRawRefreshToken);
		return familyId.equals(currentFamilyId);
	}

	public int logoutAllSessions(@NonNull UUID userId) {
		Instant now = clock.instant();
		Integer revoked = transactionTemplate.execute(status -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("user-sessions:" + userId);
			int count = refreshTokenRepository.revokeAllActiveByUserId(userId, now);
			eventPublisher.publishEvent(PrincipalAccessChangedEvent.forUserAccessChange(userId, null));
			return count;
		});
		int count = revoked != null ? revoked : 0;
		UserEntity user = userRepository.findById(userId).orElse(null);
		if (user != null) {
			sessionTokenService.auditForUser(user, "AUTH_LOGOUT_ALL_SESSIONS", "USER", userId.toString(),
				SecurityAuditService.OUTCOME_SUCCESS, "revoked_tokens=" + count);
		}
		return count;
	}

	private @Nullable UUID resolveCurrentFamilyId(@Nullable String currentRawRefreshToken) {
		if (currentRawRefreshToken == null || currentRawRefreshToken.isBlank()) {
			return null;
		}
		return refreshTokenRepository.findByTokenHash(jwtTokenService.sha256Hex(currentRawRefreshToken))
			.map(RefreshTokenEntity::getFamilyId)
			.orElse(null);
	}

	private record PasswordChangeCommitContext(
		UUID userId,
		String expectedPasswordHash,
		@Nullable Instant expectedPasswordChangedAt,
		String encodedNewPassword,
		UUID newFamilyId,
		@Nullable String clientIp,
		@Nullable String userAgentSummary,
		Instant occurredAt
	) {
	}

	private record TotpActivationAttempt(boolean verified, UserEntity user) {
	}
}
