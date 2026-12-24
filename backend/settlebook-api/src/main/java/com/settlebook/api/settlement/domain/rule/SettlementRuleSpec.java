// ---
// title: settlebook-api/settlement/domain/rule/SettlementRuleSpec
// description: '고객사별 영업일 마감·수수료·쿠폰·로열티·반올림·계정과목을 만분율 정수로 선언하는 정산 규칙 명세'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 고객사 정산 정책을 하드코딩하지 않고 JSONB로 버전 보관하면서도 부동소수점 오차와 잘못된 규칙 조합을 막아야 한다.
// [동작] 모든 비율을 정수 만분율(10,000 bps = 100%)로 표현하고, 콤팩트 생성자에서 쿠폰 분담 합 10,000 bps,
//   누진 로열티 최소 1구간 존재, 계정과목 32자 길이·역할별 고유성·시스템 예약 코드(2590·4090) 충돌 금지를 검증한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, M2SecurityAndRulesIntegrationTest,
//   M3EndToEndPipelineIntegrationTest, DailyBatchVoucherAndYogiyoIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] VoucherGrouping.DAILY_STORE_BATCH 합산은 ORIGINAL 분개에 적용되며, 취소(REVERSAL)와 보정(ADJUSTMENT)은 개별 감사 전표로 발행한다.

package com.settlebook.api.settlement.domain.rule;

import com.settlebook.api.kernel.ContractGuards;
import io.swagger.v3.oas.annotations.media.Schema;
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
import lombok.Builder;
import lombok.NonNull;
import lombok.With;

/**
 * Immutable declarative tenant settlement rule specification persisted as JSONB in tenant_settlement_rules.
 * All percentage rates use integer basis points (10,000 bps = 100.00%) to eliminate floating-point drift.
 */
@Builder(toBuilder = true)
@With
public record SettlementRuleSpec(
	@Min(0) @Max(12) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int businessDayCutoffHour,
	@NonNull @NotEmpty @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<@NotBlank String, @NotNull @Min(0) @Max(5000) Integer> platformCommissionBps,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean includeDeliveryFeeInCommissionBase,
	@NonNull @NotNull @Valid @Schema(requiredMode = Schema.RequiredMode.REQUIRED) CouponPolicy couponPolicy,
	@NonNull @NotNull @Valid @Schema(requiredMode = Schema.RequiredMode.REQUIRED) RoyaltyPolicy royaltyPolicy,
	@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) RoundingMode roundingMode,
	@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) VoucherGrouping voucherGrouping,
	@NonNull @NotNull @Valid @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AccountCodeMapping accounts
) {
	public SettlementRuleSpec {
		ContractGuards.requireRange(businessDayCutoffHour, 0, 12, "businessDayCutoffHour");
		platformCommissionBps = normalizePlatformCommissionBps(platformCommissionBps);
	}

	private static Map<String, Integer> normalizePlatformCommissionBps(Map<String, Integer> rawCommissionMap) {
		if (rawCommissionMap.isEmpty()) {
			throw new IllegalArgumentException("platformCommissionBps must not be empty");
		}
		Map<String, Integer> normalized = new LinkedHashMap<>();
		for (Map.Entry<String, Integer> entry : rawCommissionMap.entrySet()) {
			addNormalizedCommissionEntry(normalized, entry.getKey(), entry.getValue());
		}
		return Map.copyOf(normalized);
	}

	private static void addNormalizedCommissionEntry(Map<String, Integer> target, String key, Integer rate) {
		ContractGuards.requireNonBlank(key, "platformCommissionBps key");
		if (rate == null || rate < 0 || rate > 5000) {
			throw new IllegalArgumentException("Commission bps for " + key + " must be between 0 and 5000");
		}
		String upperKey = key.trim().toUpperCase(Locale.ROOT);
		if (target.put(upperKey, rate) != null) {
			throw new IllegalArgumentException("Duplicate platform commission key after normalization: " + upperKey);
		}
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
		@Min(0) @Max(10_000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int hqShareBps,
		@Min(0) @Max(10_000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int storeShareBps,
		@Min(0) @Max(10_000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int platformShareBps,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) VatCouponTreatment vatTreatment
	) {
		public CouponPolicy {
			ContractGuards.requireRange(hqShareBps, 0, 10_000, "hqShareBps");
			ContractGuards.requireRange(storeShareBps, 0, 10_000, "storeShareBps");
			ContractGuards.requireRange(platformShareBps, 0, 10_000, "platformShareBps");
			if (hqShareBps + storeShareBps + platformShareBps != 10_000) {
				throw new IllegalArgumentException(
					"Coupon split bps must sum to 10000, got " + (hqShareBps + storeShareBps + platformShareBps)
				);
			}
		}
	}

	public record RoyaltyTier(
		@Min(1) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long upToMonthlySalesKrw,
		@Min(0) @Max(5000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rateBps
	) {
		public RoyaltyTier {
			ContractGuards.requirePositive(upToMonthlySalesKrw, "upToMonthlySalesKrw");
			ContractGuards.requireRange(rateBps, 0, 5000, "rateBps");
		}
	}

	@Builder(toBuilder = true)
	@With
	public record RoyaltyPolicy(
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) RoyaltyType type,
		@Min(0) @Max(5000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int flatRateBps,
		@Min(0) @Max(10_000_000L) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long fixedFeePerOrderKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean excludeDeliveryFee,
		@Size(max = 20) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<@NotNull @Valid RoyaltyTier> tiers,
		@Min(0) @Max(5000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int topTierRateBps
	) {
		public RoyaltyPolicy {
			ContractGuards.requireRange(flatRateBps, 0, 5000, "flatRateBps");
			ContractGuards.requireLongRange(fixedFeePerOrderKrw, 0L, 10_000_000L, "fixedFeePerOrderKrw");
			ContractGuards.requireRange(topTierRateBps, 0, 5000, "topTierRateBps");
			tiers = normalizeAndValidateTiers(type, tiers);
		}

		private static List<RoyaltyTier> normalizeAndValidateTiers(RoyaltyType type, List<RoyaltyTier> rawTiers) {
			List<RoyaltyTier> immutableTiers = rawTiers == null
				? List.of()
				: ContractGuards.immutableList(rawTiers, "tiers");
			if (immutableTiers.size() > 20) {
				throw new IllegalArgumentException("tiers size must be <= 20, got " + immutableTiers.size());
			}
			if (type == RoyaltyType.TIERED_PROGRESSIVE && immutableTiers.isEmpty()) {
				throw new IllegalArgumentException("TIERED_PROGRESSIVE royalty requires at least one tier");
			}
			validateUniqueTierThresholds(immutableTiers);
			return immutableTiers;
		}

		private static void validateUniqueTierThresholds(List<RoyaltyTier> tiers) {
			Set<Long> seenThresholds = new HashSet<>();
			for (RoyaltyTier tier : tiers) {
				if (!seenThresholds.add(tier.upToMonthlySalesKrw())) {
					throw new IllegalArgumentException(
						"Duplicate royalty tier threshold: " + tier.upToMonthlySalesKrw()
					);
				}
			}
		}
	}

	@Builder(toBuilder = true)
	@With
	public record AccountCodeMapping(
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformReceivable,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String taxableSales,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String exemptSales,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String vatPayable,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String deliveryFeePayable,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCommissionExpense,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String royaltyExpense,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String royaltyPayable,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String hqCouponExpense,
		@NonNull @NotBlank @Size(min = 1, max = MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeCouponExpense
	) {
		public static final int MAX_ACCOUNT_CODE_LENGTH = 32;
		private static final Set<String> RESERVED_SYSTEM_ACCOUNT_CODES = Set.of("2590", "4090");

		public AccountCodeMapping {
			Set<String> seen = new HashSet<>();
			platformReceivable = validateAccountCode(platformReceivable, "platformReceivable", seen);
			taxableSales = validateAccountCode(taxableSales, "taxableSales", seen);
			exemptSales = validateAccountCode(exemptSales, "exemptSales", seen);
			vatPayable = validateAccountCode(vatPayable, "vatPayable", seen);
			deliveryFeePayable = validateAccountCode(deliveryFeePayable, "deliveryFeePayable", seen);
			platformCommissionExpense = validateAccountCode(platformCommissionExpense, "platformCommissionExpense", seen);
			royaltyExpense = validateAccountCode(royaltyExpense, "royaltyExpense", seen);
			royaltyPayable = validateAccountCode(royaltyPayable, "royaltyPayable", seen);
			hqCouponExpense = validateAccountCode(hqCouponExpense, "hqCouponExpense", seen);
			storeCouponExpense = validateAccountCode(storeCouponExpense, "storeCouponExpense", seen);
		}

		private static String validateAccountCode(String code, String field, Set<String> seen) {
			ContractGuards.requireMaxLength(code, MAX_ACCOUNT_CODE_LENGTH, field);
			String normalized = code.trim();
			if (RESERVED_SYSTEM_ACCOUNT_CODES.contains(normalized)) {
				throw new IllegalArgumentException(
					field + " cannot use reserved system account code: " + normalized
				);
			}
			if (!seen.add(normalized)) {
				throw new IllegalArgumentException(
					"Duplicate account code '" + normalized + "' assigned to " + field
				);
			}
			return normalized;
		}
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
