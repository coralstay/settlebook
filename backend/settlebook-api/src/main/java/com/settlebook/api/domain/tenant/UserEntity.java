// ---
// title: settlebook-api/domain/tenant/UserEntity
// description: '콘솔 로그인 인증과 역할 기반 접근 제어 대상 사용자 계정을 표현하는 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 정산 콘솔 사용자의 이메일·비밀번호 해시·소속 테넌트·역할(SUPER_ADMIN, TENANT_ADMIN,
//   FINANCE_VIEWER)·활성 상태·연속 로그인 실패 잠금(안전성 확보조치 기준 제5조 제6항)·TOTP 2차 인증
//   상태(제6조 제2항)·계약 종료 오프보딩 비식별화(개인정보 보호법 제21조)를 영속화해야 한다.
// [동작] users 테이블에 매핑되며 SUPER_ADMIN은 테넌트 소속이 없으므로 tenantId가 null을 허용한다.
//   잠금·비밀번호 변경·TOTP 등록/활성/사용기록/비활성·오프보딩 비식별화는 의도가 드러나는 도메인 메서드로만 전이한다.
// [확인] Hibernate 7 ddl-auto=validate, M2SecurityAndRulesIntegrationTest, M3HardeningAndEdgeCaseTest,
//   ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 로그인 시점에는 테넌트 문맥 확정 전 조회가 필요해 행 수준 보안 대상 테이블에서는 제외된다.

package com.settlebook.api.domain.tenant;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.jspecify.annotations.Nullable;

@Getter
@ToString
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "users")
public class UserEntity extends AssignedIdEntity<UUID> {

	private static final Set<String> ALLOWED_ROLES = Set.of("SUPER_ADMIN", "TENANT_ADMIN", "FINANCE_VIEWER");

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "tenant_id")
	private UUID tenantId;

	@Column(name = "email", nullable = false, unique = true, length = 255)
	private String email;

	@ToString.Exclude
	@Column(name = "password_hash", nullable = false, length = 255)
	private String passwordHash;

	@Column(name = "role", nullable = false, length = 32)
	private String role;

	@Column(name = "enabled", nullable = false)
	private boolean enabled;

	@Column(name = "failed_login_attempts", nullable = false)
	private int failedLoginAttempts;

	@Nullable
	@Column(name = "locked_until")
	private Instant lockedUntil;

	@Nullable
	@Column(name = "password_changed_at")
	private Instant passwordChangedAt;

	@ToString.Exclude
	@Nullable
	@Column(name = "totp_secret_encrypted", length = 512)
	private String totpSecretEncrypted;

	@Column(name = "totp_enabled", nullable = false)
	private boolean totpEnabled;

	@Nullable
	@Column(name = "totp_verified_at")
	private Instant totpVerifiedAt;

	@Nullable
	@Column(name = "totp_last_used_step")
	private Long totpLastUsedStep;

	@ToString.Exclude
	@Nullable
	@Column(name = "totp_backup_codes_hash")
	private String totpBackupCodesHash;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public UserEntity(
		UUID id,
		UUID tenantId,
		String email,
		String passwordHash,
		String role,
		boolean enabled,
		Instant createdAt,
		Instant updatedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.email = email;
		this.passwordHash = passwordHash;
		this.role = role;
		this.enabled = enabled;
		this.failedLoginAttempts = 0;
		this.lockedUntil = null;
		this.passwordChangedAt = createdAt;
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
	}

	public void updateAccess(String role, boolean enabled, Instant now) {
		if (role == null || !ALLOWED_ROLES.contains(role)) {
			throw new IllegalArgumentException("Unsupported user role: " + role);
		}
		this.role = role;
		this.enabled = enabled;
		this.updatedAt = Objects.requireNonNull(now, "now must not be null");
	}

	public boolean isLockedAt(Instant now) {
		return lockedUntil != null && lockedUntil.isAfter(now);
	}

	/**
	 * Records a failed authentication attempt and locks the account once consecutive failures reach maxAttempts.
	 * Returns true if this attempt triggered a new lockout window.
	 */
	public boolean recordFailedLogin(int maxAttempts, Duration lockoutDuration, Instant now) {
		if (lockedUntil != null && !lockedUntil.isAfter(now)) {
			// Prior lockout window has expired; restart attempt counter cleanly
			this.failedLoginAttempts = 0;
			this.lockedUntil = null;
		}
		this.failedLoginAttempts += 1;
		this.updatedAt = now;
		if (this.failedLoginAttempts >= maxAttempts) {
			this.lockedUntil = now.plus(lockoutDuration);
			return true;
		}
		return false;
	}

	public void resetLoginLockout(Instant now) {
		if (this.failedLoginAttempts != 0 || this.lockedUntil != null) {
			this.failedLoginAttempts = 0;
			this.lockedUntil = null;
			this.updatedAt = now;
		}
	}

	public void clearLockoutOnly(Instant now) {
		this.failedLoginAttempts = 0;
		this.lockedUntil = null;
		this.updatedAt = now;
	}

	public void changePassword(String newPasswordHash, Instant now) {
		this.passwordHash = newPasswordHash;
		this.passwordChangedAt = now;
		this.failedLoginAttempts = 0;
		this.lockedUntil = null;
		this.updatedAt = now;
	}

	public void beginTotpEnrollment(String encryptedSecret, Instant now) {
		this.totpSecretEncrypted = encryptedSecret;
		this.totpEnabled = false;
		this.totpVerifiedAt = null;
		this.totpLastUsedStep = null;
		this.totpBackupCodesHash = null;
		this.updatedAt = now;
	}

	public void activateTotp(long verifiedStep, String backupCodesHashJson, Instant now) {
		this.totpEnabled = true;
		this.totpVerifiedAt = now;
		this.totpLastUsedStep = verifiedStep;
		this.totpBackupCodesHash = backupCodesHashJson;
		this.updatedAt = now;
	}

	public void recordTotpUse(long step, Instant now) {
		this.totpLastUsedStep = step;
		this.updatedAt = now;
	}

	public void updateBackupCodesHash(String backupCodesHashJson, Instant now) {
		this.totpBackupCodesHash = backupCodesHashJson;
		this.updatedAt = now;
	}

	public void rewrapTotpSecret(String reencryptedSecret, Instant now) {
		if (reencryptedSecret == null || reencryptedSecret.isBlank()) {
			throw new IllegalArgumentException("Re-encrypted TOTP secret must not be blank");
		}
		this.totpSecretEncrypted = reencryptedSecret;
		this.updatedAt = Objects.requireNonNull(now, "now must not be null");
	}

	public void disableTotp(Instant now) {
		this.totpSecretEncrypted = null;
		this.totpEnabled = false;
		this.totpVerifiedAt = null;
		this.totpLastUsedStep = null;
		this.totpBackupCodesHash = null;
		this.updatedAt = now;
	}

	public void offboardAndAnonymize(String unusablePasswordHash, boolean anonymizeEmail, Instant now) {
		this.enabled = false;
		this.passwordHash = unusablePasswordHash;
		this.failedLoginAttempts = 0;
		this.lockedUntil = null;
		this.totpSecretEncrypted = null;
		this.totpEnabled = false;
		this.totpVerifiedAt = null;
		this.totpLastUsedStep = null;
		this.totpBackupCodesHash = null;
		if (anonymizeEmail) {
			this.email = "offboarded-" + this.id + "@anonymized.invalid";
		}
		this.updatedAt = now;
	}
}
