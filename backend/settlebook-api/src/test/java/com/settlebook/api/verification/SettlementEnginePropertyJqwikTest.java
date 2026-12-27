// ---
// title: settlebook-api/test/verification/SettlementEnginePropertyJqwikTest
// description: 'jqwik 속성 기반 테스팅(PBT)으로 복식부기·정산 항등식·부분 환불 누적 부가세 해소·MoneyKrw 및 반올림 대수 법칙을 자동 축소 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 수동 예제 기반 테스트는 홀수 원화·면세 비율·쿠폰 분담·반올림 모드·다회 분할 환불 조합에서 발생하는
//   1원 잔차 누수나 대수 법칙 위반을 놓칠 수 있으므로 jqwik 자동 생성·축소(Shrinking) 기반 속성 검증이 필요하다.
// [동작] jqwik @Property(속성당 500회, 고정 시드 20261227)로 정산 복식부기 대차 균형·순정산 항등식·역분개 상계·
//   다회 부분 환불 누적 부가세 0원 해소·MoneyKrw 군(Group) 공리·FLOOR<=HALF_UP<=CEIL 반올림 순서 불변식을 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*SettlementEnginePropertyJqwikTest*'로 검증한다.
// [한계] 순수 도메인 모델과 정산 엔진 대상이며 데이터베이스 영속성·동시성 검증은 통합 테스트가 담당한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.ingestion.domain.DailySettlementDelta;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.domain.NormalizedOrder;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.order.domain.PartialRefundCalculator;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

class SettlementEnginePropertyJqwikTest {

	private static final String FIXED_SEED = "20261227";
	private static final Instant FIXED_ORDERED_AT = Instant.parse("2026-12-27T03:00:00Z");

	private final RoundingStrategyRegistry roundingRegistry = new RoundingStrategyRegistry();
	private final SettlementCalculationEngine calculationEngine = new SettlementCalculationEngine(
		roundingRegistry,
		new RoyaltyStrategyRegistry()
	);

	record GeneratedSettlementCase(
		String platformCode,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long platformCouponKrw,
		long hqCouponKrw,
		long storeCouponKrw,
		long sharedPromoCouponKrw,
		long vatExemptKrw,
		long monthToDateSalesKrw,
		int commissionBps,
		boolean includeDeliveryInCommission,
		SettlementRuleSpec.RoundingMode roundingMode,
		SettlementRuleSpec.VatCouponTreatment vatTreatment,
		SettlementRuleSpec.RoyaltyType royaltyType,
		boolean excludeDeliveryInRoyalty,
		int hqShareBps,
		int storeShareBps,
		int platformShareBps
	) {
	}

	@Provide
	Arbitrary<GeneratedSettlementCase> settlementCases() {
		Arbitrary<String> platformCodes = Arbitraries.of("BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM");
		Arbitrary<Long> grossAmounts = Arbitraries.longs().between(1L, 15_000_000L);
		Arbitrary<Long> deliveryFees = Arbitraries.longs().between(0L, 30_000L);
		Arbitrary<Integer> exemptRatioBps = Arbitraries.integers().between(0, 10_000);
		Arbitrary<Integer> hqCouponRatioBps = Arbitraries.integers().between(0, 10_000);
		Arbitrary<Integer> storeCouponRatioBps = Arbitraries.integers().between(0, 10_000);
		Arbitrary<Integer> sharedPromoRatioBps = Arbitraries.integers().between(0, 10_000);
		Arbitrary<Long> monthToDateSales = Arbitraries.longs().between(0L, 60_000_000L);

		Arbitrary<SettlementRuleSpec.RoundingMode> roundingModes =
			Arbitraries.of(SettlementRuleSpec.RoundingMode.class);
		Arbitrary<SettlementRuleSpec.VatCouponTreatment> vatTreatments =
			Arbitraries.of(SettlementRuleSpec.VatCouponTreatment.class);
		Arbitrary<SettlementRuleSpec.RoyaltyType> royaltyTypes =
			Arbitraries.of(SettlementRuleSpec.RoyaltyType.class);
		Arbitrary<Integer> commissionRates = Arbitraries.integers().between(0, 5_000);
		Arbitrary<Boolean> deliveryRuleFlags = Arbitraries.of(true, false);
		Arbitrary<int[]> couponSplits = Arbitraries.of(
			new int[] {3_333, 3_333, 3_334},
			new int[] {5_000, 5_000, 0},
			new int[] {10_000, 0, 0},
			new int[] {0, 10_000, 0},
			new int[] {0, 0, 10_000},
			new int[] {1, 1, 9_998},
			new int[] {4_000, 3_000, 3_000}
		);

		Arbitrary<long[]> amountTuple = Combinators.combine(
			grossAmounts, deliveryFees, exemptRatioBps, hqCouponRatioBps,
			storeCouponRatioBps, sharedPromoRatioBps, monthToDateSales
		).as((gross, delivery, exemptBps, hqBps, storeBps, sharedBps, monthSales) -> {
			long vatExempt = (gross * exemptBps) / 10_000L;
			long hqCoupon = (gross * hqBps) / 10_000L;
			long storeCoupon = ((gross - hqCoupon) * storeBps) / 10_000L;
			long sharedPromo = ((gross - hqCoupon - storeCoupon) * sharedBps) / 10_000L;
			long remainingForPlatform = gross - hqCoupon - storeCoupon - sharedPromo;
			long platformCoupon = (exemptBps % 2 == 0) ? 0L : (remainingForPlatform * 100L) / 10_000L;
			return new long[] {gross, delivery, platformCoupon, hqCoupon, storeCoupon, sharedPromo, vatExempt, monthSales};
		});

		return Combinators.combine(
			platformCodes, amountTuple, commissionRates, deliveryRuleFlags,
			roundingModes, vatTreatments, royaltyTypes, couponSplits
		).as((platform, amounts, commissionBps, flag, rounding, vatTreatment, royaltyType, split) ->
			new GeneratedSettlementCase(
				platform, amounts[0], amounts[1], amounts[2], amounts[3], amounts[4], amounts[5], amounts[6], amounts[7],
				commissionBps, flag, rounding, vatTreatment, royaltyType, !flag, split[0], split[1], split[2]
			)
		);
	}

	@Property(tries = 500, seed = FIXED_SEED)
	void doubleEntryAndAccountingIdentitiesAlwaysHold(@ForAll("settlementCases") GeneratedSettlementCase testCase) {
		SettlementRuleSpec ruleSpec = buildRuleSpec(testCase);
		SettlementOrderInput orderInput = buildOrderInput(testCase, "JQWIK-ID");

		SettlementCalculationResult result = calculationEngine.calculate(orderInput, ruleSpec, 1);

		assertThat(result.ledgerDraft().lines().size()).isGreaterThanOrEqualTo(2);
		assertThat(result.ledgerDraft().totalDebitKrw()).isEqualTo(result.ledgerDraft().totalCreditKrw());
		assertThat(result.ledgerDraft().lines()).allSatisfy(line -> assertThat(line.amountKrw()).isPositive());

		long totalInputCoupons = testCase.hqCouponKrw()
			+ testCase.storeCouponKrw()
			+ testCase.platformCouponKrw()
			+ testCase.sharedPromoCouponKrw();
		assertThat(result.hqCouponKrw() + result.storeCouponKrw() + result.platformCouponKrw())
			.isEqualTo(totalInputCoupons);

		long merchantCouponKrw = result.hqCouponKrw() + result.storeCouponKrw();
		long expectedPlatformReceivableKrw = testCase.grossAmountKrw()
			+ testCase.deliveryFeeKrw()
			- merchantCouponKrw
			- result.platformFeeKrw();
		assertThat(result.platformReceivableKrw()).isEqualTo(expectedPlatformReceivableKrw);
		assertThat(result.netStoreSettlementKrw())
			.isEqualTo(expectedPlatformReceivableKrw - testCase.deliveryFeeKrw() - result.royaltyFeeKrw());

		long expectedRevenueTotalKrw = testCase.vatTreatment() == SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY
			? testCase.grossAmountKrw() - merchantCouponKrw
			: testCase.grossAmountKrw();
		assertThat(result.taxableSupplyKrw() + result.vatPayableKrw() + result.exemptSalesKrw())
			.isEqualTo(expectedRevenueTotalKrw);

		// Cross-check LedgerDraft account postings against scalar SettlementCalculationResult fields
		var accounts = ruleSpec.accounts();
		assertThat(result.ledgerDraft().sumFor(EntrySide.DEBIT, accounts.platformCommissionExpense()).amountKrw())
			.isEqualTo(result.platformFeeKrw());
		assertThat(result.ledgerDraft().sumFor(EntrySide.DEBIT, accounts.royaltyExpense()).amountKrw())
			.isEqualTo(result.royaltyFeeKrw());
		assertThat(result.ledgerDraft().sumFor(EntrySide.CREDIT, accounts.royaltyPayable()).amountKrw())
			.isEqualTo(result.royaltyFeeKrw());
		long signedLedgerReceivable = result.ledgerDraft().sumFor(EntrySide.DEBIT, accounts.platformReceivable()).amountKrw()
			- result.ledgerDraft().sumFor(EntrySide.CREDIT, SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE).amountKrw();
		assertThat(signedLedgerReceivable).isEqualTo(result.platformReceivableKrw());
	}

	@Property(tries = 500, seed = FIXED_SEED)
	void orderReversalRoundTripCancelsEveryAccountAndDailyDeltaToZero(
		@ForAll("settlementCases") GeneratedSettlementCase testCase
	) {
		SettlementRuleSpec ruleSpec = buildRuleSpec(testCase);
		SettlementOrderInput orderInput = buildOrderInput(testCase, "JQWIK-REV");
		SettlementCalculationResult result = calculationEngine.calculate(orderInput, ruleSpec, 1);

		SettlementCalculationResult.LedgerDraft originalDraft = result.ledgerDraft();
		SettlementCalculationResult.LedgerDraft reversalDraft = calculationEngine.createReversalDraft(
			originalDraft,
			result.businessDate().plusDays(1),
			"jqwik round-trip reversal"
		);

		Map<String, Long> combinedAccountBalances = new HashMap<>(originalDraft.netBalanceByAccount());
		reversalDraft.netBalanceByAccount()
			.forEach((accountCode, signedAmount) -> combinedAccountBalances.merge(accountCode, signedAmount, Long::sum));
		assertThat(combinedAccountBalances.values()).allMatch(balance -> balance == 0L);

		NormalizedDeliveryCommand deliveryCommand = new NormalizedDeliveryCommand(
			testCase.platformCode(),
			"evt-jqwik-rev",
			NormalizedDeliveryCommand.EventType.ORDER_COMPLETED,
			"STORE-JQWIK",
			"JQWIK-REV",
			FIXED_ORDERED_AT,
			testCase.grossAmountKrw(),
			testCase.deliveryFeeKrw(),
			testCase.platformCouponKrw(),
			testCase.hqCouponKrw(),
			testCase.storeCouponKrw(),
			testCase.sharedPromoCouponKrw(),
			testCase.vatExemptKrw()
		);
		NormalizedOrder normalizedOrder = NormalizedOrder.createCompleted(
			new NormalizedOrder.OrderCreationContext(
				UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
				result.businessDate(), OffsetDateTime.ofInstant(FIXED_ORDERED_AT, ZoneOffset.UTC)
			),
			deliveryCommand,
			result
		);
		DailySettlementDelta addedDelta = DailySettlementDelta.forCompletedOrder(result);
		DailySettlementDelta cancelledDelta = DailySettlementDelta.forCancelledOrder(
			normalizedOrder, originalDraft, ruleSpec.accounts()
		);

		assertThat(addedDelta.grossDelta().plus(cancelledDelta.grossDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(addedDelta.platformFeeDelta().plus(cancelledDelta.platformFeeDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(addedDelta.royaltyDelta().plus(cancelledDelta.royaltyDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(addedDelta.deliveryFeeDelta().plus(cancelledDelta.deliveryFeeDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(addedDelta.hqCouponDelta().plus(cancelledDelta.hqCouponDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(addedDelta.storeCouponDelta().plus(cancelledDelta.storeCouponDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(addedDelta.vatDelta().plus(cancelledDelta.vatDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(addedDelta.netSettlementDelta().plus(cancelledDelta.netSettlementDelta())).isEqualTo(MoneyKrw.ZERO);
	}

	@Property(tries = 500, seed = FIXED_SEED)
	void multiInstallmentPartialRefundsAlwaysConserveGoodsDeliveryAndOriginalVat(
		@ForAll @LongRange(min = 1_000L, max = 2_000_000L) long grossAmountKrw,
		@ForAll @LongRange(min = 0L, max = 15_000L) long deliveryFeeKrw,
		@ForAll @IntRange(min = 0, max = 10_000) int exemptRatioBps,
		@ForAll @IntRange(min = 0, max = 9_500) int merchantCouponBps,
		@ForAll @IntRange(min = 1, max = 6) int installmentCount,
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

		long alreadyRefundedKrw = 0L;
		long alreadyRefundedVatKrw = 0L;
		long cumulativeGoodsRefundKrw = 0L;
		long cumulativeDeliveryRefundKrw = 0L;

		for (int stepIndex = 0; stepIndex < installmentCount && alreadyRefundedKrw < netPaymentKrw; stepIndex++) {
			long remainingBeforeKrw = netPaymentKrw - alreadyRefundedKrw;
			// Non-uniform partition weights across installments (1..installmentCount)
			long unevenShare = Math.max(1L, (remainingBeforeKrw * (stepIndex + 1L)) / (installmentCount + 2L));
			long requestedRefundKrw = (stepIndex == installmentCount - 1)
				? remainingBeforeKrw
				: Math.min(remainingBeforeKrw, unevenShare);

			PartialRefundCalculator.PartialRefundBreakdown breakdown = PartialRefundCalculator.calculate(
				new PartialRefundCalculator.PartialRefundInput(
					MoneyKrw.of(grossAmountKrw),
					MoneyKrw.of(deliveryFeeKrw),
					MoneyKrw.of(vatExemptKrw),
					MoneyKrw.of(netPaymentKrw),
					MoneyKrw.of(alreadyRefundedKrw),
					MoneyKrw.of(originalVatKrw),
					MoneyKrw.of(originalTaxableGrossKrw),
					MoneyKrw.of(alreadyRefundedVatKrw),
					MoneyKrw.of(requestedRefundKrw),
					roundingStrategy
				)
			);

			assertThat(breakdown.goodsRefundKrw() + breakdown.deliveryRefundKrw()).isEqualTo(requestedRefundKrw);
			assertThat(breakdown.refundSupplyKrw() + breakdown.refundVatKrw()).isEqualTo(breakdown.goodsRefundKrw());
			assertThat(breakdown.refundVatKrw()).isBetween(0L, originalVatKrw - alreadyRefundedVatKrw);
			assertThat(breakdown.remainingRefundableKrw()).isEqualTo(remainingBeforeKrw - requestedRefundKrw);
			assertThat(breakdown.nextStatus()).isEqualTo(
				breakdown.remainingRefundableKrw() == 0L ? OrderStatus.CANCELLED : OrderStatus.PARTIALLY_CANCELLED
			);

			alreadyRefundedKrw += requestedRefundKrw;
			alreadyRefundedVatKrw += breakdown.refundVatKrw();
			cumulativeGoodsRefundKrw += breakdown.goodsRefundKrw();
			cumulativeDeliveryRefundKrw += breakdown.deliveryRefundKrw();
		}

		assertThat(alreadyRefundedKrw).isEqualTo(netPaymentKrw);
		assertThat(cumulativeGoodsRefundKrw).isEqualTo(netGoodsKrw);
		assertThat(cumulativeDeliveryRefundKrw).isEqualTo(deliveryFeeKrw);
		assertThat(alreadyRefundedVatKrw).isEqualTo(originalVatKrw);
	}

	@Property(tries = 500, seed = FIXED_SEED)
	void moneyKrwAndRoundingStrategiesSatisfyAlgebraicAndOrderingLaws(
		@ForAll @LongRange(min = -1_000_000_000L, max = 1_000_000_000L) long firstAmountKrw,
		@ForAll @LongRange(min = -1_000_000_000L, max = 1_000_000_000L) long secondAmountKrw,
		@ForAll @LongRange(min = -1_000_000_000L, max = 1_000_000_000L) long thirdAmountKrw,
		@ForAll @LongRange(min = 0L, max = 100_000_000L) long numerator,
		@ForAll @LongRange(min = 1L, max = 10_000L) long denominator
	) {
		MoneyKrw firstMoney = MoneyKrw.of(firstAmountKrw);
		MoneyKrw secondMoney = MoneyKrw.of(secondAmountKrw);
		MoneyKrw thirdMoney = MoneyKrw.of(thirdAmountKrw);

		assertThat(firstMoney.plus(secondMoney)).isEqualTo(secondMoney.plus(firstMoney));
		assertThat(firstMoney.plus(secondMoney).plus(thirdMoney))
			.isEqualTo(firstMoney.plus(secondMoney.plus(thirdMoney)));
		assertThat(firstMoney.plus(firstMoney.negate())).isEqualTo(MoneyKrw.ZERO);
		assertThat(firstMoney.abs()).isEqualTo(firstMoney.negate().abs());
		assertThat(firstMoney.min(secondMoney).plus(firstMoney.max(secondMoney)))
			.isEqualTo(firstMoney.plus(secondMoney));

		long floorValue = roundingRegistry.resolve(SettlementRuleSpec.RoundingMode.FLOOR_KRW)
			.divideToKrw(numerator, denominator);
		long halfUpValue = roundingRegistry.resolve(SettlementRuleSpec.RoundingMode.HALF_UP)
			.divideToKrw(numerator, denominator);
		long ceilValue = roundingRegistry.resolve(SettlementRuleSpec.RoundingMode.CEIL_KRW)
			.divideToKrw(numerator, denominator);

		assertThat(floorValue).isLessThanOrEqualTo(halfUpValue);
		assertThat(halfUpValue).isLessThanOrEqualTo(ceilValue);
		assertThat(ceilValue - floorValue).isEqualTo(numerator % denominator == 0L ? 0L : 1L);
	}

	private SettlementOrderInput buildOrderInput(GeneratedSettlementCase testCase, String externalOrderId) {
		return new SettlementOrderInput(
			testCase.platformCode(),
			externalOrderId,
			FIXED_ORDERED_AT,
			testCase.grossAmountKrw(),
			testCase.deliveryFeeKrw(),
			testCase.platformCouponKrw(),
			testCase.hqCouponKrw(),
			testCase.storeCouponKrw(),
			testCase.sharedPromoCouponKrw(),
			testCase.vatExemptKrw(),
			testCase.monthToDateSalesKrw()
		);
	}

	private SettlementRuleSpec buildRuleSpec(GeneratedSettlementCase testCase) {
		SettlementRuleSpec.RoyaltyPolicy royaltyPolicy = switch (testCase.royaltyType()) {
			case FLAT_RATE -> new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, testCase.excludeDeliveryInRoyalty(), List.of(), 0
			);
			case FIXED_PER_ORDER -> new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FIXED_PER_ORDER, 0, 500L, testCase.excludeDeliveryInRoyalty(), List.of(), 0
			);
			case TIERED_PROGRESSIVE -> new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				testCase.excludeDeliveryInRoyalty(),
				List.of(
					new SettlementRuleSpec.RoyaltyTier(10_000_000L, 200),
					new SettlementRuleSpec.RoyaltyTier(30_000_000L, 350)
				),
				500
			);
		};
		return new SettlementRuleSpec(
			4,
			Map.of(
				"BAEMIN_SIM", testCase.commissionBps(),
				"COUPANG_EATS_SIM", testCase.commissionBps(),
				"YOGIYO_SIM", testCase.commissionBps()
			),
			testCase.includeDeliveryInCommission(),
			new SettlementRuleSpec.CouponPolicy(
				testCase.hqShareBps(),
				testCase.storeShareBps(),
				testCase.platformShareBps(),
				testCase.vatTreatment()
			),
			royaltyPolicy,
			testCase.roundingMode(),
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}
}
