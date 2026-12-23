// ---
// title: settlebook-api/domain/order/OrderCancellationEventJpaRepository
// description: '불변 전액 주문 취소 감사 이력(OrderCancellationEventEntity) 단건 영속화용 Spring Data JPA 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] 전액 취소 쓰기 트랜잭션에서 주문부 독립 취소 감사 이력을 원장·전표·아웃박스와 같은 JPA 경계에서 원자 저장해야 한다.
// [동작] JpaRepository<OrderCancellationEventEntity, UUID>로 단건 INSERT를 수행한다.
// [확인] SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.domain.order;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderCancellationEventJpaRepository extends JpaRepository<OrderCancellationEventEntity, UUID> {
}
