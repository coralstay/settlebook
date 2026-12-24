// ---
// title: settlebook-api/settlement/domain/rule/HalfUpRoundingStrategy
// description: '사사오입(HALF_UP) 정수 원 단위 반올림 전략 구현체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 사사오입 반올림 규칙을 독립 1급 전략 클래스로 분리해 개방-폐쇄 원칙과 스프링 다형성 빈 주입을 만족한다.
// [동작] 비음수 분자와 양수 분모를 검증한 뒤 (numerator + denominator / 2) / denominator 정수 연산으로 반올림한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 원화 정수 반올림 전용이며 소수 통화나 음수 분자는 허용하지 않는다.

package com.settlebook.api.settlement.domain.rule;

import org.springframework.stereotype.Component;

@Component
public class HalfUpRoundingStrategy implements RoundingStrategy {

	@Override
	public SettlementRuleSpec.RoundingMode mode() {
		return SettlementRuleSpec.RoundingMode.HALF_UP;
	}

	@Override
	public long divideToKrw(long numerator, long denominator) {
		RoundingStrategy.validateFraction(numerator, denominator);
		return Math.addExact(numerator, denominator / 2L) / denominator;
	}
}
