// ---
// title: settlebook-api/domain/voucher/VoucherLedgerLinkJpaRepository
// description: '일별 합산 전표-원장 불변 연결(VoucherLedgerLinkEntity) 저장용 Spring Data JPA 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] 일별 매장 합산 전표 생성 시 포함된 원장 분개들의 연결 행을 배치 저장해야 한다.
// [동작] Spring Data JPA 기본 saveAllAndFlush 저장 연산을 제공한다.
// [확인] DailyBatchVoucherAndYogiyoIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.domain.voucher;

import org.springframework.data.jpa.repository.JpaRepository;

public interface VoucherLedgerLinkJpaRepository extends JpaRepository<VoucherLedgerLinkEntity, VoucherLedgerLinkId> {
}
