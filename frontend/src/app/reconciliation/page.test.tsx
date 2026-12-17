// ---
// title: frontend/src/app/reconciliation/page.test.tsx
// description: '3자 차액 대사 화면의 최신 실행 요약·3단계 흐름 순서·이력 표 열/행 순서·실행 권한 분기 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-17'
// ---
// [왜] 화면은 이력의 첫 행(백엔드 영업일·실행 시각 내림차순)을 최신 결과로 요약하므로, 요약 대상이나 흐름 단계 순서가
//   바뀌면 과거 결과를 현재 결과로 오인하고, 읽기 전용 사용자가 대사를 실행할 수 있으면 권한 경계가 깨진다.
// [동작] 준비: apiClient·useAuth 모의, Date만 2026-12-15(KST) 고정 → 실행: ReconciliationPage render, 실행 클릭 →
//   단언: 요약 제목의 영업일, 1·2·3단계 순서, 머리글·행 순서, 누락 상세값 0 표시, 실행 인자·결과 알림·재조회, 권한 비활성화.
// [확인] cd frontend && npx vitest run src/app/reconciliation
// [한계] 불일치 원인 분석(어느 주문이 빠졌는지)은 화면 범위 밖이라 검증하지 않는다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { authValue, bodyRows, firstCellTexts, headerTexts, makeRecon } from "@/test/fixtures";
import { makeExperimentExecution, makeExperimentReport } from "@/test/builders";
import ReconciliationPage from "./page";

const api = vi.hoisted(() => ({
  listReconciliations: vi.fn<typeof apiClient.listReconciliations>(),
  runReconciliation: vi.fn<typeof apiClient.runReconciliation>(),
  getExperimentReport: vi.fn<typeof apiClient.getExperimentReport>(),
  runExperiment: vi.fn<typeof apiClient.runExperiment>(),
  listExperimentRuns: vi.fn<typeof apiClient.listExperimentRuns>(),
  streamExperimentRun: vi.fn<typeof apiClient.streamExperimentRun>(),
}));

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

const listRuns = api.listReconciliations;

const RUNS = [
  makeRecon({ id: "r3", businessDate: "2026-12-14", status: "MISMATCHED", discrepancyKrw: 1_500, details: { pendingVoucherCount: 2, failedVoucherCount: 1, ledgerOriginalKrw: 101_500, ledgerReversalKrw: 0 } }),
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
    api.getExperimentReport.mockResolvedValue(makeExperimentReport());
    api.runExperiment.mockResolvedValue(makeExperimentExecution());
    api.listExperimentRuns.mockResolvedValue({
      items: [
        {
          seq: 7,
          runId: "seed-r4-7",
          scenario: "R4",
          engine: "IN_PROCESS_JVM",
          cliCommandId: "",
          allPassed: true,
          totalDurationMs: 225,
          executedAtIso: "2026-12-17T08:00:07Z",
          summary: "[정본 실측] GET 선조회 1회, 총 POST 1회",
          logLines: ["GET 1회"],
          measuredMetrics: { totalErpPostCalls: "1" },
          reproCommand: "make experiment SCENARIO=R4",
        },
        {
          seq: 2,
          runId: "seed-c2-2",
          scenario: "C2",
          engine: "IN_PROCESS_JVM",
          cliCommandId: "",
          allPassed: true,
          totalDurationMs: 150,
          executedAtIso: "2026-12-17T08:00:02Z",
          summary: "[정본 실측] 외부 POST 1회, 회로 차단기 CLOSED 유지",
          logLines: ["POST 1회"],
          measuredMetrics: { erpPostCallsOnSuccess: "1" },
          reproCommand: "make experiment SCENARIO=C2",
        },
      ],
      hasNext: true,
      nextCursorSeq: 2,
      totalCount: 7,
    });
    api.streamExperimentRun.mockImplementation((_token, req, onEvent) => {
      onEvent({
        runId: "jvm-live-1",
        sequence: 1,
        kind: "RUN_STARTED",
        scenarioId: req.scenario ?? "C2",
        message: "[gRPC · JVM] 실행 시작",
        timestampIso: "2026-12-17T08:10:00Z",
        passed: false,
        durationMs: 0,
        measuredMetrics: {},
        assertions: [],
        reproCommand: "make experiment SCENARIO=C2",
      });
      if (req.engine === "IN_PROCESS_JVM") {
        onEvent({
          runId: "jvm-live-1",
          sequence: 2,
          kind: "SCENARIO_COMPLETED",
          scenarioId: req.scenario === "ALL" ? "C2" : (req.scenario ?? "C2"),
          message: "단일 비행 병합 통과",
          timestampIso: "2026-12-17T08:10:01Z",
          passed: true,
          durationMs: 145,
          measuredMetrics: { erpPostCallsOnSuccess: "1", circuitBreakerStateAfterSingleVoucher: "CLOSED" },
          assertions: ["외부 POST 1회"],
          reproCommand: "make experiment SCENARIO=C2",
        });
      }
      onEvent({
        runId: "jvm-live-1",
        sequence: 3,
        kind: "RUN_COMPLETED",
        scenarioId: req.scenario ?? "C2",
        message: "[gRPC · JVM] 실행 완료",
        timestampIso: "2026-12-17T08:10:01Z",
        passed: true,
        durationMs: 145,
        measuredMetrics: { erpPostCallsOnSuccess: "1" },
        assertions: [],
        reproCommand: "make experiment SCENARIO=C2",
      });
      return Promise.resolve();
    });
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("summarizes the first (latest) run and lists the three sources in flow order", async () => {
    render(<ReconciliationPage />);
    expect(await screen.findByText("최근 대사 검증 결과 (2026-12-14)")).toBeTruthy();
    expect(screen.getByText("불일치 감지 (MISMATCHED)")).toBeTruthy();
    const steps = screen.getAllByText(/^[123]\. /).map((el) => el.textContent);
    expect(steps).toEqual(["1. 배달 플랫폼 정규화 주문 순액", "2. 불변 복식부기 원장 순액", "3. 회계 ERP 전송 완료 합계"]);
    expect(screen.getByText(/차액: 1,500원 \(대기 2 · 실패 1 · 보관 0\)/)).toBeTruthy();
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

  it("switches to the concurrency experiment tab, filters by sticky metric header, streams gRPC JVM run, and loads keyset history", async () => {
    render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");

    fireEvent.click(screen.getByRole("tab", { name: /동시성 문제 실험해보기/ }));
    expect(await screen.findByText("동시성 · 3자 대사 실측 리포트 및 라이브 실험 재현")).toBeTruthy();
    expect(screen.getByTestId("sticky-metrics-header")).toBeTruthy();
    expect(screen.getByTestId("tradeoff-4axis-matrix")).toBeTruthy();
    expect(screen.getByTestId("axis-tile-CONSISTENCY")).toBeTruthy();
    expect(screen.getByTestId("axis-tile-THROUGHPUT")).toBeTruthy();
    expect(screen.getByTestId("axis-tile-LATENCY")).toBeTruthy();
    expect(screen.getByTestId("axis-tile-SIMPLICITY")).toBeTruthy();
    expect(screen.getByText(/단일 자바 가상 머신 프로세스 메모리 경계/)).toBeTruthy();
    expect(screen.getByTestId("experiment-card-C2")).toBeTruthy();
    expect(screen.getByTestId("experiment-card-R1")).toBeTruthy();

    // Filter by sticky 4-axis Throughput tile -> keeps C1, C2 & R4, hides R1
    fireEvent.click(screen.getByTestId("axis-tile-THROUGHPUT"));
    expect(screen.getByTestId("experiment-card-C2")).toBeTruthy();
    expect(screen.getByTestId("experiment-card-R4")).toBeTruthy();
    expect(screen.queryByTestId("experiment-card-R1")).toBeNull();

    // Stream live C2 via gRPC bridge
    fireEvent.click(screen.getByRole("button", { name: "C2 실행" }));
    await waitFor(() =>
      expect(api.streamExperimentRun).toHaveBeenCalledWith(
        "access-token",
        { engine: "IN_PROCESS_JVM", scenario: "C2" },
        expect.any(Function),
        expect.any(AbortSignal)
      )
    );
    expect(await screen.findByTestId("experiment-result-C2")).toBeTruthy();
    expect(screen.getByTestId("grpc-stream-console").textContent).toContain("RUN_COMPLETED");
    expect(auth.notify).toHaveBeenCalledWith("success", "C2 실행 완료 (PASS · 145ms)");

    // Load next keyset cursor page via button (infinite scroll fallback)
    api.listExperimentRuns.mockResolvedValueOnce({
      items: [
        {
          seq: 1,
          runId: "seed-c1-1",
          scenario: "C1",
          engine: "IN_PROCESS_JVM",
          cliCommandId: "",
          allPassed: true,
          totalDurationMs: 135,
          executedAtIso: "2026-12-17T08:00:01Z",
          summary: "[정본 실측] C1",
          logLines: [],
          measuredMetrics: {},
          reproCommand: "make experiment SCENARIO=C1",
        },
      ],
      hasNext: false,
      nextCursorSeq: 0,
      totalCount: 7,
    });
    fireEvent.click(screen.getByRole("button", { name: /이전 이력 더 불러오기/ }));
    await waitFor(() =>
      expect(api.listExperimentRuns).toHaveBeenCalledWith("access-token", {
        cursorSeq: 2,
        limit: 3,
        engine: "ALL",
      })
    );
  });

  it("allows read-only viewers to read the experiment report and history while disabling live gRPC execution buttons", async () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ canWrite: false }));
    render(<ReconciliationPage />);
    await screen.findByText("최근 대사 검증 결과 (2026-12-14)");

    fireEvent.click(screen.getByRole("tab", { name: /동시성 문제 실험해보기/ }));
    expect(await screen.findByText("동시성 · 3자 대사 실측 리포트 및 라이브 실험 재현")).toBeTruthy();
    expect(screen.getByRole<HTMLButtonElement>("button", { name: /전체 7개 실험 실행/ }).disabled).toBe(true);
    expect(screen.getByRole<HTMLButtonElement>("button", { name: /C2 실행/ }).disabled).toBe(true);
  });

  it("supports whitelisted CLI stream, engine/category filters, command copy, report refresh, and PIPELINE_IN_FLIGHT badge", async () => {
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

    fireEvent.click(screen.getByRole("tab", { name: /동시성 문제 실험해보기/ }));
    await screen.findByTestId("sticky-metrics-header");

    // Category filter & engine filter
    fireEvent.click(screen.getByRole("button", { name: "3자 대사 사각지대 (R1~R4)" }));
    expect(screen.getByTestId("experiment-card-R1")).toBeTruthy();
    expect(screen.queryByTestId("experiment-card-C2")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "전체 (7)" }));

    fireEvent.click(screen.getByRole("button", { name: "CLI 실행" }));
    await waitFor(() =>
      expect(api.listExperimentRuns).toHaveBeenCalledWith("access-token", {
        cursorSeq: 0,
        limit: 3,
        engine: "LOCAL_CLI_COMMAND",
      })
    );

    // Switch to whitelisted CLI mode and stream CLI_EXP_COMPARE
    fireEvent.click(screen.getByRole("button", { name: /로컬 화이트리스트 CLI/ }));
    fireEvent.change(screen.getByLabelText("화이트리스트 CLI 명령 선택"), {
      target: { value: "CLI_EXP_COMPARE" },
    });
    fireEvent.click(screen.getByRole("button", { name: "화이트리스트 CLI 스트림 실행" }));
    await waitFor(() =>
      expect(api.streamExperimentRun).toHaveBeenCalledWith(
        "access-token",
        { engine: "LOCAL_CLI_COMMAND", scenario: "ALL", cliCommandId: "CLI_EXP_COMPARE" },
        expect.any(Function),
        expect.any(AbortSignal)
      )
    );

    // Copy command & refresh report
    const copyButtons = screen.getAllByRole("button", { name: "복사" });
    if (copyButtons[0]) fireEvent.click(copyButtons[0]);
    fireEvent.click(screen.getByRole("button", { name: "리포트 갱신" }));
    await waitFor(() => expect(api.getExperimentReport).toHaveBeenCalledTimes(2));
  });
});
