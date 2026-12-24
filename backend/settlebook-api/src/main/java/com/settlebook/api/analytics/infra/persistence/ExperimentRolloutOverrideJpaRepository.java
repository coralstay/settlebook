// ---
// title: settlebook-api/analytics/infra/persistence/ExperimentRolloutOverrideJpaRepository
// description: '테넌트별 A/B 실험 롤아웃 오버라이드 단건 쓰기·조회용 Spring Data JPA 리포지토리'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] A/B 실험 트래픽 비율 오버라이드의 단건 조회·저장을 JPA 애그리거트 경계로 통제해 @Version 낙관적 잠금과
//   행 수준 보안 트랜잭션을 일관되게 보장해야 한다.
// [동작] tenantId와 experimentKey 유니크 키 기준 조회(findByTenantIdAndExperimentKey)를 제공한다.
// [확인] UxAnalyticsIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor RLS 트랜잭션 내부에서 호출해야 한다.

package com.settlebook.api.analytics.infra.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExperimentRolloutOverrideJpaRepository extends JpaRepository<ExperimentRolloutOverrideEntity, UUID> {

	Optional<ExperimentRolloutOverrideEntity> findByTenantIdAndExperimentKey(UUID tenantId, String experimentKey);
}
