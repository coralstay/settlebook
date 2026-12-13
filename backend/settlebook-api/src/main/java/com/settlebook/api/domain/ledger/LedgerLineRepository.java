// ---
// title: settlebook-api/domain/ledger/LedgerLineRepository
// description: '복식부기 분개 라인(LedgerLineEntity)의 기본 JPA 저장소 인터페이스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 분개 헤더와 짝을 이루는 분개 라인 엔티티를 Spring Data JPA 경계로 영속화해 데이터베이스 지연
//   대차균형 트리거와 행 수준 보안 정책을 검증할 수 있어야 한다.
// [동작] JpaRepository<LedgerLineEntity, LedgerLineId>를 확장해 기본 저장·조회 메서드를 제공한다.
// [확인] M1FoundationIntegrationTest(불균형 분개 롤백 및 정상 분개 적재)와
//   M2SecurityAndRulesIntegrationTest(규칙 엔진 분개 라인 저장), ArchitectureBoundaryTest로 검증됨.
// [한계] 운영 수집·조회는 jOOQ를 통해 처리되므로 이 저장소는 통합 테스트 검증 경로에서만 호출된다.
//   단독 호출로 차대변이 맞지 않는 라인을 커밋하면 데이터베이스 지연 트리거가 트랜잭션을 롤백한다.

package com.settlebook.api.domain.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerLineRepository extends JpaRepository<LedgerLineEntity, LedgerLineId> {
}
