// ---
// title: settlebook-api/test/settlement/domain/engine/SettlementPropertyBasedTest
// description: 'QuickTheories 속성 기반 테스트로 무작위·경계 정산 입력에 대한 차대변 균형·0원 유실·역분개 상계·전표 상태 불변식을 검증'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 수작업 예제 단위 테스트만으로는 홀수 금액·면세 혼합·다중 반올림·누진 경계 조합에서 발생하는 1원 오차를 모두 탐색하기 어렵고,
//   Spring Boot 4.2의 JUnit 6 런처 및 PIT 변이 테스트와 충돌 없이 실행되는 속성 기반 검증(자동 축소 포함)이 필요하다.
// [동작] QuickTheories qt().withExamples(500) 5개 속성(총 2,500건 생성·자동 축소)으로 차변==대변, 쿠폰·부가세 0원 보전,
//   역분개 계정별 0원 상계, 일별 집계 증감 상계, 누진 로열티 상하한, AccountingVoucher 사서함 전이를 수학적으로 검증한다.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check pitest, 2026-12-14).
// [한계] 데이터베이스·네트워크 계층은 포함하지 않으며, 부가가치세율 10% 고정과 한국 원화 정수 범위(1,000~10,000,000원)를 전제로 한다.

package com.settlebook.api.settlement.domain.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.quicktheories.QuickTheory.qt;
import static org.quicktheories.generators.SourceDSL.integers;
import static org.quicktheories.generators.SourceDSL.longs;

import com.settlebook.api.ingestion.domain.DailySettlementDelta;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.domain.NormalizedOrder;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.quicktheories.core.Gen;
import org.quicktheories.generators.Generate;

/**
 * L1 Property-Based Tests (QuickTheories on JUnit 6, PIT-compatible) verifying mathematical accounting
 * invariants with automatic shrinking across 500 examples per property (2,500 generated cases total).
 */
class SettlementPropertyBasedTest {

	private static final int EXAMPLES_PER_PROPERTY = 500;
	private static final long FIXED_SEED = 20261214L;

	private final SettlementCalculationEngine engine = new SettlementCalculationEngine(
		new RoundingStrategyRegistry(),
		new RoyaltyStrategyRegistry()
	);

	private record OrderProfile(long grossAmountKrw, long deliveryFeeKrw, int exemptRatioBps, int hqRatioBps, int sharedRatioBps) {
	}

	private record RuleProfile(
		SettlementRuleSpec.RoundingMode roundingMode,
		SettlementRuleSpec.VatCouponTreatment vatTreatment,
		SettlementRuleSpec.RoyaltyType royaltyType
	) {
	}

	private static Gen<OrderProfile> orderProfiles() {
		Gen<Long> grossGen = longs().between(1_000L, 10_000_000L);
		Gen<Long> deliveryGen = longs().between(0L, 50_000L);
		Gen<Integer> exemptGen = integers().between(0, 10_000);
		Gen<Integer> hqGen = integers().between(0, 4_000);
		Gen<Integer> sharedGen = integers().between(0, 4_000);
		return grossGen.zip(deliveryGen, exemptGen, hqGen,
			(g, d, e, h) -> new OrderProfile(g, d, e, h, (int) (g % 4_001L)))
			.zip(sharedGen, (p, s) -> new OrderProfile(p.grossAmountKrw(), p.deliveryFeeKrw(), p.exemptRatioBps(), p.hqRatioBps(), s));
	}

	private static Gen<RuleProfile> ruleProfiles() {
		return Generate.enumValues(SettlementRuleSpec.RoundingMode.class)
			.zip(
				Generate.enumValues(SettlementRuleSpec.VatCouponTreatment.class),
				Generate.enumValues(SettlementRuleSpec.RoyaltyType.class),
				RuleProfile::new
			);
	}

	@Test
	void doubleEntryBalanceAndZeroWonConservationAlwaysHold() {
		qt().withFixedSeed(FIXED_SEED).withExamples(EXAMPLES_PER_PROPERTY)
			.forAll(orderProfiles(), ruleProfiles())
			.checkAssert((orderProfile, ruleProfile) -> {
				long grossAmountKrw = orderProfile.grossAmountKrw();
				long deliveryFeeKrw = orderProfile.deliveryFeeKrw();
				long vatExempt = (grossAmountKrw * orderProfile.exemptRatioBps()) / 10_000L;
				long hqCoupon = (grossAmountKrw * orderProfile.hqRatioBps()) / 10_000L;
				long sharedPromo = ((grossAmountKrw - hqCoupon) * orderProfile.sharedRatioBps()) / 10_000L;

				SettlementRuleSpec rule = buildRule(
					685, ruleProfile.roundingMode(), ruleProfile.vatTreatment(), ruleProfile.royaltyType()
				);
				SettlementOrderInput input = new SettlementOrderInput(
					"BAEMIN_SIM", "PROP-ORD", Instant.parse("2026-12-14T03:00:00Z"),
					grossAmountKrw, deliveryFeeKrw, 0L, hqCoupon, 0L, sharedPromo, vatExempt, 15_000_000L
				);

				SettlementCalculationResult result = engine.calculate(input, rule, 1);

				// Invariant 1: Exact debit == credit balance & at least 2 legs
				assertThat(result.ledgerDraft().lines().size()).isGreaterThanOrEqualTo(2);
				assertThat(result.ledgerDraft().totalDebitKrw()).isEqualTo(result.ledgerDraft().totalCreditKrw());

				// Invariant 2: Zero-won drift on coupon allocation
				assertThat(result.hqCouponKrw() + result.storeCouponKrw() + result.platformCouponKrw())
					.isEqualTo(hqCoupon + sharedPromo);

				// Invariant 3: Zero-won drift on VAT + taxable supply + exempt sales
				long totalTaxAndSales = result.taxableSupplyKrw() + result.vatPayableKrw() + result.exemptSalesKrw();
				if (ruleProfile.vatTreatment() == SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY) {
					long merchantCoupon = result.hqCouponKrw() + result.storeCouponKrw();
					assertThat(totalTaxAndSales).isEqualTo(grossAmountKrw - merchantCoupon);
				} else {
					assertThat(totalTaxAndSales).isEqualTo(grossAmountKrw);
				}

				// Invariant 4: Non-negative fees and supply components
				assertThat(result.platformFeeKrw()).isGreaterThanOrEqualTo(0L);
				assertThat(result.royaltyFeeKrw()).isGreaterThanOrEqualTo(0L);
				assertThat(result.taxableSupplyKrw()).isGreaterThanOrEqualTo(0L);
				assertThat(result.vatPayableKrw()).isGreaterThanOrEqualTo(0L);
				assertThat(result.exemptSalesKrw()).isGreaterThanOrEqualTo(0L);
			});
	}

	@Test
	void reversalAlwaysNetsEveryAccountToZeroWon() {
		qt().withFixedSeed(FIXED_SEED).withExamples(EXAMPLES_PER_PROPERTY)
			.forAll(orderProfiles(), ruleProfiles())
			.checkAssert((orderProfile, ruleProfile) -> {
				long grossAmountKrw = orderProfile.grossAmountKrw();
				long hqCoupon = (grossAmountKrw * orderProfile.hqRatioBps()) / 10_000L;
				SettlementRuleSpec rule = buildRule(
					680, ruleProfile.roundingMode(), ruleProfile.vatTreatment(), SettlementRuleSpec.RoyaltyType.FLAT_RATE
				);
				SettlementOrderInput input = new SettlementOrderInput(
					"BAEMIN_SIM", "PROP-REV", Instant.parse("2026-12-14T03:00:00Z"),
					grossAmountKrw, orderProfile.deliveryFeeKrw(), 0L, hqCoupon, 0L, 0L, 0L, 0L
				);

				var original = engine.calculate(input, rule, 1).ledgerDraft();
				var reversal = original.reverse(LocalDate.of(2026, 12, 15), "property reversal");

				Map<String, Long> netByAccount = new HashMap<>(original.netBalanceByAccount());
				reversal.netBalanceByAccount().forEach((acct, amt) -> netByAccount.merge(acct, amt, Long::sum));
				assertThat(netByAccount.values()).allMatch(bal -> bal == 0L);
			});
	}

	@Test
	void completedAndCancelledDailySettlementDeltasAlwaysCancelToZero() {
		Instant orderedAt = Instant.parse("2026-12-14T03:00:00Z");
		OffsetDateTime now = OffsetDateTime.ofInstant(orderedAt, ZoneOffset.UTC);

		qt().withFixedSeed(FIXED_SEED).withExamples(EXAMPLES_PER_PROPERTY)
			.forAll(orderProfiles(), ruleProfiles())
			.checkAssert((orderProfile, ruleProfile) -> {
				long grossAmountKrw = orderProfile.grossAmountKrw();
				long deliveryFeeKrw = orderProfile.deliveryFeeKrw();
				long hqCoupon = (grossAmountKrw * orderProfile.hqRatioBps()) / 10_000L;
				SettlementRuleSpec rule = buildRule(
					680, ruleProfile.roundingMode(), ruleProfile.vatTreatment(), SettlementRuleSpec.RoyaltyType.FLAT_RATE
				);
				SettlementOrderInput input = new SettlementOrderInput(
					"BAEMIN_SIM", "PROP-DELTA", orderedAt,
					grossAmountKrw, deliveryFeeKrw, 0L, hqCoupon, 0L, 0L, 0L, 0L
				);
				SettlementCalculationResult calc = engine.calculate(input, rule, 1);
				NormalizedDeliveryCommand cmd = new NormalizedDeliveryCommand(
					"BAEMIN_SIM", "evt-prop", NormalizedDeliveryCommand.EventType.ORDER_COMPLETED,
					"STORE-1", "PROP-DELTA", orderedAt, grossAmountKrw, deliveryFeeKrw, 0L, hqCoupon, 0L, 0L, 0L
				);
				NormalizedOrder order = NormalizedOrder.createCompleted(
					new NormalizedOrder.OrderCreationContext(
						UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
						calc.businessDate(), now
					),
					cmd,
					calc
				);

				DailySettlementDelta added = DailySettlementDelta.forCompletedOrder(calc);
				DailySettlementDelta reversed = DailySettlementDelta.forCancelledOrder(order, calc.ledgerDraft(), rule.accounts());

				assertThat(added.grossDelta().plus(reversed.grossDelta())).isEqualTo(MoneyKrw.ZERO);
				assertThat(added.platformFeeDelta().plus(reversed.platformFeeDelta())).isEqualTo(MoneyKrw.ZERO);
				assertThat(added.royaltyDelta().plus(reversed.royaltyDelta())).isEqualTo(MoneyKrw.ZERO);
				assertThat(added.deliveryFeeDelta().plus(reversed.deliveryFeeDelta())).isEqualTo(MoneyKrw.ZERO);
				assertThat(added.hqCouponDelta().plus(reversed.hqCouponDelta())).isEqualTo(MoneyKrw.ZERO);
				assertThat(added.storeCouponDelta().plus(reversed.storeCouponDelta())).isEqualTo(MoneyKrw.ZERO);
				assertThat(added.vatDelta().plus(reversed.vatDelta())).isEqualTo(MoneyKrw.ZERO);
				assertThat(added.netSettlementDelta().plus(reversed.netSettlementDelta())).isEqualTo(MoneyKrw.ZERO);
			});
	}

	@Test
	void progressiveRoyaltyIsBoundedBetweenMinAndMaxTierRates() {
		qt().withFixedSeed(FIXED_SEED).withExamples(EXAMPLES_PER_PROPERTY)
			.forAll(
				longs().between(1_000L, 5_000_000L),
				longs().between(0L, 50_000_000L),
				Generate.enumValues(SettlementRuleSpec.RoundingMode.class)
			)
			.checkAssert((orderBaseKrw, monthToDateKrw, roundingMode) -> {
				SettlementRuleSpec rule = new SettlementRuleSpec(
					0, Map.of("BAEMIN_SIM", 680), false,
					new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
					new SettlementRuleSpec.RoyaltyPolicy(
						SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE, 0, 0L, true,
						List.of(
							new SettlementRuleSpec.RoyaltyTier(10_000_000L, 200),
							new SettlementRuleSpec.RoyaltyTier(30_000_000L, 300)
						),
						500
					),
					roundingMode, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
					SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
				);
				SettlementOrderInput input = new SettlementOrderInput(
					"BAEMIN_SIM", "PROP-TIER", Instant.parse("2026-12-14T03:00:00Z"),
					orderBaseKrw, 0L, 0L, 0L, 0L, 0L, 0L, monthToDateKrw
				);
				long royalty = engine.calculate(input, rule, 1).royaltyFeeKrw();

				long lowerBound = (orderBaseKrw * 200L) / 10_000L;
				long upperBound = ((orderBaseKrw * 500L) + 9_999L) / 10_000L + 3L;
				assertThat(royalty).isBetween(lowerBound, upperBound);
			});
	}

	@Test
	void accountingVoucherDeadLettersExactlyAtMaxAttemptThreshold() {
		OffsetDateTime t0 = OffsetDateTime.of(2026, 12, 14, 0, 0, 0, 0, ZoneOffset.UTC);

		qt().withFixedSeed(FIXED_SEED).withExamples(EXAMPLES_PER_PROPERTY)
			.forAll(
				integers().between(1, 10),
				integers().between(1, 15)
			)
			.checkAssert((maxAttempts, failures) -> {
				AccountingVoucher voucher = AccountingVoucher.createPending(
					UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 14),
					UUID.randomUUID(), "VCH:PROP:" + maxAttempts + ":" + failures, "ERP_SIM", t0
				);
				for (int i = 1; i <= failures; i++) {
					voucher.recordDispatchFailure("HTTP 503 #" + i, maxAttempts, t0.plusSeconds(i));
				}

				assertThat(voucher.attemptCount()).isEqualTo(failures);
				if (failures >= maxAttempts) {
					assertThat(voucher.status()).isEqualTo(VoucherStatus.DEAD_LETTER);
				} else {
					assertThat(voucher.status()).isEqualTo(VoucherStatus.FAILED);
				}
			});
	}

	private SettlementRuleSpec buildRule(
		int commissionBps,
		SettlementRuleSpec.RoundingMode roundingMode,
		SettlementRuleSpec.VatCouponTreatment vatTreatment,
		SettlementRuleSpec.RoyaltyType royaltyType
	) {
		SettlementRuleSpec.RoyaltyPolicy royaltyPolicy = switch (royaltyType) {
			case FLAT_RATE -> new SettlementRuleSpec.RoyaltyPolicy(royaltyType, 300, 0L, true, List.of(), 0);
			case FIXED_PER_ORDER -> new SettlementRuleSpec.RoyaltyPolicy(royaltyType, 0, 500L, true, List.of(), 0);
			case TIERED_PROGRESSIVE -> new SettlementRuleSpec.RoyaltyPolicy(
				royaltyType, 0, 0L, true,
				List.of(new SettlementRuleSpec.RoyaltyTier(20_000_000L, 300)),
				400
			);
		};
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", commissionBps),
			false,
			new SettlementRuleSpec.CouponPolicy(3_333, 3_333, 3_334, vatTreatment),
			royaltyPolicy,
			roundingMode,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}
}
