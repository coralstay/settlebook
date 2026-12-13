// ---
// title: settlebook-api/domain/tenant/TenantEntity
// description: '다중 테넌트 격리의 최상위 단위인 프랜차이즈 본사(테넌트) JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 모든 가맹점·정산 규칙·원장·전표·대사 데이터의 소유 경계이자 웹훅 헤더의 테넌트 코드 해석
//   기준이 되는 최상위 테넌트 마스터 엔티티가 필요하다.
// [동작] tenants 테이블에 매핑되며 유일 코드(code), 상호(name), 상태(ACTIVE, SUSPENDED, ARCHIVED),
//   생성·수정 시각을 보관한다. 최상위 루트 테이블이므로 행 수준 보안 정책 대상에서 제외되며, 웹훅
//   필터가 code와 ACTIVE 상태를 확인해 테넌트 문맥을 초기화한다.
// [확인] Hibernate 7 ddl-auto=validate, M1FoundationIntegrationTest·M2SecurityAndRulesIntegrationTest·
//   M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest(SUSPENDED 테넌트 웹훅 401 차단)·
//   M3PubSubEmulatorIntegrationTest·M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로
//   검증됨.
// [한계] 테넌트 정지·보관 상태 전환 메서드는 제공하지 않으며, status를 열거형 대신 문자열로 유지해
//   값 유효성을 데이터베이스 CHECK 제약과 호출부의 ACTIVE 문자열 비교에 의존한다.

package com.settlebook.api.domain.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenants")
public class TenantEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "code", nullable = false, unique = true, length = 64)
	private String code;

	@Column(name = "name", nullable = false, length = 200)
	private String name;

	@Column(name = "status", nullable = false, length = 32)
	private String status;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected TenantEntity() {
	}

	public TenantEntity(UUID id, String code, String name, String status, Instant createdAt, Instant updatedAt) {
		this.id = id;
		this.code = code;
		this.name = name;
		this.status = status;
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
	}

	public UUID getId() {
		return id;
	}

	public String getCode() {
		return code;
	}

	public String getName() {
		return name;
	}

	public String getStatus() {
		return status;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
