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
		if (sharedPlatform < 0) {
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
		long vatPayable = netTaxableGross - taxableSupply;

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

		var ledgerDraft = new SettlementCalculationResult.LedgerDraft(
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
