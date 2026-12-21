// ---
// title: settlebook-api/security/AuthService
// description: 'BCrypt 로그인, 5회 실패 15분 잠금, TOTP 2차 인증(RFC 6238), 자가 비밀번호 변경, 리프레시 회전·다중 세션 제어 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] 정산·회계 API의 무차별 대입·세션 탈취·외부 망 무단 접속을 차단하기 위해 연속 5회 실패 시 15분 잠금
//   (개인정보 안전성 확보조치 기준 제5조 제6항), RFC 6238 TOTP 2차 인증(제6조 제2항), KISA 비밀번호 변경,
//   1회용 리프레시 토큰 회전·재사용 패밀리 폐기, 다중 디바이스 세션 조회·전체 로그아웃과 불변 감사 로그(제8조)가 필요하다.
// [동작] login()은 상수 시간 BCrypt 검증 후 잠금·활성·비밀번호·TOTP(또는 1회용 복구코드) 순으로 검사하고,
//   changePassword()·beginTotpSetup()·confirmTotpSetup()·disableTotp()·listActiveSessions()·revokeSessionFamily()·
//   logoutAllSessions()로 자가 보안 수명주기를 제공하며 Micrometer 보안 지표를 계측한다.
// [확인] M2SecurityAndRulesIntegrationTest, ProductionResilienceIntegrationTest, ComplianceHardeningIntegrationTest,
//   TotpAuthenticatorTest 및 ArchitectureBoundaryTest(./gradlew check)로 검증한다.
// [한계] TOTP 비밀키는 SETTLEBOOK_SECURITY_WEBHOOK_ENCRYPTION_KEY_BASE64 설정 시 AES-256-GCM 봉투 암호화되며,
//   로컬·테스트 환경에서 키가 비어 있으면 평문 통과 모드로 동작한다.

package com.settlebook.api.security;

import com.settlebook.api.audit.AuditEventCommand;
import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.PasswordPolicyValidator;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Coordinates authentication, consecutive failure lockout, RFC 6238 TOTP MFA, self-service password rotation,
 * single-use refresh token rotation with reuse detection, and multi-device session revocation.
 */
@Slf4j
@Service
public class AuthService {

	// Pre-computed BCrypt dummy hash preventing timing-based account enumeration (OWASP A07)
	private static final String DUMMY_BCRYPT_HASH = "$2a$10$7EqJtq98hPqEX7fNZaFWoOHi7q8x8o3kQ5uO9s8F3v1m2W3X4Y5Za";
	public static final int MAX_FAILED_LOGIN_ATTEMPTS = 5;
	public static final Duration ACCOUNT_LOCKOUT_DURATION = Duration.ofMinutes(15);
	public static final long PASSWORD_ROTATION_ADVISORY_DAYS = 90L;
	private static final String TOTP_ISSUER = "Settlebook";
	private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() { };

	private final UserRepository userRepository;
	private final TenantRepository tenantRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final RefreshTokenRevocationService revocationService;
	private final SecurityAuditService securityAuditService;
	private final PasswordEncoder passwordEncoder;
	private final JwtTokenService jwtTokenService;
	private final WebhookSecretCipher secretCipher;
	private final SecurityProperties securityProperties;
	private final ObjectMapper objectMapper;
	private final MeterRegistry meterRegistry;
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
		WebhookSecretCipher secretCipher,
		SecurityProperties securityProperties,
		ObjectMapper objectMapper,
		MeterRegistry meterRegistry,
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
		this.secretCipher = secretCipher;
		this.securityProperties = securityProperties;
		this.objectMapper = objectMapper;
		this.meterRegistry = meterRegistry;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	public AuthTokens login(String email, String rawPassword) {
		return login(email, rawPassword, null, null, null, null);
	}

	public AuthTokens login(
		String email,
		String rawPassword,
		@Nullable String totpCode,
		@Nullable String backupCode,
		@Nullable String clientIp,
		@Nullable String userAgentSummary
	) {
		// Step 1: Read user outside a write transaction so CPU-intensive BCrypt (~100-250ms) never holds a DB connection
		Instant now = clock.instant();
		UserEntity user = userRepository.findByEmailIgnoreCase(email).orElse(null);
		if (user == null) {
			passwordEncoder.matches(rawPassword, DUMMY_BCRYPT_HASH);
			recordUnknownAccountFailure(email);
			throw new BadCredentialsException("Invalid credentials");
		}

		// Always execute BCrypt BEFORE checking lockout/status/MFA to prevent timing-based account enumeration
		boolean passwordMatches = passwordEncoder.matches(rawPassword, user.getPasswordHash());
		boolean tenantActive = isTenantActive(user.getTenantId());

		if (user.isLockedAt(now)) {
			recordLockedLoginAttempt(user);
			throw new BadCredentialsException("Invalid credentials");
		}
		if (!user.isEnabled() || !tenantActive) {
			recordDisabledAccountFailure(user, tenantActive);
			throw new BadCredentialsException("Invalid credentials");
		}
		if (!passwordMatches) {
			recordBadPasswordFailure(user, now);
			throw new BadCredentialsException("Invalid credentials");
		}

		MfaVerificationOutcome mfaOutcome = verifySecondFactorIfEnabled(user, totpCode, backupCode, now);
		UUID familyId = UUID.randomUUID();
		AuthTokens tokens = commitSuccessfulLogin(user.getId(), familyId, mfaOutcome, clientIp, userAgentSummary, now);

		countAuthAttempt("success");
		auditForUser(user, "AUTH_LOGIN_SUCCESS", "USER", user.getId().toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "session_family=" + familyId + ",mfa=" + user.isTotpEnabled());
		if (mfaOutcome.usedBackupCode()) {
			auditForUser(user, "AUTH_MFA_BACKUP_USED", "USER", user.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS, "remaining_codes=" + mfaOutcome.remainingBackupCodes().size());
		}
		return tokens;
	}

	public AuthTokens refresh(String rawRefreshToken) {
		return refresh(rawRefreshToken, null, null);
	}

	public AuthTokens refresh(
		String rawRefreshToken,
		@Nullable String clientIp,
		@Nullable String userAgentSummary
	) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			throw new BadCredentialsException("Missing refresh token");
		}

		Instant now = clock.instant();
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);

		// Look up familyId before locking so lock acquisition order matches RefreshTokenRevocationService:
		// (1) family-scoped pg_advisory_xact_lock, then (2) row locks.
		UUID familyId = refreshTokenRepository.findByTokenHash(tokenHash)
			.map(RefreshTokenEntity::getFamilyId)
			.orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));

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
			String resolvedIp = clientIp != null ? clientIp : existing.getClientIp();
			String resolvedUa = userAgentSummary != null ? userAgentSummary : existing.getUserAgentSummary();
			return RefreshAttempt.rotated(issueSessionTokens(user, existing.getFamilyId(), resolvedIp, resolvedUa, now));
		});

		if (attempt != null && attempt.reuseFamilyId() != null) {
			handleRefreshTokenReuse(attempt, now);
			throw new BadCredentialsException("Refresh token reuse detected; session revoked");
		}
		if (attempt == null || attempt.tokens() == null) {
			throw new BadCredentialsException("Invalid refresh token");
		}
		return attempt.tokens();
	}

	public void logout(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			return;
		}
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);
		RefreshTokenEntity token = refreshTokenRepository.findByTokenHash(tokenHash).orElse(null);
		if (token == null) {
			return;
		}
		int revoked = revocationService.revokeFamilyImmediately(token.getFamilyId(), clock.instant());
		securityAuditService.recordCommitted(token.getTenantId(), AuditEventCommand.withActor(
			token.getUserId(),
			"session:" + token.getUserId(),
			"USER",
			SecurityAuditService.CATEGORY_AUTH,
			"AUTH_LOGOUT",
			"REFRESH_FAMILY",
			token.getFamilyId().toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"revoked_tokens=" + revoked
		));
	}

	public AccountSecurityProfileView getSecurityProfile(@NonNull UUID userId) {
		Instant now = clock.instant();
		UserEntity user = userRepository.findById(userId)
			.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
		List<RefreshTokenEntity> activeSessions = refreshTokenRepository.findActiveSessionsByUserId(userId, now);
		Instant changedAt = user.getPasswordChangedAt();
		Long ageDays = changedAt != null ? Math.max(0L, Duration.between(changedAt, now).toDays()) : null;
		boolean rotationRecommended = ageDays != null && ageDays >= PASSWORD_ROTATION_ADVISORY_DAYS;
		return new AccountSecurityProfileView(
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
	public AuthTokens changePassword(
		@NonNull UUID userId,
		@NonNull String currentPassword,
		@NonNull String newPassword,
		@Nullable String clientIp,
		@Nullable String userAgentSummary
	) {
		UserEntity existing = userRepository.findById(userId)
			.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
		if (!existing.isEnabled() || !isTenantActive(existing.getTenantId())) {
			throw new BadCredentialsException("Account is not active");
		}
		if (!passwordEncoder.matches(currentPassword, existing.getPasswordHash())) {
			auditForUser(existing, "AUTH_PASSWORD_CHANGE_FAILURE", "USER", userId.toString(),
				SecurityAuditService.OUTCOME_FAILURE, "current_password_mismatch");
			throw new BadCredentialsException("Current password does not match");
		}
		if (currentPassword.equals(newPassword)) {
			throw new IllegalArgumentException("New password must differ from current password");
		}
		PasswordPolicyValidator.validateStrongPassword(newPassword, existing.getEmail());

		String encodedNewPassword = passwordEncoder.encode(newPassword);
		Instant now = clock.instant();
		UUID newFamilyId = UUID.randomUUID();
		int[] revokedHolder = {0};

		AuthTokens freshTokens = transactionTemplate.execute(status -> {
			UserEntity locked = userRepository.findForUpdateById(userId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			locked.changePassword(encodedNewPassword, now);
			userRepository.saveAndFlush(locked);
			revokedHolder[0] = refreshTokenRepository.revokeAllActiveByUserId(userId, now);
			return issueSessionTokens(locked, newFamilyId, clientIp, userAgentSummary, now);
		});
		if (freshTokens == null) {
			throw new IllegalStateException("Failed to persist password change");
		}
		auditForUser(existing, "AUTH_PASSWORD_CHANGED", "USER", userId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "revoked_prior_sessions=" + revokedHolder[0]);
		return freshTokens;
	}

	public TotpSetupView beginTotpSetup(@NonNull UUID userId) {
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
		auditForUser(saved, "AUTH_MFA_SETUP", "USER", userId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "issuer=" + TOTP_ISSUER);
		return new TotpSetupView(
			rawSecret,
			TotpAuthenticator.buildOtpAuthUri(TOTP_ISSUER, saved.getEmail(), rawSecret),
			TOTP_ISSUER,
			saved.getEmail()
		);
	}

	public TotpActivationView confirmTotpSetup(@NonNull UUID userId, @NonNull String totpCode) {
		Instant now = clock.instant();
		List<String> plaintextBackupCodes = TotpAuthenticator.generateBackupCodes(TotpAuthenticator.DEFAULT_BACKUP_CODE_COUNT);
		List<String> hashedBackupCodes = plaintextBackupCodes.stream()
			.map(TotpAuthenticator::hashBackupCode)
			.toList();
		String backupCodesJson = serializeStringList(hashedBackupCodes);

		UserEntity activated = transactionTemplate.execute(status -> {
			UserEntity locked = userRepository.findForUpdateById(userId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			if (locked.getTotpSecretEncrypted() == null || locked.getTotpSecretEncrypted().isBlank()) {
				throw new IllegalStateException("TOTP setup has not been initialized");
			}
			String rawSecret = secretCipher.decrypt(locked.getTotpSecretEncrypted());
			OptionalLong matchedStep = TotpAuthenticator.verifyCode(rawSecret, totpCode, now, locked.getTotpLastUsedStep());
			if (matchedStep.isEmpty()) {
				countMfaOutcome("setup_failure");
				throw new BadCredentialsException("Invalid TOTP verification code");
			}
			locked.activateTotp(matchedStep.getAsLong(), backupCodesJson, now);
			return userRepository.saveAndFlush(locked);
		});
		if (activated == null) {
			throw new IllegalStateException("Failed to activate TOTP MFA");
		}
		countMfaOutcome("enabled");
		auditForUser(activated, "AUTH_MFA_ENABLED", "USER", userId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "backup_codes=" + plaintextBackupCodes.size());
		return new TotpActivationView(
			true,
			OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
			plaintextBackupCodes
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
		if (!passwordEncoder.matches(currentPassword, existing.getPasswordHash())) {
			auditForUser(existing, "AUTH_MFA_DISABLE_FAILURE", "USER", userId.toString(),
				SecurityAuditService.OUTCOME_FAILURE, "password_mismatch");
			throw new BadCredentialsException("Invalid credentials");
		}
		verifySecondFactorIfEnabled(existing, totpCode, backupCode, now);

		transactionTemplate.executeWithoutResult(status -> {
			UserEntity locked = userRepository.findForUpdateById(userId)
				.orElseThrow(() -> new NoSuchElementException("User not found: " + userId));
			locked.disableTotp(now);
			userRepository.saveAndFlush(locked);
		});
		countMfaOutcome("disabled");
		auditForUser(existing, "AUTH_MFA_DISABLED", "USER", userId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS, "self_service_disabled");
	}

	public List<ActiveSessionView> listActiveSessions(
		@NonNull UUID userId,
		@Nullable String currentRawRefreshToken
	) {
		Instant now = clock.instant();
		UUID currentFamilyId = resolveCurrentFamilyId(currentRawRefreshToken);
		return refreshTokenRepository.findActiveSessionsByUserId(userId, now).stream()
			.map(token -> new ActiveSessionView(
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
		int revoked = revocationService.revokeFamilyImmediately(familyId, now);
		UserEntity user = userRepository.findById(userId).orElse(null);
		if (user != null) {
			auditForUser(user, "AUTH_SESSION_REVOKED", "REFRESH_FAMILY", familyId.toString(),
				SecurityAuditService.OUTCOME_SUCCESS, "revoked_tokens=" + revoked);
		}
		UUID currentFamilyId = resolveCurrentFamilyId(currentRawRefreshToken);
		return familyId.equals(currentFamilyId);
	}

	public int logoutAllSessions(@NonNull UUID userId) {
		Instant now = clock.instant();
		Integer revoked = transactionTemplate.execute(
			status -> refreshTokenRepository.revokeAllActiveByUserId(userId, now)
		);
		int count = revoked != null ? revoked : 0;
		UserEntity user = userRepository.findById(userId).orElse(null);
		if (user != null) {
			auditForUser(user, "AUTH_LOGOUT_ALL_SESSIONS", "USER", userId.toString(),
				SecurityAuditService.OUTCOME_SUCCESS, "revoked_tokens=" + count);
		}
		return count;
	}

	// ---- Private helpers structured by single level of abstraction ----

	private MfaVerificationOutcome verifySecondFactorIfEnabled(
		UserEntity user,
		@Nullable String totpCode,
		@Nullable String backupCode,
		Instant now
	) {
		if (!user.isTotpEnabled()) {
			return MfaVerificationOutcome.notRequired();
		}
		boolean hasTotp = totpCode != null && !totpCode.isBlank();
		boolean hasBackup = backupCode != null && !backupCode.isBlank();
		if (!hasTotp && !hasBackup) {
			countMfaOutcome("challenge_required");
			throw new MfaRequiredException("Two-factor authentication code is required");
		}
		if (hasTotp && user.getTotpSecretEncrypted() != null) {
			String rawSecret = secretCipher.decrypt(user.getTotpSecretEncrypted());
			OptionalLong matchedStep = TotpAuthenticator.verifyCode(rawSecret, totpCode, now, user.getTotpLastUsedStep());
			if (matchedStep.isPresent()) {
				countMfaOutcome("totp_success");
				return MfaVerificationOutcome.totpVerified(matchedStep.getAsLong());
			}
		}
		if (hasBackup) {
			List<String> storedHashes = deserializeStringList(user.getTotpBackupCodesHash());
			Optional<List<String>> remaining = TotpAuthenticator.consumeBackupCode(storedHashes, backupCode);
			if (remaining.isPresent()) {
				countMfaOutcome("backup_success");
				return MfaVerificationOutcome.backupVerified(remaining.get());
			}
		}
		FailureLockoutOutcome lockout = recordFailedLoginAttempt(user.getId(), now);
		countMfaOutcome("failure");
		countAuthAttempt("mfa_failure");
		if (lockout.newlyLocked()) {
			meterRegistry.counter("settlebook.auth.lockouts.total").increment();
		}
		auditForUser(user, lockout.newlyLocked() ? "AUTH_ACCOUNT_LOCKED" : "AUTH_MFA_FAILURE",
			"USER", user.getId().toString(),
			lockout.newlyLocked() ? SecurityAuditService.OUTCOME_LOCKED : SecurityAuditService.OUTCOME_FAILURE,
			"mfa_failed_attempts=" + lockout.attempts());
		throw new BadCredentialsException("Invalid credentials");
	}

	private AuthTokens commitSuccessfulLogin(
		UUID userId,
		UUID familyId,
		MfaVerificationOutcome mfaOutcome,
		@Nullable String clientIp,
		@Nullable String userAgentSummary,
		Instant now
	) {
		AuthTokens tokens = transactionTemplate.execute(status -> {
			UserEntity locked = userRepository.findForUpdateById(userId)
				.orElseThrow(() -> new BadCredentialsException("Invalid credentials"));
			if (locked.isLockedAt(now) || !locked.isEnabled()) {
				throw new BadCredentialsException("Invalid credentials");
			}
			locked.resetLoginLockout(now);
			if (mfaOutcome.verifiedStep() != null) {
				if (locked.getTotpLastUsedStep() != null && mfaOutcome.verifiedStep() <= locked.getTotpLastUsedStep()) {
					throw new BadCredentialsException("Invalid credentials");
				}
				locked.recordTotpUse(mfaOutcome.verifiedStep(), now);
			}
			if (mfaOutcome.usedBackupCode()) {
				locked.updateBackupCodesHash(serializeStringList(mfaOutcome.remainingBackupCodes()), now);
			}
			userRepository.saveAndFlush(locked);
			return issueSessionTokens(locked, familyId, clientIp, userAgentSummary, now);
		});
		if (tokens == null) {
			throw new IllegalStateException("Failed to persist session refresh token");
		}
		return tokens;
	}

	private void recordUnknownAccountFailure(String email) {
		countAuthAttempt("unknown_account");
		log.warn("Authentication failed: unknown account email={}", SecurityAuditService.maskEmail(email));
		securityAuditService.recordCommitted(null, AuditEventCommand.withActor(
			null,
			email,
			"ANONYMOUS",
			SecurityAuditService.CATEGORY_AUTH,
			"AUTH_LOGIN_FAILURE",
			"USER",
			SecurityAuditService.maskEmail(email),
			SecurityAuditService.OUTCOME_FAILURE,
			"unknown_account"
		));
	}

	private void recordLockedLoginAttempt(UserEntity user) {
		countAuthAttempt("locked");
		log.warn("Authentication blocked: account temporarily locked userId={}", user.getId());
		auditForUser(user, "AUTH_LOGIN_LOCKED", "USER", user.getId().toString(),
			SecurityAuditService.OUTCOME_LOCKED, "account_locked_until=" + user.getLockedUntil());
	}

	private void recordDisabledAccountFailure(UserEntity user, boolean tenantActive) {
		countAuthAttempt("disabled");
		log.warn("Authentication failed: userId={} enabled={} tenantActive={}",
			user.getId(), user.isEnabled(), tenantActive);
		auditForUser(user, "AUTH_LOGIN_FAILURE", "USER", user.getId().toString(),
			SecurityAuditService.OUTCOME_DENIED, !user.isEnabled() ? "account_disabled" : "tenant_inactive");
	}

	private void recordBadPasswordFailure(UserEntity user, Instant now) {
		FailureLockoutOutcome lockout = recordFailedLoginAttempt(user.getId(), now);
		countAuthAttempt(lockout.newlyLocked() ? "locked" : "failure");
		if (lockout.newlyLocked()) {
			meterRegistry.counter("settlebook.auth.lockouts.total").increment();
		}
		log.warn("Authentication failed: userId={} attempts={} newlyLocked={}",
			user.getId(), lockout.attempts(), lockout.newlyLocked());
		auditForUser(user, lockout.newlyLocked() ? "AUTH_ACCOUNT_LOCKED" : "AUTH_LOGIN_FAILURE",
			"USER", user.getId().toString(),
			lockout.newlyLocked() ? SecurityAuditService.OUTCOME_LOCKED : SecurityAuditService.OUTCOME_FAILURE,
			"failed_attempts=" + lockout.attempts());
	}

	private void handleRefreshTokenReuse(RefreshAttempt attempt, Instant now) {
		int revoked = revocationService.revokeFamilyImmediately(attempt.reuseFamilyId(), now); // ---- 1
		meterRegistry.counter("settlebook.auth.refresh_reuse.total").increment();
		log.warn("Refresh token reuse detected for familyId={} userId={}, revoked={}",
			attempt.reuseFamilyId(), attempt.reuseUserId(), revoked);
		securityAuditService.recordCommitted(attempt.reuseTenantId(), AuditEventCommand.withActor(
			attempt.reuseUserId(),
			"session:" + attempt.reuseUserId(),
			"USER",
			SecurityAuditService.CATEGORY_AUTH,
			"AUTH_REFRESH_REUSE_DETECTED",
			"REFRESH_FAMILY",
			attempt.reuseFamilyId().toString(),
			SecurityAuditService.OUTCOME_DENIED,
			"revoked_tokens=" + revoked
		));
	}

	private void auditForUser(
		UserEntity user,
		String action,
		String targetType,
		String targetId,
		String outcome,
		String detail
	) {
		securityAuditService.recordCommitted(user.getTenantId(), AuditEventCommand.withActor(
			user.getId(),
			user.getEmail(),
			user.getRole(),
			SecurityAuditService.CATEGORY_AUTH,
			action,
			targetType,
			targetId,
			outcome,
			detail
		));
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

	private boolean isTenantActive(@Nullable UUID tenantId) {
		if (tenantId == null) {
			return true; // SUPER_ADMIN is platform-scoped
		}
		return tenantRepository.findById(tenantId)
			.filter(tenant -> "ACTIVE".equals(tenant.getStatus()))
			.isPresent();
	}

	private @Nullable UUID resolveCurrentFamilyId(@Nullable String currentRawRefreshToken) {
		if (currentRawRefreshToken == null || currentRawRefreshToken.isBlank()) {
			return null;
		}
		return refreshTokenRepository.findByTokenHash(jwtTokenService.sha256Hex(currentRawRefreshToken))
			.map(RefreshTokenEntity::getFamilyId)
			.orElse(null);
	}

	private AuthTokens issueSessionTokens(
		UserEntity user,
		UUID familyId,
		@Nullable String clientIp,
		@Nullable String userAgentSummary,
		Instant now
	) {
		JwtTokenService.IssuedAccessToken access = jwtTokenService.issueAccessToken(user, now);
		String rawRefresh = jwtTokenService.generateOpaqueRefreshToken();
		String refreshHash = jwtTokenService.sha256Hex(rawRefresh); // ---- 2
		Instant refreshExpiresAt = now.plus(securityProperties.jwt().refreshTokenTtl());

		refreshTokenRepository.save(new RefreshTokenEntity(
			UUID.randomUUID(),
			user.getId(),
			user.getTenantId(),
			familyId,
			refreshHash,
			now,
			refreshExpiresAt,
			truncateNullable(clientIp, 64),
			truncateNullable(userAgentSummary, 128)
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

	private String serializeStringList(List<String> values) {
		try {
			return objectMapper.writeValueAsString(values);
		} catch (JacksonException ex) {
			throw new IllegalStateException("Failed to serialize backup code hashes", ex);
		}
	}

	private List<String> deserializeStringList(@Nullable String json) {
		if (json == null || json.isBlank()) {
			return List.of();
		}
		try {
			List<String> parsed = objectMapper.readValue(json, STRING_LIST_TYPE);
			return parsed != null ? parsed : List.of();
		} catch (JacksonException ex) {
			log.error("Corrupted backup codes JSON: {}", ex.getMessage());
			return List.of();
		}
	}

	private static @Nullable String truncateNullable(@Nullable String value, int maxLen) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
	}

	private void countAuthAttempt(String outcome) {
		meterRegistry.counter("settlebook.auth.attempts.total", "outcome", outcome).increment();
	}

	private void countMfaOutcome(String outcome) {
		meterRegistry.counter("settlebook.auth.mfa.total", "outcome", outcome).increment();
	}

	private record FailureLockoutOutcome(int attempts, boolean newlyLocked) {
	}

	private record MfaVerificationOutcome(
		@Nullable Long verifiedStep,
		boolean usedBackupCode,
		List<String> remainingBackupCodes
	) {
		static MfaVerificationOutcome notRequired() {
			return new MfaVerificationOutcome(null, false, List.of());
		}

		static MfaVerificationOutcome totpVerified(long step) {
			return new MfaVerificationOutcome(step, false, List.of());
		}

		static MfaVerificationOutcome backupVerified(List<String> remaining) {
			return new MfaVerificationOutcome(null, true, remaining);
		}
	}

	private record RefreshAttempt(AuthTokens tokens, UUID reuseFamilyId, UUID reuseUserId, UUID reuseTenantId) {
		static RefreshAttempt rotated(AuthTokens tokens) {
			return new RefreshAttempt(tokens, null, null, null);
		}

		static RefreshAttempt reuseDetected(UUID familyId, UUID userId, UUID tenantId) {
			return new RefreshAttempt(null, familyId, userId, tenantId);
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

// ======== 노트 ========
// 1 재사용 탐지 시 독립 트랜잭션 세션 패밀리 폐기
//   설명: 이미 회전된 토큰(rotatedAt != null)이 재사용되면 직후 BadCredentialsException을 던져 현재 트랜잭션을 롤백하므로,
//     폐기 결과를 영속화하려면 REQUIRES_NEW 전파의 RefreshTokenRevocationService로 먼저 커밋해야 한다.
//   관련: RefreshTokenRevocationService.java, M2SecurityAndRulesIntegrationTest.java
//   개념: 리프레시 토큰 회전 재사용 탐지(Refresh Token Reuse Detection), 트랜잭션 격리(REQUIRES_NEW)
// 2 리프레시 토큰 평문 비저장 불변식
//   설명: 불투명 리프레시 토큰의 원문은 클라이언트에 한 번만 전달하고 데이터베이스에는 SHA-256 16진수 해시만 저장해,
//     저장소 읽기 침해가 발생해도 유효 세션 토큰을 복원할 수 없도록 차단한다.
//   관련: JwtTokenService.java, RefreshTokenEntity.java
//   개념: 암호학적 해시 저장(Hashed Token Storage)
