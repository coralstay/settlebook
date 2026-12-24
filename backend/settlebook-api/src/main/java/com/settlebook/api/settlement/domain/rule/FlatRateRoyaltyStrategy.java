// ---
// title: settlebook-api/settlement/domain/rule/FlatRateRoyaltyStrategy
// description: '고정 비율(FLAT_RATE) 프랜차이즈 로열티 계산 전략 구현체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 정률 로열티 계산 책임을 독립 1급 전략 클래스로 분리해 개방-폐쇄 원칙을 준수한다.
// [동작] 로열티 기준 매출에 정책의 flatRateBps 만분율과 고객사 반올림 전략을 적용해 정수 원 금액을 반환한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 월 최소 보장 금액이나 건당 상한 캡은 별도 정책 모델 확장 시 반영한다.

package com.settlebook.api.settlement.domain.rule;

import org.springframework.stereotype.Component;

@Component
public class FlatRateRoyaltyStrategy implements RoyaltyStrategy {

	@Override
	public SettlementRuleSpec.RoyaltyType type() {
		return SettlementRuleSpec.RoyaltyType.FLAT_RATE;
	}

	@Override
	public long calculateRoyaltyKrw(
		long royaltyBaseKrw,
		long monthToDateSalesKrw,
		SettlementRuleSpec.RoyaltyPolicy policy,
		RoundingStrategy rounding
	) {
		return rounding.applyBps(royaltyBaseKrw, policy.flatRateBps());
	}
}
