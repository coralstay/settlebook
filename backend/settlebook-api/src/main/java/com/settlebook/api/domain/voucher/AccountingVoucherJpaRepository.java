// ---
// title: settlebook-api/domain/voucher/AccountingVoucherJpaRepository
// description: 'AccountingVoucherEntity 단건 생성·조회 및 비관적 쓰기 잠금 상태 전이를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-18'
// updated_date: '2026-12-22'
// ---
// [왜] 회계 전표 단건 저장과 동시 재시도 환경에서의 SENT 덮어쓰기 방지 상태 전이를
//   Spring Data JPA 비관적 행 잠금 경계로 일관되게 처리해야 한다.
// [동작] 기본 JpaRepository CRUD와 더불어 findForUpdateById(@Lock PESSIMISTIC_WRITE)를 제공한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 호출해야 한다.

package com.settlebook.api.domain.voucher;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountingVoucherJpaRepository extends JpaRepository<AccountingVoucherEntity, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT v FROM AccountingVoucherEntity v WHERE v.id = :id")
	Optional<AccountingVoucherEntity> findForUpdateById(@Param("id") UUID id);

	Optional<AccountingVoucherEntity> findByTenantIdAndIdempotencyKey(UUID tenantId, String idempotencyKey);

	long countByTenantIdAndBusinessDateLessThanEqualAndStatusIn(
		UUID tenantId,
		LocalDate businessDate,
		Collection<String> statuses
	);
}
