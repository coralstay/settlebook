// ---
// title: settlebook-api/test/settlement/domain/engine/SettlementCalculationEngineTest
// description: '3개 프랜차이즈 테넌트 정산 프로파일과 역분개 0원 상계를 검증하는 순수 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 데이터베이스·네트워크 입출력 없는 순수 함수형 정산 코어가 서로 다른 프랜차이즈 규칙
//   (심야 영업일 마감·정률/누진 구간/건당 정액 로열티·매출에누리/판촉비 쿠폰·면세 혼합·역분개 상계)을 1원 오차 없이 계산하는지 검증한다.
// [동작] 준비: RoundingStrategyRegistry·RoyaltyStrategyRegistry로 SettlementCalculationEngine 생성 및 3종 규칙·주문 입력 구성 →
//   실행: calculate() 3건과 createReversalDraft() 1건 호출 →
//   단언: 영업일·수수료·공급가액·부가세·면세매출·로열티·미수금·차대변 합계 일치 및 원분개+역분개 계정별 순잔액 0원 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 100% 쿠폰 음수 미수금, 다중 구간 경계, 마감 정각 초 경계 및 잘못된 입력 예외는
//   SettlementCalculationEngineEdgeCaseTest로 분리해 검증하며, 부분 환불 계산은 엔진 범위 밖이라 덮지 않는다.

package com.settlebook.api.settlement.domain.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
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
		// Sequential 1..N lineNo ordering invariant
		List<Short> lineNos = result.ledgerDraft().lines().stream()
			.map(SettlementCalculationResult.LedgerLineDraft::lineNo)
			.toList();
		assertThat(lineNos).containsExactly((short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 6, (short) 7);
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

		assertThat(reversal.entryType()).isEqualTo(EntryType.REVERSAL);
		assertThat(reversal.totalDebitKrw()).isEqualTo(result.ledgerDraft().totalCreditKrw());

		// Net balance per account across ORIGINAL + REVERSAL must equal exactly 0 KRW (and non-empty!)
		Map<String, Long> origBalances = result.ledgerDraft().netBalanceByAccount();
		assertThat(origBalances).isNotEmpty().containsKey("1080");
		Map<String, Long> netByAccount = new HashMap<>(origBalances);
		reversal.netBalanceByAccount().forEach((account, delta) -> netByAccount.merge(account, delta, Long::sum));
		assertThat(netByAccount).isNotEmpty();
		assertThat(netByAccount.values()).allMatch(balance -> balance == 0L);
	}
}
