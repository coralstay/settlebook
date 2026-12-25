// ---
// title: settlebook-api/accounting/application/ManualAdjustmentRepositories
// description: '수동 보정 분개 발행에 필요한 영속 어댑터 3종을 응집 묶음으로 제공하는 협력 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] ManualAdjustmentService의 생성자 의존성을 8개 이하로 유지하면서 원장·투영·회계기간 저장소 접근을 응집시킨다.
// [동작] AccountingAdjustmentRepository, AccountingSettlementProjectionRepository, AccountingPeriodJpaRepository를
//   생성자 주입받아 읽기 전용 접근자로 노출한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest, SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 트랜잭션 경계와 비즈니스 검증은 ManualAdjustmentService가 담당하며 이 컴포넌트는 저장소 참조만 묶는다.

package com.settlebook.api.accounting.application;

import com.settlebook.api.accounting.infra.AccountingAdjustmentRepository;
import com.settlebook.api.accounting.infra.AccountingSettlementProjectionRepository;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ManualAdjustmentRepositories {

	private final AccountingAdjustmentRepository adjustmentRepository;
	private final @Nullable AccountingSettlementProjectionRepository settlementProjectionRepository;
	private final AccountingPeriodJpaRepository accountingPeriodJpaRepository;

	public AccountingAdjustmentRepository adjustmentRepository() {
		return adjustmentRepository;
	}

	public @Nullable AccountingSettlementProjectionRepository settlementProjectionRepository() {
		return settlementProjectionRepository;
	}

	public AccountingPeriodJpaRepository accountingPeriodJpaRepository() {
		return accountingPeriodJpaRepository;
	}
}
