// ---
// title: settlebook-api/kernel/EntryType
// description: '복식부기 분개 유형(원분개·역분개·조정)과 순합계 부호 규칙을 정의하는 도메인 열거형'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 원분개·역분개·조정 분개를 문자열 리터럴로 비교하면 대사 집계 부호 규칙과 분개 유형 검사가 분산된다.
// [동작] ORIGINAL(+1), ADJUSTMENT(+1), REVERSAL(-1) 열거값과 순합계 부호 적용·역분개 판별·문자열 파싱을 제공한다.
// [확인] DomainModelInvariantTest, SettlementCalculationEngineTest, M4ReconciliationAndQueryOptimizationTest로 검증했다.
// [한계] 데이터베이스 V1 CHECK 제약(ORIGINAL, REVERSAL, ADJUSTMENT)과 동일한 3종 유형으로 고정된다.

package com.settlebook.api.kernel;

import java.util.Locale;

/**
 * Immutable double-entry ledger entry classification with net-total sign semantics.
 */
public enum EntryType {
	ORIGINAL(1),
	REVERSAL(-1),
	ADJUSTMENT(1);

	private final int netSign;

	EntryType(int netSign) {
		this.netSign = netSign;
	}

	public int netSign() {
		return netSign;
	}

	public boolean isReversal() {
		return this == REVERSAL;
	}

	public MoneyKrw applySign(MoneyKrw amount) {
		return netSign < 0 ? amount.negate() : amount;
	}

	public static EntryType fromCode(String code) {
		if (code == null || code.isBlank()) {
			throw new IllegalArgumentException("EntryType code must not be blank");
		}
		return EntryType.valueOf(code.trim().toUpperCase(Locale.ROOT));
	}
}
