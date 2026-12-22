// ---
// title: settlebook-api/domain/auth/RefreshTokenEntity
// description: '리프레시 토큰 회전과 재사용 탐지 기반 세션 패밀리 철회를 위한 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] HttpOnly 쿠키 기반 리프레시 토큰의 1회성 회전을 추적하고 이미 회전된 토큰이 재사용될 때
//   같은 패밀리의 전체 세션을 즉시 철회하려면 토큰 해시와 상태 시각을 영속화해야 한다.
// [동작] V3 마이그레이션의 refresh_tokens 테이블에 매핑되며 식별·토큰 해시·만료 필드는 생성 후 불변
//   (updatable = false)으로 두고, markRotated(now)와 markRevoked(now) 메서드로 회전·철회 시각만
//   기록한다. SUPER_ADMIN 계정은 테넌트에 속하지 않으므로 tenantId 컬럼은 null을 허용한다.
// [확인] SettlebookApiApplicationTests 및 통합 테스트 기동 시 Hibernate 7 ddl-auto=validate로 스키마
//   정합성이 검증되며, M2SecurityAndRulesIntegrationTest에서 로그인·회전·재사용 시 패밀리 철회가,
//   ArchitectureBoundaryTest에서 도메인 패키지 격리 규칙이 검증됨.
// [한계] 평문 토큰이 아닌 해시(64자)만 저장하므로 원본 토큰 복원은 불가하며, 만료되거나 철회된 과거
//   행의 자동 정리(유효 기간 만료 삭제) 기능은 이 엔티티에 포함되어 있지 않다. 또한 로그인·갱신 시점에 테넌트
//   문맥 확정 전 조회가 필요해 PostgreSQL 행 수준 보안 대상 테이블에서는 제외되어 있다.

package com.settlebook.api.domain.auth;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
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
@Table(name = "refresh_tokens")
public class RefreshTokenEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "tenant_id", updatable = false)
	private UUID tenantId;

	@Column(name = "family_id", nullable = false, updatable = false)
	private UUID familyId;

	@ToString.Exclude
	@Column(name = "token_hash", nullable = false, unique = true, length = 64, updatable = false)
	private String tokenHash;

	@Column(name = "issued_at", nullable = false, updatable = false)
	private Instant issuedAt;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "rotated_at")
	private Instant rotatedAt;

	@Column(name = "revoked_at")
	private Instant revokedAt;

	@Nullable
	@Column(name = "client_ip", length = 64, updatable = false)
	private String clientIp;

	@Nullable
	@Column(name = "user_agent_summary", length = 128, updatable = false)
	private String userAgentSummary;

	public RefreshTokenEntity(
		UUID id,
		UUID userId,
		UUID tenantId,
		UUID familyId,
		String tokenHash,
		Instant issuedAt,
		Instant expiresAt
	) {
		this(id, userId, tenantId, familyId, tokenHash, issuedAt, expiresAt, null, null);
	}

	public RefreshTokenEntity(
		UUID id,
		UUID userId,
		UUID tenantId,
		UUID familyId,
		String tokenHash,
		Instant issuedAt,
		Instant expiresAt,
		@Nullable String clientIp,
		@Nullable String userAgentSummary
	) {
		this.id = id;
		this.userId = userId;
		this.tenantId = tenantId;
		this.familyId = familyId;
		this.tokenHash = tokenHash;
		this.issuedAt = issuedAt;
		this.expiresAt = expiresAt;
		this.clientIp = clientIp;
		this.userAgentSummary = userAgentSummary;
	}

	public void markRotated(Instant now) {
		Objects.requireNonNull(now, "now must not be null");
		if (this.revokedAt != null) {
			throw new IllegalStateException("Cannot rotate an already revoked refresh token");
		}
		this.rotatedAt = now;
	}

	public void markRevoked(Instant now) {
		this.revokedAt = Objects.requireNonNull(now, "now must not be null");
	}
}
