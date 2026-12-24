// ---
// title: frontend/src/features/rules/model/rule-form-mapper.ts
// description: '정산 규칙 생성 폼의 초기 드래프트 생성과 SettlementRuleSpec 조립을 담당하는 순수 매퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] RuleVersionCreateForm 내부에 집중된 기본값 폴백(CC 24)과 스펙 조립 로직(CC 24)을
//   작은 순수 함수들로 분해해 폼 컴포넌트를 선언적 입력 바인딩으로 단순화한다.
// [동작] 최신 규칙 스냅샷을 입력받아 기본값이 채워진 RuleDraft를 생성하고,
//   편집된 RuleDraft를 백엔드 불변 규칙 계약인 SettlementRuleSpec으로 변환한다.
// [확인] src/app/rules/page.test.tsx 및 npm run typecheck로 검증한다.
// [한계] 한국 표준 계정과목 매핑 코드(KOREAN_STANDARD_ACCOUNTS)는 편집 UI 없이 승계한다.

import type { AccountCodeMapping, SettlementRuleSpec } from "@/api/client";

const KOREAN_STANDARD_ACCOUNTS: AccountCodeMapping = {
  platformReceivable: "1080",
  taxableSales: "4010",
  exemptSales: "4020",
  vatPayable: "2550",
  deliveryFeePayable: "2530",
  platformCommissionExpense: "8310",
  royaltyExpense: "8320",
  royaltyPayable: "2540",
  hqCouponExpense: "8150",
  storeCouponExpense: "8151",
};

const DEFAULT_PROGRESSIVE_TIERS = [{ upToMonthlySalesKrw: 30_000_000, rateBps: 300 }];

export interface RuleDraft {
  readonly cutoffHour: number;
  readonly baeminBps: number;
  readonly coupangBps: number;
  readonly yogiyoBps: number;
  readonly royaltyType: SettlementRuleSpec["royaltyPolicy"]["type"];
  readonly flatRateBps: number;
  readonly fixedPerOrder: number;
  readonly vatTreatment: SettlementRuleSpec["couponPolicy"]["vatTreatment"];
  readonly roundingMode: SettlementRuleSpec["roundingMode"];
  readonly voucherGrouping: SettlementRuleSpec["voucherGrouping"];
}

const DEFAULT_RULE_DRAFT: RuleDraft = {
  cutoffHour: 4,
  baeminBps: 680,
  coupangBps: 980,
  yogiyoBps: 1250,
  royaltyType: "TIERED_PROGRESSIVE",
  flatRateBps: 300,
  fixedPerOrder: 500,
  vatTreatment: "REDUCE_SUPPLY",
  roundingMode: "HALF_UP",
  voucherGrouping: "PER_ORDER",
};

function readCommissionDraft(commissions: SettlementRuleSpec["platformCommissionBps"]) {
  return {
    baeminBps: commissions.BAEMIN_SIM ?? DEFAULT_RULE_DRAFT.baeminBps,
    coupangBps: commissions.COUPANG_EATS_SIM ?? DEFAULT_RULE_DRAFT.coupangBps,
    yogiyoBps: commissions.YOGIYO_SIM ?? DEFAULT_RULE_DRAFT.yogiyoBps,
  };
}

export function createRuleDraft(latestRule: SettlementRuleSpec | undefined): RuleDraft {
  if (!latestRule) {
    return { ...DEFAULT_RULE_DRAFT };
  }
  const commissions = readCommissionDraft(latestRule.platformCommissionBps);
  return {
    cutoffHour: latestRule.businessDayCutoffHour,
    ...commissions,
    royaltyType: latestRule.royaltyPolicy.type,
    flatRateBps: latestRule.royaltyPolicy.flatRateBps,
    fixedPerOrder: latestRule.royaltyPolicy.fixedFeePerOrderKrw,
    vatTreatment: latestRule.couponPolicy.vatTreatment,
    roundingMode: latestRule.roundingMode,
    voucherGrouping: latestRule.voucherGrouping,
  };
}

function buildCouponPolicy(
  vatTreatment: SettlementRuleSpec["couponPolicy"]["vatTreatment"],
  previousPolicy: SettlementRuleSpec["couponPolicy"] | undefined
): SettlementRuleSpec["couponPolicy"] {
  if (!previousPolicy) {
    return { hqShareBps: 5000, storeShareBps: 5000, platformShareBps: 0, vatTreatment };
  }
  return {
    hqShareBps: previousPolicy.hqShareBps,
    storeShareBps: previousPolicy.storeShareBps,
    platformShareBps: previousPolicy.platformShareBps,
    vatTreatment,
  };
}

function resolveProgressiveConfig(
  previousPolicy: SettlementRuleSpec["royaltyPolicy"] | undefined
) {
  if (!previousPolicy) {
    return { tiers: DEFAULT_PROGRESSIVE_TIERS, topTierRateBps: 400, excludeDeliveryFee: true };
  }
  return {
    tiers: previousPolicy.tiers.length > 0 ? previousPolicy.tiers : DEFAULT_PROGRESSIVE_TIERS,
    topTierRateBps: previousPolicy.topTierRateBps,
    excludeDeliveryFee: previousPolicy.excludeDeliveryFee,
  };
}

function buildRoyaltyPolicy(
  draft: RuleDraft,
  previousPolicy: SettlementRuleSpec["royaltyPolicy"] | undefined
): SettlementRuleSpec["royaltyPolicy"] {
  const progressive = resolveProgressiveConfig(previousPolicy);
  const isProgressive = draft.royaltyType === "TIERED_PROGRESSIVE";
  return {
    type: draft.royaltyType,
    flatRateBps: draft.royaltyType === "FLAT_RATE" ? draft.flatRateBps : 0,
    fixedFeePerOrderKrw: draft.royaltyType === "FIXED_PER_ORDER" ? draft.fixedPerOrder : 0,
    excludeDeliveryFee: progressive.excludeDeliveryFee,
    tiers: isProgressive ? progressive.tiers : [],
    topTierRateBps: isProgressive ? progressive.topTierRateBps : 0,
  };
}

function resolveInheritedRuleFields(latestRule: SettlementRuleSpec | undefined) {
  if (!latestRule) {
    return {
      platformCommissionBps: {},
      includeDeliveryFeeInCommissionBase: false,
      couponPolicy: undefined,
      royaltyPolicy: undefined,
      accounts: KOREAN_STANDARD_ACCOUNTS,
    };
  }
  return latestRule;
}

export function toSettlementRuleSpec(
  draft: RuleDraft,
  latestRule: SettlementRuleSpec | undefined
): SettlementRuleSpec {
  const inherited = resolveInheritedRuleFields(latestRule);
  return {
    businessDayCutoffHour: draft.cutoffHour,
    platformCommissionBps: {
      ...inherited.platformCommissionBps,
      BAEMIN_SIM: draft.baeminBps,
      COUPANG_EATS_SIM: draft.coupangBps,
      YOGIYO_SIM: draft.yogiyoBps,
    },
    includeDeliveryFeeInCommissionBase: inherited.includeDeliveryFeeInCommissionBase,
    couponPolicy: buildCouponPolicy(draft.vatTreatment, inherited.couponPolicy),
    royaltyPolicy: buildRoyaltyPolicy(draft, inherited.royaltyPolicy),
    roundingMode: draft.roundingMode,
    voucherGrouping: draft.voucherGrouping,
    accounts: inherited.accounts,
  };
}
