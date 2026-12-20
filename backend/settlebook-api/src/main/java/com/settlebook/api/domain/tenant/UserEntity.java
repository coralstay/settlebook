// ---
// title: settlebook-api/domain/tenant/UserEntity
// description: '콘솔 로그인 인증과 역할 기반 접근 제어 대상 사용자 계정을 표현하는 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-20'
// ---
// [왜] 정산 콘솔 사용자의 이메일·비밀번호 해시·소속 테넌트·역할(SUPER_ADMIN, TENANT_ADMIN,
//   FINANCE_VIEWER)·활성 상태를 영속화해 JSON 웹 토큰 발급과 역할 기반 접근 제어를 지원해야 한다.
// [동작] users 테이블에 매핑되며 SUPER_ADMIN은 테넌트 소속이 없으므로 tenantId가 null을 허용한다.
//   이메일 유일 제약과 역할·테넌트 일관성 제약(chk_users_tenant_role)은 데이터베이스 스키마에 정의되며,
//   로그인 시점에는 테넌트 문맥 확정 전 조회가 필요해 행 수준 보안 대상 테이블에서는 제외된다.
// [확인] Hibernate 7 ddl-auto=validate, M2SecurityAndRulesIntegrationTest(TENANT_ADMIN·FINANCE_VIEWER
//   로그인 및 권한 분기), M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest(enabled=false
//   비활성 계정 로그인 401 차단), M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로
//   검증됨.
// [한계] 비밀번호 변경·계정 비활성화·역할 변경 도메인 메서드가 구현되어 있지 않으며, SUPER_ADMIN의
//   tenantId null 규칙과 허용 역할 검증은 엔티티 생성자가 아닌 데이터베이스 CHECK 제약에 의존한다.

package com.settlebook.api.domain.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;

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
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
	}

	public void updateAccess(String role, boolean enabled, Instant now) {
		this.role = role;
		this.enabled = enabled;
		this.updatedAt = now;
	}
}
