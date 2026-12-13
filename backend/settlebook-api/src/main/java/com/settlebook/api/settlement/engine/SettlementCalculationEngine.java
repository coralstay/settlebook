// ---
// title: settlebook-api/settlement/engine/SettlementCalculationEngine
// description: '입출력과 부동소수점 없이 정수 원 단위로 배달 정산·부가가치세·로열티·복식부기 분개를 산출하는 순수 엔진'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 다점포 프랜차이즈별 상이한 마감 시각·쿠폰·부가가치세·로열티 규칙을 1원 오차 없이 결정적으로 계산하고 역분개해야 한다.
// [동작] Asia/Seoul 영업일 산출, 공동 쿠폰 분담, 플랫폼 중개수수료, 매출에누리/판촉비 부가가치세 분기,
//   전략 레지스트리 기반 로열티를 정수 원으로 계산한 뒤 대차 균형 LedgerDraft와 역분개 초안을 생성한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, M2SecurityAndRulesIntegrationTest,
//   M3EndToEndPipelineIntegrationTest, ArchitectureBoundaryTest(순수 코어 무입출력·무부동소수점 규칙)로 검증했다.
// [한계] 부가가치세율은 한국 표준 10%(10/11) 고정이며 원화 외 다중 통화나 부분 취소 비율 안분은 지원하지 않는다.

package com.settlebook.api.settlement.engine;

import com.settlebook.api.settlement.rule.RoundingStrategy;
import com.settlebook.api.settlement.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.rule.RoyaltyStrategy;
import com.settlebook.api.settlement.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Pure functional settlement & double-entry bookkeeping engine.
 *
 * Performs zero I/O and operates strictly on integer KRW amounts so every calculation is
 * deterministic, unit-testable, and guaranteed to satisfy SUM(DEBIT) == SUM(CREDIT).
 */
@Component
public class SettlementCalculationEngine {

	public static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");

	private final RoundingStrategyRegistry roundingRegistry;
	private final RoyaltyStrategyRegistry royaltyRegistry;

	public SettlementCalculationEngine(
		RoundingStrategyRegistry roundingRegistry,
		RoyaltyStrategyRegistry royaltyRegistry
	) {
		this.roundingRegistry = roundingRegistry;
		this.royaltyRegistry = royaltyRegistry;
	}

	public LocalDate resolveBusinessDate(Instant orderedAt, int cutoffHour) {
		return orderedAt.atZone(KOREA_ZONE)
			.minusHours(cutoffHour)
			.toLocalDate();
	}

	public SettlementCalculationResult calculate(
		SettlementOrderInput input,
		SettlementRuleSpec rule,
		int ruleVersion
	) {
		RoundingStrategy rounding = roundingRegistry.resolve(rule.roundingMode());
		RoyaltyStrategy royaltyStrategy = royaltyRegistry.resolve(rule.royaltyPolicy().type());

		LocalDate businessDate = resolveBusinessDate(input.orderedAt(), rule.businessDayCutoffHour());

		// 1. Allocate shared promo coupon deterministically according to tenant coupon split bps
		long sharedHq = rounding.applyBps(input.sharedPromoCouponKrw(), rule.couponPolicy().hqShareBps());
		long sharedStore = rounding.applyBps(input.sharedPromoCouponKrw(), rule.couponPolicy().storeShareBps());
		long sharedPlatform = input.sharedPromoCouponKrw() - sharedHq - sharedStore;
		if (sharedPlatform < 0) { // ---- 1
			// Guard against CEIL_KRW over-allocation by 1 KRW
			sharedStore += sharedPlatform;
			sharedPlatform = 0L;
		}

		long totalHqCoupon = input.hqCouponKrw() + sharedHq;
		long totalStoreCoupon = input.storeCouponKrw() + sharedStore;
		long totalPlatformCoupon = input.platformCouponKrw() + sharedPlatform;
		long totalMerchantCoupon = totalHqCoupon + totalStoreCoupon;

		// 2. Platform brokerage commission
		String normalizedPlatform = input.platformCode().toUpperCase();
		Integer commissionBps = rule.platformCommissionBps().get(normalizedPlatform);
		if (commissionBps == null) {
			throw new IllegalArgumentException("No commission rate configured for platform: " + normalizedPlatform);
		}
		long commissionBase = rule.includeDeliveryFeeInCommissionBase()
			? input.grossAmountKrw() + input.deliveryFeeKrw()
			: input.grossAmountKrw();
		long platformFee = rounding.applyBps(commissionBase, commissionBps);

		// 3. VAT & supply value calculation under tenant VAT treatment policy
		long taxableGrossBeforeCoupon = input.grossAmountKrw() - input.vatExemptKrw();
		long netTaxableGross;
		long netExemptSales;
		if (rule.couponPolicy().vatTreatment() == SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY) {
			long taxableReduction = Math.min(taxableGrossBeforeCoupon, totalMerchantCoupon);
			long exemptReduction = totalMerchantCoupon - taxableReduction;
			netTaxableGross = taxableGrossBeforeCoupon - taxableReduction;
			netExemptSales = input.vatExemptKrw() - exemptReduction;
		} else {
			netTaxableGross = taxableGrossBeforeCoupon;
			netExemptSales = input.vatExemptKrw();
		}

		long taxableSupply = netTaxableGross > 0 ? rounding.divideToKrw(netTaxableGross * 10L, 11L) : 0L;
		long vatPayable = netTaxableGross - taxableSupply; // ---- 2

		// 4. Franchise royalty via strategy registry
		long royaltyBase = rule.royaltyPolicy().excludeDeliveryFee()
			? Math.max(0L, input.grossAmountKrw() - totalMerchantCoupon)
			: Math.max(0L, input.grossAmountKrw() + input.deliveryFeeKrw() - totalMerchantCoupon);
		long royaltyFee = royaltyStrategy.calculateRoyaltyKrw(
			royaltyBase,
			input.monthToDateSalesKrw(),
			rule.royaltyPolicy(),
			rounding
		);

		// 5. Net settlement receivable from delivery platform (customer payment + platform coupon - commission)
		long platformReceivable = input.grossAmountKrw() + input.deliveryFeeKrw() - totalMerchantCoupon - platformFee;
		long netStoreSettlement = platformReceivable - input.deliveryFeeKrw() - royaltyFee;

		// 6. Build mathematically balanced double-entry ledger lines
		SettlementRuleSpec.AccountCodeMapping acc = rule.accounts();
		List<SettlementCalculationResult.LedgerLineDraft> lines = new ArrayList<>();
		short seq = 1;

		if (platformReceivable > 0) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "DEBIT", acc.platformReceivable(), "배달플랫폼 미수금", platformReceivable,
				normalizedPlatform + " 주문 정산 미수금 (" + input.externalOrderId() + ")"
			));
		} else if (platformReceivable < 0) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "CREDIT", "2590", "배달플랫폼 정산 미지급금", Math.abs(platformReceivable),
				normalizedPlatform + " 차액 미지급금 (" + input.externalOrderId() + ")"
			));
		}

		if (platformFee > 0) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "DEBIT", acc.platformCommissionExpense(), "지급수수료(배달플랫폼)", platformFee,
				normalizedPlatform + " 중개수수료 (" + commissionBps + " bps)"
			));
		}

		if (rule.couponPolicy().vatTreatment() == SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE) {
			if (totalHqCoupon > 0) {
				lines.add(new SettlementCalculationResult.LedgerLineDraft(
					seq++, "DEBIT", acc.hqCouponExpense(), "판촉비(본사쿠폰)", totalHqCoupon,
					"본사 부담 쿠폰"
				));
			}
			if (totalStoreCoupon > 0) {
				lines.add(new SettlementCalculationResult.LedgerLineDraft(
					seq++, "DEBIT", acc.storeCouponExpense(), "판촉비(가맹점쿠폰)", totalStoreCoupon,
					"가맹점 부담 쿠폰"
				));
			}
		}

		if (taxableSupply > 0) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "CREDIT", acc.taxableSales(), "배달매출(과세)", taxableSupply,
				"과세 공급가액"
			));
		}
		if (vatPayable > 0) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "CREDIT", acc.vatPayable(), "부가세예수금", vatPayable,
				"부가가치세 10%"
			));
		}
		if (netExemptSales > 0) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "CREDIT", acc.exemptSales(), "배달매출(면세)", netExemptSales,
				"면세 매출액"
			));
		}
		if (input.deliveryFeeKrw() > 0) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "CREDIT", acc.deliveryFeePayable(), "미지급금(배달대행비)", input.deliveryFeeKrw(),
				"고객 부담 배달비 정산분"
			));
		}

		if (royaltyFee > 0) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "DEBIT", acc.royaltyExpense(), "로열티수수료", royaltyFee,
				"프랜차이즈 로열티 (" + rule.royaltyPolicy().type() + ")"
			));
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				seq++, "CREDIT", acc.royaltyPayable(), "미지급로열티", royaltyFee,
				"본사 정산 로열티 미지급금"
			));
		}

		long totalDebit = lines.stream()
			.filter(l -> "DEBIT".equals(l.entrySide()))
			.mapToLong(SettlementCalculationResult.LedgerLineDraft::amountKrw)
			.sum();
		long totalCredit = lines.stream()
			.filter(l -> "CREDIT".equals(l.entrySide()))
			.mapToLong(SettlementCalculationResult.LedgerLineDraft::amountKrw)
			.sum();

		var ledgerDraft = new SettlementCalculationResult.LedgerDraft( // ---- 3
			businessDate,
			"ORIGINAL",
			totalDebit,
			totalCredit,
			normalizedPlatform + " 주문 정산 분개 (" + input.externalOrderId() + ", rule v" + ruleVersion + ")",
			lines
		);

		return new SettlementCalculationResult(
			businessDate,
			ruleVersion,
			input.grossAmountKrw(),
			input.deliveryFeeKrw(),
			totalPlatformCoupon,
			totalHqCoupon,
			totalStoreCoupon,
			taxableSupply,
			vatPayable,
			netExemptSales,
			platformFee,
			royaltyFee,
			platformReceivable,
			netStoreSettlement,
			ledgerDraft
		);
	}

	/**
	 * Produces an immutable reversal entry flipping every DEBIT <-> CREDIT leg so original + reversal nets to 0 KRW.
	 */
	public SettlementCalculationResult.LedgerDraft createReversalDraft(
		SettlementCalculationResult.LedgerDraft original,
		LocalDate reversalBusinessDate,
		String reason
	) {
		List<SettlementCalculationResult.LedgerLineDraft> reversedLines = original.lines().stream()
			.map(line -> new SettlementCalculationResult.LedgerLineDraft(
				line.lineNo(),
				"DEBIT".equals(line.entrySide()) ? "CREDIT" : "DEBIT",
				line.accountCode(),
				line.accountName(),
				line.amountKrw(),
				"역분개: " + line.memo()
			))
			.toList();

		return new SettlementCalculationResult.LedgerDraft(
			reversalBusinessDate,
			"REVERSAL",
			original.totalCreditKrw(),
			original.totalDebitKrw(),
			"역분개 (" + reason + "): " + original.description(),
			reversedLines
		);
	}
}

// ======== 노트 ========
// 1 공동 프로모션 쿠폰 1원 과배분 방지
//   설명: CEIL_KRW 올림 정책으로 본사·가맹점 분담 합이 쿠폰 총액을 1원 초과할 때 플랫폼 잔여가 음수가 되지 않도록 가맹점 부담에서 보정해 총합을 보존한다.
//   관련: SettlementCalculationEngineEdgeCaseTest.java, RoundingStrategyRegistry.java
//   개념: 정수 원 단위 총합 보존(Zero-Won Drift Conservation)
// 2 공급가액·부가가치세 잔차 산출 항등식
//   설명: 과세 공급가액과 부가가치세를 각각 반올림하지 않고 과세 총액에서 공급가액을 차감해 부가가치세를 구함으로써 공급가액 + 부가가치세 == 과세 총액을 보장한다.
//   관련: SettlementCalculationEngineTest.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 잔차 배분(Residual Allocation), 정수 회계 항등식
// 3 복식부기 대차 균형 즉시 검증
//   설명: 분개 초안 생성 시 LedgerDraft 생성자에서 차변 합계 == 대변 합계와 최소 2행 조건을 검증해 불균형 분개가 영속성 계층으로 내려가는 경로를 차단한다.
//   관련: SettlementCalculationResult.java, M1FoundationIntegrationTest.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 함수형 코어 불변식(DEBIT == CREDIT Invariant)
