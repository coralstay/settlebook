package com.settlebook.api.settlement.rule;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

/**
 * Immutable declarative tenant settlement rule specification persisted as JSONB in tenant_settlement_rules.
 * All percentage rates use integer basis points (10,000 bps = 100.00%) to eliminate floating-point drift.
 */
public record SettlementRuleSpec(
	@Min(0) @Max(12) int businessDayCutoffHour,
	@NotEmpty Map<String, @Min(0) @Max(5000) Integer> platformCommissionBps,
	boolean includeDeliveryFeeInCommissionBase,
	@NotNull @Valid CouponPolicy couponPolicy,
	@NotNull @Valid RoyaltyPolicy royaltyPolicy,
	@NotNull RoundingMode roundingMode,
	@NotNull VoucherGrouping voucherGrouping,
	@NotNull @Valid AccountCodeMapping accounts
) {
	public enum VatCouponTreatment {
		/** Deducts HQ/store coupon from taxable supply value (부가가치세법 매출에누리). */
		REDUCE_SUPPLY,
		/** Keeps gross revenue intact and records HQ/store coupon as promotional expense. */
		PROMOTION_EXPENSE
	}

	public enum RoyaltyType {
		FLAT_RATE,
		TIERED_PROGRESSIVE,
		FIXED_PER_ORDER
	}

	public enum RoundingMode {
		HALF_UP,
		FLOOR_KRW,
		CEIL_KRW
	}

	public enum VoucherGrouping {
		PER_ORDER,
		DAILY_STORE_BATCH
	}

	public record CouponPolicy(
		@Min(0) @Max(10_000) int hqShareBps,
		@Min(0) @Max(10_000) int storeShareBps,
		@Min(0) @Max(10_000) int platformShareBps,
		@NotNull VatCouponTreatment vatTreatment
	) {
		public CouponPolicy {
			if (hqShareBps + storeShareBps + platformShareBps != 10_000) {
				throw new IllegalArgumentException(
					"Coupon split bps must sum to 10000, got " + (hqShareBps + storeShareBps + platformShareBps)
				);
			}
		}
	}

	public record RoyaltyTier(
		@Min(1) long upToMonthlySalesKrw,
		@Min(0) @Max(5000) int rateBps
	) {
	}

	public record RoyaltyPolicy(
		@NotNull RoyaltyType type,
		@Min(0) @Max(5000) int flatRateBps,
		@Min(0) long fixedFeePerOrderKrw,
		boolean excludeDeliveryFee,
		List<@Valid RoyaltyTier> tiers,
		@Min(0) @Max(5000) int topTierRateBps
	) {
		public RoyaltyPolicy {
			tiers = tiers == null ? List.of() : List.copyOf(tiers);
			if (type == RoyaltyType.TIERED_PROGRESSIVE && tiers.isEmpty()) {
				throw new IllegalArgumentException("TIERED_PROGRESSIVE royalty requires at least one tier");
			}
		}
	}

	public record AccountCodeMapping(
		@NotBlank String platformReceivable,
		@NotBlank String taxableSales,
		@NotBlank String exemptSales,
		@NotBlank String vatPayable,
		@NotBlank String deliveryFeePayable,
		@NotBlank String platformCommissionExpense,
		@NotBlank String royaltyExpense,
		@NotBlank String royaltyPayable,
		@NotBlank String hqCouponExpense,
		@NotBlank String storeCouponExpense
	) {
		public static AccountCodeMapping koreanStandardDefault() {
			return new AccountCodeMapping(
				"1080", // 배달플랫폼 미수금
				"4010", // 배달매출(과세)
				"4020", // 배달매출(면세)
				"2550", // 부가세예수금
				"2510", // 미지급금(배달대행비)
				"8310", // 지급수수료(플랫폼)
				"8320", // 로열티수수료
				"2520", // 미지급로열티
				"8331", // 판촉비(본사쿠폰)
				"8332"  // 판촉비(가맹점쿠폰)
			);
		}
	}
}
