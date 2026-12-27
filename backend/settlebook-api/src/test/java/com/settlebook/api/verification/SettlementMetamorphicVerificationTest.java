// ---
// title: settlebook-api/test/verification/SettlementMetamorphicVerificationTest
// description: 'jqwik 메타모픽 테스팅(Metamorphic Testing)으로 역분개 대합성·일별 합산 순열 불변성·매출 단조성·누진 구간 분할 가법성·k-분할 환불 동치·A/B 대칭성을 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 복잡한 정산·누진 로열티·부분 환불·통계 검정은 개별 입력의 정답(Oracle)을 일일이 수계산하기 어렵지만,
//   입력 변환에 따른 출력 관계(Metamorphic Relation)가 깨지면 오라클 없이도 정합성 결함을 즉시 탐지할 수 있다.
// [동작] jqwik @Property(관계당 300회, 고정 시드 20261227)로 MR-1 역분개 대합(이중 역분개 원복),
//   MR-2 일별 합산 순열 불변성, MR-3 총매출 증가 단조성, MR-4 누진 로열티 구간 분할 가법성,
//   MR-5 k-분할 부분 환불 대 일시불 환불 동치성, MR-6 멱등 재실행 및 A/B 대조군·실험군 교환 반대칭성을 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*SettlementMetamorphicVerificationTest*'로 검증한다.
// [한계] 순수 도메인 계산 엔진의 입력-출력 관계 검증이며, SQL 집계·증분 영속성은 통합·증분·차분 테스트가 담당한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester.StatisticalComparisonResult;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester.VariantConversionInput;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.order.domain.PartialRefundCalculator;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.domain.rule.TieredProgressiveRoyaltyStrategy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Size;

class SettlementMetamorphicVerificationTest {

	private static final String FIXED_SEED = "20261227";
	private static final Instant FIXED_ORDERED_AT = Instant.parse("2026-12-27T05:00:00Z");

	private final RoundingStrategyRegistry roundingRegistry = new RoundingStrategyRegistry();
	private final SettlementCalculationEngine calculationEngine = new SettlementCalculationEngine(
		roundingRegistry,
		new RoyaltyStrategyRegistry()
	);
	private final TieredProgressiveRoyaltyStrategy tieredRoyaltyStrategy = new TieredProgressiveRoyaltyStrategy();

	// MR-1: Reversal involution (+N then -N == 0; reversing a reversal restores exact original balances)
	@Property(tries = 300, seed = FIXED_SEED)
	void mr1DoubleReversalRestoresExactPerAccountBalances(
		@ForAll @LongRange(min = 1_000L, max = 5_000_000L) long grossAmountKrw,
		@ForAll @LongRange(min = 0L, max = 10_000L) long deliveryFeeKrw,
		@ForAll @IntRange(min = 0, max = 3_000) int hqCouponBps,
		@ForAll SettlementRuleSpec.RoundingMode roundingMode,
		@ForAll SettlementRuleSpec.VatCouponTreatment vatTreatment
	) {
		long hqCouponKrw = (grossAmountKrw * hqCouponBps) / 10_000L;
		SettlementRuleSpec ruleSpec = flatRule(680, 300, roundingMode, vatTreatment);
		SettlementOrderInput orderInput = new SettlementOrderInput(
			"BAEMIN_SIM", "MR1-ORD", FIXED_ORDERED_AT,
			grossAmountKrw, deliveryFeeKrw, 0L, hqCouponKrw, 0L, 0L, 0L, 0L
		);

		SettlementCalculationResult.LedgerDraft original = calculationEngine.calculate(orderInput, ruleSpec, 1).ledgerDraft();
		SettlementCalculationResult.LedgerDraft reversedOnce = original.reverse(LocalDate.of(2026, 12, 28), "mr1-rev");
		SettlementCalculationResult.LedgerDraft reversedTwice = reversedOnce.reverse(LocalDate.of(2026, 12, 29), "mr1-inv");

		// First verify reversal genuinely negates every account to 0 KRW and marks EntryType.REVERSAL
		assertThat(reversedOnce.entryType()).isEqualTo(EntryType.REVERSAL);
		Map<String, Long> combined = new LinkedHashMap<>(original.netBalanceByAccount());
		reversedOnce.netBalanceByAccount().forEach((account, amt) -> combined.merge(account, amt, Long::sum));
		assertThat(combined.values()).allMatch(balance -> balance == 0L);

		// Second verify involution: reversing a reversal restores exact original balances
		assertThat(reversedTwice.totalDebitKrw()).isEqualTo(original.totalDebitKrw());
		assertThat(reversedTwice.totalCreditKrw()).isEqualTo(original.totalCreditKrw());
		assertThat(reversedTwice.netBalanceByAccount()).isEqualTo(original.netBalanceByAccount());
	}

	// MR-2: Sequential TIERED_PROGRESSIVE batch permutation invariance (individual order royalties change with arrival order,
	// yet total batch royalty, total debit/credit, and account aggregates are invariant across any permutation!)
	@Property(tries = 300, seed = FIXED_SEED)
	void mr2DailyBatchConsolidationIsPermutationInvariant(
		@ForAll @Size(min = 2, max = 8) List<@LongRange(min = 100L, max = 1_200L) Long> grossUnitsOfTenThousand,
		@ForAll @LongRange(min = 1L, max = 10_000L) long shuffleSeed,
		@ForAll SettlementRuleSpec.RoundingMode roundingMode
	) {
		SettlementRuleSpec progressiveRule = tieredRule(roundingMode);
		List<Long> canonicalAmounts = grossUnitsOfTenThousand.stream().map(units -> units * 10_000L).toList();
		List<Long> permutedAmounts = new ArrayList<>(canonicalAmounts);
		Collections.shuffle(permutedAmounts, new Random(shuffleSeed));

		ConsolidatedTotals canonicalTotals = consolidateSequentialProgressiveBatch(canonicalAmounts, progressiveRule);
		ConsolidatedTotals permutedTotals = consolidateSequentialProgressiveBatch(permutedAmounts, progressiveRule);

		assertThat(permutedTotals.totalRoyaltyKrw()).isEqualTo(canonicalTotals.totalRoyaltyKrw());
		assertThat(permutedTotals.totalDebitKrw()).isEqualTo(canonicalTotals.totalDebitKrw());
		assertThat(permutedTotals.totalCreditKrw()).isEqualTo(canonicalTotals.totalCreditKrw());
		assertThat(permutedTotals.totalNetSettlementKrw()).isEqualTo(canonicalTotals.totalNetSettlementKrw());
		assertThat(permutedTotals.amountBySideAndAccount()).isEqualTo(canonicalTotals.amountBySideAndAccount());
	}

	// MR-3: Gross scaling monotonicity (gross + delta >= gross across fees, tax+supply, and net settlement)
	@Property(tries = 300, seed = FIXED_SEED)
	void mr3IncreasingGrossSalesPreservesMonotonicityAcrossFeesTaxAndNetSettlement(
		@ForAll @LongRange(min = 10_000L, max = 2_000_000L) long baseGrossKrw,
		@ForAll @LongRange(min = 1L, max = 500_000L) long grossIncrementKrw,
		@ForAll @LongRange(min = 0L, max = 40_000_000L) long monthToDateKrw,
		@ForAll SettlementRuleSpec.RoundingMode roundingMode
	) {
		SettlementRuleSpec tieredRule = tieredRule(roundingMode);
		SettlementOrderInput baseInput = new SettlementOrderInput(
			"BAEMIN_SIM", "MR3-BASE", FIXED_ORDERED_AT,
			baseGrossKrw, 3_000L, 0L, 1_000L, 0L, 0L, 0L, monthToDateKrw
		);
		SettlementOrderInput scaledInput = baseInput.withGrossAmountKrw(baseGrossKrw + grossIncrementKrw);

		SettlementCalculationResult baseResult = calculationEngine.calculate(baseInput, tieredRule, 1);
		SettlementCalculationResult scaledResult = calculationEngine.calculate(scaledInput, tieredRule, 1);

		assertThat(scaledResult.platformFeeKrw()).isGreaterThanOrEqualTo(baseResult.platformFeeKrw());
		assertThat(scaledResult.royaltyFeeKrw()).isGreaterThanOrEqualTo(baseResult.royaltyFeeKrw());
		assertThat(scaledResult.taxableSupplyKrw() + scaledResult.vatPayableKrw())
			.isEqualTo(baseResult.taxableSupplyKrw() + baseResult.vatPayableKrw() + grossIncrementKrw);
		// Across tiered CEIL_KRW boundaries, a +1 or +2 KRW increment can trigger up to +1 platform fee and +2 royalty
		// (crossing a tier edge), bounding deltaNet >= -1 KRW; for delta >= 3 KRW net is non-decreasing; >= 100 KRW strictly rises.
		long minExpectedNetSettlement = grossIncrementKrw <= 2L
			? baseResult.netStoreSettlementKrw() - 1L
			: baseResult.netStoreSettlementKrw();
		assertThat(scaledResult.netStoreSettlementKrw()).isGreaterThanOrEqualTo(minExpectedNetSettlement);
		if (grossIncrementKrw >= 100L) {
			assertThat(scaledResult.netStoreSettlementKrw()).isGreaterThan(baseResult.netStoreSettlementKrw());
		}
	}

	// MR-4: Tiered progressive royalty bracket split additivity (exact on 10,000-multiples + tight <= 3 KRW bound on arbitrary amounts)
	@Property(tries = 300, seed = FIXED_SEED)
	void mr4TieredProgressiveRoyaltySplitAdditivityAcrossBrackets(
		@ForAll @LongRange(min = 1L, max = 3_000L) long firstUnitsOfTenThousand,
		@ForAll @LongRange(min = 1L, max = 3_000L) long secondUnitsOfTenThousand,
		@ForAll @LongRange(min = 0L, max = 4_000L) long monthToDateUnitsOfTenThousand,
		@ForAll @LongRange(min = 1L, max = 9_999L) long arbitraryRemainderKrw,
		@ForAll SettlementRuleSpec.RoundingMode roundingMode
	) {
		long firstOrderBaseKrw = firstUnitsOfTenThousand * 10_000L;
		long secondOrderBaseKrw = secondUnitsOfTenThousand * 10_000L;
		long monthToDateKrw = monthToDateUnitsOfTenThousand * 10_000L;
		RoundingStrategy roundingStrategy = roundingRegistry.resolve(roundingMode);
		SettlementRuleSpec.RoyaltyPolicy tieredPolicy = tieredRule(roundingMode).royaltyPolicy();

		// Part A: exact 0 KRW drift on exact 10,000-KRW bracket-aligned slices
		long combinedExact = tieredRoyaltyStrategy.calculateRoyaltyKrw(
			firstOrderBaseKrw + secondOrderBaseKrw, monthToDateKrw, tieredPolicy, roundingStrategy
		);
		long firstExact = tieredRoyaltyStrategy.calculateRoyaltyKrw(
			firstOrderBaseKrw, monthToDateKrw, tieredPolicy, roundingStrategy
		);
		long secondExact = tieredRoyaltyStrategy.calculateRoyaltyKrw(
			secondOrderBaseKrw, monthToDateKrw + firstOrderBaseKrw, tieredPolicy, roundingStrategy
		);
		assertThat(firstExact + secondExact).isEqualTo(combinedExact);

		// Part B: arbitrary non-multiple KRW amounts across all 3 RoundingModes remain within <= 3 KRW tier-rounding bound
		long firstOddBase = firstOrderBaseKrw + arbitraryRemainderKrw;
		long secondOddBase = secondOrderBaseKrw + (10_000L - arbitraryRemainderKrw);
		long combinedOdd = tieredRoyaltyStrategy.calculateRoyaltyKrw(
			firstOddBase + secondOddBase, monthToDateKrw, tieredPolicy, roundingStrategy
		);
		long splitOdd = tieredRoyaltyStrategy.calculateRoyaltyKrw(
			firstOddBase, monthToDateKrw, tieredPolicy, roundingStrategy
		) + tieredRoyaltyStrategy.calculateRoyaltyKrw(
			secondOddBase, monthToDateKrw + firstOddBase, tieredPolicy, roundingStrategy
		);
		assertThat(Math.abs(splitOdd - combinedOdd)).isLessThanOrEqualTo(3L);
	}

	// MR-5: Arbitrary unequal k-chunk partial refund split equivalence vs single lump-sum refund (including merchant coupons)
	@Property(tries = 300, seed = FIXED_SEED)
	void mr5MultiChunkPartialRefundMatchesLumpSumRefundWithoutDrift(
		@ForAll @LongRange(min = 5_000L, max = 1_000_000L) long grossAmountKrw,
		@ForAll @LongRange(min = 0L, max = 10_000L) long deliveryFeeKrw,
		@ForAll @IntRange(min = 0, max = 10_000) int exemptRatioBps,
		@ForAll @IntRange(min = 0, max = 8_000) int merchantCouponBps,
		@ForAll @Size(min = 2, max = 6) List<@IntRange(min = 1, max = 100) Integer> chunkWeights,
		@ForAll SettlementRuleSpec.RoundingMode roundingMode
	) {
		RoundingStrategy roundingStrategy = roundingRegistry.resolve(roundingMode);
		long merchantCouponKrw = (grossAmountKrw * merchantCouponBps) / 10_000L;
		long netGoodsKrw = grossAmountKrw - merchantCouponKrw;
		long vatExemptKrw = (netGoodsKrw * exemptRatioBps) / 10_000L;
		long netPaymentKrw = netGoodsKrw + deliveryFeeKrw;
		long originalVatKrw = PartialRefundCalculator.estimateOriginalVatKrw(
			netGoodsKrw, vatExemptKrw, roundingStrategy
		);
		long originalTaxableGrossKrw = Math.max(0L, netGoodsKrw - vatExemptKrw);

		// Path A: single lump-sum full refund
		PartialRefundCalculator.PartialRefundBreakdown lumpSum = PartialRefundCalculator.calculate(
			new PartialRefundCalculator.PartialRefundInput(
				MoneyKrw.of(grossAmountKrw), MoneyKrw.of(deliveryFeeKrw), MoneyKrw.of(vatExemptKrw),
				MoneyKrw.of(netPaymentKrw), MoneyKrw.ZERO, MoneyKrw.of(originalVatKrw),
				MoneyKrw.of(originalTaxableGrossKrw), MoneyKrw.ZERO, MoneyKrw.of(netPaymentKrw), roundingStrategy
			)
		);

		// Path B: arbitrary unequal weighted k-chunk incremental refunds summing to netPaymentKrw
		long totalWeight = chunkWeights.stream().mapToLong(Integer::longValue).sum();
		long alreadyRefunded = 0L;
		long alreadyRefundedVat = 0L;
		long cumulativeGoods = 0L;
		long cumulativeDelivery = 0L;
		long cumulativeSupply = 0L;
		PartialRefundCalculator.PartialRefundBreakdown lastChunk = null;

		for (int chunkIndex = 0; chunkIndex < chunkWeights.size() && alreadyRefunded < netPaymentKrw; chunkIndex++) {
			long remaining = netPaymentKrw - alreadyRefunded;
			long weightedChunk = Math.max(1L, (netPaymentKrw * chunkWeights.get(chunkIndex)) / totalWeight);
			long chunkAmount = (chunkIndex == chunkWeights.size() - 1) ? remaining : Math.min(remaining, weightedChunk);
			lastChunk = PartialRefundCalculator.calculate(
				new PartialRefundCalculator.PartialRefundInput(
					MoneyKrw.of(grossAmountKrw), MoneyKrw.of(deliveryFeeKrw), MoneyKrw.of(vatExemptKrw),
					MoneyKrw.of(netPaymentKrw), MoneyKrw.of(alreadyRefunded), MoneyKrw.of(originalVatKrw),
					MoneyKrw.of(originalTaxableGrossKrw), MoneyKrw.of(alreadyRefundedVat),
					MoneyKrw.of(chunkAmount), roundingStrategy
				)
			);
			alreadyRefunded += chunkAmount;
			alreadyRefundedVat += lastChunk.refundVatKrw();
			cumulativeGoods += lastChunk.goodsRefundKrw();
			cumulativeDelivery += lastChunk.deliveryRefundKrw();
			cumulativeSupply += lastChunk.refundSupplyKrw();
		}

		assertThat(lastChunk).isNotNull();
		assertThat(cumulativeGoods).isEqualTo(lumpSum.goodsRefundKrw());
		assertThat(cumulativeDelivery).isEqualTo(lumpSum.deliveryRefundKrw());
		assertThat(alreadyRefundedVat).isEqualTo(lumpSum.refundVatKrw());
		assertThat(cumulativeSupply).isEqualTo(lumpSum.refundSupplyKrw());
		assertThat(lastChunk.remainingRefundableKrw()).isEqualTo(lumpSum.remainingRefundableKrw());
		assertThat(lastChunk.nextStatus()).isEqualTo(lumpSum.nextStatus());
	}

	// MR-6: Idempotent deterministic replay + A/B control/treatment swap antisymmetry
	@Property(tries = 300, seed = FIXED_SEED)
	void mr6IdempotentReplayAndAbVariantSwapAntisymmetryHold(
		@ForAll @LongRange(min = 20L, max = 500L) long firstSessions,
		@ForAll @LongRange(min = 20L, max = 500L) long secondSessions,
		@ForAll @IntRange(min = 0, max = 100) int firstConversionPct,
		@ForAll @IntRange(min = 0, max = 100) int secondConversionPct,
		@ForAll @IntRange(min = 10, max = 90) int rolloutPercent
	) {
		long firstConversions = (firstSessions * firstConversionPct) / 100L;
		long secondConversions = (secondSessions * secondConversionPct) / 100L;

		StatisticalComparisonResult forward = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("A", firstSessions, firstConversions),
			new VariantConversionInput("B", secondSessions, secondConversions),
			rolloutPercent
		);
		StatisticalComparisonResult swapped = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("B", secondSessions, secondConversions),
			new VariantConversionInput("A", firstSessions, firstConversions),
			100 - rolloutPercent
		);

		assertThat(swapped.absoluteLiftPct()).isCloseTo(-forward.absoluteLiftPct(), offset(1e-9));
		assertThat(swapped.zScore()).isCloseTo(-forward.zScore(), offset(1e-9));
		assertThat(swapped.pValue()).isCloseTo(forward.pValue(), offset(1e-9));
		assertThat(swapped.confidenceInterval95LowPct()).isCloseTo(-forward.confidenceInterval95HighPct(), offset(1e-9));
		assertThat(swapped.confidenceInterval95HighPct()).isCloseTo(-forward.confidenceInterval95LowPct(), offset(1e-9));
		assertThat(swapped.sampleRatioChiSquare()).isCloseTo(forward.sampleRatioChiSquare(), offset(0.0001));
		assertThat(swapped.sampleRatioMismatchDetected()).isEqualTo(forward.sampleRatioMismatchDetected());
		assertThat(swapped.statisticallySignificant()).isEqualTo(forward.statisticallySignificant());

		String expectedSwappedVerdict = switch (forward.verdict()) {
			case "TREATMENT_WINS" -> "CONTROL_WINS";
			case "CONTROL_WINS" -> "TREATMENT_WINS";
			default -> forward.verdict();
		};
		assertThat(swapped.verdict()).isEqualTo(expectedSwappedVerdict);

		// Deterministic calculation idempotency
		SettlementRuleSpec ruleSpec = flatRule(
			680, 300, SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY
		);
		SettlementOrderInput orderInput = new SettlementOrderInput(
			"BAEMIN_SIM", "MR6-IDEM", FIXED_ORDERED_AT,
			firstSessions * 100L + 1_000L, secondSessions * 10L, 0L, 0L, 0L, 0L, 0L, 0L
		);
		assertThat(calculationEngine.calculate(orderInput, ruleSpec, 1))
			.isEqualTo(calculationEngine.calculate(orderInput, ruleSpec, 1));
	}

	private ConsolidatedTotals consolidateSequentialProgressiveBatch(
		List<Long> grossAmountsKrw,
		SettlementRuleSpec progressiveRule
	) {
		long runningMonthToDateKrw = 0L;
		long totalRoyalty = 0L;
		long totalDebit = 0L;
		long totalCredit = 0L;
		long totalNetSettlement = 0L;
		Map<String, Long> amountBySideAndAccount = new TreeMap<>();

		for (int index = 0; index < grossAmountsKrw.size(); index++) {
			long gross = grossAmountsKrw.get(index);
			SettlementOrderInput order = new SettlementOrderInput(
				"BAEMIN_SIM", "MR2-" + index, FIXED_ORDERED_AT,
				gross, 0L, 0L, 0L, 0L, 0L, 0L, runningMonthToDateKrw
			);
			SettlementCalculationResult result = calculationEngine.calculate(order, progressiveRule, 1);
			runningMonthToDateKrw += gross;
			totalRoyalty += result.royaltyFeeKrw();
			totalDebit += result.ledgerDraft().totalDebitKrw();
			totalCredit += result.ledgerDraft().totalCreditKrw();
			totalNetSettlement += result.netStoreSettlementKrw();
			for (SettlementCalculationResult.LedgerLineDraft line : result.ledgerDraft().lines()) {
				String key = line.entrySide().name() + ":" + line.accountCode();
				amountBySideAndAccount.merge(key, line.amountKrw(), Long::sum);
			}
		}
		return new ConsolidatedTotals(
			totalRoyalty, totalDebit, totalCredit, totalNetSettlement, new LinkedHashMap<>(amountBySideAndAccount)
		);
	}

	private record ConsolidatedTotals(
		long totalRoyaltyKrw,
		long totalDebitKrw,
		long totalCreditKrw,
		long totalNetSettlementKrw,
		Map<String, Long> amountBySideAndAccount
	) {
	}

	private static SettlementRuleSpec flatRule(
		int commissionBps,
		int royaltyBps,
		SettlementRuleSpec.RoundingMode roundingMode,
		SettlementRuleSpec.VatCouponTreatment vatTreatment
	) {
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", commissionBps),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, vatTreatment),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, royaltyBps, 0L, true, List.of(), 0),
			roundingMode,
			SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	private static SettlementRuleSpec tieredRule(SettlementRuleSpec.RoundingMode roundingMode) {
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				true,
				List.of(
					new SettlementRuleSpec.RoyaltyTier(10_000_000L, 200),
					new SettlementRuleSpec.RoyaltyTier(30_000_000L, 350)
				),
				500
			),
			roundingMode,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}
}
