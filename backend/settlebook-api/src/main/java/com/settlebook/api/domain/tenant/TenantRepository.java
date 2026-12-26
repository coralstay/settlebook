// ---
// title: settlebook-api/domain/tenant/TenantRepository
// description: '테넌트 코드 기준 조회·활성 테넌트 식별자 조회 및 마스터 영속화를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 웹훅 서명 검증·인증·아웃박스 워커가 테넌트 마스터 조회를 Spring Data JPA 단일 경계로 일관 수행해야 한다.
// [동작] JpaRepository<TenantEntity, UUID>, findByCode(code), findIdsByStatus(status)를 제공한다.
// [확인] M1~M4 통합 테스트 및 ArchitectureBoundaryTest로 검증한다.
// [한계] tenants 테이블은 행 수준 보안 대상이 아니므로 호출부가 ACTIVE 상태 여부를 명시 검증한다.

package com.settlebook.api.domain.tenant;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TenantRepository extends JpaRepository<TenantEntity, UUID> {

	Optional<TenantEntity> findByCode(String code);

	@Query("SELECT t.id FROM TenantEntity t WHERE t.status = :status")
	List<UUID> findIdsByStatus(@Param("status") String status);

	@Query("SELECT t.id FROM TenantEntity t")
	List<UUID> findAllIds();
}
