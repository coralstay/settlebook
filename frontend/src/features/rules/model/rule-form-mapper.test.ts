// ---
// title: frontend/src/features/rules/model/rule-form-mapper.test.ts
// description: '정산 규칙 폼 초기 드래프트 생성과 SettlementRuleSpec 변환 매퍼 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 정산 규칙 버전 생성 시 기존 계정과목·쿠폰 비율 승계와 로열티 유형별 필드 정리가 정확히 동작하는지 보장한다.
// [동작] undefined 입력 기본값 생성, 기존 규칙 승계, FLAT_RATE·FIXED_PER_ORDER·TIERED_PROGRESSIVE 변환을 검증한다.
// [확인] npm --prefix frontend run test -- src/features/rules/model/rule-form-mapper.test.ts
// [한계] 수수료율 상한(bps 범위) 제약은 백엔드 SettlementRuleSpec 밸리데이터가 강제한다.

import { describe, expect, it } from "vitest";
import type { SettlementRuleSpec } from "@/api/client";
import { createRuleDraft, toSettlementRuleSpec } from "./rule-form-mapper";

describe("rule-form-mapper", () => {
  it("returns Korean standard defaults when latestRule is undefined", () => {
    const draft = createRuleDraft(undefined);
    expect(draft.cutoffHour).toBe(4);
    expect(draft.baeminBps).toBe(680);
    expect(draft.royaltyType).toBe("TIERED_PROGRESSIVE");

    const spec = toSettlementRuleSpec(draft, undefined);
    expect(spec.accounts.platformReceivable).toBe("1080");
    expect(spec.couponPolicy.hqShareBps).toBe(5000);
    expect(spec.royaltyPolicy.tiers).toHaveLength(1);
    expect(spec.royaltyPolicy.topTierRateBps).toBe(400);
  });

  it("inherits existing accounts and coupon split while switching royalty mode cleanly", () => {
    const existingRule: SettlementRuleSpec = {
      businessDayCutoffHour: 5,
      platformCommissionBps: {
        BAEMIN_SIM: 700,
        COUPANG_EATS_SIM: 950,
        YOGIYO_SIM: 1200,
        CUSTOM_APP: 500,
      },
      includeDeliveryFeeInCommissionBase: true,
      couponPolicy: {
        hqShareBps: 6000,
        storeShareBps: 4000,
        platformShareBps: 0,
        vatTreatment: "PROMOTION_EXPENSE",
      },
      royaltyPolicy: {
        type: "FLAT_RATE",
        flatRateBps: 350,
        fixedFeePerOrderKrw: 0,
        excludeDeliveryFee: false,
        tiers: [],
        topTierRateBps: 0,
      },
      roundingMode: "FLOOR_KRW",
      voucherGrouping: "DAILY_STORE_BATCH",
      accounts: {
        platformReceivable: "1081",
        taxableSales: "4011",
        exemptSales: "4021",
        vatPayable: "2551",
        deliveryFeePayable: "2531",
        platformCommissionExpense: "8311",
        royaltyExpense: "8321",
        royaltyPayable: "2541",
        hqCouponExpense: "8152",
        storeCouponExpense: "8153",
      },
    };

    const draft = createRuleDraft(existingRule);
    expect(draft.cutoffHour).toBe(5);
    expect(draft.flatRateBps).toBe(350);

    const fixedOrderSpec = toSettlementRuleSpec(
      { ...draft, royaltyType: "FIXED_PER_ORDER", fixedPerOrder: 750 },
      existingRule
    );
    expect(fixedOrderSpec.accounts.platformReceivable).toBe("1081");
    expect(fixedOrderSpec.platformCommissionBps.CUSTOM_APP).toBe(500);
    expect(fixedOrderSpec.couponPolicy.hqShareBps).toBe(6000);
    expect(fixedOrderSpec.royaltyPolicy).toEqual({
      type: "FIXED_PER_ORDER",
      flatRateBps: 0,
      fixedFeePerOrderKrw: 750,
      excludeDeliveryFee: false,
      tiers: [],
      topTierRateBps: 0,
    });
  });
});
