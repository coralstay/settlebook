// ---
// title: settlebook-api/domain/ledger/LedgerLineRepository
// description: '복식부기 분개 라인(LedgerLineEntity) 배치 영속화 및 단건 분개 라인 복원을 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-19'
// ---
// [왜] 분개 헤더와 짝을 이루는 분개 라인들을 Spring Data JPA 배치 쓰기로 영속화하고,
//   취소 역분개·회계 전표 전송 시 단건 분개의 라인을 파티션 키(businessDate) 포함 조건으로 복원해야 한다.
// [동작] JpaRepository<LedgerLineEntity, LedgerLineId>와 findByLedgerEntryIdAndIdBusinessDateOrderByLineNoAsc를 제공한다.
// [확인] M1FoundationIntegrationTest, M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest,
//   M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 다건 대사 합계 집계는 jOOQ 읽기 경로가 담당하며, 차대변 불균형 커밋 시 DB 지연 트리거가 트랜잭션을 롤백한다.

package com.settlebook.api.domain.ledger;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerLineRepository extends JpaRepository<LedgerLineEntity, LedgerLineId> {

	List<LedgerLineEntity> findByLedgerEntryIdAndIdBusinessDateOrderByLineNoAsc(
		UUID ledgerEntryId,
		LocalDate businessDate
	);
}
