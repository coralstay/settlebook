// ---
// title: settlebook-api/settlement/domain/rule/FixedPerOrderRoyaltyStrategy
// description: '주문 건당 정액(FIXED_PER_ORDER) 프랜차이즈 로열티 계산 전략 구현체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 건당 정액 로열티 계산을 독립 1급 전략 클래스로 분리해 레지스트리 변경 없이 전략 조합과 테스트를 가능하게 한다.
// [동작] 로열티 기준 매출이 0원보다 크면 정책의 fixedFeePerOrderKrw를 반환하고, 0원 이하면 0원을 반환한다.
// [확인] SettlementCalculationEngineTest(franchiseC 건당 정액), ArchitectureBoundaryTest로 검증했다.
// [한계] 주문 단가 구간별 차등 정액은 지원하지 않는다.

package com.settlebook.api.settlement.domain.rule;

import org.springframework.stereotype.Component;

@Component
public class FixedPerOrderRoyaltyStrategy implements RoyaltyStrategy {

	@Override
	public SettlementRuleSpec.RoyaltyType type() {
		return SettlementRuleSpec.RoyaltyType.FIXED_PER_ORDER;
	}

	@Override
	public long calculateRoyaltyKrw(
		long royaltyBaseKrw,
		long monthToDateSalesKrw,
		SettlementRuleSpec.RoyaltyPolicy policy,
		RoundingStrategy rounding
	) {
		return royaltyBaseKrw > 0L ? policy.fixedFeePerOrderKrw() : 0L;
	}
}
