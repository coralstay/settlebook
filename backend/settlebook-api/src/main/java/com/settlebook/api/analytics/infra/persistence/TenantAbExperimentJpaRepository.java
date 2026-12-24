// ---
// title: settlebook-api/analytics/infra/persistence/TenantAbExperimentJpaRepository
// description: '테넌트별 동적 A/B 실험 설계 레지스트리 단건 쓰기·목록 조회용 Spring Data JPA 리포지토리'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 테넌트 ID별 A/B 실험 정의의 생성·수정·조회를 JPA 애그리거트 경계와 행 수준 보안(RLS) 아래 통제해야 한다.
// [동작] tenantId 기준 생성 역순 목록 조회, (tenantId, experimentKey) 단건 조회, 테넌트당 등록 건수 집계를 제공한다.
// [확인] UxAnalyticsIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor RLS 트랜잭션 내부에서 호출해야 한다.

package com.settlebook.api.analytics.infra.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantAbExperimentJpaRepository extends JpaRepository<TenantAbExperimentEntity, UUID> {

	List<TenantAbExperimentEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

	Optional<TenantAbExperimentEntity> findByTenantIdAndExperimentKey(UUID tenantId, String experimentKey);

	long countByTenantId(UUID tenantId);
}
