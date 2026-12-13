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
