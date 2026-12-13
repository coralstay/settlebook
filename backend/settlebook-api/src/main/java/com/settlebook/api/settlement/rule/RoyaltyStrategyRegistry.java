// ---
// title: settlebook-api/settlement/rule/RoyaltyStrategyRegistry
// description: '정률·건당 정액·월 누적 매출 구간 누진 로열티 계산 전략을 제공하는 레지스트리'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 프랜차이즈별 상이한 로열티 산정 공식을 전략 패턴으로 캡슐화해 경계 구간 걸침 계산을 정확히 검증해야 한다.
// [동작] FLAT_RATE, FIXED_PER_ORDER, TIERED_PROGRESSIVE 구현을 불변 맵에 등록하며,
//   누진 전략은 구간 상한 오름차순으로 월 누적 매출 커서를 전진시키며 구간별 분할액과 최상위 구간 요율을 적용한다.
// [확인] SettlementCalculationEngineTest(경계 걸침 누진·정률), SettlementCalculationEngineEdgeCaseTest(3구간 다중 누진),
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 구간 경계는 월 누적 매출 기준이며 연 누적·매장 등급별 차등 요율이나 구간 내 최소·최대 상한 캡은 지원하지 않는다.

package com.settlebook.api.settlement.rule;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Pluggable registry of franchise royalty calculation strategies (Flat Rate, Tiered Progressive, Fixed Per Order).
 */
@Component
public class RoyaltyStrategyRegistry {

	private final Map<SettlementRuleSpec.RoyaltyType, RoyaltyStrategy> strategies;

	public RoyaltyStrategyRegistry() {
		EnumMap<SettlementRuleSpec.RoyaltyType, RoyaltyStrategy> map =
			new EnumMap<>(SettlementRuleSpec.RoyaltyType.class);

		map.put(SettlementRuleSpec.RoyaltyType.FLAT_RATE, new RoyaltyStrategy() {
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
		});

		map.put(SettlementRuleSpec.RoyaltyType.FIXED_PER_ORDER, new RoyaltyStrategy() {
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
				return royaltyBaseKrw > 0 ? policy.fixedFeePerOrderKrw() : 0L;
			}
		});

		map.put(SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE, new RoyaltyStrategy() {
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
				if (royaltyBaseKrw <= 0) {
					return 0L;
				}
				List<SettlementRuleSpec.RoyaltyTier> sortedTiers = policy.tiers().stream()
					.sorted(Comparator.comparingLong(SettlementRuleSpec.RoyaltyTier::upToMonthlySalesKrw))
					.toList();

				long cursor = Math.max(0L, monthToDateSalesKrw);
				long remaining = royaltyBaseKrw;
				long totalRoyalty = 0L;

				for (SettlementRuleSpec.RoyaltyTier tier : sortedTiers) {
					if (remaining <= 0) {
						break;
					}
					if (cursor >= tier.upToMonthlySalesKrw()) {
						continue;
					}
					long capacityInTier = tier.upToMonthlySalesKrw() - cursor;
					long slice = Math.min(remaining, capacityInTier);
					totalRoyalty += rounding.applyBps(slice, tier.rateBps());
					cursor += slice;
					remaining -= slice;
				}

				if (remaining > 0) {
					totalRoyalty += rounding.applyBps(remaining, policy.topTierRateBps());
				}
				return totalRoyalty;
			}
		});

		this.strategies = Map.copyOf(map);
	}

	public RoyaltyStrategy resolve(SettlementRuleSpec.RoyaltyType type) {
		RoyaltyStrategy strategy = strategies.get(type);
		if (strategy == null) {
			throw new IllegalArgumentException("Unsupported royalty type: " + type);
		}
		return strategy;
	}
}
