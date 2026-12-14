// ---
// title: settlebook-api/settlement/rule/SettlementRuleSpec
// description: '고객사별 영업일 마감·수수료·쿠폰·로열티·반올림·계정과목을 만분율 정수로 선언하는 정산 규칙 명세'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 고객사 정산 정책을 하드코딩하지 않고 JSONB로 버전 보관하면서도 부동소수점 오차와 잘못된 규칙 조합을 막아야 한다.
// [동작] 모든 비율을 정수 만분율(10,000 bps = 100%)로 표현하고, 콤팩트 생성자에서 쿠폰 분담 합 10,000 bps와
//   누진 로열티 최소 1구간 존재를 검증하며 한국 표준 기본 계정과목 매핑을 제공한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, M2SecurityAndRulesIntegrationTest,
//   M3EndToEndPipelineIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] VoucherGrouping.DAILY_STORE_BATCH 옵션은 명세에 선언되어 있으나 현재 적재 파이프라인은 주문 건별 전표만 생성한다.

package com.settlebook.api.settlement.rule;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Immutable declarative tenant settlement rule specification persisted as JSONB in tenant_settlement_rules.
 * All percentage rates use integer basis points (10,000 bps = 100.00%) to eliminate floating-point drift.
 */
public record SettlementRuleSpec(
	@Min(0) @Max(12) int businessDayCutoffHour,
	@NotEmpty Map<@NotBlank String, @NotNull @Min(0) @Max(5000) Integer> platformCommissionBps,
	boolean includeDeliveryFeeInCommissionBase,
	@NotNull @Valid CouponPolicy couponPolicy,
	@NotNull @Valid RoyaltyPolicy royaltyPolicy,
	@NotNull RoundingMode roundingMode,
	@NotNull VoucherGrouping voucherGrouping,
	@NotNull @Valid AccountCodeMapping accounts
) {
	public SettlementRuleSpec {
		if (platformCommissionBps == null || platformCommissionBps.isEmpty()) {
			throw new IllegalArgumentException("platformCommissionBps must not be empty");
		}
		Map<String, Integer> normalized = new LinkedHashMap<>();
		for (Map.Entry<String, Integer> entry : platformCommissionBps.entrySet()) {
			String key = entry.getKey();
			Integer rate = entry.getValue();
			if (key == null || key.isBlank()) {
				throw new IllegalArgumentException("platformCommissionBps keys must not be blank");
			}
			if (rate == null || rate < 0 || rate > 5000) {
				throw new IllegalArgumentException("Commission bps for " + key + " must be between 0 and 5000");
			}
			String upperKey = key.trim().toUpperCase(Locale.ROOT);
			if (normalized.put(upperKey, rate) != null) {
				throw new IllegalArgumentException("Duplicate platform commission key after normalization: " + upperKey);
			}
		}
		platformCommissionBps = Map.copyOf(normalized);
	}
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
		@Min(0) @Max(10_000_000L) long fixedFeePerOrderKrw,
		boolean excludeDeliveryFee,
		@Size(max = 20) List<@NotNull @Valid RoyaltyTier> tiers,
		@Min(0) @Max(5000) int topTierRateBps
	) {
		public RoyaltyPolicy {
			tiers = tiers == null ? List.of() : List.copyOf(tiers);
			if (type == RoyaltyType.TIERED_PROGRESSIVE && tiers.isEmpty()) {
				throw new IllegalArgumentException("TIERED_PROGRESSIVE royalty requires at least one tier");
			}
			Set<Long> seenThresholds = new HashSet<>();
			for (RoyaltyTier tier : tiers) {
				if (tier == null) {
					throw new IllegalArgumentException("Royalty tier entries must not be null");
				}
				if (!seenThresholds.add(tier.upToMonthlySalesKrw())) {
					throw new IllegalArgumentException(
						"Duplicate royalty tier threshold: " + tier.upToMonthlySalesKrw()
					);
				}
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
