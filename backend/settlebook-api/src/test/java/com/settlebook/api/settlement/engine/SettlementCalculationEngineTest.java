package com.settlebook.api.settlement.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.settlement.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pure zero-I/O unit tests for SettlementCalculationEngine across 3 distinct franchise tenant rule profiles.
 */
class SettlementCalculationEngineTest {

	private SettlementCalculationEngine engine;

	@BeforeEach
	void setUp() {
		engine = new SettlementCalculationEngine(new RoundingStrategyRegistry(), new RoyaltyStrategyRegistry());
	}

	@Test
	void franchiseA_lateNightCutoffAndFlatRoyaltyAndSupplyReduction() {
		// Franchise A: 04:00 KST cutoff, 6.8% Baemin fee, flat 3.0% royalty excluding delivery fee,
		// coupon reduces taxable supply (매출에누리), FLOOR_KRW rounding
		SettlementRuleSpec ruleA = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FLAT_RATE,
				300,
				0L,
				true,
				List.of(),
				0
			),
			SettlementRuleSpec.RoundingMode.FLOOR_KRW,
			SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);

		// 2026-12-13 02:30 KST -> belongs to 2026-12-12 business day under 04:00 cutoff
		SettlementOrderInput order = new SettlementOrderInput(
			"BAEMIN_SIM",
			"BM-1001",
			Instant.parse("2026-12-12T17:30:00Z"),
			30_000L,
			3_000L,
			2_000L,
			1_000L,
			0L,
			0L,
			0L,
			5_000_000L
		);

		SettlementCalculationResult result = engine.calculate(order, ruleA, 1);

		assertThat(result.businessDate()).isEqualTo(LocalDate.of(2026, 12, 12));
		assertThat(result.platformFeeKrw()).isEqualTo(2_040L); // 30,000 * 6.8%
		// Net taxable gross = 30,000 - 1,000 (HQ coupon reduction) = 29,000 -> floor(290,000 / 11) = 26,363
		assertThat(result.taxableSupplyKrw()).isEqualTo(26_363L);
		assertThat(result.vatPayableKrw()).isEqualTo(2_637L);
		assertThat(result.taxableSupplyKrw() + result.vatPayableKrw()).isEqualTo(29_000L);
		// Royalty base = 30,000 - 1,000 = 29,000 * 3.0% = 870
		assertThat(result.royaltyFeeKrw()).isEqualTo(870L);
		// Platform receivable = 30,000 + 3,000 - 1,000 - 2,040 = 29,960
		assertThat(result.platformReceivableKrw()).isEqualTo(29_960L);
		assertThat(result.ledgerDraft().totalDebitKrw()).isEqualTo(result.ledgerDraft().totalCreditKrw());
		assertThat(result.ledgerDraft().totalDebitKrw()).isEqualTo(32_870L);
	}

	@Test
	void franchiseB_tieredProgressiveRoyaltyStraddlingBoundaryAndSharedCouponSplit() {
		// Franchise B: midnight cutoff, 9.8% Coupang Eats fee, 50:50 HQ/Store shared coupon split
		// recorded as promotional expense, tiered progressive royalty (3% up to 30M, 4% above)
		SettlementRuleSpec ruleB = new SettlementRuleSpec(
			0,
			Map.of("COUPANG_EATS_SIM", 980),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				true,
				List.of(new SettlementRuleSpec.RoyaltyTier(30_000_000L, 300)),
				400
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);

		// Order net base = 32,000 - 2,000 shared coupon = 30,000 KRW straddling 30,000,000 boundary
		// First 10,000 at 3% = 300; remaining 20,000 at 4% = 800 -> exact 1,100 KRW royalty
		SettlementOrderInput order = new SettlementOrderInput(
			"COUPANG_EATS_SIM",
			"CE-2001",
			Instant.parse("2026-12-13T03:00:00Z"),
			32_000L,
			2_500L,
			0L,
			0L,
			0L,
			2_000L,
			0L,
			29_990_000L
		);

		SettlementCalculationResult result = engine.calculate(order, ruleB, 2);

		assertThat(result.businessDate()).isEqualTo(LocalDate.of(2026, 12, 13));
		assertThat(result.hqCouponKrw()).isEqualTo(1_000L);
		assertThat(result.storeCouponKrw()).isEqualTo(1_000L);
		assertThat(result.royaltyFeeKrw()).isEqualTo(1_100L);
		assertThat(result.platformFeeKrw()).isEqualTo(3_136L); // 32,000 * 9.8%
		assertThat(result.ledgerDraft().totalDebitKrw()).isEqualTo(result.ledgerDraft().totalCreditKrw());
		assertThat(result.ledgerDraft().lines())
			.extracting(SettlementCalculationResult.LedgerLineDraft::accountCode)
			.contains("8331", "8332", "8320", "2520");
	}

	@Test
	void franchiseC_mixedVatExemptOrderAndReversalEntryNetsToZeroPerAccount() {
		SettlementRuleSpec ruleC = new SettlementRuleSpec(
			0,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(0, 10_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FIXED_PER_ORDER,
				0,
				500L,
				true,
				List.of(),
				0
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);

		// 22,000 taxable + 5,000 VAT-exempt = 27,000 gross
		SettlementOrderInput order = new SettlementOrderInput(
			"BAEMIN_SIM",
			"BM-3001",
			Instant.parse("2026-12-13T05:00:00Z"),
			27_000L,
			2_000L,
			0L,
			0L,
			0L,
			0L,
			5_000L,
			0L
		);

		SettlementCalculationResult result = engine.calculate(order, ruleC, 1);

		assertThat(result.taxableSupplyKrw()).isEqualTo(20_000L);
		assertThat(result.vatPayableKrw()).isEqualTo(2_000L);
		assertThat(result.exemptSalesKrw()).isEqualTo(5_000L);
		assertThat(result.royaltyFeeKrw()).isEqualTo(500L);

		SettlementCalculationResult.LedgerDraft reversal = engine.createReversalDraft(
			result.ledgerDraft(),
			LocalDate.of(2026, 12, 14),
			"Customer full cancellation"
		);

		assertThat(reversal.entryType()).isEqualTo("REVERSAL");
		assertThat(reversal.totalDebitKrw()).isEqualTo(result.ledgerDraft().totalCreditKrw());

		// Net balance per account across ORIGINAL + REVERSAL must equal exactly 0 KRW
		Map<String, Long> netByAccount = new HashMap<>();
		for (var line : result.ledgerDraft().lines()) {
			long signed = "DEBIT".equals(line.entrySide()) ? line.amountKrw() : -line.amountKrw();
			netByAccount.merge(line.accountCode(), signed, Long::sum);
		}
		for (var line : reversal.lines()) {
			long signed = "DEBIT".equals(line.entrySide()) ? line.amountKrw() : -line.amountKrw();
			netByAccount.merge(line.accountCode(), signed, Long::sum);
		}
		assertThat(netByAccount.values()).allMatch(balance -> balance == 0L);
	}
}
