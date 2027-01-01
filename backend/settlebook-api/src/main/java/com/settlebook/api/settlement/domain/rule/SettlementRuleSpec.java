// ---
// title: settlebook-api/settlement/domain/rule/SettlementRuleSpec
// description: '고객사별 영업일 마감·수수료·쿠폰·로열티·반올림·계정과목을 만분율 정수로 선언하는 순수 정산 규칙 도메인 명세'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 고객사 정산 정책을 JSONB로 버전 보관하면서도 부동소수점 오차와 잘못된 규칙 조합을 도메인 불변식으로 차단하고,
//   표현 계층(OpenAPI·Bean Validation) 의존성 없이 순수 Java로 유지해야 한다.
// [동작] 모든 비율을 정수 만분율(10,000 bps = 100%)로 표현하고, 콤팩트 생성자에서 쿠폰 분담 합 10,000 bps,
//   누진 로열티 최소 1구간 존재, 계정과목 32자 길이·역할별 고유성·시스템 예약 코드(2590·4090) 충돌 금지를 검증한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, M2SecurityAndRulesIntegrationTest,
//   ArchitectureBoundaryTest로 검증한다.
// [한계] OpenAPI 문서 스키마와 HTTP 입력 검증은 settlement.api.SettlementApiModels에서 수행한다.

package com.settlebook.api.settlement.domain.rule;

import com.settlebook.api.kernel.ContractGuards;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.Builder;
import lombok.NonNull;
import lombok.With;

@Builder(toBuilder = true)
@With
public record SettlementRuleSpec(
	int businessDayCutoffHour,
	@NonNull Map<String, Integer> platformCommissionBps,
	boolean includeDeliveryFeeInCommissionBase,
	@NonNull CouponPolicy couponPolicy,
	@NonNull RoyaltyPolicy royaltyPolicy,
	@NonNull RoundingMode roundingMode,
	@NonNull VoucherGrouping voucherGrouping,
	@NonNull AccountCodeMapping accounts
) {
	public SettlementRuleSpec {
		ContractGuards.requireRange(businessDayCutoffHour, 0, 12, "businessDayCutoffHour");
		platformCommissionBps = normalizePlatformCommissionBps(platformCommissionBps);
	}

	private static final int MAX_PLATFORM_COMMISSION_ENTRIES = 20;
	private static final java.util.regex.Pattern PLATFORM_KEY_PATTERN = java.util.regex.Pattern.compile("^[A-Z0-9_]{1,32}$");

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

	/**
	 * Enforces creation-time cardinality and key-format bounds without breaking deserialization of legacy stored rules.
	 */
	public void validateForNewVersionCreation() {
		if (platformCommissionBps.size() > MAX_PLATFORM_COMMISSION_ENTRIES) {
			throw new IllegalArgumentException(
				"platformCommissionBps cannot exceed " + MAX_PLATFORM_COMMISSION_ENTRIES + " entries"
			);
		}
		for (String platformKey : platformCommissionBps.keySet()) {
			if (!PLATFORM_KEY_PATTERN.matcher(platformKey).matches()) {
				throw new IllegalArgumentException("Invalid platform commission key format: " + platformKey);
			}
		}
	}

	public enum VatCouponTreatment {
		REDUCE_SUPPLY,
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
		int hqShareBps,
		int storeShareBps,
		int platformShareBps,
		@NonNull VatCouponTreatment vatTreatment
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

	public record RoyaltyTier(long upToMonthlySalesKrw, int rateBps) {
		public RoyaltyTier {
			ContractGuards.requirePositive(upToMonthlySalesKrw, "upToMonthlySalesKrw");
			ContractGuards.requireRange(rateBps, 0, 5000, "rateBps");
		}
	}

	@Builder(toBuilder = true)
	@With
	public record RoyaltyPolicy(
		@NonNull RoyaltyType type,
		int flatRateBps,
		long fixedFeePerOrderKrw,
		boolean excludeDeliveryFee,
		List<RoyaltyTier> tiers,
		int topTierRateBps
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
		@NonNull String platformReceivable,
		@NonNull String taxableSales,
		@NonNull String exemptSales,
		@NonNull String vatPayable,
		@NonNull String deliveryFeePayable,
		@NonNull String platformCommissionExpense,
		@NonNull String royaltyExpense,
		@NonNull String royaltyPayable,
		@NonNull String hqCouponExpense,
		@NonNull String storeCouponExpense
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
				"1080", "4010", "4020", "2550", "2510", "8310", "8320", "2520", "8331", "8332"
			);
		}
	}
}
