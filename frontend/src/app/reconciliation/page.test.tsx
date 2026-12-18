// ---
// title: frontend/src/app/reconciliation/page.test.tsx
// description: '3자 차액 대사 화면의 최신 실행 요약·3단계 흐름 순서·이력 표 열/행 순서·실행 권한 분기·4축 실험실 링크 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-17'
// ---
// [왜] 화면은 이력의 첫 행(백엔드 영업일·실행 시각 내림차순)을 최신 결과로 요약하므로, 요약 대상이나 흐름 단계 순서가
//   바뀌면 과거 결과를 현재 결과로 오인하고, 읽기 전용 사용자가 대사를 실행할 수 있으면 권한 경계가 깨진다.
// [동작] 준비: apiClient·useAuth 모의, Date만 2026-12-15(KST) 고정 → 실행: ReconciliationPage render, 실행 클릭 →
//   단언: 요약 제목의 영업일, 1·2·3단계 순서, 머리글·행 순서, 누락 상세값 0 표시, 실행 인자·결과 알림·재조회,
//   권한 비활성화, PIPELINE_IN_FLIGHT 배지 및 /lock-lab 이동 링크.
// [확인] cd frontend && npx vitest run src/app/reconciliation
// [한계] 불일치 원인 분석(어느 주문이 빠졌는지)은 2계층 외부 원천 대사 API 영역이라 여기서는 검증하지 않는다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { authValue, bodyRows, firstCellTexts, headerTexts, makeRecon } from "@/test/fixtures";
import ReconciliationPage from "./page";

const api = vi.hoisted(() => ({
  listReconciliations: vi.fn<typeof apiClient.listReconciliations>(),
  runReconciliation: vi.fn<typeof apiClient.runReconciliation>(),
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
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("summarizes the first (latest) run, lists the three sources in flow order, and links to /lock-lab", async () => {
    render(<ReconciliationPage />);
    expect(await screen.findByText("최근 대사 검증 결과 (2026-12-14)")).toBeTruthy();
    expect(screen.getByText("불일치 감지 (MISMATCHED)")).toBeTruthy();
    const steps = screen.getAllByText(/^[123]\. /).map((el) => el.textContent);
    expect(steps).toEqual(["1. 배달 플랫폼 정규화 주문 순액", "2. 불변 복식부기 원장 순액", "3. 회계 ERP 전송 완료 합계"]);
    expect(screen.getByText(/차액: 1,500원 \(대기 2 · 실패 1 · 보관 0\)/)).toBeTruthy();
    const labLink = screen.getByRole("link", { name: /동시성 · 락 4축 실험실로 이동/ });
    expect(labLink.getAttribute("href")).toBe("/lock-lab");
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
});
