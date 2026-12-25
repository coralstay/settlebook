// ---
// title: settlebook-api/settlement/api/SettlementApiModels
// description: '정산 규칙·미리보기 OpenAPI 스키마와 Jakarta Bean Validation 계약을 소유하는 표현 계층 DTO 묶음'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] settlement.domain의 순수 정산 값 객체(SettlementRuleSpec·SettlementOrderInput·SettlementCalculationResult)에서
//   io.swagger @Schema와 jakarta.validation 애너테이션을 완전히 제거하면서도 기존 OpenAPI 계약을 1:1 그대로 유지해야 한다.
// [동작] @Schema(name=...)으로 기존 OpenAPI 스키마 이름을 보존하고 도메인 모델 간 무손실 양방향 변환(toDomain/fromDomain)을 제공한다.
// [확인] OpenApiContractSnapshotTest, M2SecurityAndRulesIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 도메인 불변식 검증은 최종적으로 settlement.domain 콤팩트 생성자가 다시 한 번 강제한다.

package com.settlebook.api.settlement.api;

import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;

public final class SettlementApiModels {

	private SettlementApiModels() {
	}

	@Schema(name = "CouponPolicy")
	public record CouponPolicyDto(
		@Min(0) @Max(10_000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int hqShareBps,
		@Min(0) @Max(10_000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int storeShareBps,
		@Min(0) @Max(10_000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int platformShareBps,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SettlementRuleSpec.VatCouponTreatment vatTreatment
	) {
		public SettlementRuleSpec.CouponPolicy toDomain() {
			return new SettlementRuleSpec.CouponPolicy(hqShareBps, storeShareBps, platformShareBps, vatTreatment);
		}

		public static CouponPolicyDto fromDomain(SettlementRuleSpec.CouponPolicy policy) {
			return new CouponPolicyDto(
				policy.hqShareBps(), policy.storeShareBps(), policy.platformShareBps(), policy.vatTreatment()
			);
		}
	}

	@Schema(name = "RoyaltyTier")
	public record RoyaltyTierDto(
		@Min(1) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long upToMonthlySalesKrw,
		@Min(0) @Max(5000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rateBps
	) {
		public SettlementRuleSpec.RoyaltyTier toDomain() {
			return new SettlementRuleSpec.RoyaltyTier(upToMonthlySalesKrw, rateBps);
		}

		public static RoyaltyTierDto fromDomain(SettlementRuleSpec.RoyaltyTier tier) {
			return new RoyaltyTierDto(tier.upToMonthlySalesKrw(), tier.rateBps());
		}
	}

	@Schema(name = "RoyaltyPolicy")
	public record RoyaltyPolicyDto(
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SettlementRuleSpec.RoyaltyType type,
		@Min(0) @Max(5000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int flatRateBps,
		@Min(0) @Max(10_000_000L) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long fixedFeePerOrderKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean excludeDeliveryFee,
		@Size(max = 20) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<@NotNull @Valid RoyaltyTierDto> tiers,
		@Min(0) @Max(5000) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int topTierRateBps
	) {
		public SettlementRuleSpec.RoyaltyPolicy toDomain() {
			List<SettlementRuleSpec.RoyaltyTier> domainTiers = tiers == null
				? List.of()
				: tiers.stream().map(RoyaltyTierDto::toDomain).toList();
			return new SettlementRuleSpec.RoyaltyPolicy(
				type, flatRateBps, fixedFeePerOrderKrw, excludeDeliveryFee, domainTiers, topTierRateBps
			);
		}

		public static RoyaltyPolicyDto fromDomain(SettlementRuleSpec.RoyaltyPolicy policy) {
			return new RoyaltyPolicyDto(
				policy.type(),
				policy.flatRateBps(),
				policy.fixedFeePerOrderKrw(),
				policy.excludeDeliveryFee(),
				policy.tiers().stream().map(RoyaltyTierDto::fromDomain).toList(),
				policy.topTierRateBps()
			);
		}
	}

	@Schema(name = "AccountCodeMapping")
	public record AccountCodeMappingDto(
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformReceivable,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String taxableSales,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String exemptSales,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String vatPayable,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String deliveryFeePayable,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCommissionExpense,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String royaltyExpense,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String royaltyPayable,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String hqCouponExpense,
		@NonNull @NotBlank @Size(min = 1, max = SettlementRuleSpec.AccountCodeMapping.MAX_ACCOUNT_CODE_LENGTH) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeCouponExpense
	) {
		public SettlementRuleSpec.AccountCodeMapping toDomain() {
			return new SettlementRuleSpec.AccountCodeMapping(
				platformReceivable, taxableSales, exemptSales, vatPayable, deliveryFeePayable,
				platformCommissionExpense, royaltyExpense, royaltyPayable, hqCouponExpense, storeCouponExpense
			);
		}

		public static AccountCodeMappingDto fromDomain(SettlementRuleSpec.AccountCodeMapping mapping) {
			return new AccountCodeMappingDto(
				mapping.platformReceivable(), mapping.taxableSales(), mapping.exemptSales(),
				mapping.vatPayable(), mapping.deliveryFeePayable(), mapping.platformCommissionExpense(),
				mapping.royaltyExpense(), mapping.royaltyPayable(), mapping.hqCouponExpense(),
				mapping.storeCouponExpense()
			);
		}
	}

	@Schema(name = "SettlementRuleSpec")
	public record SettlementRuleSpecDto(
		@Min(0) @Max(12) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int businessDayCutoffHour,
		@NonNull @NotEmpty @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<@NotBlank String, @NotNull @Min(0) @Max(5000) Integer> platformCommissionBps,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean includeDeliveryFeeInCommissionBase,
		@NonNull @NotNull @Valid @Schema(requiredMode = Schema.RequiredMode.REQUIRED) CouponPolicyDto couponPolicy,
		@NonNull @NotNull @Valid @Schema(requiredMode = Schema.RequiredMode.REQUIRED) RoyaltyPolicyDto royaltyPolicy,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SettlementRuleSpec.RoundingMode roundingMode,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SettlementRuleSpec.VoucherGrouping voucherGrouping,
		@NonNull @NotNull @Valid @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AccountCodeMappingDto accounts
	) {
		public SettlementRuleSpec toDomain() {
			return new SettlementRuleSpec(
				businessDayCutoffHour,
				platformCommissionBps,
				includeDeliveryFeeInCommissionBase,
				couponPolicy.toDomain(),
				royaltyPolicy.toDomain(),
				roundingMode,
				voucherGrouping,
				accounts.toDomain()
			);
		}

		public static SettlementRuleSpecDto fromDomain(SettlementRuleSpec spec) {
			return new SettlementRuleSpecDto(
				spec.businessDayCutoffHour(),
				spec.platformCommissionBps(),
				spec.includeDeliveryFeeInCommissionBase(),
				CouponPolicyDto.fromDomain(spec.couponPolicy()),
				RoyaltyPolicyDto.fromDomain(spec.royaltyPolicy()),
				spec.roundingMode(),
				spec.voucherGrouping(),
				AccountCodeMappingDto.fromDomain(spec.accounts())
			);
		}
	}

	@Schema(name = "RuleSnapshot")
	public record RuleSnapshotDto(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int version,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant effectiveFrom,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SettlementRuleSpecDto ruleSpec
	) {
		public static RuleSnapshotDto fromDomain(TenantRuleService.RuleSnapshot snapshot) {
			return new RuleSnapshotDto(
				snapshot.id(),
				snapshot.tenantId(),
				snapshot.version(),
				snapshot.effectiveFrom(),
				SettlementRuleSpecDto.fromDomain(snapshot.ruleSpec())
			);
		}
	}

	@Schema(name = "SettlementOrderInput")
	public record SettlementOrderInputDto(
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCode,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String externalOrderId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant orderedAt,
		@Min(1) @Max(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long grossAmountKrw,
		@Min(0) @Max(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long deliveryFeeKrw,
		@Min(0) @Max(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformCouponKrw,
		@Min(0) @Max(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long hqCouponKrw,
		@Min(0) @Max(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long storeCouponKrw,
		@Min(0) @Max(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long sharedPromoCouponKrw,
		@Min(0) @Max(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long vatExemptKrw,
		@Min(0) @Max(SettlementOrderInput.MAX_MONTHLY_SALES_KRW) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long monthToDateSalesKrw
	) {
		public SettlementOrderInput toDomain() {
			return new SettlementOrderInput(
				platformCode, externalOrderId, orderedAt, grossAmountKrw, deliveryFeeKrw,
				platformCouponKrw, hqCouponKrw, storeCouponKrw, sharedPromoCouponKrw,
				vatExemptKrw, monthToDateSalesKrw
			);
		}

		public static SettlementOrderInputDto fromDomain(SettlementOrderInput input) {
			return new SettlementOrderInputDto(
				input.platformCode(), input.externalOrderId(), input.orderedAt(),
				input.grossAmountKrw(), input.deliveryFeeKrw(), input.platformCouponKrw(),
				input.hqCouponKrw(), input.storeCouponKrw(), input.sharedPromoCouponKrw(),
				input.vatExemptKrw(), input.monthToDateSalesKrw()
			);
		}
	}

	@Schema(name = "LedgerLineDraft")
	public record LedgerLineDraftDto(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") short lineNo,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) EntrySide entrySide,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountName,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long amountKrw,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String memo
	) {
		public static LedgerLineDraftDto fromDomain(SettlementCalculationResult.LedgerLineDraft line) {
			return new LedgerLineDraftDto(
				line.lineNo(), line.entrySide(), line.accountCode(),
				line.accountName(), line.amountKrw(), line.memo()
			);
		}
	}

	@Schema(name = "LedgerDraft")
	public record LedgerDraftDto(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) EntryType entryType,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalDebitKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalCreditKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<LedgerLineDraftDto> lines
	) {
		public static LedgerDraftDto fromDomain(SettlementCalculationResult.LedgerDraft draft) {
			return new LedgerDraftDto(
				draft.businessDate(), draft.entryType(), draft.totalDebitKrw(),
				draft.totalCreditKrw(), draft.description(),
				draft.lines().stream().map(LedgerLineDraftDto::fromDomain).toList()
			);
		}
	}

	@Schema(name = "SettlementCalculationResult")
	public record SettlementCalculationResultDto(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int ruleVersion,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long grossAmountKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long deliveryFeeKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformCouponKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long hqCouponKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long storeCouponKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long taxableSupplyKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long vatPayableKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long exemptSalesKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformFeeKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long royaltyFeeKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformReceivableKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long netStoreSettlementKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LedgerDraftDto ledgerDraft
	) {
		public static SettlementCalculationResultDto fromDomain(SettlementCalculationResult result) {
			return new SettlementCalculationResultDto(
				result.businessDate(), result.ruleVersion(), result.grossAmountKrw(),
				result.deliveryFeeKrw(), result.platformCouponKrw(), result.hqCouponKrw(),
				result.storeCouponKrw(), result.taxableSupplyKrw(), result.vatPayableKrw(),
				result.exemptSalesKrw(), result.platformFeeKrw(), result.royaltyFeeKrw(),
				result.platformReceivableKrw(), result.netStoreSettlementKrw(),
				LedgerDraftDto.fromDomain(result.ledgerDraft())
			);
		}
	}
}
