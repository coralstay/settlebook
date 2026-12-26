// ---
// title: settlebook-api/security/application/SecondFactorVerificationService
// description: 'RFC 6238 TOTP·1회용 복구 코드 검증, 백업 코드 직렬화 및 연속 로그인 실패 잠금 기록을 전담하는 인증 보조 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] AuthService와 AccountSecurityService가 중복·상호 참조하던 TOTP 2차 인증 검증, 복구 코드 JSON 직렬화,
//   5회 연속 실패 계정 잠금 로직을 독립 서비스로 분리해 단일 책임과 낮은 인지부하를 확보해야 한다.
// [동작] verifySecondFactorIfEnabled()는 TOTP 코드 또는 1회용 복구 코드를 검증하고 실패 시 잠금 카운터를 증가시키며,
//   recordFailedLoginAttempt()는 비관적 잠금 아래 실패 횟수 누적과 15분 잠금 전이를 원자 커밋한다.
// [확인] ComplianceHardeningIntegrationTest, TotpAuthenticatorTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] TOTP 신규 등록·해제 생명주기는 AccountSecurityService가 담당한다.

package com.settlebook.api.security.application;

import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.security.infra.crypto.TotpAuthenticator;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Cohesive MFA verification and consecutive-failure account lockout service shared by AuthService
 * and AccountSecurityService.
 */
@Slf4j
@Service
public class SecondFactorVerificationService {

	private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() { };

	private final UserRepository userRepository;
	private final WebhookSecretProtector secretCipher;
	private final SessionTokenService sessionTokenService;
	private final ObjectMapper objectMapper;
	private final MeterRegistry meterRegistry;
	private final TransactionTemplate transactionTemplate;

	public SecondFactorVerificationService(
		UserRepository userRepository,
		WebhookSecretProtector secretCipher,
		SessionTokenService sessionTokenService,
		ObjectMapper objectMapper,
		MeterRegistry meterRegistry,
		PlatformTransactionManager transactionManager
	) {
		this.userRepository = userRepository;
		this.secretCipher = secretCipher;
		this.sessionTokenService = sessionTokenService;
		this.objectMapper = objectMapper;
		this.meterRegistry = meterRegistry;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}

	AuthService.MfaVerificationOutcome verifySecondFactorIfEnabled(
		UserEntity user,
		@Nullable String totpCode,
		@Nullable String backupCode,
		Instant currentInstant
	) {
		if (!user.isTotpEnabled()) {
			return AuthService.MfaVerificationOutcome.notRequired();
		}
		String normalizedTotp = blankToNull(totpCode);
		String normalizedBackup = blankToNull(backupCode);
		if (normalizedTotp == null && normalizedBackup == null) {
			countMfaOutcome("challenge_required");
			throw new MfaRequiredException("Two-factor authentication code is required");
		}
		Optional<AuthService.MfaVerificationOutcome> verified = tryVerifyTotpCode(user, normalizedTotp, currentInstant)
			.or(() -> tryMatchBackupCode(user, normalizedBackup));
		if (verified.isPresent()) {
			return verified.get();
		}
		recordMfaFailureAndThrow(user, currentInstant);
		throw new BadCredentialsException("Invalid credentials");
	}

	/**
	 * Atomically consumes a single-use backup code against a FOR-UPDATE locked user row so concurrent logins
	 * can never replay the same backup code or resurrect another concurrently consumed code.
	 */
	int consumeBackupCodeOnLockedUser(UserEntity lockedUser, String rawBackupCode, Instant currentInstant) {
		List<String> freshHashes = deserializeBackupCodeHashes(lockedUser.getTotpBackupCodesHash());
		List<String> remainingHashes = TotpAuthenticator.consumeBackupCode(freshHashes, rawBackupCode)
			.orElseThrow(() -> new BadCredentialsException("Invalid credentials"));
		lockedUser.updateBackupCodesHash(serializeBackupCodeHashes(remainingHashes), currentInstant);
		return remainingHashes.size();
	}

	private static @Nullable String blankToNull(@Nullable String candidate) {
		return (candidate == null || candidate.isBlank()) ? null : candidate;
	}

	FailureLockoutOutcome recordFailedLoginAttempt(UUID userId, Instant currentInstant) {
		FailureLockoutOutcome outcome = transactionTemplate.execute(status -> {
			UserEntity lockedUser = userRepository.findForUpdateById(userId).orElse(null);
			if (lockedUser == null) {
				return new FailureLockoutOutcome(0, false);
			}
			boolean newlyLocked = lockedUser.recordFailedLogin(
				AuthService.MAX_FAILED_LOGIN_ATTEMPTS,
				AuthService.ACCOUNT_LOCKOUT_DURATION,
				currentInstant
			);
			userRepository.saveAndFlush(lockedUser);
			return new FailureLockoutOutcome(lockedUser.getFailedLoginAttempts(), newlyLocked);
		});
		return outcome != null ? outcome : new FailureLockoutOutcome(0, false);
	}

	void recordLockoutMetricIfLocked(boolean newlyLocked) {
		if (newlyLocked) {
			meterRegistry.counter("settlebook.auth.lockouts.total").increment();
		}
	}

	void countMfaOutcome(String outcome) {
		meterRegistry.counter("settlebook.auth.mfa.total", "outcome", outcome).increment();
	}

	String serializeBackupCodeHashes(List<String> backupCodeHashes) {
		try {
			return objectMapper.writeValueAsString(backupCodeHashes);
		} catch (JacksonException serializationException) {
			throw new IllegalStateException("Failed to serialize backup code hashes", serializationException);
		}
	}

	private Optional<AuthService.MfaVerificationOutcome> tryVerifyTotpCode(
		UserEntity user,
		@Nullable String totpCode,
		Instant currentInstant
	) {
		if (totpCode == null || user.getTotpSecretEncrypted() == null) {
			return Optional.empty();
		}
		String rawSecret = secretCipher.decrypt(user.getTotpSecretEncrypted());
		OptionalLong matchedStep = TotpAuthenticator.verifyCode(
			rawSecret,
			totpCode,
			currentInstant,
			user.getTotpLastUsedStep()
		);
		if (matchedStep.isEmpty()) {
			return Optional.empty();
		}
		countMfaOutcome("totp_success");
		return Optional.of(AuthService.MfaVerificationOutcome.totpVerified(matchedStep.getAsLong()));
	}

	private Optional<AuthService.MfaVerificationOutcome> tryMatchBackupCode(
		UserEntity user,
		@Nullable String backupCode
	) {
		if (backupCode == null) {
			return Optional.empty();
		}
		List<String> storedHashes = deserializeBackupCodeHashes(user.getTotpBackupCodesHash());
		Optional<List<String>> remainingHashes = TotpAuthenticator.consumeBackupCode(storedHashes, backupCode);
		if (remainingHashes.isEmpty()) {
			return Optional.empty();
		}
		countMfaOutcome("backup_success");
		return Optional.of(AuthService.MfaVerificationOutcome.backupVerified(backupCode));
	}

	private void recordMfaFailureAndThrow(UserEntity user, Instant currentInstant) {
		FailureLockoutOutcome lockout = recordFailedLoginAttempt(user.getId(), currentInstant);
		countMfaOutcome("failure");
		sessionTokenService.countAuthAttempt("mfa_failure");
		recordLockoutMetricIfLocked(lockout.newlyLocked());
		sessionTokenService.auditForUser(
			user,
			lockout.newlyLocked() ? "AUTH_ACCOUNT_LOCKED" : "AUTH_MFA_FAILURE",
			"USER",
			user.getId().toString(),
			lockout.newlyLocked() ? SecurityAuditService.OUTCOME_LOCKED : SecurityAuditService.OUTCOME_FAILURE,
			"mfa_failed_attempts=" + lockout.attempts()
		);
	}

	private List<String> deserializeBackupCodeHashes(@Nullable String rawJson) {
		if (rawJson == null || rawJson.isBlank()) {
			return List.of();
		}
		try {
			List<String> parsed = objectMapper.readValue(rawJson, STRING_LIST_TYPE);
			return parsed != null ? parsed : List.of();
		} catch (JacksonException parseException) {
			log.error("Corrupted backup codes JSON: {}", parseException.getMessage());
			return List.of();
		}
	}

	record FailureLockoutOutcome(int attempts, boolean newlyLocked) {
	}
}
