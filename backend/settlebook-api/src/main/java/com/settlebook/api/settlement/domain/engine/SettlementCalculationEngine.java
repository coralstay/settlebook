// ---
// title: settlebook-api/settlement/domain/engine/SettlementCalculationEngine
// description: '입출력과 부동소수점 없이 정수 원 단위로 배달 정산·부가가치세·로열티·복식부기 분개를 산출하는 순수 엔진'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 다점포 프랜차이즈별 상이한 마감 시각·쿠폰·부가가치세·로열티 규칙을 1원 오차 없이 결정적으로 계산하고 역분개해야 한다.
// [동작] 영업일 산출, 쿠폰 분담, 중개수수료, 부가가치세·공급가액, 전략 기반 로열티, 복식부기 분개선 조립을 단계별 순수 메서드로 분해하고
//   역분개는 풍부한 LedgerDraft.reverse()에 위임한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, DomainModelInvariantTest,
//   M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 부가가치세율은 한국 표준 10%(10/11) 고정이며 원화 외 다중 통화나 부분 취소 비율 안분은 지원하지 않는다.

package com.settlebook.api.settlement.domain.engine;

import com.settlebook.api.kernel.BasisPoints;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategy;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Pure functional settlement & double-entry bookkeeping engine.
 *
 * Performs zero I/O and operates strictly on integer KRW amounts so every calculation is
 * deterministic, unit-testable, and guaranteed to satisfy SUM(DEBIT) == SUM(CREDIT).
 */
@Component
@RequiredArgsConstructor
public class SettlementCalculationEngine {

	public static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");
	public static final String PLATFORM_PAYABLE_ACCOUNT_CODE = "2590";
	public static final String SALES_ALLOWANCE_ACCOUNT_CODE = "4090";

	private final RoundingStrategyRegistry roundingRegistry;
	private final RoyaltyStrategyRegistry royaltyRegistry;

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

		CouponAllocation coupons = allocateCoupons(input, rule.couponPolicy(), rounding);
		PlatformCommission commission = calculatePlatformCommission(input, rule, rounding);
		VatBreakdown vat = calculateVatBreakdown(input, coupons, rule.couponPolicy().vatTreatment(), rounding);
		MoneyKrw royaltyFee = calculateRoyalty(input, coupons, rule.royaltyPolicy(), rounding, royaltyStrategy);

		MoneyKrw gross = MoneyKrw.of(input.grossAmountKrw());
		MoneyKrw deliveryFee = MoneyKrw.of(input.deliveryFeeKrw());
		MoneyKrw platformReceivable = gross.plus(deliveryFee)
			.minus(coupons.totalMerchantCoupon())
			.minus(commission.fee());
		MoneyKrw netStoreSettlement = platformReceivable.minus(deliveryFee).minus(royaltyFee);

		List<SettlementCalculationResult.LedgerLineDraft> lines = buildLedgerLines(
			input, rule, coupons, commission, vat, royaltyFee, platformReceivable
		);
		var ledgerDraft = SettlementCalculationResult.LedgerDraft.balanced( // ---- 1
			businessDate,
			EntryType.ORIGINAL,
			commission.normalizedPlatform() + " 주문 정산 분개 (" + input.externalOrderId() + ", rule v" + ruleVersion + ")",
			lines
		);

		return new SettlementCalculationResult(
			businessDate,
			ruleVersion,
			gross.amountKrw(),
			deliveryFee.amountKrw(),
			coupons.totalPlatformCoupon().amountKrw(),
			coupons.totalHqCoupon().amountKrw(),
			coupons.totalStoreCoupon().amountKrw(),
			vat.taxableSupply().amountKrw(),
			vat.vatPayable().amountKrw(),
			vat.netExemptSales().amountKrw(),
			commission.fee().amountKrw(),
			royaltyFee.amountKrw(),
			platformReceivable.amountKrw(),
			netStoreSettlement.amountKrw(),
			ledgerDraft
		);
	}

	/**
	 * Delegates reversal generation to the rich LedgerDraft domain model.
	 */
	public SettlementCalculationResult.LedgerDraft createReversalDraft(
		SettlementCalculationResult.LedgerDraft original,
		LocalDate reversalBusinessDate,
		String reason
	) {
		return original.reverse(reversalBusinessDate, reason);
	}

	private CouponAllocation allocateCoupons(
		SettlementOrderInput input,
		SettlementRuleSpec.CouponPolicy policy,
		RoundingStrategy rounding
	) {
		MoneyKrw sharedPromo = MoneyKrw.of(input.sharedPromoCouponKrw());
		MoneyKrw sharedHq;
		MoneyKrw sharedStore;
		MoneyKrw sharedPlatform;
		if (policy.platformShareBps() > 0) {
			sharedHq = rounding.applyBps(sharedPromo, BasisPoints.of(policy.hqShareBps())).min(sharedPromo);
			sharedStore = rounding.applyBps(sharedPromo, BasisPoints.of(policy.storeShareBps()))
				.min(sharedPromo.minus(sharedHq));
			sharedPlatform = sharedPromo.minus(sharedHq).minus(sharedStore); // ---- 2
		} else {
			// When platform share is 0 bps, never leak rounding residual onto the non-participating platform
			sharedPlatform = MoneyKrw.ZERO;
			if (policy.hqShareBps() > 0 && policy.storeShareBps() > 0) {
				sharedHq = rounding.applyBps(sharedPromo, BasisPoints.of(policy.hqShareBps())).min(sharedPromo);
				sharedStore = sharedPromo.minus(sharedHq);
			} else if (policy.hqShareBps() > 0) {
				sharedHq = sharedPromo;
				sharedStore = MoneyKrw.ZERO;
			} else {
				sharedHq = MoneyKrw.ZERO;
				sharedStore = sharedPromo;
			}
		}
		return new CouponAllocation(
			MoneyKrw.of(input.hqCouponKrw()).plus(sharedHq),
			MoneyKrw.of(input.storeCouponKrw()).plus(sharedStore),
			MoneyKrw.of(input.platformCouponKrw()).plus(sharedPlatform)
		);
	}

	private PlatformCommission calculatePlatformCommission(
		SettlementOrderInput input,
		SettlementRuleSpec rule,
		RoundingStrategy rounding
	) {
		String normalizedPlatform = input.platformCode().toUpperCase(Locale.ROOT);
		Integer commissionBps = rule.platformCommissionBps().get(normalizedPlatform);
		if (commissionBps == null) {
			throw new IllegalArgumentException("No commission rate configured for platform: " + normalizedPlatform);
		}
		MoneyKrw commissionBase = rule.includeDeliveryFeeInCommissionBase()
			? MoneyKrw.of(input.grossAmountKrw()).plus(MoneyKrw.of(input.deliveryFeeKrw()))
			: MoneyKrw.of(input.grossAmountKrw());
		MoneyKrw fee = rounding.applyBps(commissionBase, BasisPoints.of(commissionBps));
		return new PlatformCommission(normalizedPlatform, BasisPoints.of(commissionBps), fee);
	}

	private VatBreakdown calculateVatBreakdown(
		SettlementOrderInput input,
		CouponAllocation coupons,
		SettlementRuleSpec.VatCouponTreatment vatTreatment,
		RoundingStrategy rounding
	) {
		MoneyKrw taxableGrossBeforeCoupon = MoneyKrw.of(input.grossAmountKrw()).minus(MoneyKrw.of(input.vatExemptKrw()));
		MoneyKrw exemptGross = MoneyKrw.of(input.vatExemptKrw());
		MoneyKrw netTaxableGross;
		MoneyKrw netExemptSales;
		if (vatTreatment == SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY) {
			MoneyKrw taxableReduction = taxableGrossBeforeCoupon.min(coupons.totalMerchantCoupon());
			MoneyKrw exemptReduction = coupons.totalMerchantCoupon().minus(taxableReduction);
			netTaxableGross = taxableGrossBeforeCoupon.minus(taxableReduction);
			netExemptSales = exemptGross.minus(exemptReduction);
		} else {
			netTaxableGross = taxableGrossBeforeCoupon;
			netExemptSales = exemptGross;
		}

		MoneyKrw taxableSupply = netTaxableGross.isPositive()
			? MoneyKrw.of(rounding.divideToKrw(Math.multiplyExact(netTaxableGross.amountKrw(), 10L), 11L))
			: MoneyKrw.ZERO;
		MoneyKrw vatPayable = netTaxableGross.minus(taxableSupply); // ---- 3
		return new VatBreakdown(taxableSupply, vatPayable, netExemptSales);
	}

	private MoneyKrw calculateRoyalty(
		SettlementOrderInput input,
		CouponAllocation coupons,
		SettlementRuleSpec.RoyaltyPolicy policy,
		RoundingStrategy rounding,
		RoyaltyStrategy royaltyStrategy
	) {
		MoneyKrw rawBase = policy.excludeDeliveryFee()
			? MoneyKrw.of(input.grossAmountKrw()).minus(coupons.totalMerchantCoupon())
			: MoneyKrw.of(input.grossAmountKrw()).plus(MoneyKrw.of(input.deliveryFeeKrw())).minus(coupons.totalMerchantCoupon());
		MoneyKrw royaltyBase = rawBase.max(MoneyKrw.ZERO);
		long fee = royaltyStrategy.calculateRoyaltyKrw(
			royaltyBase.amountKrw(),
			input.monthToDateSalesKrw(),
			policy,
			rounding
		);
		return MoneyKrw.of(fee);
	}

	private List<SettlementCalculationResult.LedgerLineDraft> buildLedgerLines(
		SettlementOrderInput input,
		SettlementRuleSpec rule,
		CouponAllocation coupons,
		PlatformCommission commission,
		VatBreakdown vat,
		MoneyKrw royaltyFee,
		MoneyKrw platformReceivable
	) {
		SettlementRuleSpec.AccountCodeMapping accounts = rule.accounts();
		List<SettlementCalculationResult.LedgerLineDraft> lines = new ArrayList<>();
		appendPlatformSettlementLines(lines, input, accounts, commission, platformReceivable);
		appendCouponPromotionLines(lines, rule.couponPolicy().vatTreatment(), accounts, coupons);
		appendRevenueAndDeliveryLines(lines, input, accounts, vat);
		appendRoyaltyLines(lines, rule.royaltyPolicy().type(), accounts, royaltyFee);
		if (lines.isEmpty() && input.grossAmountKrw() > 0L) {
			appendFullCouponAllowanceLines(lines, input, accounts);
		}
		return lines;
	}

	private static void appendPlatformSettlementLines(
		List<SettlementCalculationResult.LedgerLineDraft> lines,
		SettlementOrderInput input,
		SettlementRuleSpec.AccountCodeMapping accounts,
		PlatformCommission commission,
		MoneyKrw platformReceivable
	) {
		if (platformReceivable.isPositive()) {
			addLine(
				lines, EntrySide.DEBIT, accounts.platformReceivable(), "배달플랫폼 미수금",
				platformReceivable.amountKrw(),
				commission.normalizedPlatform() + " 주문 정산 미수금 (" + input.externalOrderId() + ")"
			);
		} else if (platformReceivable.isNegative()) {
			addLine(
				lines, EntrySide.CREDIT, PLATFORM_PAYABLE_ACCOUNT_CODE, "배달플랫폼 정산 미지급금",
				platformReceivable.abs().amountKrw(),
				commission.normalizedPlatform() + " 차액 미지급금 (" + input.externalOrderId() + ")"
			);
		}
		if (commission.fee().isPositive()) {
			addLine(
				lines, EntrySide.DEBIT, accounts.platformCommissionExpense(), "지급수수료(배달플랫폼)",
				commission.fee().amountKrw(),
				commission.normalizedPlatform() + " 중개수수료 (" + commission.rate().value() + " bps)"
			);
		}
	}

	private static void appendCouponPromotionLines(
		List<SettlementCalculationResult.LedgerLineDraft> lines,
		SettlementRuleSpec.VatCouponTreatment vatTreatment,
		SettlementRuleSpec.AccountCodeMapping accounts,
		CouponAllocation coupons
	) {
		if (vatTreatment != SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE) {
			return;
		}
		if (coupons.totalHqCoupon().isPositive()) {
			addLine(lines, EntrySide.DEBIT, accounts.hqCouponExpense(), "판촉비(본사쿠폰)", coupons.totalHqCoupon().amountKrw(), "본사 부담 쿠폰");
		}
		if (coupons.totalStoreCoupon().isPositive()) {
			addLine(lines, EntrySide.DEBIT, accounts.storeCouponExpense(), "판촉비(가맹점쿠폰)", coupons.totalStoreCoupon().amountKrw(), "가맹점 부담 쿠폰");
		}
	}

	private static void appendRevenueAndDeliveryLines(
		List<SettlementCalculationResult.LedgerLineDraft> lines,
		SettlementOrderInput input,
		SettlementRuleSpec.AccountCodeMapping accounts,
		VatBreakdown vat
	) {
		if (vat.taxableSupply().isPositive()) {
			addLine(lines, EntrySide.CREDIT, accounts.taxableSales(), "배달매출(과세)", vat.taxableSupply().amountKrw(), "과세 공급가액");
		}
		if (vat.vatPayable().isPositive()) {
			addLine(lines, EntrySide.CREDIT, accounts.vatPayable(), "부가세예수금", vat.vatPayable().amountKrw(), "부가가치세 10%");
		}
		if (vat.netExemptSales().isPositive()) {
			addLine(lines, EntrySide.CREDIT, accounts.exemptSales(), "배달매출(면세)", vat.netExemptSales().amountKrw(), "면세 매출액");
		}
		if (input.deliveryFeeKrw() > 0L) {
			addLine(lines, EntrySide.CREDIT, accounts.deliveryFeePayable(), "미지급금(배달대행비)", input.deliveryFeeKrw(), "고객 부담 배달비 정산분");
		}
	}

	private static void appendRoyaltyLines(
		List<SettlementCalculationResult.LedgerLineDraft> lines,
		SettlementRuleSpec.RoyaltyType royaltyType,
		SettlementRuleSpec.AccountCodeMapping accounts,
		MoneyKrw royaltyFee
	) {
		if (!royaltyFee.isPositive()) {
			return;
		}
		addLine(lines, EntrySide.DEBIT, accounts.royaltyExpense(), "로열티수수료", royaltyFee.amountKrw(), "프랜차이즈 로열티 (" + royaltyType + ")");
		addLine(lines, EntrySide.CREDIT, accounts.royaltyPayable(), "미지급로열티", royaltyFee.amountKrw(), "본사 정산 로열티 미지급금");
	}

	private static void appendFullCouponAllowanceLines(
		List<SettlementCalculationResult.LedgerLineDraft> lines,
		SettlementOrderInput input,
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		addLine(
			lines, EntrySide.DEBIT, SALES_ALLOWANCE_ACCOUNT_CODE, "매출에누리(쿠폰전액할인)",
			input.grossAmountKrw(),
			"가맹점·본사 쿠폰 전액 차감 주문 (" + input.externalOrderId() + ")"
		);
		long taxableGross = Math.subtractExact(input.grossAmountKrw(), input.vatExemptKrw());
		if (taxableGross > 0L) {
			addLine(lines, EntrySide.CREDIT, accounts.taxableSales(), "배달매출(과세)", taxableGross, "쿠폰 전액 상계 기준 과세 총매출");
		}
		if (input.vatExemptKrw() > 0L) {
			addLine(lines, EntrySide.CREDIT, accounts.exemptSales(), "배달매출(면세)", input.vatExemptKrw(), "쿠폰 전액 상계 기준 면세 총매출");
		}
	}

	private static void addLine(
		List<SettlementCalculationResult.LedgerLineDraft> lines,
		EntrySide side,
		String accountCode,
		String accountName,
		long amountKrw,
		String memo
	) {
		short lineNo = (short) (lines.size() + 1);
		lines.add(new SettlementCalculationResult.LedgerLineDraft(lineNo, side, accountCode, accountName, amountKrw, memo));
	}

	private record CouponAllocation(
		MoneyKrw totalHqCoupon,
		MoneyKrw totalStoreCoupon,
		MoneyKrw totalPlatformCoupon
	) {
		MoneyKrw totalMerchantCoupon() {
			return totalHqCoupon.plus(totalStoreCoupon);
		}
	}

	private record PlatformCommission(
		String normalizedPlatform,
		BasisPoints rate,
		MoneyKrw fee
	) {
	}

	private record VatBreakdown(
		MoneyKrw taxableSupply,
		MoneyKrw vatPayable,
		MoneyKrw netExemptSales
	) {
	}
}

// ======== 노트 ========
// 1 복식부기 대차 균형 즉시 검증
//   설명: 분개 초안 생성 시 LedgerDraft.balanced() 생성 경로에서 차변 합계 == 대변 합계와 최소 2행 조건을 검증해 불균형 분개가 영속성 계층으로 내려가는 경로를 차단한다.
//   관련: SettlementCalculationResult.java, M1FoundationIntegrationTest.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 함수형 코어 불변식(DEBIT == CREDIT Invariant)
// 2 공동 프로모션 쿠폰 1원 과배분 방지
//   설명: CEIL_KRW 올림 정책으로 본사·가맹점 분담 합이 쿠폰 총액을 1원 초과할 때 플랫폼 잔여가 음수가 되지 않도록 가맹점 부담에서 보정해 총합을 보존한다.
//   관련: SettlementCalculationEngineEdgeCaseTest.java, RoundingStrategyRegistry.java
//   개념: 정수 원 단위 총합 보존(Zero-Won Drift Conservation)
// 3 공급가액·부가가치세 잔차 산출 항등식
//   설명: 과세 공급가액과 부가가치세를 각각 반올림하지 않고 과세 총액에서 공급가액을 차감해 부가가치세를 구함으로써 공급가액 + 부가가치세 == 과세 총액을 보장한다.
//   관련: SettlementCalculationEngineTest.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 잔차 배분(Residual Allocation), 정수 회계 항등식
