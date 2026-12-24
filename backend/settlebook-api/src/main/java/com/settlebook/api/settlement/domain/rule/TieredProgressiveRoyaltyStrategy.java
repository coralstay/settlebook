// ---
// title: settlebook-api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy
// description: '월 누적 매출 구간 누진(TIERED_PROGRESSIVE) 프랜차이즈 로열티 계산 전략 구현체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 월 누적 매출 경계를 걸치는 다중 구간 누진 로열티 알고리즘을 독립 1급 전략 클래스로 캡슐화한다.
// [동작] 구간 상한 오름차순으로 정렬한 뒤 monthToDateSalesKrw 커서를 전진시키며 각 구간 슬라이스와 최상위 요율을 적용한다.
// [확인] SettlementCalculationEngineTest(2구간 경계 걸침), SettlementCalculationEngineEdgeCaseTest(3구간 다중 누진)로 검증했다.
// [한계] 월 누적 매출 기준 구간만 지원하며 연 누적 또는 매장 등급별 차등 요율은 범위 밖이다.

package com.settlebook.api.settlement.domain.rule;

import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class TieredProgressiveRoyaltyStrategy implements RoyaltyStrategy {

	@Override
	public SettlementRuleSpec.RoyaltyType type() {
		return SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE;
	}

	@Override
	public long calculateRoyaltyKrw(
		long royaltyBaseKrw,
		long monthToDateSalesKrw,
		SettlementRuleSpec.RoyaltyPolicy policy,
		RoundingStrategy rounding
	) {
		if (royaltyBaseKrw <= 0L) {
			return 0L;
		}
		List<SettlementRuleSpec.RoyaltyTier> sortedTiers = policy.tiers().stream()
			.sorted(Comparator.comparingLong(SettlementRuleSpec.RoyaltyTier::upToMonthlySalesKrw))
			.toList();

		long cursor = Math.max(0L, monthToDateSalesKrw);
		long remaining = royaltyBaseKrw;
		long totalRoyalty = 0L;

		for (SettlementRuleSpec.RoyaltyTier tier : sortedTiers) {
			if (remaining <= 0L) {
				break;
			}
			if (cursor >= tier.upToMonthlySalesKrw()) {
				continue;
			}
			long capacityInTier = tier.upToMonthlySalesKrw() - cursor;
			long slice = Math.min(remaining, capacityInTier);
			totalRoyalty = Math.addExact(totalRoyalty, rounding.applyBps(slice, tier.rateBps()));
			cursor = Math.addExact(cursor, slice);
			remaining -= slice;
		}

		if (remaining > 0L) {
			totalRoyalty = Math.addExact(totalRoyalty, rounding.applyBps(remaining, policy.topTierRateBps()));
		}
		return totalRoyalty;
	}
}
