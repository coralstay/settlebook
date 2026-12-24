// ---
// title: settlebook-api/settlement/domain/rule/FloorKrwRoundingStrategy
// description: '원 단위 절사(FLOOR_KRW) 정수 반올림 전략 구현체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 원 미만 절사 정책을 독립 1급 전략 클래스로 분리해 레지스트리 수정 없이 전략을 확장할 수 있게 한다.
// [동작] 비음수 분자와 양수 분모를 검증한 뒤 정수 나눗셈 numerator / denominator로 절사값을 반환한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 비음수 원화 정수 절사 전용이며 음수 분자는 허용하지 않는다.

package com.settlebook.api.settlement.domain.rule;

import org.springframework.stereotype.Component;

@Component
public class FloorKrwRoundingStrategy implements RoundingStrategy {

	@Override
	public SettlementRuleSpec.RoundingMode mode() {
		return SettlementRuleSpec.RoundingMode.FLOOR_KRW;
	}

	@Override
	public long divideToKrw(long numerator, long denominator) {
		RoundingStrategy.validateFraction(numerator, denominator);
		return numerator / denominator;
	}
}
