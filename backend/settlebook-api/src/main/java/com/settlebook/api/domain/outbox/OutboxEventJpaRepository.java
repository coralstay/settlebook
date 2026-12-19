// ---
// title: settlebook-api/domain/outbox/OutboxEventJpaRepository
// description: 'OutboxEventEntity 단건 생성·조회 및 비관적 잠금 상태 전이를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-18'
// updated_date: '2026-12-19'
// ---
// [왜] 아웃박스 행의 단건 적재와 발행 완료/재시도 상태 전이 시 임대 만료 워커의 중복 덮어쓰기를
//   Spring Data JPA 비관적 행 잠금 경계로 안전하게 차단해야 한다.
// [동작] 기본 JpaRepository CRUD와 findForUpdateById(@Lock PESSIMISTIC_WRITE)를 제공한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M3PubSubEmulatorIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 배치 단위 비차단 선점(FOR UPDATE SKIP LOCKED)은 OutboxMessageRepository의 jOOQ 경로가 담당한다.

package com.settlebook.api.domain.outbox;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventJpaRepository extends JpaRepository<OutboxEventEntity, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT o FROM OutboxEventEntity o WHERE o.id = :id")
	Optional<OutboxEventEntity> findForUpdateById(@Param("id") UUID id);
}
