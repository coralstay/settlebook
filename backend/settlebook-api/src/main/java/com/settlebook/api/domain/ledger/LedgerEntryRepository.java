// ---
// title: settlebook-api/domain/ledger/LedgerEntryRepository
// description: '복식부기 분개 헤더(LedgerEntryEntity)의 기본 JPA 저장소 인터페이스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 복합 기본 키(LedgerEntryId)를 가진 분개 헤더 엔티티를 Spring Data JPA 기반으로 저장·검증할
//   수 있는 표준 저장소 경계가 필요하다.
// [동작] JpaRepository<LedgerEntryEntity, LedgerEntryId>를 상속해 추가 사용자 정의 쿼리 없이 기본
//   영속화(saveAndFlush 등) 메서드를 제공한다.
// [확인] M1FoundationIntegrationTest(월별 파티션 라우팅 및 대차 불균형 롤백 검증)와
//   M2SecurityAndRulesIntegrationTest(규칙 엔진 분개 저장 검증), ArchitectureBoundaryTest로 검증됨.
// [한계] 실제 주문 수집과 키셋 페이지네이션 조회는 jOOQ(DSLContext)를 통해 수행되므로 운영 경로에서는
//   사용되지 않는다. 또한 호출 시 반드시 TenantTransactionExecutor 안에서 실행해야 행 수준 보안 WITH
//   CHECK 정책을 통과한다.

package com.settlebook.api.domain.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntryEntity, LedgerEntryId> {
}
