// ---
// title: settlebook-api/domain/settlement/ReconciliationRunJpaRepository
// description: '3자 대사 실행 감사 스냅샷(ReconciliationRunEntity) 단건 영속화를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-18'
// updated_date: '2026-12-19'
// ---
// [왜] jOOQ로 집계된 3자 대사 결과를 순수 DDD ReconciliationSnapshot으로 판정한 뒤
//   단건 불변 감사 스냅샷 저장을 Spring Data JPA 쓰기 경계로 통일한다.
// [동작] JpaRepository<ReconciliationRunEntity, UUID>로 단건 저장(saveAndFlush)을 제공한다.
// [확인] M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 3자 대사 원천 다중 테이블 집계와 기간 조회는 ReconciliationRepository의 jOOQ 경로가 담당한다.

package com.settlebook.api.domain.settlement;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationRunJpaRepository extends JpaRepository<ReconciliationRunEntity, UUID> {
}
