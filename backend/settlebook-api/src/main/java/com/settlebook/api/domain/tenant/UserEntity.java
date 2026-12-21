// ---
// title: settlebook-api/domain/tenant/UserEntity
// description: '콘솔 로그인 인증과 역할 기반 접근 제어 대상 사용자 계정을 표현하는 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] 정산 콘솔 사용자의 이메일·비밀번호 해시·소속 테넌트·역할(SUPER_ADMIN, TENANT_ADMIN,
//   FINANCE_VIEWER)·활성 상태와 연속 로그인 실패 잠금(안전성 확보조치 기준 제5조 제6항)을
//   영속화해 JSON 웹 토큰 발급과 역할 기반 접근 제어를 안전하게 집행해야 한다.
// [동작] users 테이블에 매핑되며 SUPER_ADMIN은 테넌트 소속이 없으므로 tenantId가 null을 허용한다.
//   recordFailedLogin()으로 연속 실패 횟수를 누적해 임계 도달 시 lockedUntil을 설정하고,
//   resetLoginLockout()·clearLockoutOnly()로 정상 로그인 또는 관리자 확인 후 잠금을 해제한다.
// [확인] Hibernate 7 ddl-auto=validate, M2SecurityAndRulesIntegrationTest, M3HardeningAndEdgeCaseTest,
//   ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 로그인 시점에는 테넌트 문맥 확정 전 조회가 필요해 행 수준 보안 대상 테이블에서는 제외된다.

package com.settlebook.api.domain.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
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
public class UserEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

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
		this.role = role;
		this.enabled = enabled;
		this.updatedAt = now;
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
}
