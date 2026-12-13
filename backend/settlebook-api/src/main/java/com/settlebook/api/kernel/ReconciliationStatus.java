// ---
// title: settlebook-api/kernel/ReconciliationStatus
// description: '3자 대사 일치·불일치 판정 결과를 표현하는 도메인 열거형'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 3자 차액 대사 판정 결과를 문자열 대신 열거형으로 고정해 불일치 경보 및 기록 로직의 타입 안전성을 확보한다.
// [동작] MATCHED, MISMATCHED 두 상태와 불일치 판별(isMismatched)을 제공한다.
// [확인] DomainModelInvariantTest, M4ReconciliationAndQueryOptimizationTest로 검증했다.
// [한계] 데이터베이스 V1 reconciliation_runs.status CHECK 제약의 2종 상태에 고정된다.

package com.settlebook.api.kernel;

/**
 * Outcome status of a 3-way financial reconciliation run.
 */
public enum ReconciliationStatus {
	MATCHED,
	MISMATCHED;

	public boolean isMismatched() {
		return this == MISMATCHED;
	}
}
