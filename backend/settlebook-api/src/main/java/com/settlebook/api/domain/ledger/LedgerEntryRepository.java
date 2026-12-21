// ---
// title: settlebook-api/domain/ledger/LedgerEntryRepository
// description: '복식부기 분개 헤더(LedgerEntryEntity) 단건 영속화 및 원분개 조회를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] 주문 정산 기장·취소 역분개 시 단건 복식부기 분개 헤더 저장과 원분개·전표용 단건 조회를
//   Spring Data JPA 쓰기 경계로 일관 수행해야 한다.
// [동작] 복합 기본 키(LedgerEntryId) 단건 저장·조회 및 findByOrderIdAndIdBusinessDateAndEntryType 파생 쿼리를 제공한다.
// [확인] M1FoundationIntegrationTest, M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest,
//   M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 다건 키셋 페이지네이션과 3자 대사 합계 집계는 jOOQ 읽기 경로가 담당하며, 호출 시 TenantTransactionExecutor RLS 경계가 필수다.

package com.settlebook.api.domain.ledger;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntryEntity, LedgerEntryId> {

	Optional<LedgerEntryEntity> findByOrderIdAndIdBusinessDateAndEntryType(
		UUID orderId,
		LocalDate businessDate,
		String entryType
	);

	Optional<LedgerEntryEntity> findByTenantIdAndIdempotencyKeyAndIdBusinessDate(
		UUID tenantId,
		String idempotencyKey,
		LocalDate businessDate
	);

	Optional<LedgerEntryEntity> findFirstByTenantIdAndIdempotencyKey(
		UUID tenantId,
		String idempotencyKey
	);
}
