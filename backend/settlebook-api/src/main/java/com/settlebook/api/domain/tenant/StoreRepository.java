// ---
// title: settlebook-api/domain/tenant/StoreRepository
// description: '가맹점 엔티티(StoreEntity) 저장·테넌트별 조회·주문 수집 시 매장 단위 비관적 잠금을 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 테넌트 소속 매장을 영속화·조회하고, 동일 매장의 동시 주문 처리 시 구간 누진 로열티 Write Skew를
//   차단하는 매장 단위 비관적 행 잠금(PESSIMISTIC_WRITE)을 JPA 단건 트랜잭션 경계로 일관 제공해야 한다.
// [동작] JpaRepository<StoreEntity, UUID>, findAllByTenantId, findForUpdateByStoreCode(@Lock PESSIMISTIC_WRITE)를 제공한다.
// [확인] M1~M4 통합 테스트, ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] stores 테이블에 강제 행 수준 보안이 적용되어 있으므로 반드시 TenantTransactionExecutor 안에서 호출해야 한다.

package com.settlebook.api.domain.tenant;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StoreRepository extends JpaRepository<StoreEntity, UUID> {

	List<StoreEntity> findAllByTenantId(UUID tenantId);

	List<StoreEntity> findAllByTenantIdOrderByCreatedAtAsc(UUID tenantId);

	Optional<StoreEntity> findByIdAndTenantId(UUID id, UUID tenantId);

	Optional<StoreEntity> findByTenantIdAndStoreCodeIgnoreCase(UUID tenantId, String storeCode);

	Optional<StoreEntity> findByStoreCode(String storeCode);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM StoreEntity s WHERE s.storeCode = :storeCode")
	Optional<StoreEntity> findForUpdateByStoreCode(@Param("storeCode") String storeCode);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM StoreEntity s WHERE s.id = :id")
	Optional<StoreEntity> findForUpdateById(@Param("id") UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM StoreEntity s WHERE s.id = :id AND s.tenantId = :tenantId")
	Optional<StoreEntity> findForUpdateByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);
}
