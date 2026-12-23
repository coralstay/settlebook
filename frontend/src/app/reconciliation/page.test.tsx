// ---
// title: frontend/src/app/reconciliation/page.test.tsx
// description: '3자 차액 대사 화면의 최신 실행 요약·3단계 흐름 순서·이력 표 열/행 순서·실행 권한 분기·4축 실험실 링크 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-23'
// ---
// [왜] 화면은 1계층 대사 이력 첫 행 요약·흐름 순서·권한 경계뿐 아니라 2계층 외부 정본 대사 실행·감사 이력과
//   회계 기간 마감 잠금·단독 운영자 수동 보정 전표(ADJUSTMENT) 발행 탭도 계약대로 동작해야 한다.
// [동작] 준비: apiClient·useAuth 모의, Date만 2026-12-15(KST) 고정 → 실행: ReconciliationPage render 및 3개 탭 전환·실행 →
//   단언: 1계층 요약·이력·권한·PIPELINE_IN_FLIGHT 배지, 2계층 외부 대사 실행 및 차집합 이력, 회계 기간 마감·수동 보정 호출 검증.
// [확인] cd frontend && npx vitest run src/app/reconciliation
// [한계] 실제 DB 불변 트리거 및 행 수준 보안 격리는 백엔드 AccountingPeriodAndExternalReconIntegrationTest가 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import {
  makeAccountingPeriodEvent,
  makeAccountingPeriodStatus,
  makeExternalGroundTruthReport,
  makeExternalReconciliationDiff,
  makeManualAdjustmentResult,
  makeStore,
} from "@/test/builders";
import { authValue, bodyRows, firstCellTexts, headerTexts, makeRecon } from "@/test/fixtures";
import ReconciliationPage from "./page";

const api = vi.hoisted(() => ({
  listReconciliations: vi.fn<typeof apiClient.listReconciliations>(),
  runReconciliation: vi.fn<typeof apiClient.runReconciliation>(),
  listExternalReconciliations: vi.fn<typeof apiClient.listExternalReconciliations>(),
  verifyExternalReconciliation: vi.fn<typeof apiClient.verifyExternalReconciliation>(),
  getAccountingPeriods: vi.fn<typeof apiClient.getAccountingPeriods>(),
  closeAccountingPeriod: vi.fn<typeof apiClient.closeAccountingPeriod>(),
  reopenAccountingPeriod: vi.fn<typeof apiClient.reopenAccountingPeriod>(),
  createManualAdjustment: vi.fn<typeof apiClient.createManualAdjustment>(),
  listStores: vi.fn<typeof apiClient.listStores>(),
}));

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

const listRuns = api.listReconciliations;

const RUNS = [
  makeRecon({
    id: "r3",
    businessDate: "2026-12-14",
    status: "MISMATCHED",
    discrepancyKrw: 1_500,
    details: { pendingVoucherCount: 2, failedVoucherCount: 1, ledgerOriginalKrw: 101_500, ledgerReversalKrw: 0 },
  }),
  makeRecon({ id: "r2", businessDate: "2026-12-13" }),
  makeRecon({ id: "r1", businessDate: "2026-12-12" }),
];

describe("ReconciliationPage", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-15T03:00:00+09:00"));
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    listRuns.mockResolvedValue(RUNS);
    api.listExternalReconciliations.mockResolvedValue([makeExternalReconciliationDiff()]);
    api.verifyExternalReconciliation.mockResolvedValue(makeExternalGroundTruthReport());
    api.getAccountingPeriods.mockResolvedValue(makeAccountingPeriodStatus());
    api.closeAccountingPeriod.mockResolvedValue(makeAccountingPeriodEvent());
    api.reopenAccountingPeriod.mockResolvedValue(makeAccountingPeriodEvent({ action: "REOPENED", closedThroughDate: null }));
    api.createManualAdjustment.mockResolvedValue(makeManualAdjustmentResult());
    api.listStores.mockResolvedValue([makeStore()]);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("renders the first-principles two-tier reconciliation and period-close context guide", async () => {
    render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");
    const guide = screen.getByTestId("reconciliation-three-way-guide");
    expect(guide.textContent).toContain("왜 2단계 3자 차액 대사와 회계 기간 마감이 함께 필요한가?");
    expect(guide.textContent).toContain("REPEATABLE READ");
    expect(guide.textContent).toContain("pg_try_advisory_xact_lock");
    expect(guide.textContent).toContain("1인 운영자 즉시 승인");
  });

  it("summarizes the first (latest) run, lists the three sources in flow order, and links to /labs/concurrency", async () => {
    render(<ReconciliationPage />);
    expect(await screen.findByText("최근 대사 검증 결과 (2026-12-14)")).toBeTruthy();
    expect(screen.getByText("불일치 감지 (MISMATCHED)")).toBeTruthy();
    const steps = screen.getAllByText(/^[123]\. /).map((el) => el.textContent);
    expect(steps).toEqual(["1. 배달 플랫폼 정규화 주문 순액", "2. 불변 복식부기 원장 순액", "3. 회계 ERP 전송 완료 합계"]);
    expect(screen.getByText(/차액: 1,500원 \(대기 2 · 실패 1 · 보관 0\)/)).toBeTruthy();
    const labLink = screen.getByRole("link", { name: /동시성 제어 4축 실험실로 이동/ });
    expect(labLink.getAttribute("href")).toBe("/labs/concurrency");
  });

  it("keeps history columns and the API newest-first row order, filling missing counts with 0", async () => {
    render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");
    const table = screen.getByRole("table");
    expect(headerTexts(table)).toEqual([
      "기준 영업일",
      "판정",
      "배달 플랫폼 순액",
      "복식부기 원장",
      "회계 ERP 전송",
      "차액",
      "대기/실패/보관",
      "실행 시각",
    ]);
    expect(firstCellTexts(table)).toEqual(["2026-12-14", "2026-12-13", "2026-12-12"]);
    expect(bodyRows(table)[0]?.cells[6]?.textContent.replace(/\s+/g, " ").trim()).toBe("2 / 1 / 0");
  });

  it("runs reconciliation for the selected business date, reports the verdict and reloads history", async () => {
    api.runReconciliation.mockResolvedValue(makeRecon({ businessDate: "2026-12-15", status: "MATCHED" }));
    const { container } = render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");
    const dateInput = container.querySelector<HTMLInputElement>('input[type="date"]');
    expect(dateInput?.value).toBe("2026-12-15");

    fireEvent.click(screen.getByRole("button", { name: /3자 차액 대사 실행/ }));
    await waitFor(() => expect(api.runReconciliation).toHaveBeenCalledWith("access-token", "2026-12-15"));
    await waitFor(() => expect(listRuns).toHaveBeenCalledTimes(2));
    expect(auth.notify).toHaveBeenCalledWith("success", "2026-12-15 3자 대사 결과: MATCHED (차액 0원)");
  });

  it("disables the run button for read-only viewers", async () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ canWrite: false }));
    render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");
    const runButton = screen.getByRole("button", { name: /3자 차액 대사 실행/ });
    expect((runButton as HTMLButtonElement).disabled).toBe(true);
  });

  it("shows the empty history guidance without a summary", async () => {
    listRuns.mockResolvedValue([]);
    render(<ReconciliationPage />);
    expect(await screen.findByText(/실행된 대사 이력이 없습니다/)).toBeTruthy();
    expect(screen.queryByText(/최근 대사 검증 결과/)).toBeNull();
  });

  it("renders PIPELINE_IN_FLIGHT non-alertable grace badge for active pending dispatches", async () => {
    listRuns.mockResolvedValue([
      makeRecon({
        id: "r-inflight",
        businessDate: "2026-12-17",
        status: "MISMATCHED",
        discrepancyKrw: 22_000,
        details: {
          pendingVoucherCount: 1,
          failedVoucherCount: 0,
          deadLetterVoucherCount: 0,
          reasonCode: "PIPELINE_IN_FLIGHT",
          alertable: false,
        },
      }),
    ]);

    render(<ReconciliationPage />);
    expect(await screen.findByText(/PIPELINE_IN_FLIGHT · 경보 억제/)).toBeTruthy();
  });

  it("switches to Tier-2 external ground-truth tab, runs verification, and displays persisted history", async () => {
    render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");

    fireEvent.click(screen.getByRole("button", { name: /2계층 외부 정본 대사/ }));
    expect(await screen.findByText(/2계층 외부 차집합 영속 감사 이력/)).toBeTruthy();
    expect(api.listExternalReconciliations).toHaveBeenCalledWith("access-token");

    fireEvent.click(screen.getByRole("button", { name: /2계층 외부 정본 대사 실행/ }));
    await waitFor(() =>
      expect(api.verifyExternalReconciliation).toHaveBeenCalledWith("access-token", "2026-12-15", [])
    );
    expect(await screen.findByText(/방금 실행한 2계층 대사 결과/)).toBeTruthy();
  });

  it("switches to accounting period tab, closes period, and submits solo-admin manual adjustment", async () => {
    render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");

    fireEvent.click(screen.getByRole("button", { name: /회계 기간 마감 · 수동 보정/ }));
    expect(await screen.findByText(/SOLO_SELF_APPROVED/)).toBeTruthy();
    expect(api.getAccountingPeriods).toHaveBeenCalledWith("access-token");
    expect(api.listStores).toHaveBeenCalledWith("access-token");

    fireEvent.change(screen.getByLabelText("마감 사유 (필수)"), { target: { value: "12월 마감 확정" } });
    fireEvent.click(screen.getByRole("button", { name: /회계 기간 마감 잠금/ }));
    await waitFor(() =>
      expect(api.closeAccountingPeriod).toHaveBeenCalledWith("access-token", "2026-12-15", "12월 마감 확정")
    );

    fireEvent.change(screen.getByLabelText(/보정 사유/), { target: { value: "프로모션 차액 정정" } });
    fireEvent.click(screen.getByRole("button", { name: /수동 보정 전표 발행/ }));
    await waitFor(() => expect(api.createManualAdjustment).toHaveBeenCalledTimes(1));

    // Reopen period & validation error branches
    fireEvent.click(screen.getByRole("button", { name: /마감 잠금 전체 해제/ }));
    expect(auth.notify).toHaveBeenCalledWith("error", expect.stringContaining("해제 사유"));
    fireEvent.change(screen.getByLabelText(/해제 사유/), { target: { value: "오류 수정" } });
    fireEvent.click(screen.getByRole("button", { name: /마감 잠금 전체 해제/ }));
    await waitFor(() => expect(api.reopenAccountingPeriod).toHaveBeenCalledTimes(1));
  });

  it("handles external reconciliation JSON validation errors, sample preset, and MISMATCHED diff cards", async () => {
    render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");
    fireEvent.click(screen.getByRole("button", { name: /2계층 외부 정본 대사/ }));
    await screen.findByText(/2계층 외부 차집합 영속 감사 이력/);

    const textarea = screen.getByLabelText(/외부 배달 플랫폼 정산서/);
    fireEvent.change(textarea, { target: { value: "{bad" } });
    fireEvent.click(screen.getByRole("button", { name: /2계층 외부 정본 대사 실행/ }));
    expect(auth.notify).toHaveBeenCalledWith("error", expect.stringContaining("JSON 형식"));

    fireEvent.change(textarea, { target: { value: "{}" } });
    fireEvent.click(screen.getByRole("button", { name: /2계층 외부 정본 대사 실행/ }));
    expect(auth.notify).toHaveBeenCalledWith("error", expect.stringContaining("JSON 배열"));

    fireEvent.click(screen.getByRole("button", { name: /샘플 정산서 채우기/ }));
    api.verifyExternalReconciliation.mockResolvedValueOnce(
      makeExternalGroundTruthReport({
        status: "MISMATCHED",
        alertable: true,
        reasonCodes: ["EXTERNAL_PLATFORM_DRIFT"],
        missingInSettlebookOrders: ["BAEMIN_SIM:ORD-1", "BAEMIN_SIM:ORD-2", "BAEMIN_SIM:ORD-3", "BAEMIN_SIM:ORD-4"],
      })
    );
    fireEvent.click(screen.getByRole("button", { name: /2계층 외부 정본 대사 실행/ }));
    expect(await screen.findByText(/외 1건/)).toBeTruthy();
  });
});
