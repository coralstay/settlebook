package com.settlebook.api.settlement.rule;

import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class RoundingStrategyRegistry {

	private final Map<SettlementRuleSpec.RoundingMode, RoundingStrategy> strategies;

	public RoundingStrategyRegistry() {
		EnumMap<SettlementRuleSpec.RoundingMode, RoundingStrategy> map =
			new EnumMap<>(SettlementRuleSpec.RoundingMode.class);

		map.put(SettlementRuleSpec.RoundingMode.HALF_UP, new RoundingStrategy() {
			@Override
			public SettlementRuleSpec.RoundingMode mode() {
				return SettlementRuleSpec.RoundingMode.HALF_UP;
			}

			@Override
			public long divideToKrw(long numerator, long denominator) {
				validateFraction(numerator, denominator);
				return (numerator + (denominator / 2L)) / denominator;
			}
		});

		map.put(SettlementRuleSpec.RoundingMode.FLOOR_KRW, new RoundingStrategy() {
			@Override
			public SettlementRuleSpec.RoundingMode mode() {
				return SettlementRuleSpec.RoundingMode.FLOOR_KRW;
			}

			@Override
			public long divideToKrw(long numerator, long denominator) {
				validateFraction(numerator, denominator);
				return numerator / denominator;
			}
		});

		map.put(SettlementRuleSpec.RoundingMode.CEIL_KRW, new RoundingStrategy() {
			@Override
			public SettlementRuleSpec.RoundingMode mode() {
				return SettlementRuleSpec.RoundingMode.CEIL_KRW;
			}

			@Override
			public long divideToKrw(long numerator, long denominator) {
				validateFraction(numerator, denominator);
				return (numerator + denominator - 1L) / denominator;
			}
		});

		this.strategies = Map.copyOf(map);
	}

	public RoundingStrategy resolve(SettlementRuleSpec.RoundingMode mode) {
		RoundingStrategy strategy = strategies.get(mode);
		if (strategy == null) {
			throw new IllegalArgumentException("Unsupported rounding mode: " + mode);
		}
		return strategy;
	}

	private static void validateFraction(long numerator, long denominator) {
		if (denominator <= 0) {
			throw new IllegalArgumentException("denominator must be positive");
		}
		if (numerator < 0) {
			throw new IllegalArgumentException("numerator must be non-negative");
		}
	}
}
