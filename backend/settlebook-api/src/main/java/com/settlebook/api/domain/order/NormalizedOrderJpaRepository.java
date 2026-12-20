// ---
// title: settlebook-api/domain/order/NormalizedOrderJpaRepository
// description: '정규화 주문 취소 시 비관적 행 잠금 조회 및 상태 전이 영속화를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-18'
// updated_date: '2026-12-20'
// ---
// [왜] 주문 취소 웹훅 처리 시 동시 중복 취소를 막는 비관적 행 잠금과 단건 상태 전이를
//   Spring Data JPA 단건 트랜잭션 경계에서 일관되게 처리해야 한다.
// [동작] findForUpdateByPlatformCodeAndExternalOrderId(@Lock PESSIMISTIC_WRITE) 및 기본 JpaRepository 단건 조회·저장을 제공한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 호출해야 한다.

package com.settlebook.api.domain.order;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NormalizedOrderJpaRepository extends JpaRepository<NormalizedOrderEntity, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
		SELECT o
		  FROM NormalizedOrderEntity o
		 WHERE o.platformCode = :platformCode
		   AND o.externalOrderId = :externalOrderId
		""")
	Optional<NormalizedOrderEntity> findForUpdateByPlatformCodeAndExternalOrderId(
		@Param("platformCode") String platformCode,
		@Param("externalOrderId") String externalOrderId
	);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT o FROM NormalizedOrderEntity o WHERE o.id = :id")
	Optional<NormalizedOrderEntity> findForUpdateById(@Param("id") UUID id);
}
