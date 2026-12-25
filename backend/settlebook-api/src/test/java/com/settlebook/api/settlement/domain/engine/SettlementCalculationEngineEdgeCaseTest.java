// ---
// title: settlebook-api/test/settlement/domain/engine/SettlementCalculationEngineEdgeCaseTest
// description: '전액 쿠폰·전액 면세·전 라운딩 모드 원 단위 보전·3구간 누진·마감 초 경계·비정상 입력 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 정산 계산 엔진의 극단 경계 조건(음수 미수금→미지급금 대변 처리, 전액 면세 쿠폰 차감, 홀수 공동 쿠폰 분배 시
//   모든 RoundingMode에서 1원 유실 금지, 3구간 누진 슬라이스, 03:59:59/04:00:00 KST 경계, 잘못된 규칙·주문 즉시 거부)을 검증한다.
// [동작] 준비: 순수 SettlementCalculationEngine 인스턴스와 경계 주문·규칙 픽스처(및 RoundingMode @EnumSource) 구성 →
//   실행: calculate()·resolveBusinessDate() 및 유효하지 않은 CouponPolicy·RoyaltyPolicy·SettlementOrderInput 생성 호출 →
//   단언: 음수 미수금(-680원) 및 2590 계정 분개, 전액 면세 차대변 균형, 쿠폰 합 1,001원·과세 합 19,999원 보전,
//   3구간 로열티 900원, 영업일 전환 및 IllegalArgumentException 발생 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 64비트 long 오버플로 경계 금액이나 속성 기반 무작위 퍼징(Property-Based Testing)은 포함하지 않는다.

package com.settlebook.api.settlement.domain.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Exhaustive boundary, rounding, extreme coupon, multi-tier, cutoff-second, and invalid-input tests
 * for the pure functional SettlementCalculationEngine.
 */
class SettlementCalculationEngineEdgeCaseTest {

	private SettlementCalculationEngine engine;

	@BeforeEach
	void setUp() {
		engine = new SettlementCalculationEngine(new RoundingStrategyRegistry(), new RoyaltyStrategyRegistry());
	}

	@Test
	void fullMerchantCouponProducesNegativeReceivableBalancedByPayableAccount() {
		// 100% HQ coupon on 10,000 KRW order with 0 delivery fee and 6.8% commission ->
		// platformReceivable = 10,000 + 0 - 10,000 - 680 = -680 KRW (store owes platform 680 KRW)
		SettlementRuleSpec rule = baseRule(SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY);
		SettlementOrderInput order = new SettlementOrderInput(
			"BAEMIN_SIM", "EDGE-FULL-COUPON", Instant.parse("2026-12-13T03:00:00Z"),
			10_000L, 0L, 0L, 10_000L, 0L, 0L, 0L, 0L
		);

		SettlementCalculationResult res = engine.calculate(order, rule, 1);

		assertThat(res.platformReceivableKrw()).isEqualTo(-680L);
		assertThat(res.taxableSupplyKrw()).isEqualTo(0L);
		assertThat(res.vatPayableKrw()).isEqualTo(0L);
		assertThat(res.ledgerDraft().totalDebitKrw()).isEqualTo(res.ledgerDraft().totalCreditKrw());
		assertThat(res.ledgerDraft().lines())
			.extracting(SettlementCalculationResult.LedgerLineDraft::accountCode)
			.contains("8310", "2590");
	}

	@Test
	void fullVatExemptOrderWithMerchantCouponReducesExemptSalesWithoutImbalance() {
		SettlementRuleSpec rule = baseRule(SettlementRuleSpec.RoundingMode.FLOOR_KRW, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY);
		SettlementOrderInput order = new SettlementOrderInput(
			"BAEMIN_SIM", "EDGE-EXEMPT", Instant.parse("2026-12-13T04:00:00Z"),
			15_000L, 2_000L, 0L, 0L, 3_000L, 0L, 15_000L, 0L
		);

		SettlementCalculationResult res = engine.calculate(order, rule, 1);

		assertThat(res.taxableSupplyKrw()).isEqualTo(0L);
		assertThat(res.vatPayableKrw()).isEqualTo(0L);
		assertThat(res.exemptSalesKrw()).isEqualTo(12_000L);
		assertThat(res.ledgerDraft().totalDebitKrw()).isEqualTo(res.ledgerDraft().totalCreditKrw());
	}

	@ParameterizedTest
	@EnumSource(SettlementRuleSpec.RoundingMode.class)
	void oddSharedPromoSplitNeverLosesOrOverAllocatesSingleWon(SettlementRuleSpec.RoundingMode roundingMode) {
		SettlementRuleSpec rule = new SettlementRuleSpec(
			0,
			Map.of("BAEMIN_SIM", 685),
			false,
			new SettlementRuleSpec.CouponPolicy(3_333, 3_333, 3_334, SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 333, 0L, true, List.of(), 0),
			roundingMode,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);

		SettlementOrderInput order = new SettlementOrderInput(
			"BAEMIN_SIM", "EDGE-ROUND-" + roundingMode, Instant.parse("2026-12-13T05:00:00Z"),
			19_999L, 2_900L, 0L, 0L, 0L, 1_001L, 0L, 0L
		);

		SettlementCalculationResult res = engine.calculate(order, rule, 1);

		assertThat(res.hqCouponKrw() + res.storeCouponKrw() + res.platformCouponKrw()).isEqualTo(1_001L);
		assertThat(res.taxableSupplyKrw() + res.vatPayableKrw()).isEqualTo(19_999L);
		assertThat(res.ledgerDraft().totalDebitKrw()).isEqualTo(res.ledgerDraft().totalCreditKrw());
		// Assert contiguous 1..N line numbering across all generated ledger lines (including promo coupon lines)
		List<Short> seqs = res.ledgerDraft().lines().stream()
			.map(SettlementCalculationResult.LedgerLineDraft::lineNo)
			.toList();
		for (int i = 0; i < seqs.size(); i++) {
			assertThat(seqs.get(i)).isEqualTo((short) (i + 1));
		}
	}

	@Test
	void multiTierProgressiveRoyaltyAcrossThreeBracketsCalculatesExactSlices() {
		SettlementRuleSpec rule = new SettlementRuleSpec(
			0,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				true,
				List.of(
					new SettlementRuleSpec.RoyaltyTier(10_000L, 200), // 2%
					new SettlementRuleSpec.RoyaltyTier(20_000L, 300)  // 3%
				),
				500 // 5% above 20,000
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);

		// monthToDate=5,000, order=25,000 -> [5k..10k]=5k*2%(100) + [10k..20k]=10k*3%(300) + [20k..30k]=10k*5%(500) = 900 KRW
		SettlementOrderInput order = new SettlementOrderInput(
			"BAEMIN_SIM", "EDGE-3TIER", Instant.parse("2026-12-13T06:00:00Z"),
			25_000L, 0L, 0L, 0L, 0L, 0L, 0L, 5_000L
		);

		SettlementCalculationResult res = engine.calculate(order, rule, 1);
		assertThat(res.royaltyFeeKrw()).isEqualTo(900L);
	}

	@Test
	void cutoffBoundaryExactSecondSwitchesBusinessDate() {
		// 2026-12-13 03:59:59 KST == 2026-12-12T18:59:59Z -> 2026-12-12
		assertThat(engine.resolveBusinessDate(Instant.parse("2026-12-12T18:59:59Z"), 4))
			.isEqualTo(LocalDate.of(2026, 12, 12));
		// 2026-12-13 04:00:00 KST == 2026-12-12T19:00:00Z -> 2026-12-13
		assertThat(engine.resolveBusinessDate(Instant.parse("2026-12-12T19:00:00Z"), 4))
			.isEqualTo(LocalDate.of(2026, 12, 13));
	}

	@Test
	void invalidRuleAndOrderInputsFailFastWithIllegalArgumentException() {
		assertThatThrownBy(() -> new SettlementRuleSpec.CouponPolicy(5_000, 4_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY))
			.isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(
			SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE, 0, 0L, true, List.of(), 300
		)).isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> new SettlementOrderInput(
			"BAEMIN_SIM", "BAD-EXEMPT", Instant.now(), 10_000L, 0L, 0L, 0L, 0L, 0L, 12_000L, 0L
		)).isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> new SettlementOrderInput(
			"BAEMIN_SIM", "BAD-COUPON", Instant.now(), 10_000L, 0L, 0L, 6_000L, 5_000L, 0L, 0L, 0L
		)).isInstanceOf(IllegalArgumentException.class);

		SettlementRuleSpec rule = baseRule(SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY);
		SettlementOrderInput unknownPlatform = new SettlementOrderInput(
			"UNKNOWN_APP", "BAD-PLAT", Instant.now(), 10_000L, 0L, 0L, 0L, 0L, 0L, 0L, 0L
		);
		assertThatThrownBy(() -> engine.calculate(unknownPlatform, rule, 1))
			.isInstanceOf(IllegalArgumentException.class);
	}

	private SettlementRuleSpec baseRule(
		SettlementRuleSpec.RoundingMode roundingMode,
		SettlementRuleSpec.VatCouponTreatment vatTreatment
	) {
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, vatTreatment),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			roundingMode,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}
}
