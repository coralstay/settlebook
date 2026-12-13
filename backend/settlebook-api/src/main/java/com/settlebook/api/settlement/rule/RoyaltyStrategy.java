package com.settlebook.api.settlement.rule;

public interface RoyaltyStrategy {

	SettlementRuleSpec.RoyaltyType type();

	long calculateRoyaltyKrw(
		long royaltyBaseKrw,
		long monthToDateSalesKrw,
		SettlementRuleSpec.RoyaltyPolicy policy,
		RoundingStrategy rounding
	);
}
