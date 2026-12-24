// ---
// title: frontend/src/features/rules/components/rule-version-create-form.test.tsx
// description: '신규 정산 규칙 폼이 기존 타 플랫폼·정책·0원/0bps 값을 유실 없이 승계하는지 검증하는 컴포넌트 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 규칙 생성 폼이 latestRule의 타 플랫폼 수수료·쿠폰 분담·구간 정책을 덮어쓰거나 0 입력값을 기본값으로 변환하는 회귀를 막아야 한다.
// [동작] 커스텀 플랫폼(YOGIYO_SIM)과 0 bps 정률 로열티가 포함된 latestRule을 주입하고 폼 제출 결과를 단언한다.
// [확인] npm --prefix frontend test 실행으로 검증한다.
// [한계] 실제 백엔드 API 저장과 낙관적 동시성 버전 충돌은 백엔드 통합 테스트에서 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { SettlementRuleSpec } from "@/api/types";
import { RuleVersionCreateForm } from "@/features/rules/components/rule-version-create-form";

describe("RuleVersionCreateForm", () => {
  it("preserves existing platforms, coupon shares, and intentional zero royalty values from latestRule", async () => {
    const latestRule: SettlementRuleSpec = {
      businessDayCutoffHour: 5,
      platformCommissionBps: {
        BAEMIN_SIM: 680,
        COUPANG_EATS_SIM: 980,
        YOGIYO_SIM: 1250,
      },
      includeDeliveryFeeInCommissionBase: true,
      couponPolicy: {
        hqShareBps: 4000,
        storeShareBps: 4000,
        platformShareBps: 2000,
        vatTreatment: "PROMOTION_EXPENSE",
      },
      royaltyPolicy: {
        type: "FLAT_RATE",
        flatRateBps: 0,
        fixedFeePerOrderKrw: 0,
        excludeDeliveryFee: false,
        tiers: [{ upToMonthlySalesKrw: 50_000_000, rateBps: 250 }],
        topTierRateBps: 350,
      },
      roundingMode: "FLOOR_KRW",
      voucherGrouping: "DAILY_STORE_BATCH",
      accounts: {
        platformReceivable: "1081",
        taxableSales: "4010",
        exemptSales: "4020",
        vatPayable: "2550",
        deliveryFeePayable: "2510",
        platformCommissionExpense: "8310",
        royaltyExpense: "8320",
        royaltyPayable: "2520",
        hqCouponExpense: "8331",
        storeCouponExpense: "8332",
      },
    };

    const onSubmit = vi.fn().mockResolvedValue(undefined);
    render(
      <RuleVersionCreateForm
        latestRule={latestRule}
        submitting={false}
        onSubmit={onSubmit}
        onCancel={vi.fn()}
      />
    );

    fireEvent.click(screen.getByRole("button", { name: "버전 저장 및 발효" }));

    await waitFor(() => expect(onSubmit).toHaveBeenCalledTimes(1));
    const submitted = onSubmit.mock.calls[0]?.[0] as SettlementRuleSpec;
    expect(submitted.platformCommissionBps.YOGIYO_SIM).toBe(1250);
    expect(submitted.includeDeliveryFeeInCommissionBase).toBe(true);
    expect(submitted.couponPolicy).toEqual(latestRule.couponPolicy);
    expect(submitted.royaltyPolicy.flatRateBps).toBe(0);
    expect(submitted.royaltyPolicy.excludeDeliveryFee).toBe(false);
    expect(submitted.voucherGrouping).toBe("DAILY_STORE_BATCH");
    expect(submitted.accounts.platformReceivable).toBe("1081");
  });

  it("allows editing YOGIYO_SIM commission bps and switching voucherGrouping to DAILY_STORE_BATCH", async () => {
    const onSubmit = vi.fn().mockResolvedValue(undefined);
    render(
      <RuleVersionCreateForm
        submitting={false}
        onSubmit={onSubmit}
        onCancel={vi.fn()}
      />
    );

    fireEvent.change(screen.getByLabelText(/요기요/), { target: { value: "1300" } });
    fireEvent.change(screen.getByLabelText(/전표 묶음 전략/), { target: { value: "DAILY_STORE_BATCH" } });
    fireEvent.click(screen.getByRole("button", { name: "버전 저장 및 발효" }));

    await waitFor(() => expect(onSubmit).toHaveBeenCalledTimes(1));
    const submitted = onSubmit.mock.calls[0]?.[0] as SettlementRuleSpec;
    expect(submitted.platformCommissionBps.YOGIYO_SIM).toBe(1300);
    expect(submitted.voucherGrouping).toBe("DAILY_STORE_BATCH");
  });
});
