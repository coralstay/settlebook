// ---
// title: frontend/src/app/rules/page.test.tsx
// description: '정산 규칙 화면의 버전 이력 순서·신규 버전 발효 후 재조회·읽기 전용 잠금·분개 미리보기 라인 순서 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-21'
// ---
// [왜] 신규 규칙 버전을 저장하면 즉시 발효 시각(현재)으로 생성되고 이력 맨 위가 ACTIVE로 바뀌어야 하며, 분개 미리보기는
//   서버가 준 라인 번호 순서 그대로 차변·대변을 보여 줘야 한다.
// [동작] 준비: apiClient·useAuth 모의, Date만 고정 → 실행: RulesPage render, 신규 버전 열기·저장, 미리보기 계산 →
//   단언: 버전 순서와 ACTIVE 위치, createRuleVersion 인자(토큰·현재 ISO 시각·직전 규칙 기반 스펙), 재조회 후 새 ACTIVE,
//   읽기 전용 비활성화, 미리보기 표 머리글·라인 순서, 실패 시 오류 알림.
// [확인] cd frontend && npx vitest run src/app/rules
// [한계] 규칙 폼 입력값 검증 세부는 rule-version-create-form.test.tsx가 다룬다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import type { SettlementCalculationResult } from "@/api/types";
import { useAuth } from "@/components/auth-provider";
import { authValue, headerTexts, makeLine, makeRule, makeRuleSpec } from "@/test/fixtures";
import RulesPage from "./page";

const api = vi.hoisted(() => ({
  listRules: vi.fn<typeof apiClient.listRules>(),
  createRuleVersion: vi.fn<typeof apiClient.createRuleVersion>(),
  previewSettlement: vi.fn<typeof apiClient.previewSettlement>(),
}));

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

function versions(): string[] {
  return screen.getAllByText(/^v\d+$/).map((el) => el.textContent);
}

function activeVersion(): string | null | undefined {
  const badges = screen.getAllByText("ACTIVE");
  expect(badges).toHaveLength(1);
  return badges[0]?.previousElementSibling?.textContent;
}

const PREVIEW: SettlementCalculationResult = {
  businessDate: "2026-12-15",
  ruleVersion: 2,
  grossAmountKrw: 32_000,
  deliveryFeeKrw: 3_000,
  platformCouponKrw: 1_000,
  hqCouponKrw: 0,
  storeCouponKrw: 0,
  taxableSupplyKrw: 26_364,
  vatPayableKrw: 2_636,
  exemptSalesKrw: 0,
  platformFeeKrw: 2_176,
  royaltyFeeKrw: 960,
  platformReceivableKrw: 31_000,
  netStoreSettlementKrw: 27_864,
  ledgerDraft: {
    businessDate: "2026-12-15",
    entryType: "ORIGINAL",
    totalDebitKrw: 31_000,
    totalCreditKrw: 31_000,
    description: "미리보기",
    lines: [
      makeLine({ lineNo: 1, entrySide: "DEBIT", accountCode: "1081", accountName: "플랫폼 미수금" }),
      makeLine({ lineNo: 2, entrySide: "CREDIT", accountCode: "4010", accountName: "과세 매출" }),
      makeLine({ lineNo: 3, entrySide: "DEBIT", accountCode: "8310", accountName: "중개수수료" }),
    ],
  },
};

describe("RulesPage", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-15T03:00:00+09:00"));
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    api.listRules.mockResolvedValue([makeRule({ id: "r2", version: 2 }), makeRule({ id: "r1", version: 1 })]);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("renders the first-principles immutable rule versioning and basis-points context guide", async () => {
    render(<RulesPage />);
    await screen.findByText("v2");
    const guide = screen.getByTestId("rules-versioning-guide");
    expect(guide.textContent).toContain("왜 정산 규칙을 불변 버전과 정수 만분율로 관리해야 하는가?");
    expect(guide.textContent).toContain("10,000 bps = 100%");
    expect(guide.textContent).toContain("JSONB");
    expect(guide.textContent).toContain("tenant-rule-version");
  });

  it("creates a new version effective now from the latest rule and moves ACTIVE to it", async () => {
    const latestSpec = makeRuleSpec({ businessDayCutoffHour: 6 });
    api.listRules
      .mockResolvedValueOnce([makeRule({ id: "r2", version: 2, ruleSpec: latestSpec }), makeRule({ id: "r1", version: 1 })])
      .mockResolvedValueOnce([makeRule({ id: "r3", version: 3 }), makeRule({ id: "r2", version: 2 }), makeRule({ id: "r1", version: 1 })]);
    api.createRuleVersion.mockResolvedValue(makeRule({ id: "r3", version: 3 }));
    render(<RulesPage />);
    await screen.findByText("v2");
    expect(versions()).toEqual(["v2", "v1"]);
    expect(activeVersion()).toBe("v2");

    fireEvent.click(screen.getByRole("button", { name: "신규 버전" }));
    fireEvent.click(screen.getByRole("button", { name: "버전 저장 및 발효" }));

    await waitFor(() => expect(api.createRuleVersion).toHaveBeenCalledTimes(1));
    const [token, effectiveFrom, spec] = api.createRuleVersion.mock.calls[0] ?? [];
    expect(token).toBe("access-token");
    expect(effectiveFrom).toBe("2026-12-14T18:00:00.000Z");
    expect(spec?.businessDayCutoffHour).toBe(6);

    await screen.findByText("v3");
    expect(versions()).toEqual(["v3", "v2", "v1"]);
    expect(activeVersion()).toBe("v3");
    expect(auth.notify).toHaveBeenCalledWith("success", "신규 정산 규칙 v3이(가) 즉시 발효되었습니다.");
    expect(screen.queryByRole("button", { name: "버전 저장 및 발효" })).toBeNull();
  });

  it("locks version creation for read-only viewers", async () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ canWrite: false }));
    render(<RulesPage />);
    await screen.findByText("v2");
    const button = screen.getByRole<HTMLButtonElement>("button", { name: "신규 버전" });
    expect(button.disabled).toBe(true);
    fireEvent.click(button);
    expect(screen.queryByRole("button", { name: "버전 저장 및 발효" })).toBeNull();
  });

  it("shows preview journal lines in server line order with debit/credit labels", async () => {
    api.previewSettlement.mockResolvedValue(PREVIEW);
    render(<RulesPage />);
    await screen.findByText("v2");
    fireEvent.click(screen.getByRole("button", { name: "복식부기 분개 미리보기 계산" }));
    await screen.findByText("자동 생성 분개 전표");

    const table = screen.getAllByRole("table").at(-1);
    if (!table) throw new Error("preview table not rendered");
    expect(headerTexts(table)).toEqual(["구분", "계정과목", "금액"]);
    const rows = [...table.querySelectorAll<HTMLTableRowElement>("tbody > tr")];
    expect(rows.map((tr) => tr.cells[0]?.textContent)).toEqual(["차변", "대변", "차변"]);
    expect(rows.map((tr) => tr.cells[1]?.textContent)).toEqual(["1081플랫폼 미수금", "4010과세 매출", "8310중개수수료"]);
    expect(screen.getByText("27,864원")).toBeTruthy();
  });

  it("reports a failed rule list load", async () => {
    api.listRules.mockRejectedValue(new Error("HTTP 500"));
    render(<RulesPage />);
    await waitFor(() => expect(auth.notify).toHaveBeenCalledWith("error", "HTTP 500"));
  });
});
