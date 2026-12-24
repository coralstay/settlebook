// ---
// title: settlebook-api/settlement/domain/rule/CeilKrwRoundingStrategy
// description: '원 단위 올림(CEIL_KRW) 정수 반올림 전략 구현체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 원 미만 올림 정책을 독립 1급 전략 클래스로 분리해 전략 패턴의 다형성과 단위 검증성을 높인다.
// [동작] 비음수 분자와 양수 분모를 검증한 뒤 (numerator + denominator - 1) / denominator 정수 올림을 수행한다.
// [확인] SettlementCalculationEngineEdgeCaseTest(CEIL_KRW 공동 쿠폰 1원 과배분 보정), ArchitectureBoundaryTest로 검증했다.
// [한계] 비음수 원화 정수 올림 전용이며 numerator + denominator 극단 오버플로는 가정하지 않는다.

package com.settlebook.api.settlement.domain.rule;

import org.springframework.stereotype.Component;

@Component
public class CeilKrwRoundingStrategy implements RoundingStrategy {

	@Override
	public SettlementRuleSpec.RoundingMode mode() {
		return SettlementRuleSpec.RoundingMode.CEIL_KRW;
	}

	@Override
	public long divideToKrw(long numerator, long denominator) {
		RoundingStrategy.validateFraction(numerator, denominator);
		return Math.addExact(numerator, denominator - 1L) / denominator;
	}
}
