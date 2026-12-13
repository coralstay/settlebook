// ---
// title: settlebook-api/domain/tenant/StoreRepository
// description: '가맹점 엔티티(StoreEntity)의 저장과 테넌트별 목록 조회용 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 로컬 시더와 통합 테스트에서 테넌트 소속 매장을 영속화하고 필요 시 특정 테넌트의 매장 목록을
//   조회할 Spring Data JPA 저장소가 필요하다.
// [동작] JpaRepository<StoreEntity, UUID>를 확장해 기본 저장 메서드를 제공하며 findAllByTenantId로
//   테넌트 식별자 기준 매장 목록 조회 파생 메서드를 선언한다.
// [확인] saveAndFlush 저장과 행 수준 보안 WITH CHECK 위반 차단이 M1FoundationIntegrationTest·
//   M2SecurityAndRulesIntegrationTest·M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest·
//   M3PubSubEmulatorIntegrationTest·M4ReconciliationAndQueryOptimizationTest와 ArchitectureBoundaryTest로
//   검증됨. findAllByTenantId 메서드는 현재 호출처와 전용 테스트가 없어 미검증.
// [한계] stores 테이블에 강제 행 수준 보안이 적용되어 있으므로 반드시 TenantTransactionExecutor 안에서
//   호출해야 하며, 테넌트 문맥 없이 호출하면 저장 실패 또는 빈 목록을 반환한다.

package com.settlebook.api.domain.tenant;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreRepository extends JpaRepository<StoreEntity, UUID> {
	List<StoreEntity> findAllByTenantId(UUID tenantId);
}
