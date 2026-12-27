// ---
// title: settlebook-api/test/verification/DifferentialSettlementOracleTest
// description: '차분 테스팅: 운영 헬퍼 코드를 0줄도 공유하지 않는 독립 BigDecimal·집합 기준 오라클 3종과 정산 엔진·역분개·부분환불 계산기·2계층 대사 평가기 간 3,000+ 무작위 입력 0원 일치 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 운영 도메인 구현체와 같은 반올림·로열티·부가세·대사 헬퍼를 재사용하는 테스트는 구현과 테스트가 동일한 오차를
//   공유하는 동어반복 위험이 있으므로, 독립 교과서 산식(BigDecimal·집합 연산) 오라클과 1:1 차분 비교로 1원 오차를 차단한다.
// [동작] jqwik 3,000+ 무작위 입력으로 (1) ReferenceSettlementOracle vs SettlementCalculationEngine(커스텀 계정·영업일 경계·다중 누진 구간·음수 미수금 2590·전액 쿠폰 4090·역분개 왕복 상쇄·대수 보존 법칙),
//   (2) ReferencePartialRefundOracle vs PartialRefundCalculator(REDUCE_SUPPLY·PROMOTION_EXPENSE·최대 100% 쿠폰·k-분할 6필드 일괄 동치·예외 거절),
//   (3) ReferenceReconciliationOracle vs ExternalReconciliationEvaluator(verifyPlatformStatement 단락·DUPLICATE_EXTERNAL_ERP·빈 목록·null 진행 중 전표·4개 건수 필드)를 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*DifferentialSettlementOracleTest*'로 검증한다.
// [한계] 순수 도메인 계산기 차분 검증 범위이며 PostgreSQL 영속 집계 차분은 DifferentialPostgreSqlReconciliationTest가 담당한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.order.domain.PartialRefundCalculator;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class DifferentialSettlementOracleTest {

	private static final RoundingStrategyRegistry ROUNDING_REGISTRY = new RoundingStrategyRegistry();
	private static final RoyaltyStrategyRegistry ROYALTY_REGISTRY = new RoyaltyStrategyRegistry();
	private static final SettlementCalculationEngine SETTLEMENT_ENGINE =
		new SettlementCalculationEngine(ROUNDING_REGISTRY, ROYALTY_REGISTRY);

	private static final SettlementRuleSpec.AccountCodeMapping CUSTOM_ACCOUNT_MAPPING =
		new SettlementRuleSpec.AccountCodeMapping(
			"1089", "4109", "4119", "2559", "2519", "8319", "8329", "2529", "8159", "8169"
		);

	// =========================================================================
	// 1. ReferenceSettlementOracle (BigDecimal) vs SettlementCalculationEngine
	// =========================================================================

	@Property(tries = 1_000)
	void productionSettlementEngineMatchesIndependentBigDecimalOracleAcrossAllRuleCombinations(
		@ForAll("settlementDifferentialCases") SettlementDifferentialCase testCase
	) {
		SettlementCalculationResult productionResult = SETTLEMENT_ENGINE.calculate(
			testCase.orderInput(),
			testCase.ruleSpec(),
			testCase.ruleVersion()
		);
		ReferenceSettlementOutput oracleOutput = ReferenceSettlementOracle.evaluate(
			testCase.orderInput(),
			testCase.ruleSpec()
		);

		assertSettlementMatchesOracle(productionResult, oracleOutput);
		assertAlgebraicConservationLaws(testCase.orderInput(), productionResult);
		assertReversalRoundTripCancelsEveryAccountToZero(productionResult);
	}

	@Property(tries = 400)
	void productionSettlementEngineMatchesOracleOnExtremeFullCouponAndNegativeReceivableEdgeCases(
		@ForAll("extremeCouponSettlementCases") SettlementDifferentialCase testCase
	) {
		SettlementCalculationResult productionResult = SETTLEMENT_ENGINE.calculate(
			testCase.orderInput(),
			testCase.ruleSpec(),
			testCase.ruleVersion()
		);
		ReferenceSettlementOutput oracleOutput = ReferenceSettlementOracle.evaluate(
			testCase.orderInput(),
			testCase.ruleSpec()
		);

		assertSettlementMatchesOracle(productionResult, oracleOutput);
		assertAlgebraicConservationLaws(testCase.orderInput(), productionResult);
		assertReversalRoundTripCancelsEveryAccountToZero(productionResult);
	}

	// =========================================================================
	// 2. ReferencePartialRefundOracle (BigDecimal) vs PartialRefundCalculator
	// =========================================================================

	@Property(tries = 1_000)
	void productionPartialRefundCalculatorMatchesIndependentBigDecimalOracleAcrossMultiStepSequences(
		@ForAll("partialRefundDifferentialCases") PartialRefundDifferentialCase testCase
	) {
		RoundingStrategy roundingStrategy = ROUNDING_REGISTRY.resolve(testCase.roundingMode());
		long originalVatKrw = ReferencePartialRefundOracle.computeOriginalVatKrw(
			testCase.originalTaxableBaseKrw(),
			testCase.roundingMode()
		);
		if (testCase.vatTreatment() == SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE) {
			long estimatedVatKrw = PartialRefundCalculator.estimateOriginalVatKrw(
				testCase.grossAmountKrw(),
				testCase.vatExemptKrw(),
				roundingStrategy
			);
			assertThat(estimatedVatKrw).isEqualTo(originalVatKrw);
		}

		long productionAlreadyRefundedKrw = 0L;
		long productionAlreadyRefundedVatKrw = 0L;
		long cumulativeGoodsRefundKrw = 0L;
		long cumulativeSupplyRefundKrw = 0L;
		long cumulativeDeliveryRefundKrw = 0L;
		PartialRefundCalculator.PartialRefundBreakdown lastProductionBreakdown = null;
		ReferenceRefundCursor oracleCursor = new ReferenceRefundCursor(
			testCase.netPaymentKrw(),
			testCase.deliveryFeeKrw(),
			originalVatKrw,
			0L,
			0L
		);

		for (long installmentAmountKrw : testCase.refundInstallmentsKrw()) {
			PartialRefundCalculator.PartialRefundBreakdown productionBreakdown = PartialRefundCalculator.calculate(
				new PartialRefundCalculator.PartialRefundInput(
					MoneyKrw.of(testCase.grossAmountKrw()),
					MoneyKrw.of(testCase.deliveryFeeKrw()),
					MoneyKrw.of(testCase.vatExemptKrw()),
					MoneyKrw.of(testCase.netPaymentKrw()),
					MoneyKrw.of(productionAlreadyRefundedKrw),
					MoneyKrw.of(originalVatKrw),
					MoneyKrw.of(testCase.originalTaxableBaseKrw()),
					MoneyKrw.of(productionAlreadyRefundedVatKrw),
					MoneyKrw.of(installmentAmountKrw),
					roundingStrategy
				)
			);
			ReferenceRefundStep oracleStep = ReferencePartialRefundOracle.applyStep(
				oracleCursor,
				installmentAmountKrw,
				testCase.roundingMode()
			);

			assertThat(productionBreakdown.goodsRefundKrw()).isEqualTo(oracleStep.goodsRefundKrw());
			assertThat(productionBreakdown.refundSupplyKrw()).isEqualTo(oracleStep.refundSupplyKrw());
			assertThat(productionBreakdown.refundVatKrw()).isEqualTo(oracleStep.refundVatKrw());
			assertThat(productionBreakdown.deliveryRefundKrw()).isEqualTo(oracleStep.deliveryRefundKrw());
			assertThat(productionBreakdown.remainingRefundableKrw()).isEqualTo(oracleStep.remainingRefundableKrw());
			assertThat(productionBreakdown.nextStatus()).isEqualTo(oracleStep.nextStatus());
			assertThat(productionBreakdown.refundSupplyKrw() + productionBreakdown.refundVatKrw())
				.isEqualTo(productionBreakdown.goodsRefundKrw());
			assertThat(productionBreakdown.goodsRefundKrw() + productionBreakdown.deliveryRefundKrw())
				.isEqualTo(installmentAmountKrw);

			productionAlreadyRefundedKrw += installmentAmountKrw;
			productionAlreadyRefundedVatKrw += productionBreakdown.refundVatKrw();
			cumulativeGoodsRefundKrw += productionBreakdown.goodsRefundKrw();
			cumulativeSupplyRefundKrw += productionBreakdown.refundSupplyKrw();
			cumulativeDeliveryRefundKrw += productionBreakdown.deliveryRefundKrw();
			lastProductionBreakdown = productionBreakdown;
			oracleCursor = oracleStep.nextCursor();
		}

		// Verify k-chunk incremental totals match single lump-sum refund across ALL 6 PartialRefundBreakdown fields
		long totalRefundedKrw = testCase.refundInstallmentsKrw().stream().mapToLong(Long::longValue).sum();
		PartialRefundCalculator.PartialRefundBreakdown lumpSumBreakdown = PartialRefundCalculator.calculate(
			new PartialRefundCalculator.PartialRefundInput(
				MoneyKrw.of(testCase.grossAmountKrw()),
				MoneyKrw.of(testCase.deliveryFeeKrw()),
				MoneyKrw.of(testCase.vatExemptKrw()),
				MoneyKrw.of(testCase.netPaymentKrw()),
				MoneyKrw.ZERO,
				MoneyKrw.of(originalVatKrw),
				MoneyKrw.of(testCase.originalTaxableBaseKrw()),
				MoneyKrw.ZERO,
				MoneyKrw.of(totalRefundedKrw),
				roundingStrategy
			)
		);
		assertThat(cumulativeGoodsRefundKrw).isEqualTo(lumpSumBreakdown.goodsRefundKrw());
		assertThat(cumulativeSupplyRefundKrw).isEqualTo(lumpSumBreakdown.refundSupplyKrw());
		assertThat(productionAlreadyRefundedVatKrw).isEqualTo(lumpSumBreakdown.refundVatKrw());
		assertThat(cumulativeDeliveryRefundKrw).isEqualTo(lumpSumBreakdown.deliveryRefundKrw());
		assertThat(lastProductionBreakdown.remainingRefundableKrw()).isEqualTo(lumpSumBreakdown.remainingRefundableKrw());
		assertThat(lastProductionBreakdown.nextStatus()).isEqualTo(lumpSumBreakdown.nextStatus());

		// Eligibility guard: over-refunding beyond remaining balance or non-positive amount must throw
		long remainingBalanceKrw = lastProductionBreakdown.remainingRefundableKrw();
		PartialRefundCalculator.PartialRefundInput overRefundInput = new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(testCase.grossAmountKrw()),
			MoneyKrw.of(testCase.deliveryFeeKrw()),
			MoneyKrw.of(testCase.vatExemptKrw()),
			MoneyKrw.of(testCase.netPaymentKrw()),
			MoneyKrw.of(productionAlreadyRefundedKrw),
			MoneyKrw.of(originalVatKrw),
			MoneyKrw.of(testCase.originalTaxableBaseKrw()),
			MoneyKrw.of(productionAlreadyRefundedVatKrw),
			MoneyKrw.of(remainingBalanceKrw + 1L),
			roundingStrategy
		);
		assertThatThrownBy(() -> PartialRefundCalculator.calculate(overRefundInput))
			.isInstanceOf(IllegalStateException.class);
	}

	// =========================================================================
	// 3. ReferenceReconciliationOracle (Pure Set Ops) vs ExternalReconciliationEvaluator
	// =========================================================================

	@Property(tries = 600)
	void productionExternalReconciliationEvaluatorMatchesIndependentSetDifferenceOracle(
		@ForAll("reconciliationDifferentialCases") ExternalReconciliationEvaluator.ExternalReconciliationInput input
	) {
		ExternalReconciliationEvaluator.ExternalGroundTruthReport productionReport =
			ExternalReconciliationEvaluator.evaluate(input);
		ReferenceReconciliationOutput oracleOutput = ReferenceReconciliationOracle.evaluate(input);

		assertThat(productionReport.status()).isEqualTo(oracleOutput.status());
		assertThat(productionReport.alertable()).isEqualTo(oracleOutput.alertable());
		assertThat(productionReport.reasonCodes()).containsExactlyInAnyOrderElementsOf(oracleOutput.reasonCodes());
		assertThat(productionReport.externalPlatformOrderCount()).isEqualTo(input.externalPlatformOrders().size());
		assertThat(productionReport.internalOrderCount()).isEqualTo(input.internalOrders().size());
		assertThat(productionReport.externalErpVoucherCount()).isEqualTo(input.externalErpVouchers().size());
		assertThat(productionReport.internalSentVoucherCount()).isEqualTo(input.internalSentVouchers().size());
		assertThat(productionReport.missingInSettlebookOrders())
			.containsExactlyInAnyOrderElementsOf(oracleOutput.missingInSettlebookOrders());
		assertThat(productionReport.extraInSettlebookOrders())
			.containsExactlyInAnyOrderElementsOf(oracleOutput.extraInSettlebookOrders());
		assertThat(productionReport.platformAmountDriftOrders())
			.containsExactlyInAnyOrderElementsOf(oracleOutput.platformAmountDriftOrders());
		assertThat(productionReport.missingInExternalErpVouchers())
			.containsExactlyInAnyOrderElementsOf(oracleOutput.missingInExternalErpVouchers());
		assertThat(productionReport.orphanInExternalErpVouchers())
			.containsExactlyInAnyOrderElementsOf(oracleOutput.orphanInExternalErpVouchers());
		assertThat(productionReport.erpAmountDriftVouchers())
			.containsExactlyInAnyOrderElementsOf(oracleOutput.erpAmountDriftVouchers());
	}

	private static void assertSettlementMatchesOracle(
		SettlementCalculationResult productionResult,
		ReferenceSettlementOutput oracleOutput
	) {
		assertThat(productionResult.businessDate()).isEqualTo(oracleOutput.businessDate());
		assertThat(productionResult.grossAmountKrw()).isEqualTo(oracleOutput.grossAmountKrw());
		assertThat(productionResult.deliveryFeeKrw()).isEqualTo(oracleOutput.deliveryFeeKrw());
		assertThat(productionResult.platformCouponKrw()).isEqualTo(oracleOutput.platformCouponKrw());
		assertThat(productionResult.hqCouponKrw()).isEqualTo(oracleOutput.hqCouponKrw());
		assertThat(productionResult.storeCouponKrw()).isEqualTo(oracleOutput.storeCouponKrw());
		assertThat(productionResult.taxableSupplyKrw()).isEqualTo(oracleOutput.taxableSupplyKrw());
		assertThat(productionResult.vatPayableKrw()).isEqualTo(oracleOutput.vatPayableKrw());
		assertThat(productionResult.exemptSalesKrw()).isEqualTo(oracleOutput.exemptSalesKrw());
		assertThat(productionResult.platformFeeKrw()).isEqualTo(oracleOutput.platformFeeKrw());
		assertThat(productionResult.royaltyFeeKrw()).isEqualTo(oracleOutput.royaltyFeeKrw());
		assertThat(productionResult.platformReceivableKrw()).isEqualTo(oracleOutput.platformReceivableKrw());
		assertThat(productionResult.netStoreSettlementKrw()).isEqualTo(oracleOutput.netStoreSettlementKrw());
		assertThat(summarizeProductionLines(productionResult.ledgerDraft()))
			.isEqualTo(oracleOutput.expectedLedgerLines());
		assertThat(productionResult.ledgerDraft().totalDebitKrw())
			.isEqualTo(productionResult.ledgerDraft().totalCreditKrw())
			.isEqualTo(oracleOutput.expectedTotalDebitKrw());
	}

	private static void assertAlgebraicConservationLaws(
		SettlementOrderInput orderInput,
		SettlementCalculationResult result
	) {
		long totalMerchantCouponKrw = result.hqCouponKrw() + result.storeCouponKrw();
		long totalCouponsAllocatedKrw = totalMerchantCouponKrw + result.platformCouponKrw();
		long totalCouponsInputKrw = orderInput.hqCouponKrw()
			+ orderInput.storeCouponKrw()
			+ orderInput.platformCouponKrw()
			+ orderInput.sharedPromoCouponKrw();
		assertThat(totalCouponsAllocatedKrw).isEqualTo(totalCouponsInputKrw);
		assertThat(result.platformReceivableKrw() + result.platformFeeKrw() + totalMerchantCouponKrw)
			.isEqualTo(orderInput.grossAmountKrw() + orderInput.deliveryFeeKrw());
		assertThat(result.netStoreSettlementKrw() + orderInput.deliveryFeeKrw() + result.royaltyFeeKrw())
			.isEqualTo(result.platformReceivableKrw());
	}

	private static void assertReversalRoundTripCancelsEveryAccountToZero(SettlementCalculationResult result) {
		SettlementCalculationResult.LedgerDraft originalDraft = result.ledgerDraft();
		SettlementCalculationResult.LedgerDraft reversalDraft = SETTLEMENT_ENGINE.createReversalDraft(
			originalDraft,
			result.businessDate().plusDays(1),
			"differential round-trip reversal"
		);
		assertThat(reversalDraft.totalDebitKrw()).isEqualTo(originalDraft.totalDebitKrw());
		assertThat(reversalDraft.totalCreditKrw()).isEqualTo(originalDraft.totalCreditKrw());
		assertThat(reversalDraft.lines()).hasSameSizeAs(originalDraft.lines());

		Map<String, Long> signedBalanceByAccount = new LinkedHashMap<>();
		for (SettlementCalculationResult.LedgerLineDraft line : originalDraft.lines()) {
			long signed = line.entrySide() == EntrySide.DEBIT ? line.amountKrw() : -line.amountKrw();
			signedBalanceByAccount.merge(line.accountCode(), signed, Math::addExact);
		}
		for (SettlementCalculationResult.LedgerLineDraft line : reversalDraft.lines()) {
			long signed = line.entrySide() == EntrySide.DEBIT ? line.amountKrw() : -line.amountKrw();
			signedBalanceByAccount.merge(line.accountCode(), signed, Math::addExact);
		}
		assertThat(signedBalanceByAccount.values()).allMatch(balance -> balance == 0L);
	}

	// =========================================================================
	// Arbitrary Providers
	// =========================================================================

	@Provide
	Arbitrary<SettlementDifferentialCase> settlementDifferentialCases() {
		Arbitrary<String> platformCodes = Arbitraries.of("BAEMIN", "baemin", "COUPANGEATS", "YOGIYO");
		Arbitrary<SettlementRuleSpec.RoundingMode> roundingModes =
			Arbitraries.of(SettlementRuleSpec.RoundingMode.values());
		Arbitrary<SettlementRuleSpec.RoyaltyType> royaltyTypes =
			Arbitraries.of(SettlementRuleSpec.RoyaltyType.values());
		Arbitrary<SettlementRuleSpec.VatCouponTreatment> vatTreatments =
			Arbitraries.of(SettlementRuleSpec.VatCouponTreatment.values());
		Arbitrary<Integer> cutoffHours = Arbitraries.integers().between(0, 12);
		Arbitrary<Boolean> includeDeliveryInCommission = Arbitraries.of(true, false);
		Arbitrary<Boolean> excludeDeliveryInRoyalty = Arbitraries.of(true, false);
		Arbitrary<Integer> couponShareAndAccountMode = Arbitraries.integers().between(0, 9);

		return Combinators.combine(
			platformCodes,
			roundingModes,
			royaltyTypes,
			vatTreatments,
			cutoffHours,
			includeDeliveryInCommission,
			excludeDeliveryInRoyalty,
			couponShareAndAccountMode
		).flatAs((platformCode, roundingMode, royaltyType, vatTreatment, cutoffHour,
			includeDelivery, excludeDelivery, shareAndAccountMode) ->
			Combinators.combine(
				Arbitraries.longs().between(1L, 8_000_000L),
				Arbitraries.longs().between(0L, 15_000L),
				Arbitraries.integers().between(0, 100),
				Arbitraries.integers().between(0, 100),
				Arbitraries.longs().between(0L, 10_000L),
				Arbitraries.longs().between(0L, 15_000_000L),
				Arbitraries.of(
					Instant.parse("2026-12-31T14:59:59Z"),
					Instant.parse("2026-12-31T15:00:00Z"),
					Instant.parse("2026-12-31T18:59:59Z"),
					Instant.parse("2026-12-31T19:00:00Z"),
					Instant.parse("2026-11-30T15:00:00Z"),
					Instant.parse("2026-12-15T06:00:00Z")
				),
				Arbitraries.integers().between(0, 1_500)
			).as((grossKrw, deliveryKrw, exemptPercent, merchantCouponPercent, platformCouponKrw,
				monthToDateSalesKrw, orderedAt, commissionBps) -> {
				long vatExemptKrw = Math.min(grossKrw, (grossKrw * exemptPercent) / 100L);
				long maxMerchantCouponKrw = Math.min(grossKrw, (grossKrw * merchantCouponPercent) / 100L);
				long hqCouponKrw = maxMerchantCouponKrw / 3L;
				long storeCouponKrw = maxMerchantCouponKrw / 3L;
				long sharedPromoKrw = maxMerchantCouponKrw - hqCouponKrw - storeCouponKrw;
				long boundedPlatformCouponKrw = Math.min(
					platformCouponKrw,
					Math.max(0L, (grossKrw + deliveryKrw) - maxMerchantCouponKrw)
				);

				SettlementRuleSpec.CouponPolicy couponPolicy = buildCouponPolicy(shareAndAccountMode % 5, vatTreatment);
				SettlementRuleSpec.RoyaltyPolicy royaltyPolicy = buildRoyaltyPolicy(royaltyType, excludeDelivery);
				SettlementRuleSpec.AccountCodeMapping accountMapping = (shareAndAccountMode >= 5)
					? CUSTOM_ACCOUNT_MAPPING
					: SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault();
				SettlementRuleSpec ruleSpec = new SettlementRuleSpec(
					cutoffHour,
					Map.of("BAEMIN", commissionBps, "COUPANGEATS", commissionBps + 120, "YOGIYO", commissionBps + 250),
					includeDelivery,
					couponPolicy,
					royaltyPolicy,
					roundingMode,
					SettlementRuleSpec.VoucherGrouping.PER_ORDER,
					accountMapping
				);
				SettlementOrderInput orderInput = new SettlementOrderInput(
					platformCode,
					"DIFF-ORD-" + grossKrw + "-" + orderedAt.getEpochSecond(),
					orderedAt,
					grossKrw,
					deliveryKrw,
					boundedPlatformCouponKrw,
					hqCouponKrw,
					storeCouponKrw,
					sharedPromoKrw,
					vatExemptKrw,
					monthToDateSalesKrw
				);
				return new SettlementDifferentialCase(orderInput, ruleSpec, 1);
			})
		);
	}

	@Provide
	Arbitrary<SettlementDifferentialCase> extremeCouponSettlementCases() {
		return Combinators.combine(
			Arbitraries.of("BAEMIN", "COUPANGEATS", "YOGIYO"),
			Arbitraries.of(SettlementRuleSpec.RoundingMode.values()),
			Arbitraries.of(SettlementRuleSpec.VatCouponTreatment.values()),
			Arbitraries.longs().between(100L, 100_000L),
			Arbitraries.oneOf(Arbitraries.just(0L), Arbitraries.longs().between(1L, 5_000L)),
			Arbitraries.integers().between(0, 100),
			Arbitraries.of(0, 680, 1_250),
			Arbitraries.of(true, false)
		).as((platformCode, roundingMode, vatTreatment, grossKrw, deliveryKrw, exemptPercent, commissionBps,
			excludeDeliveryInRoyalty) -> {
			long vatExemptKrw = Math.min(grossKrw, (grossKrw * exemptPercent) / 100L);
			long hqCouponKrw = grossKrw / 2L;
			long storeCouponKrw = grossKrw - hqCouponKrw;
			SettlementRuleSpec ruleSpec = new SettlementRuleSpec(
				4,
				Map.of("BAEMIN", commissionBps, "COUPANGEATS", commissionBps, "YOGIYO", commissionBps),
				true,
				new SettlementRuleSpec.CouponPolicy(5000, 5000, 0, vatTreatment),
				new SettlementRuleSpec.RoyaltyPolicy(
					SettlementRuleSpec.RoyaltyType.FLAT_RATE, 350, 0L, excludeDeliveryInRoyalty, List.of(), 0
				),
				roundingMode,
				SettlementRuleSpec.VoucherGrouping.PER_ORDER,
				CUSTOM_ACCOUNT_MAPPING
			);
			SettlementOrderInput orderInput = new SettlementOrderInput(
				platformCode,
				"EXTREME-ORD-" + grossKrw,
				Instant.parse("2026-12-15T12:00:00Z"),
				grossKrw,
				deliveryKrw,
				0L,
				hqCouponKrw,
				storeCouponKrw,
				0L,
				vatExemptKrw,
				0L
			);
			return new SettlementDifferentialCase(orderInput, ruleSpec, 2);
		});
	}

	@Provide
	Arbitrary<PartialRefundDifferentialCase> partialRefundDifferentialCases() {
		return Combinators.combine(
			Arbitraries.of(SettlementRuleSpec.RoundingMode.values()),
			Arbitraries.of(SettlementRuleSpec.VatCouponTreatment.values()),
			Arbitraries.longs().between(500L, 200_000L),
			Arbitraries.oneOf(Arbitraries.just(0L), Arbitraries.longs().between(500L, 12_000L)),
			Arbitraries.integers().between(0, 100),
			Arbitraries.integers().between(0, 100),
			Arbitraries.integers().between(1, 6),
			Arbitraries.of(true, false)
		).flatAs((roundingMode, vatTreatment, grossKrw, deliveryKrw, exemptPercent, couponPercent,
			chunkCount, refundFullNetPayment) ->
			Arbitraries.integers().between(1, 100).list().ofSize(chunkCount).map(weights -> {
				long vatExemptKrw = Math.min(grossKrw, (grossKrw * exemptPercent) / 100L);
				long rawMerchantCouponKrw = (grossKrw * couponPercent) / 100L;
				// Guarantee positive refundable net payment while permitting 100% coupon when delivery > 0
				long maxAllowedCouponKrw = deliveryKrw > 0L ? grossKrw : Math.max(0L, grossKrw - 1L);
				long merchantCouponKrw = Math.min(rawMerchantCouponKrw, maxAllowedCouponKrw);
				long netPaymentKrw = grossKrw + deliveryKrw - merchantCouponKrw;
				long taxableBeforeCoupon = grossKrw - vatExemptKrw;
				long originalTaxableBaseKrw = (vatTreatment == SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY)
					? Math.max(0L, taxableBeforeCoupon - Math.min(taxableBeforeCoupon, merchantCouponKrw))
					: taxableBeforeCoupon;

				long targetTotalRefundKrw = refundFullNetPayment
					? netPaymentKrw
					: Math.max(1L, (netPaymentKrw * ((weights.getFirst() % 90) + 10)) / 100L);
				List<Long> installments = splitPositiveAmount(targetTotalRefundKrw, weights);
				return new PartialRefundDifferentialCase(
					roundingMode,
					vatTreatment,
					grossKrw,
					deliveryKrw,
					vatExemptKrw,
					netPaymentKrw,
					originalTaxableBaseKrw,
					installments
				);
			})
		);
	}

	@Provide
	Arbitrary<ExternalReconciliationEvaluator.ExternalReconciliationInput> reconciliationDifferentialCases() {
		Arbitrary<Boolean> verifyPlatformStatement = Arbitraries.of(true, false);
		Arbitrary<Boolean> internalMatched = Arbitraries.of(true, false);
		Arbitrary<Boolean> internalAlertable = Arbitraries.of(true, false);
		Arbitrary<List<Integer>> orderModes = Arbitraries.integers().between(0, 4).list().ofMinSize(0).ofMaxSize(8);
		Arbitrary<List<Integer>> voucherModes = Arbitraries.integers().between(0, 8).list().ofMinSize(0).ofMaxSize(9);

		return Combinators.combine(
			verifyPlatformStatement,
			internalMatched,
			internalAlertable,
			orderModes,
			voucherModes
		).as((verifyPlatform, isInternalMatched, isInternalAlertable, generatedOrderModes, generatedVoucherModes) -> {
			LocalDate businessDate = LocalDate.of(2026, 12, 18);
			ReconciliationService.ReconciliationRunView internalRun = buildSyntheticInternalRun(
				businessDate, isInternalMatched, isInternalAlertable
			);
			OrderAxisFixture orderFixture = buildOrderAxisFixture(generatedOrderModes);
			ErpAxisFixture erpFixture = buildErpAxisFixture(businessDate, generatedVoucherModes);
			return new ExternalReconciliationEvaluator.ExternalReconciliationInput(
				businessDate,
				internalRun,
				orderFixture.externalOrders(),
				verifyPlatform,
				orderFixture.internalOrders(),
				erpFixture.internalSentVouchers(),
				erpFixture.externalErpVouchers(),
				erpFixture.inFlightAmountsByKey()
			);
		});
	}

	private static ReconciliationService.ReconciliationRunView buildSyntheticInternalRun(
		LocalDate businessDate,
		boolean isInternalMatched,
		boolean isInternalAlertable
	) {
		return new ReconciliationService.ReconciliationRunView(
			UUID.randomUUID(),
			businessDate,
			isInternalMatched ? "MATCHED" : "MISMATCHED",
			100_000L,
			100_000L,
			100_000L,
			isInternalMatched ? 0L : 1_000L,
			Map.of(
				"reasonCode", isInternalMatched ? "MATCHED" : "INTERNAL_LEDGER_DRIFT",
				"alertable", isInternalAlertable
			),
			OffsetDateTime.of(2026, 12, 18, 12, 0, 0, 0, ZoneOffset.UTC)
		);
	}

	private static OrderAxisFixture buildOrderAxisFixture(List<Integer> orderModes) {
		List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> externalOrders = new ArrayList<>();
		List<ExternalReconciliationEvaluator.InternalOrderRecord> internalOrders = new ArrayList<>();
		for (int index = 0; index < orderModes.size(); index++) {
			String platform = (index % 2 == 0) ? "BAEMIN" : "coupangeats";
			String orderId = "ORD-" + index;
			long baseAmountKrw = 10_000L + (index * 1_500L);
			switch (orderModes.get(index)) {
				case 0 -> {
					externalOrders.add(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem(platform, orderId, baseAmountKrw));
					internalOrders.add(new ExternalReconciliationEvaluator.InternalOrderRecord(platform.toUpperCase(Locale.ROOT), orderId, baseAmountKrw));
				}
				case 1 -> externalOrders.add(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem(platform, orderId, baseAmountKrw));
				case 2 -> internalOrders.add(new ExternalReconciliationEvaluator.InternalOrderRecord(platform, orderId, baseAmountKrw));
				case 3 -> {
					externalOrders.add(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem(platform, orderId, baseAmountKrw));
					internalOrders.add(new ExternalReconciliationEvaluator.InternalOrderRecord(platform, orderId, baseAmountKrw + 500L));
				}
				default -> {
					externalOrders.add(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem(platform, orderId, baseAmountKrw));
					internalOrders.add(new ExternalReconciliationEvaluator.InternalOrderRecord(platform, orderId, baseAmountKrw));
					internalOrders.add(new ExternalReconciliationEvaluator.InternalOrderRecord(platform, orderId, baseAmountKrw + 250L));
				}
			}
		}
		return new OrderAxisFixture(externalOrders, internalOrders);
	}

	private static ErpAxisFixture buildErpAxisFixture(LocalDate businessDate, List<Integer> voucherModes) {
		List<ExternalReconciliationEvaluator.InternalSentVoucherRecord> internalSentVouchers = new ArrayList<>();
		List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers = new ArrayList<>();
		Map<String, Long> inFlightAmountsByKey = new LinkedHashMap<>();
		for (int index = 0; index < voucherModes.size(); index++) {
			String idempotencyKey = "VCH-KEY-" + index;
			String externalVoucherNo = (index % 3 == 0) ? "" : "ERP-" + index;
			long amountKrw = 20_000L + (index * 2_000L);
			switch (voucherModes.get(index)) {
				case 0 -> {
					internalSentVouchers.add(new ExternalReconciliationEvaluator.InternalSentVoucherRecord(idempotencyKey, externalVoucherNo, amountKrw));
					externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot(externalVoucherNo, idempotencyKey, businessDate, "ORIGINAL", amountKrw));
				}
				case 1 -> internalSentVouchers.add(new ExternalReconciliationEvaluator.InternalSentVoucherRecord(idempotencyKey, externalVoucherNo, amountKrw));
				case 2 -> externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot(externalVoucherNo, idempotencyKey, businessDate, "ORIGINAL", amountKrw));
				case 3 -> {
					internalSentVouchers.add(new ExternalReconciliationEvaluator.InternalSentVoucherRecord(idempotencyKey, externalVoucherNo, amountKrw));
					externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot(externalVoucherNo, idempotencyKey, businessDate, "ORIGINAL", amountKrw + 300L));
				}
				case 4 -> {
					inFlightAmountsByKey.put(idempotencyKey, amountKrw);
					externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot(externalVoucherNo, idempotencyKey, businessDate, "ORIGINAL", amountKrw));
				}
				case 5 -> {
					inFlightAmountsByKey.put(idempotencyKey, amountKrw);
					externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot(externalVoucherNo, idempotencyKey, businessDate, "ORIGINAL", amountKrw + 700L));
				}
				case 6 -> {
					internalSentVouchers.add(new ExternalReconciliationEvaluator.InternalSentVoucherRecord(idempotencyKey, externalVoucherNo, amountKrw));
					internalSentVouchers.add(new ExternalReconciliationEvaluator.InternalSentVoucherRecord(idempotencyKey, externalVoucherNo, amountKrw + 100L));
					externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot(externalVoucherNo, idempotencyKey, businessDate, "ORIGINAL", amountKrw));
				}
				case 7 -> {
					// Duplicate external ERP voucher key
					internalSentVouchers.add(new ExternalReconciliationEvaluator.InternalSentVoucherRecord(idempotencyKey, externalVoucherNo, amountKrw));
					externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot(externalVoucherNo, idempotencyKey, businessDate, "ORIGINAL", amountKrw));
					externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot("ERP-DUP-" + index, idempotencyKey, businessDate, "ORIGINAL", amountKrw + 400L));
				}
				default -> {
					// Unverified null in-flight expected amount
					inFlightAmountsByKey.put(idempotencyKey, null);
					externalErpVouchers.add(new VoucherDispatchService.ExternalErpVoucherSnapshot(externalVoucherNo, idempotencyKey, businessDate, "ORIGINAL", amountKrw));
				}
			}
		}
		return new ErpAxisFixture(internalSentVouchers, externalErpVouchers, inFlightAmountsByKey);
	}

	private static SettlementRuleSpec.CouponPolicy buildCouponPolicy(
		int shareMode,
		SettlementRuleSpec.VatCouponTreatment vatTreatment
	) {
		return switch (shareMode) {
			case 0 -> new SettlementRuleSpec.CouponPolicy(3333, 3333, 3334, vatTreatment);
			case 1 -> new SettlementRuleSpec.CouponPolicy(4000, 6000, 0, vatTreatment);
			case 2 -> new SettlementRuleSpec.CouponPolicy(10000, 0, 0, vatTreatment);
			case 3 -> new SettlementRuleSpec.CouponPolicy(0, 10000, 0, vatTreatment);
			default -> new SettlementRuleSpec.CouponPolicy(0, 0, 10000, vatTreatment);
		};
	}

	private static SettlementRuleSpec.RoyaltyPolicy buildRoyaltyPolicy(
		SettlementRuleSpec.RoyaltyType royaltyType,
		boolean excludeDeliveryFee
	) {
		return switch (royaltyType) {
			case FLAT_RATE -> new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FLAT_RATE, 375, 0L, excludeDeliveryFee, List.of(), 0
			);
			case FIXED_PER_ORDER -> new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FIXED_PER_ORDER, 0, 450L, excludeDeliveryFee, List.of(), 0
			);
			case TIERED_PROGRESSIVE -> new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				excludeDeliveryFee,
				List.of(
					new SettlementRuleSpec.RoyaltyTier(10_000_000L, 450),
					new SettlementRuleSpec.RoyaltyTier(5_000_000L, 250)
				),
				600
			);
		};
	}

	private static List<Long> splitPositiveAmount(long totalAmountKrw, List<Integer> weights) {
		List<Long> installments = new ArrayList<>();
		long remainingKrw = totalAmountKrw;
		long totalWeight = weights.stream().mapToLong(Integer::longValue).sum();
		for (int index = 0; index < weights.size() - 1 && remainingKrw > 1L; index++) {
			long proportional = Math.max(1L, (totalAmountKrw * weights.get(index)) / totalWeight);
			long bounded = Math.min(proportional, remainingKrw - 1L);
			installments.add(bounded);
			remainingKrw -= bounded;
		}
		installments.add(remainingKrw);
		return List.copyOf(installments);
	}

	private static Map<LedgerLineKey, Long> summarizeProductionLines(SettlementCalculationResult.LedgerDraft ledgerDraft) {
		Map<LedgerLineKey, Long> summary = new LinkedHashMap<>();
		for (SettlementCalculationResult.LedgerLineDraft line : ledgerDraft.lines()) {
			summary.merge(new LedgerLineKey(line.entrySide(), line.accountCode()), line.amountKrw(), Math::addExact);
		}
		return summary;
	}

	// =========================================================================
	// Independent Oracle #1: Pure BigDecimal Textbook Settlement Oracle
	// =========================================================================

	private static final class ReferenceSettlementOracle {

		private static final BigDecimal TEN_THOUSAND = BigDecimal.valueOf(10_000L);
		private static final BigDecimal TEN = BigDecimal.TEN;
		private static final BigDecimal ELEVEN = BigDecimal.valueOf(11L);
		private static final ZoneId SEOUL_ZONE = ZoneId.of("Asia/Seoul");

		private static ReferenceSettlementOutput evaluate(
			SettlementOrderInput input,
			SettlementRuleSpec rule
		) {
			RoundingMode javaRounding = toJavaRoundingMode(rule.roundingMode());
			LocalDate businessDate = input.orderedAt().atZone(SEOUL_ZONE)
				.minusHours(rule.businessDayCutoffHour())
				.toLocalDate();

			CouponSplit couponSplit = splitSharedCoupon(input, rule.couponPolicy(), javaRounding);
			long totalMerchantCoupon = couponSplit.totalHqCoupon() + couponSplit.totalStoreCoupon();

			String normalizedPlatform = input.platformCode().toUpperCase(Locale.ROOT);
			int commissionBps = rule.platformCommissionBps().get(normalizedPlatform);
			long commissionBase = rule.includeDeliveryFeeInCommissionBase()
				? input.grossAmountKrw() + input.deliveryFeeKrw()
				: input.grossAmountKrw();
			long platformFee = applyBpsBigDecimal(commissionBase, commissionBps, javaRounding);

			VatResult vatResult = computeVat(input, totalMerchantCoupon, rule.couponPolicy().vatTreatment(), javaRounding);
			long rawRoyaltyBase = rule.royaltyPolicy().excludeDeliveryFee()
				? input.grossAmountKrw() - totalMerchantCoupon
				: input.grossAmountKrw() + input.deliveryFeeKrw() - totalMerchantCoupon;
			long royaltyFee = evaluateRoyaltyBigDecimal(
				Math.max(0L, rawRoyaltyBase), input.monthToDateSalesKrw(), rule.royaltyPolicy(), javaRounding
			);

			long platformReceivable = input.grossAmountKrw() + input.deliveryFeeKrw() - totalMerchantCoupon - platformFee;
			long netStoreSettlement = platformReceivable - input.deliveryFeeKrw() - royaltyFee;

			Map<LedgerLineKey, Long> expectedLines = buildExpectedLedgerLines(
				input, rule, couponSplit, platformFee, vatResult, royaltyFee, platformReceivable
			);
			long expectedTotalDebit = expectedLines.entrySet().stream()
				.filter(entry -> entry.getKey().side() == EntrySide.DEBIT)
				.mapToLong(Map.Entry::getValue)
				.sum();

			return new ReferenceSettlementOutput(
				businessDate,
				input.grossAmountKrw(),
				input.deliveryFeeKrw(),
				couponSplit.totalPlatformCoupon(),
				couponSplit.totalHqCoupon(),
				couponSplit.totalStoreCoupon(),
				vatResult.taxableSupply(),
				vatResult.vatPayable(),
				vatResult.netExemptSales(),
				platformFee,
				royaltyFee,
				platformReceivable,
				netStoreSettlement,
				expectedLines,
				expectedTotalDebit
			);
		}

		private static CouponSplit splitSharedCoupon(
			SettlementOrderInput input,
			SettlementRuleSpec.CouponPolicy policy,
			RoundingMode javaRounding
		) {
			long sharedPromo = input.sharedPromoCouponKrw();
			long sharedHq;
			long sharedStore;
			long sharedPlatform;
			if (policy.platformShareBps() > 0) {
				sharedHq = Math.min(sharedPromo, applyBpsBigDecimal(sharedPromo, policy.hqShareBps(), javaRounding));
				sharedStore = Math.min(
					sharedPromo - sharedHq,
					applyBpsBigDecimal(sharedPromo, policy.storeShareBps(), javaRounding)
				);
				sharedPlatform = sharedPromo - sharedHq - sharedStore;
			} else if (policy.hqShareBps() > 0 && policy.storeShareBps() > 0) {
				sharedPlatform = 0L;
				sharedHq = Math.min(sharedPromo, applyBpsBigDecimal(sharedPromo, policy.hqShareBps(), javaRounding));
				sharedStore = sharedPromo - sharedHq;
			} else if (policy.hqShareBps() > 0) {
				sharedPlatform = 0L;
				sharedHq = sharedPromo;
				sharedStore = 0L;
			} else {
				sharedPlatform = 0L;
				sharedHq = 0L;
				sharedStore = sharedPromo;
			}
			return new CouponSplit(
				input.hqCouponKrw() + sharedHq,
				input.storeCouponKrw() + sharedStore,
				input.platformCouponKrw() + sharedPlatform
			);
		}

		private static VatResult computeVat(
			SettlementOrderInput input,
			long totalMerchantCoupon,
			SettlementRuleSpec.VatCouponTreatment vatTreatment,
			RoundingMode javaRounding
		) {
			long taxableGrossBeforeCoupon = input.grossAmountKrw() - input.vatExemptKrw();
			long netTaxableGross;
			long netExemptSales;
			if (vatTreatment == SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY) {
				long taxableReduction = Math.min(taxableGrossBeforeCoupon, totalMerchantCoupon);
				long exemptReduction = totalMerchantCoupon - taxableReduction;
				netTaxableGross = taxableGrossBeforeCoupon - taxableReduction;
				netExemptSales = input.vatExemptKrw() - exemptReduction;
			} else {
				netTaxableGross = taxableGrossBeforeCoupon;
				netExemptSales = input.vatExemptKrw();
			}
			long taxableSupply = netTaxableGross > 0L
				? BigDecimal.valueOf(netTaxableGross).multiply(TEN).divide(ELEVEN, 0, javaRounding).longValueExact()
				: 0L;
			return new VatResult(taxableSupply, netTaxableGross - taxableSupply, netExemptSales);
		}

		private static long evaluateRoyaltyBigDecimal(
			long royaltyBaseKrw,
			long monthToDateSalesKrw,
			SettlementRuleSpec.RoyaltyPolicy policy,
			RoundingMode javaRounding
		) {
			if (royaltyBaseKrw <= 0L) {
				return 0L;
			}
			return switch (policy.type()) {
				case FLAT_RATE -> applyBpsBigDecimal(royaltyBaseKrw, policy.flatRateBps(), javaRounding);
				case FIXED_PER_ORDER -> policy.fixedFeePerOrderKrw();
				case TIERED_PROGRESSIVE -> evaluateProgressiveTiers(royaltyBaseKrw, monthToDateSalesKrw, policy, javaRounding);
			};
		}

		private static long evaluateProgressiveTiers(
			long royaltyBaseKrw,
			long monthToDateSalesKrw,
			SettlementRuleSpec.RoyaltyPolicy policy,
			RoundingMode javaRounding
		) {
			List<SettlementRuleSpec.RoyaltyTier> orderedTiers = new ArrayList<>(policy.tiers());
			orderedTiers.sort(Comparator.comparingLong(SettlementRuleSpec.RoyaltyTier::upToMonthlySalesKrw));
			long cursor = Math.max(0L, monthToDateSalesKrw);
			long remaining = royaltyBaseKrw;
			long total = 0L;
			for (SettlementRuleSpec.RoyaltyTier tier : orderedTiers) {
				if (remaining <= 0L) {
					break;
				}
				if (cursor >= tier.upToMonthlySalesKrw()) {
					continue;
				}
				long slice = Math.min(remaining, tier.upToMonthlySalesKrw() - cursor);
				total += applyBpsBigDecimal(slice, tier.rateBps(), javaRounding);
				cursor += slice;
				remaining -= slice;
			}
			if (remaining > 0L) {
				total += applyBpsBigDecimal(remaining, policy.topTierRateBps(), javaRounding);
			}
			return total;
		}

		private static Map<LedgerLineKey, Long> buildExpectedLedgerLines(
			SettlementOrderInput input,
			SettlementRuleSpec rule,
			CouponSplit coupons,
			long platformFee,
			VatResult vatResult,
			long royaltyFee,
			long platformReceivable
		) {
			SettlementRuleSpec.AccountCodeMapping accounts = rule.accounts();
			Map<LedgerLineKey, Long> lines = new LinkedHashMap<>();
			addIfPositive(lines, EntrySide.DEBIT, accounts.platformReceivable(), platformReceivable);
			addIfPositive(lines, EntrySide.CREDIT, SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE, -platformReceivable);
			addIfPositive(lines, EntrySide.DEBIT, accounts.platformCommissionExpense(), platformFee);
			if (rule.couponPolicy().vatTreatment() == SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE) {
				addIfPositive(lines, EntrySide.DEBIT, accounts.hqCouponExpense(), coupons.totalHqCoupon());
				addIfPositive(lines, EntrySide.DEBIT, accounts.storeCouponExpense(), coupons.totalStoreCoupon());
			}
			addIfPositive(lines, EntrySide.CREDIT, accounts.taxableSales(), vatResult.taxableSupply());
			addIfPositive(lines, EntrySide.CREDIT, accounts.vatPayable(), vatResult.vatPayable());
			addIfPositive(lines, EntrySide.CREDIT, accounts.exemptSales(), vatResult.netExemptSales());
			addIfPositive(lines, EntrySide.CREDIT, accounts.deliveryFeePayable(), input.deliveryFeeKrw());
			addIfPositive(lines, EntrySide.DEBIT, accounts.royaltyExpense(), royaltyFee);
			addIfPositive(lines, EntrySide.CREDIT, accounts.royaltyPayable(), royaltyFee);
			if (lines.isEmpty() && input.grossAmountKrw() > 0L) {
				lines.put(new LedgerLineKey(EntrySide.DEBIT, SettlementCalculationEngine.SALES_ALLOWANCE_ACCOUNT_CODE), input.grossAmountKrw());
				addIfPositive(lines, EntrySide.CREDIT, accounts.taxableSales(), input.grossAmountKrw() - input.vatExemptKrw());
				addIfPositive(lines, EntrySide.CREDIT, accounts.exemptSales(), input.vatExemptKrw());
			}
			return lines;
		}

		private static void addIfPositive(Map<LedgerLineKey, Long> lines, EntrySide side, String code, long amountKrw) {
			if (amountKrw > 0L) {
				lines.merge(new LedgerLineKey(side, code), amountKrw, Math::addExact);
			}
		}

		private static long applyBpsBigDecimal(long amountKrw, int bps, RoundingMode javaRounding) {
			if (amountKrw == 0L || bps == 0) {
				return 0L;
			}
			return BigDecimal.valueOf(amountKrw)
				.multiply(BigDecimal.valueOf(bps))
				.divide(TEN_THOUSAND, 0, javaRounding)
				.longValueExact();
		}

		private record CouponSplit(long totalHqCoupon, long totalStoreCoupon, long totalPlatformCoupon) {
		}

		private record VatResult(long taxableSupply, long vatPayable, long netExemptSales) {
		}
	}

	// =========================================================================
	// Independent Oracle #2: Pure BigDecimal Textbook Partial Refund Oracle
	// =========================================================================

	private static final class ReferencePartialRefundOracle {

		private static long computeOriginalVatKrw(long originalTaxableBaseKrw, SettlementRuleSpec.RoundingMode mode) {
			if (originalTaxableBaseKrw <= 0L) {
				return 0L;
			}
			long supplyKrw = BigDecimal.valueOf(originalTaxableBaseKrw)
				.multiply(BigDecimal.TEN)
				.divide(BigDecimal.valueOf(11L), 0, toJavaRoundingMode(mode))
				.longValueExact();
			return originalTaxableBaseKrw - supplyKrw;
		}

		private static ReferenceRefundStep applyStep(
			ReferenceRefundCursor cursor,
			long refundAmountKrw,
			SettlementRuleSpec.RoundingMode mode
		) {
			long maxGoodsRefundableKrw = Math.max(0L, cursor.netPaymentKrw() - cursor.deliveryFeeKrw());
			long alreadyRefundedGoodsKrw = Math.min(cursor.alreadyRefundedKrw(), maxGoodsRefundableKrw);
			long goodsRemainingBeforeKrw = Math.max(0L, maxGoodsRefundableKrw - alreadyRefundedGoodsKrw);
			long goodsRefundKrw = Math.min(refundAmountKrw, goodsRemainingBeforeKrw);
			long deliveryRefundKrw = refundAmountKrw - goodsRefundKrw;
			boolean isFinalGoodsExhaustion = goodsRefundKrw > 0L && goodsRefundKrw == goodsRemainingBeforeKrw;

			long remainingVatKrw = Math.max(0L, cursor.originalVatKrw() - cursor.alreadyRefundedVatKrw());
			long refundVatKrw = 0L;
			if (goodsRefundKrw > 0L && remainingVatKrw > 0L && maxGoodsRefundableKrw > 0L) {
				long cumulativeGoodsRefundedKrw = alreadyRefundedGoodsKrw + goodsRefundKrw;
				long targetCumulativeVatKrw = isFinalGoodsExhaustion
					? cursor.originalVatKrw()
					: BigDecimal.valueOf(cursor.originalVatKrw())
						.multiply(BigDecimal.valueOf(cumulativeGoodsRefundedKrw))
						.divide(BigDecimal.valueOf(maxGoodsRefundableKrw), 0, toJavaRoundingMode(mode))
						.longValueExact();
				long rawDeltaVatKrw = Math.max(0L, targetCumulativeVatKrw - cursor.alreadyRefundedVatKrw());
				refundVatKrw = Math.min(Math.min(rawDeltaVatKrw, remainingVatKrw), goodsRefundKrw);
			}
			long refundSupplyKrw = goodsRefundKrw - refundVatKrw;
			long remainingAfterKrw = (cursor.netPaymentKrw() - cursor.alreadyRefundedKrw()) - refundAmountKrw;
			OrderStatus nextStatus = remainingAfterKrw == 0L ? OrderStatus.CANCELLED : OrderStatus.PARTIALLY_CANCELLED;

			return new ReferenceRefundStep(
				goodsRefundKrw,
				refundSupplyKrw,
				refundVatKrw,
				deliveryRefundKrw,
				remainingAfterKrw,
				nextStatus,
				new ReferenceRefundCursor(
					cursor.netPaymentKrw(),
					cursor.deliveryFeeKrw(),
					cursor.originalVatKrw(),
					cursor.alreadyRefundedKrw() + refundAmountKrw,
					cursor.alreadyRefundedVatKrw() + refundVatKrw
				)
			);
		}
	}

	// =========================================================================
	// Independent Oracle #3: Pure Set-Difference 2-Tier Reconciliation Oracle
	// =========================================================================

	private static final class ReferenceReconciliationOracle {

		private static ReferenceReconciliationOutput evaluate(
			ExternalReconciliationEvaluator.ExternalReconciliationInput input
		) {
			PlatformOracleDiff platformDiff = evaluatePlatformAxis(input);
			ErpOracleDiff erpDiff = evaluateErpAxis(input);

			boolean hasPlatformDrift = platformDiff.hasDrift();
			boolean hasErpDrift = erpDiff.hasDrift();
			boolean isInternalAlertable = Boolean.TRUE.equals(input.internalRun().details().get("alertable"));

			Set<String> reasonCodes = new LinkedHashSet<>();
			String internalReasonCode = String.valueOf(
				input.internalRun().details().getOrDefault("reasonCode", input.internalRun().status())
			);
			if (!"MATCHED".equals(internalReasonCode)) {
				reasonCodes.add(internalReasonCode);
			}
			if (hasPlatformDrift) {
				reasonCodes.add("EXTERNAL_PLATFORM_DRIFT");
			}
			if (hasErpDrift) {
				reasonCodes.add("ERP_LEDGER_DIVERGENCE");
			}
			if (reasonCodes.isEmpty()) {
				reasonCodes.add("MATCHED");
			}

			String status = ("MATCHED".equals(input.internalRun().status()) && !hasPlatformDrift && !hasErpDrift)
				? "MATCHED"
				: "MISMATCHED";
			return new ReferenceReconciliationOutput(
				status,
				hasPlatformDrift || hasErpDrift || isInternalAlertable,
				List.copyOf(reasonCodes),
				platformDiff.missingOrders(),
				platformDiff.extraOrders(),
				platformDiff.amountDrifts(),
				erpDiff.missingVouchers(),
				erpDiff.orphanVouchers(),
				erpDiff.amountDrifts()
			);
		}

		private static PlatformOracleDiff evaluatePlatformAxis(
			ExternalReconciliationEvaluator.ExternalReconciliationInput input
		) {
			if (!input.verifyPlatformStatement()) {
				return new PlatformOracleDiff(List.of(), List.of(), List.of());
			}
			Map<String, Long> externalOrderAmountsByKey = new LinkedHashMap<>();
			for (ExternalReconciliationEvaluator.ExternalPlatformOrderItem item : input.externalPlatformOrders()) {
				String orderKey = normalizeKey(item.platformCode(), item.externalOrderId());
				if (externalOrderAmountsByKey.putIfAbsent(orderKey, item.netPaymentKrw()) != null) {
					throw new IllegalArgumentException("Duplicate external platform order key: " + orderKey);
				}
			}

			Map<String, Long> internalOrderAmountsByKey = new LinkedHashMap<>();
			List<String> extraOrders = new ArrayList<>();
			for (ExternalReconciliationEvaluator.InternalOrderRecord item : input.internalOrders()) {
				String orderKey = normalizeKey(item.platformCode(), item.externalOrderId());
				if (internalOrderAmountsByKey.putIfAbsent(orderKey, item.netPaymentKrw()) != null) {
					extraOrders.add("DUPLICATE_INTERNAL:" + orderKey);
				}
			}

			List<String> missingOrders = new ArrayList<>();
			List<String> amountDrifts = new ArrayList<>();
			for (Map.Entry<String, Long> externalEntry : externalOrderAmountsByKey.entrySet()) {
				String externalOrderKey = externalEntry.getKey();
				Long internalAmountKrw = internalOrderAmountsByKey.get(externalOrderKey);
				if (internalAmountKrw == null) {
					missingOrders.add(externalOrderKey);
				} else if (!internalAmountKrw.equals(externalEntry.getValue())) {
					amountDrifts.add(externalOrderKey
						+ " (external=" + externalEntry.getValue() + ", internal=" + internalAmountKrw + ")");
				}
			}
			for (String internalOrderKey : internalOrderAmountsByKey.keySet()) {
				if (!externalOrderAmountsByKey.containsKey(internalOrderKey)) {
					extraOrders.add(internalOrderKey);
				}
			}
			return new PlatformOracleDiff(missingOrders, extraOrders, amountDrifts);
		}

		private static ErpOracleDiff evaluateErpAxis(
			ExternalReconciliationEvaluator.ExternalReconciliationInput input
		) {
			List<String> missingVouchers = new ArrayList<>();
			List<String> orphanVouchers = new ArrayList<>();
			List<String> amountDrifts = new ArrayList<>();

			Map<String, Long> sentAmountByIdempotencyKey = new LinkedHashMap<>();
			for (ExternalReconciliationEvaluator.InternalSentVoucherRecord sentVoucher : input.internalSentVouchers()) {
				String idempotencyKey = sentVoucher.idempotencyKey().trim();
				if (sentAmountByIdempotencyKey.putIfAbsent(idempotencyKey, sentVoucher.totalDebitKrw()) != null) {
					missingVouchers.add("DUPLICATE_INTERNAL_VOUCHER:" + idempotencyKey);
				}
			}

			Map<String, VoucherDispatchService.ExternalErpVoucherSnapshot> externalVoucherByIdempotencyKey = new LinkedHashMap<>();
			for (VoucherDispatchService.ExternalErpVoucherSnapshot externalVoucher : input.externalErpVouchers()) {
				String idempotencyKey = externalVoucher.idempotencyKey().trim();
				if (externalVoucherByIdempotencyKey.putIfAbsent(idempotencyKey, externalVoucher) != null) {
					orphanVouchers.add("DUPLICATE_EXTERNAL_ERP:" + idempotencyKey);
				}
			}

			for (Map.Entry<String, Long> sentEntry : sentAmountByIdempotencyKey.entrySet()) {
				VoucherDispatchService.ExternalErpVoucherSnapshot externalVoucher =
					externalVoucherByIdempotencyKey.get(sentEntry.getKey());
				if (externalVoucher == null) {
					missingVouchers.add(sentEntry.getKey());
				} else if (externalVoucher.totalAmountKrw() != sentEntry.getValue()) {
					amountDrifts.add(sentEntry.getKey()
						+ " (external=" + externalVoucher.totalAmountKrw() + ", internal=" + sentEntry.getValue() + ")");
				}
			}

			for (Map.Entry<String, VoucherDispatchService.ExternalErpVoucherSnapshot> externalEntry : externalVoucherByIdempotencyKey.entrySet()) {
				String idempotencyKey = externalEntry.getKey();
				if (sentAmountByIdempotencyKey.containsKey(idempotencyKey)) {
					continue;
				}
				if (input.inFlightInternalVoucherAmountsByKey().containsKey(idempotencyKey)) {
					Long expectedInFlightAmountKrw = input.inFlightInternalVoucherAmountsByKey().get(idempotencyKey);
					if (expectedInFlightAmountKrw != null
						&& expectedInFlightAmountKrw != externalEntry.getValue().totalAmountKrw()) {
						amountDrifts.add(idempotencyKey
							+ " (external=" + externalEntry.getValue().totalAmountKrw()
							+ ", internal=" + expectedInFlightAmountKrw + ")");
					}
					continue;
				}
				String externalVoucherNo = externalEntry.getValue().externalVoucherNo();
				orphanVouchers.add(externalVoucherNo.isBlank()
					? idempotencyKey
					: idempotencyKey + " (" + externalVoucherNo + ")");
			}
			return new ErpOracleDiff(missingVouchers, orphanVouchers, amountDrifts);
		}

		private static String normalizeKey(String platformCode, String externalOrderId) {
			return platformCode.trim().toUpperCase(Locale.ROOT) + ":" + externalOrderId.trim();
		}

		private record PlatformOracleDiff(
			List<String> missingOrders,
			List<String> extraOrders,
			List<String> amountDrifts
		) {
			boolean hasDrift() {
				return !missingOrders.isEmpty() || !extraOrders.isEmpty() || !amountDrifts.isEmpty();
			}
		}

		private record ErpOracleDiff(
			List<String> missingVouchers,
			List<String> orphanVouchers,
			List<String> amountDrifts
		) {
			boolean hasDrift() {
				return !missingVouchers.isEmpty() || !orphanVouchers.isEmpty() || !amountDrifts.isEmpty();
			}
		}
	}

	private static RoundingMode toJavaRoundingMode(SettlementRuleSpec.RoundingMode mode) {
		return switch (mode) {
			case HALF_UP -> RoundingMode.HALF_UP;
			case FLOOR_KRW -> RoundingMode.FLOOR;
			case CEIL_KRW -> RoundingMode.CEILING;
		};
	}

	private record LedgerLineKey(EntrySide side, String accountCode) {
	}

	private record SettlementDifferentialCase(
		SettlementOrderInput orderInput,
		SettlementRuleSpec ruleSpec,
		int ruleVersion
	) {
	}

	private record ReferenceSettlementOutput(
		LocalDate businessDate,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long platformCouponKrw,
		long hqCouponKrw,
		long storeCouponKrw,
		long taxableSupplyKrw,
		long vatPayableKrw,
		long exemptSalesKrw,
		long platformFeeKrw,
		long royaltyFeeKrw,
		long platformReceivableKrw,
		long netStoreSettlementKrw,
		Map<LedgerLineKey, Long> expectedLedgerLines,
		long expectedTotalDebitKrw
	) {
	}

	private record PartialRefundDifferentialCase(
		SettlementRuleSpec.RoundingMode roundingMode,
		SettlementRuleSpec.VatCouponTreatment vatTreatment,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long vatExemptKrw,
		long netPaymentKrw,
		long originalTaxableBaseKrw,
		List<Long> refundInstallmentsKrw
	) {
	}

	private record ReferenceRefundCursor(
		long netPaymentKrw,
		long deliveryFeeKrw,
		long originalVatKrw,
		long alreadyRefundedKrw,
		long alreadyRefundedVatKrw
	) {
	}

	private record ReferenceRefundStep(
		long goodsRefundKrw,
		long refundSupplyKrw,
		long refundVatKrw,
		long deliveryRefundKrw,
		long remainingRefundableKrw,
		OrderStatus nextStatus,
		ReferenceRefundCursor nextCursor
	) {
	}

	private record OrderAxisFixture(
		List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> externalOrders,
		List<ExternalReconciliationEvaluator.InternalOrderRecord> internalOrders
	) {
	}

	private record ErpAxisFixture(
		List<ExternalReconciliationEvaluator.InternalSentVoucherRecord> internalSentVouchers,
		List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers,
		Map<String, Long> inFlightAmountsByKey
	) {
	}

	private record ReferenceReconciliationOutput(
		String status,
		boolean alertable,
		List<String> reasonCodes,
		List<String> missingInSettlebookOrders,
		List<String> extraInSettlebookOrders,
		List<String> platformAmountDriftOrders,
		List<String> missingInExternalErpVouchers,
		List<String> orphanInExternalErpVouchers,
		List<String> erpAmountDriftVouchers
	) {
	}
}
