package com.settlebook.api.settlement.rule;

/**
 * Integer-exact KRW rounding strategy operating on numerator / denominator fractions.
 */
public interface RoundingStrategy {

	SettlementRuleSpec.RoundingMode mode();

	long divideToKrw(long numerator, long denominator);

	default long applyBps(long baseAmountKrw, int bps) {
		if (baseAmountKrw <= 0 || bps <= 0) {
			return 0L;
		}
		return divideToKrw(Math.multiplyExact(baseAmountKrw, bps), 10_000L);
	}
}
