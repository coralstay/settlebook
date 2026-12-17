// ---
// title: frontend/src/components/reconciliation/concurrency-experiment-lab.tsx
// description: '트레이드오프 4축(일관성·처리량·지연 시간·단순성) 고정 헤더, 4축 비교표, gRPC 실시간 실행, 키셋 무한 스크롤을 제공하는 실험실 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 3자 차액 대사 옆 탭에서 트레이드오프 4축(일관성·처리량·지연 시간·단순성)을 상단에 어태치(sticky)한 채
//   각 락·격리 전략이 무엇을 얻고 무엇을 내주는지 한눈에 비교하고, gRPC+Protocol Buffers 서버 스트리밍과
//   IntersectionObserver 키셋 무한 스크롤로 실험 이력을 추적해야 한다.
// [동작] ① GET /api/v1/experiments/report로 정본 Before/After 리포트 로드, ② sticky 4축 트레이드오프 바 클릭으로
//   시나리오와 무한 스크롤 이력을 동시 필터링, ③ 4축 비교 요약표와 카드별 얻는 축(↑)·내주는 축(↓) 표시,
//   ④ POST /api/grpc/experiments/stream 및 GET /api/grpc/experiments/runs로 실시간 실행·키셋 무한 스크롤 처리.
// [확인] src/app/reconciliation/page.test.tsx(Vitest) 및 e2e/dp-exhaustive-paths.spec.ts(Playwright 4축 고정 헤더·필터·스트림·무한 스크롤)로 검증한다.
// [한계] 로컬 화이트리스트 CLI 엔진의 Gradle 시나리오는 로컬 Docker(Testcontainers) 기동 환경에서만 성공한다.

"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  Copy,
  Cpu,
  FlaskConical,
  Gauge,
  History,
  Lock,
  Play,
  RefreshCw,
  ShieldAlert,
  Square,
  Terminal,
  XCircle,
} from "lucide-react";
import {
  apiClient,
  type ExperimentCliCommandId,
  type ExperimentExecutionEngine,
  type ExperimentReportView,
  type ExperimentRunRecord,
  type ExperimentScenarioId,
  type ExperimentStreamEvent,
  type ScenarioExecutionResultView,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import {
  AXIS_LABELS,
  buildAxisSummaryTiles,
  buildFourAxisMatrixRows,
  SCENARIO_TRADEOFF_PROFILES,
  scenarioMatchesAxis,
  type TradeoffAxisId,
  WHITELISTED_CLI_OPTIONS,
} from "@/components/reconciliation/concurrency-metrics";
import { cn, formatKstDateTime } from "@/lib/format";

type CategoryFilter = "ALL" | "CONCURRENCY" | "RECONCILIATION";
type EngineFilter = "ALL" | ExperimentExecutionEngine;

const HISTORY_PAGE_SIZE = 3;

export function ConcurrencyExperimentLab() {
  const { session, canWrite, hasFeature, notify } = useAuth();
  const [report, setReport] = useState<ExperimentReportView | null>(null);
  const [loadingReport, setLoadingReport] = useState(false);

  // Filters: Sticky 4-axis trade-off header + category + history engine
  const [axisFilter, setAxisFilter] = useState<TradeoffAxisId>("ALL");
  const [categoryFilter, setCategoryFilter] = useState<CategoryFilter>("ALL");
  const [engineFilter, setEngineFilter] = useState<EngineFilter>("ALL");

  // Dual execution engine (gRPC + Protocol Buffers stream)
  const [selectedEngine, setSelectedEngine] = useState<ExperimentExecutionEngine>("IN_PROCESS_JVM");
  const [selectedCliId, setSelectedCliId] = useState<ExperimentCliCommandId>("CLI_EXP_REPORT_CHECK");
  const [runningTarget, setRunningTarget] = useState<string | null>(null);
  const [streamEvents, setStreamEvents] = useState<ExperimentStreamEvent[]>([]);
  const [activeRunId, setActiveRunId] = useState<string | null>(null);
  const [resultsById, setResultsById] = useState<Record<string, ScenarioExecutionResultView>>({});

  // Keyset cursor infinite scroll state
  const [historyItems, setHistoryItems] = useState<ExperimentRunRecord[]>([]);
  const [historyHasNext, setHistoryHasNext] = useState(false);
  const [historyCursorSeq, setHistoryCursorSeq] = useState(0);
  const [historyTotalCount, setHistoryTotalCount] = useState(0);
  const [loadingHistory, setLoadingHistory] = useState(false);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const streamAbortRef = useRef<AbortController | null>(null);
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const loadingHistoryRef = useRef(false);
  const userId = session?.userId ?? null;
  const canExecuteLab = canWrite && hasFeature("chaos_simulator");

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  useEffect(() => {
    return () => {
      streamAbortRef.current?.abort();
    };
  }, []);

  const loadReport = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token) return;
    setLoadingReport(true);
    try {
      setReport(await apiClient.getExperimentReport(token));
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "실험 리포트 조회에 실패했습니다.");
    } finally {
      setLoadingReport(false);
    }
  }, [notify]);

  const loadHistoryPage = useCallback(
    async (cursorSeq: number, replace: boolean, engine: EngineFilter) => {
      const token = accessTokenRef.current;
      if (!token || loadingHistoryRef.current) return;
      loadingHistoryRef.current = true;
      setLoadingHistory(true);
      try {
        const page = await apiClient.listExperimentRuns(token, {
          cursorSeq,
          limit: HISTORY_PAGE_SIZE,
          engine,
        });
        setHistoryHasNext(page.hasNext);
        setHistoryCursorSeq(page.nextCursorSeq);
        setHistoryTotalCount(page.totalCount);
        setHistoryItems((prev) => {
          if (replace) return page.items;
          const existingSeqs = new Set(prev.map((item) => item.seq));
          const fresh = page.items.filter((item) => !existingSeqs.has(item.seq));
          return [...prev, ...fresh];
        });
      } catch (err) {
        notify("error", err instanceof Error ? err.message : "실행 이력(gRPC 키셋 커서) 조회에 실패했습니다.");
      } finally {
        loadingHistoryRef.current = false;
        setLoadingHistory(false);
      }
    },
    [notify]
  );

  // Initial load: report + first keyset page
  useEffect(() => {
    if (!userId) return;
    const token = accessTokenRef.current;
    if (!token) return;
    const controller = new AbortController();
    void apiClient
      .getExperimentReport(token, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) setReport(data);
      })
      .catch((err: unknown) => {
        if (!controller.signal.aborted) {
          notify("error", err instanceof Error ? err.message : "실험 리포트 조회에 실패했습니다.");
        }
      });
    return () => {
      controller.abort();
    };
  }, [userId, notify]);

  // Reload infinite-scroll history from cursor 0 when user or engineFilter changes
  useEffect(() => {
    if (!userId) return;
    void loadHistoryPage(0, true, engineFilter);
  }, [userId, engineFilter, loadHistoryPage]);

  // IntersectionObserver infinite scroll trigger on bottom sentinel
  useEffect(() => {
    const node = sentinelRef.current;
    if (!node || !historyHasNext || typeof IntersectionObserver === "undefined") {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting) && !loadingHistoryRef.current) {
          void loadHistoryPage(historyCursorSeq, false, engineFilter);
        }
      },
      { rootMargin: "120px" }
    );
    observer.observe(node);
    return () => {
      observer.disconnect();
    };
  }, [historyHasNext, historyCursorSeq, engineFilter, loadHistoryPage]);

  async function runViaGrpcStream(params: {
    label: string;
    engine: ExperimentExecutionEngine;
    scenario?: ExperimentScenarioId;
    cliCommandId?: ExperimentCliCommandId;
  }) {
    if (!session || !canExecuteLab || runningTarget !== null) return;
    streamAbortRef.current?.abort();
    const controller = new AbortController();
    streamAbortRef.current = controller;

    setRunningTarget(params.label);
    setStreamEvents([]);
    setActiveRunId(null);

    const terminalBox: { current: ExperimentStreamEvent | null } = { current: null };
    try {
      await apiClient.streamExperimentRun(
        session.accessToken,
        {
          engine: params.engine,
          scenario: params.scenario ?? "ALL",
          ...(params.cliCommandId ? { cliCommandId: params.cliCommandId } : {}),
        },
        (event) => {
          setActiveRunId(event.runId);
          setStreamEvents((prev) => [...prev.slice(-119), event]);
          if (event.kind === "SCENARIO_COMPLETED" && event.scenarioId) {
            const scenarioId = event.scenarioId as ScenarioExecutionResultView["id"];
            const category = scenarioId.startsWith("C") ? "CONCURRENCY" : "RECONCILIATION";
            setResultsById((prev) => ({
              ...prev,
              [scenarioId]: {
                id: scenarioId,
                category,
                title: report?.scenarios.find((s) => s.id === scenarioId)?.title ?? scenarioId,
                passed: event.passed,
                durationMs: event.durationMs,
                summary: event.message,
                reproCommand: event.reproCommand,
                measuredMetrics: event.measuredMetrics,
                assertions: event.assertions,
              },
            }));
          }
          if (event.kind === "RUN_COMPLETED" || event.kind === "RUN_FAILED") {
            terminalBox.current = event;
          }
        },
        controller.signal
      );

      if (terminalBox.current) {
        const finalEvent = terminalBox.current;
        notify(
          finalEvent.passed ? "success" : "error",
          `${params.label} 완료 (${finalEvent.passed ? "PASS" : "FAIL"} · ${finalEvent.durationMs}ms)`
        );
      } else {
        notify("success", `${params.label} gRPC 스트림이 완료되었습니다.`);
      }
      // Refresh top of keyset infinite-scroll feed without offset drift
      await loadHistoryPage(0, true, engineFilter);
    } catch (err) {
      if (controller.signal.aborted) {
        notify("info", `${params.label} 실행이 사용자 요청으로 중단되었습니다 (gRPC 취소).`);
      } else {
        notify("error", err instanceof Error ? err.message : `${params.label} gRPC 스트림 실행에 실패했습니다.`);
      }
    } finally {
      if (streamAbortRef.current === controller) {
        streamAbortRef.current = null;
      }
      setRunningTarget(null);
    }
  }

  function handleCancelStream() {
    streamAbortRef.current?.abort();
  }

  async function handleCopyCommand(command: string) {
    try {
      if (typeof navigator !== "undefined" && "clipboard" in navigator) {
        await navigator.clipboard.writeText(command);
        notify("info", `명령어를 복사했습니다: ${command}`);
        return;
      }
      notify("info", `실행 명령어: ${command}`);
    } catch {
      notify("info", `실행 명령어: ${command}`);
    }
  }

  const axisTiles = useMemo(() => buildAxisSummaryTiles(report, resultsById), [report, resultsById]);
  const fourAxisRows = useMemo(() => buildFourAxisMatrixRows(report), [report]);

  const visibleScenarios = (report?.scenarios ?? []).filter(
    (s) =>
      (categoryFilter === "ALL" || s.category === categoryFilter) &&
      scenarioMatchesAxis(s.id, axisFilter)
  );

  const visibleHistoryItems = historyItems.filter((item) => scenarioMatchesAxis(item.scenario, axisFilter));

  return (
    <div className="space-y-6">
      {/* STICKY ATTACHED 4-AXIS TRADE-OFF HEADER: follows user across scorecard, scenario list & infinite scroll */}
      <section
        data-testid="sticky-metrics-header"
        aria-label="동시성 · 3자 대사 트레이드오프 4축 고정 헤더"
        className="sticky top-16 z-20 rounded-2xl border border-slate-200/80 bg-white/90 backdrop-blur-md p-4 shadow-sm space-y-3"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Gauge className="h-4 w-4 text-indigo-600" />
            <h2 className="text-xs font-bold text-slate-900">
              트레이드오프 4축 기준: 일관성 · 처리량 · 지연 시간 · 단순성 (클릭 시 실험·무한 스크롤 이력 필터)
            </h2>
            <span className="hidden sm:inline-flex items-center gap-1 rounded-full bg-indigo-50 border border-indigo-200 px-2 py-0.5 text-[10px] font-semibold text-indigo-700">
              <Activity className="h-3 w-3" />
              4-Axis Trade-off · gRPC Sticky
            </span>
          </div>
          {axisFilter !== "ALL" && (
            <button
              type="button"
              onClick={() => setAxisFilter("ALL")}
              className="rounded-full border border-indigo-200 bg-indigo-50 px-2.5 py-0.5 text-[11px] font-semibold text-indigo-700 hover:bg-indigo-100 cursor-pointer"
            >
              전체 4축 보기 (필터 해제)
            </button>
          )}
        </div>

        <div className="grid grid-cols-2 xl:grid-cols-4 gap-2.5" role="group" aria-label="트레이드오프 4축 필터">
          {axisTiles.map((tile) => {
            const active = axisFilter === tile.id;
            return (
              <button
                key={tile.id}
                type="button"
                data-testid={`axis-tile-${tile.id}`}
                aria-pressed={active}
                onClick={() => setAxisFilter(active ? "ALL" : tile.id)}
                title={tile.description}
                className={cn(
                  "text-left rounded-xl border px-3 py-2.5 transition cursor-pointer",
                  active
                    ? "border-indigo-500 bg-indigo-50 ring-2 ring-indigo-500/20"
                    : "border-slate-200 bg-slate-50 hover:border-indigo-300"
                )}
              >
                <div className="flex items-center justify-between gap-1">
                  <span className="text-[11px] font-bold text-slate-800 truncate">{tile.shortLabel}</span>
                  <span
                    className={cn(
                      "rounded px-1.5 py-0.2 font-mono text-[9px] font-bold shrink-0",
                      tile.badgeTone === "DETERMINISTIC"
                        ? "bg-emerald-100 text-emerald-700"
                        : tile.badgeTone === "OBSERVATIONAL"
                          ? "bg-amber-100 text-amber-800"
                          : "bg-slate-200 text-slate-700"
                    )}
                  >
                    {tile.verdictBadge}
                  </span>
                </div>
                <p
                  className={cn(
                    "mt-1 font-mono text-xs font-bold tabular-nums truncate",
                    tile.badgeTone === "DETERMINISTIC"
                      ? "text-emerald-700"
                      : tile.badgeTone === "OBSERVATIONAL"
                        ? "text-amber-800"
                        : "text-slate-700"
                  )}
                >
                  {tile.beforeAfterText}
                </p>
                <p className="mt-0.5 text-[10px] text-slate-500 truncate">
                  {tile.liveText ?? tile.description}
                </p>
              </button>
            );
          })}
        </div>
      </section>

      {/* Unified 4-Axis Trade-Off Matrix across all lock & isolation points */}
      <section
        data-testid="tradeoff-4axis-matrix"
        className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-3"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-bold text-slate-900">
              락 · 격리 전략별 트레이드오프 4축 요약표
            </h2>
            <p className="text-xs text-slate-500 mt-0.5">
              각 락 지점에서 일관성·처리량·지연 시간 중 무엇을 얻고 단순성(운영 대가)에서 무엇을 내주었는지 한 표로 비교합니다.
            </p>
          </div>
          <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[10px] font-semibold text-slate-600">
            일관성 위반 시 실격 · 나머지 3축 트레이드오프 비교
          </span>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse text-xs">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2 pr-3">락 · 격리 지점</th>
                <th className="py-2 px-2.5">1. 일관성 (Consistency)</th>
                <th className="py-2 px-2.5">2. 처리량 (Throughput)</th>
                <th className="py-2 px-2.5">3. 지연 시간 (Latency)</th>
                <th className="py-2 pl-2.5">4. 단순성 (Simplicity · 대가)</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {fourAxisRows.map((row) => (
                <tr key={row.id} className="align-top">
                  <td className="py-2.5 pr-3">
                    <p className="font-semibold text-slate-900">{row.lockPoint}</p>
                    <span className="inline-block mt-0.5 rounded bg-indigo-50 border border-indigo-200 px-1.5 py-0.2 font-mono text-[10px] font-bold text-indigo-700">
                      {row.scenarios}
                    </span>
                  </td>
                  <td className="py-2.5 px-2.5 text-emerald-700 font-medium">{row.consistency}</td>
                  <td className="py-2.5 px-2.5 text-slate-700">{row.throughput}</td>
                  <td className="py-2.5 px-2.5 text-slate-700">{row.latency}</td>
                  <td className="py-2.5 pl-2.5 text-amber-800">{row.simplicity}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      {/* Dual Execution Engine Control Deck (gRPC Server Streaming: JVM + Whitelisted CLI) */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-1 max-w-2xl">
            <div className="flex flex-wrap items-center gap-2">
              <FlaskConical className="h-4 w-4 text-indigo-600" />
              <h2 className="text-sm font-bold text-slate-900">
                동시성 · 3자 대사 실측 리포트 및 라이브 실험 재현
              </h2>
              {report && (
                <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[10px] font-semibold text-slate-600">
                  정본 기준일 {report.reportDate}
                </span>
              )}
            </div>
            <p className="text-xs text-slate-500 leading-relaxed">
              단일 Protocol Buffers 계약(experiment_lab.proto)과 gRPC 서버 스트리밍을 통해 인프로세스 자바 가상 머신
              실행 또는 로컬 화이트리스트 명령줄(Makefile·Python·Gradle)을 실시간 로그와 함께 재현합니다.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {runningTarget !== null && (
              <button
                type="button"
                onClick={handleCancelStream}
                className="inline-flex items-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50 px-3.5 py-2 text-xs font-semibold text-rose-700 hover:bg-rose-100 cursor-pointer"
              >
                <Square className="h-3.5 w-3.5" />
                실행 중단 (gRPC 취소)
              </button>
            )}
            <button
              type="button"
              onClick={() => void loadReport()}
              disabled={loadingReport}
              className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              <RefreshCw className={cn("h-3.5 w-3.5", loadingReport && "animate-spin")} />
              리포트 갱신
            </button>
          </div>
        </div>

        {!canExecuteLab && (
          <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-xs font-medium text-amber-800">
            읽기 전용 권한이거나 시뮬레이터 기능이 비활성화되어 실측 리포트 및 이력 열람만 가능합니다. 라이브 gRPC
            실행은 관리자(TENANT_ADMIN) 계정에서 실행할 수 있습니다.
          </div>
        )}

        {/* Engine Switcher + Action Controls */}
        <div className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="inline-flex rounded-xl border border-slate-200 bg-white p-1" role="group" aria-label="실행 엔진 선택">
              <button
                type="button"
                aria-pressed={selectedEngine === "IN_PROCESS_JVM"}
                onClick={() => setSelectedEngine("IN_PROCESS_JVM")}
                className={cn(
                  "inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition cursor-pointer",
                  selectedEngine === "IN_PROCESS_JVM"
                    ? "bg-indigo-600 text-white"
                    : "text-slate-600 hover:bg-slate-100"
                )}
              >
                <Cpu className="h-3.5 w-3.5" />
                인프로세스 JVM (gRPC Stream)
              </button>
              <button
                type="button"
                aria-pressed={selectedEngine === "LOCAL_CLI_COMMAND"}
                onClick={() => setSelectedEngine("LOCAL_CLI_COMMAND")}
                className={cn(
                  "inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition cursor-pointer",
                  selectedEngine === "LOCAL_CLI_COMMAND"
                    ? "bg-indigo-600 text-white"
                    : "text-slate-600 hover:bg-slate-100"
                )}
              >
                <Terminal className="h-3.5 w-3.5" />
                로컬 화이트리스트 CLI (gRPC Stream)
              </button>
            </div>

            {selectedEngine === "IN_PROCESS_JVM" ? (
              <button
                type="button"
                disabled={!canExecuteLab || runningTarget !== null}
                onClick={() =>
                  void runViaGrpcStream({
                    label: "전체 7개 실험 (ALL)",
                    engine: "IN_PROCESS_JVM",
                    scenario: "ALL",
                  })
                }
                className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
              >
                {canExecuteLab ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
                {runningTarget === "전체 7개 실험 (ALL)" ? "전체 7개 실험 스트리밍 중..." : "전체 7개 실험 실행 (ALL)"}
              </button>
            ) : (
              <div className="flex flex-wrap items-center gap-2">
                <select
                  aria-label="화이트리스트 CLI 명령 선택"
                  value={selectedCliId}
                  onChange={(e) => setSelectedCliId(e.target.value as ExperimentCliCommandId)}
                  className="rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs text-slate-800"
                >
                  {WHITELISTED_CLI_OPTIONS.map((opt) => (
                    <option key={opt.id} value={opt.id}>
                      {opt.label} ({opt.estimated})
                    </option>
                  ))}
                </select>
                <button
                  type="button"
                  disabled={!canExecuteLab || runningTarget !== null}
                  onClick={() => {
                    const meta = WHITELISTED_CLI_OPTIONS.find((o) => o.id === selectedCliId);
                    void runViaGrpcStream({
                      label: meta?.label ?? selectedCliId,
                      engine: "LOCAL_CLI_COMMAND",
                      cliCommandId: selectedCliId,
                    });
                  }}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
                >
                  {canExecuteLab ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
                  {runningTarget !== null ? "CLI 스트림 실행 중..." : "화이트리스트 CLI 스트림 실행"}
                </button>
              </div>
            )}
          </div>

          {/* Live gRPC Stream Console */}
          <div
            data-testid="grpc-stream-console"
            className="rounded-xl bg-slate-950 border border-slate-800 p-3.5 text-slate-200 space-y-2"
          >
            <div className="flex flex-wrap items-center justify-between gap-2 text-[11px]">
              <span className="inline-flex items-center gap-1.5 font-semibold text-emerald-400">
                <Terminal className="h-3.5 w-3.5" />
                gRPC 실시간 스트리밍 콘솔 ({streamEvents.length} 이벤트)
              </span>
              <span className="font-mono text-slate-400">
                {activeRunId ? `runId=${activeRunId}` : "대기 중 · Protocol Buffers HTTP/2"}
              </span>
            </div>
            {streamEvents.length === 0 ? (
              <p className="font-mono text-[11px] text-slate-500">
                상단 JVM 또는 화이트리스트 CLI 실행 버튼을 누르면 백엔드 gRPC 서버가 전송하는 진행 로그와 측정값이
                실시간으로 표시됩니다.
              </p>
            ) : (
              <div className="max-h-48 overflow-y-auto space-y-1 font-mono text-[11px]">
                {streamEvents.map((ev) => (
                  <div key={`${ev.runId}-${ev.sequence}`} className="flex items-start gap-2">
                    <span className="text-slate-500 shrink-0">#{ev.sequence}</span>
                    <span
                      className={cn(
                        "shrink-0 rounded px-1.5 py-0.2 text-[10px] font-bold",
                        ev.kind === "RUN_COMPLETED" || ev.kind === "SCENARIO_COMPLETED"
                          ? "bg-emerald-500/20 text-emerald-300"
                          : ev.kind === "RUN_FAILED"
                            ? "bg-rose-500/20 text-rose-300"
                            : "bg-indigo-500/20 text-indigo-300"
                      )}
                    >
                      {ev.kind}
                    </span>
                    <span className="text-slate-200 break-all">{ev.message}</span>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>

        {/* Category Filter Pills */}
        <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
          <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="실험 분류 필터">
            {(
              [
                { value: "ALL", label: "전체 (7)" },
                { value: "CONCURRENCY", label: "동시성 문제 (C1~C3)" },
                { value: "RECONCILIATION", label: "3자 대사 사각지대 (R1~R4)" },
              ] as const
            ).map((item) => {
              const active = categoryFilter === item.value;
              return (
                <button
                  key={item.value}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setCategoryFilter(item.value)}
                  className={cn(
                    "rounded-full px-3 py-1.5 text-xs font-semibold border transition cursor-pointer",
                    active
                      ? "bg-indigo-600 border-indigo-600 text-white"
                      : "bg-white border-slate-200 text-slate-600 hover:bg-slate-50"
                  )}
                >
                  {item.label}
                </button>
              );
            })}
          </div>
          <span className="text-[11px] text-slate-500">
            표시 중인 실험: <strong className="text-slate-800">{visibleScenarios.length}</strong> /{" "}
            {report?.scenarios.length ?? 0}건
          </span>
        </div>
      </section>

      {/* Scenario Cards Listed by Selected 4-Axis Trade-Off / Category */}
      {visibleScenarios.length === 0 ? (
        <section className="bg-white rounded-2xl border border-slate-200/80 p-10 text-center text-xs text-slate-500">
          {loadingReport ? "실측 리포트를 불러오는 중입니다..." : "선택한 트레이드오프 축·분류 조건에 해당하는 실험이 없습니다."}
        </section>
      ) : (
        <div className="grid grid-cols-1 xl:grid-cols-2 gap-5">
          {visibleScenarios.map((scenario) => {
            const liveResult = resultsById[scenario.id];
            const tradeoff = SCENARIO_TRADEOFF_PROFILES[scenario.id];
            const isRunningThis =
              runningTarget === `${scenario.id} 실행` || runningTarget === "전체 7개 실험 (ALL)";
            return (
              <article
                key={scenario.id}
                data-testid={`experiment-card-${scenario.id}`}
                className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs flex flex-col justify-between space-y-4"
              >
                <div className="space-y-3">
                  {/* Card Header */}
                  <div className="flex items-start justify-between gap-3">
                    <div className="space-y-1.5 min-w-0">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span
                          className={cn(
                            "inline-flex rounded-md px-2 py-0.5 text-[11px] font-bold font-mono",
                            scenario.category === "CONCURRENCY"
                              ? "bg-indigo-50 text-indigo-700 border border-indigo-200"
                              : "bg-emerald-50 text-emerald-700 border border-emerald-200"
                          )}
                        >
                          {scenario.id}
                        </span>
                        {tradeoff.gains.map((axis) => (
                          <span
                            key={`gain-${axis}`}
                            className="inline-flex rounded-full bg-emerald-50 border border-emerald-200 px-2 py-0.5 text-[10px] font-semibold text-emerald-700"
                          >
                            {AXIS_LABELS[axis]} ↑
                          </span>
                        ))}
                        {tradeoff.tradeoffs.map((axis) => (
                          <span
                            key={`cost-${axis}`}
                            className="inline-flex rounded-full bg-amber-50 border border-amber-200 px-2 py-0.5 text-[10px] font-semibold text-amber-800"
                          >
                            {AXIS_LABELS[axis]} ↓
                          </span>
                        ))}
                      </div>
                      <h3 className="text-sm font-bold text-slate-900">{scenario.title}</h3>
                    </div>

                    <button
                      type="button"
                      disabled={!canExecuteLab || runningTarget !== null}
                      onClick={() =>
                        void runViaGrpcStream({
                          label: `${scenario.id} 실행`,
                          engine: "IN_PROCESS_JVM",
                          scenario: scenario.id,
                        })
                      }
                      className="shrink-0 inline-flex items-center gap-1.5 rounded-xl border border-indigo-200 bg-indigo-50 px-3 py-1.5 text-xs font-semibold text-indigo-700 hover:bg-indigo-100 disabled:opacity-40 transition cursor-pointer"
                    >
                      {canExecuteLab ? <Play className="h-3 w-3" /> : <Lock className="h-3 w-3" />}
                      {isRunningThis ? "실행 중..." : `${scenario.id} 실행`}
                    </button>
                  </div>

                  {/* Problem, Lock Mechanism & Trade-off Cost */}
                  <div className="rounded-xl bg-slate-50 border border-slate-200/80 p-3 space-y-1.5 text-xs">
                    <p className="text-slate-600 leading-relaxed">
                      <span className="font-semibold text-slate-800">락 · 격리: </span>
                      {tradeoff.lockMechanism}
                    </p>
                    <p className="text-slate-600 leading-relaxed">
                      <span className="font-semibold text-slate-800">문제: </span>
                      {scenario.problemSummary}
                    </p>
                    <p className="text-slate-600 leading-relaxed">
                      <span className="font-semibold text-slate-800">대가(트레이드오프): </span>
                      {tradeoff.costNote}
                    </p>
                  </div>

                  {/* Before vs After Table */}
                  <div className="overflow-x-auto">
                    <table className="w-full text-left border-collapse">
                      <thead>
                        <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                          <th className="py-1.5 pr-2">실측 지표</th>
                          <th className="py-1.5 px-2 text-right">기준선 (Before)</th>
                          <th className="py-1.5 px-2 text-right">개선 후 (After)</th>
                          <th className="py-1.5 pl-2 text-right">변화</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100 text-xs">
                        {scenario.metrics.map((metric) => (
                          <tr key={metric.key}>
                            <td className="py-2 pr-2 text-slate-700">{metric.label}</td>
                            <td className="py-2 px-2 text-right font-mono tabular-nums text-slate-500">
                              {metric.baselineValue}
                            </td>
                            <td className="py-2 px-2 text-right font-mono tabular-nums font-bold text-slate-900">
                              {metric.afterValue}
                            </td>
                            <td className="py-2 pl-2 text-right font-mono tabular-nums">
                              <span
                                className={cn(
                                  "inline-flex rounded-full px-2 py-0.5 text-[10px] font-bold",
                                  metric.improved
                                    ? "bg-emerald-100 text-emerald-700"
                                    : "bg-slate-100 text-slate-600"
                                )}
                              >
                                {metric.deltaText}
                              </span>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>

                  {/* Live Streamed Result */}
                  {liveResult && (
                    <div
                      data-testid={`experiment-result-${scenario.id}`}
                      className={cn(
                        "rounded-xl border p-3.5 space-y-2 text-xs",
                        liveResult.passed
                          ? "border-emerald-200 bg-emerald-50/40"
                          : "border-rose-200 bg-rose-50/50"
                      )}
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span
                          className={cn(
                            "inline-flex items-center gap-1.5 font-bold",
                            liveResult.passed ? "text-emerald-700" : "text-rose-700"
                          )}
                        >
                          {liveResult.passed ? (
                            <CheckCircle2 className="h-4 w-4" />
                          ) : (
                            <AlertTriangle className="h-4 w-4" />
                          )}
                          라이브 gRPC 실측 판정: {liveResult.passed ? "PASS" : "FAIL"}
                        </span>
                        <span className="font-mono text-[11px] text-slate-500 tabular-nums">
                          {liveResult.durationMs}ms
                        </span>
                      </div>
                      <p className="text-slate-700">{liveResult.summary}</p>
                      <ul className="space-y-1 text-[11px] text-slate-600 list-disc pl-4">
                        {liveResult.assertions.map((item, idx) => (
                          <li key={idx}>{item}</li>
                        ))}
                      </ul>
                      <div className="flex flex-wrap gap-1.5 pt-1">
                        {Object.entries(liveResult.measuredMetrics).map(([k, v]) => (
                          <span
                            key={k}
                            className="inline-flex items-center gap-1 rounded-md bg-white border border-slate-200 px-2 py-0.5 font-mono text-[10px] text-slate-700"
                          >
                            <span className="text-slate-500">{k}=</span>
                            <span className="font-bold text-slate-900">{String(v)}</span>
                          </span>
                        ))}
                      </div>
                    </div>
                  )}
                </div>

                {/* Per-card Reproducible Command Footer */}
                <div className="pt-2 border-t border-slate-100 flex items-center justify-between gap-2">
                  <code className="text-[11px] font-mono text-slate-500 truncate">{scenario.reproCommand}</code>
                  <button
                    type="button"
                    onClick={() => void handleCopyCommand(scenario.reproCommand)}
                    className="shrink-0 inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2 py-1 text-[11px] font-semibold text-slate-600 hover:bg-slate-50 cursor-pointer"
                  >
                    <Copy className="h-3 w-3" />
                    복사
                  </button>
                </div>
              </article>
            );
          })}
        </div>
      )}

      {/* Keyset Cursor Infinite Scroll Execution History (gRPC ListExperimentRuns) */}
      <section
        data-testid="infinite-scroll-history"
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <History className="h-4 w-4 text-indigo-600" />
            <h2 className="text-sm font-bold text-slate-900">
              실험 실행 이력 (gRPC 키셋 커서 무한 스크롤)
            </h2>
            <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[11px] font-semibold text-slate-600 tabular-nums">
              {visibleHistoryItems.length} / {historyTotalCount}건 로드됨
            </span>
          </div>

          <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="이력 실행 엔진 필터">
            {(
              [
                { value: "ALL", label: "전체 엔진" },
                { value: "IN_PROCESS_JVM", label: "JVM 실행" },
                { value: "LOCAL_CLI_COMMAND", label: "CLI 실행" },
              ] as const
            ).map((item) => (
              <button
                key={item.value}
                type="button"
                aria-pressed={engineFilter === item.value}
                onClick={() => setEngineFilter(item.value)}
                className={cn(
                  "rounded-full px-2.5 py-1 text-[11px] font-semibold border transition cursor-pointer",
                  engineFilter === item.value
                    ? "bg-indigo-600 border-indigo-600 text-white"
                    : "bg-white border-slate-200 text-slate-600 hover:bg-slate-50"
                )}
              >
                {item.label}
              </button>
            ))}
          </div>
        </div>

        {visibleHistoryItems.length === 0 ? (
          <p className="py-8 text-center text-xs text-slate-500">
            {loadingHistory ? "gRPC 키셋 커서 이력을 불러오는 중..." : "조건에 맞는 실행 이력이 없습니다."}
          </p>
        ) : (
          <div className="space-y-3">
            {visibleHistoryItems.map((run) => (
              <div
                key={run.seq}
                data-testid={`history-run-seq-${run.seq}`}
                className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-2 text-xs"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-mono text-[11px] font-bold text-slate-500">#{run.seq}</span>
                    <span className="rounded-md bg-indigo-50 border border-indigo-200 px-2 py-0.5 font-mono text-[11px] font-bold text-indigo-700">
                      {run.scenario}
                    </span>
                    <span className="rounded-md bg-white border border-slate-200 px-2 py-0.5 text-[10px] font-semibold text-slate-600">
                      {run.engine === "LOCAL_CLI_COMMAND" ? `CLI · ${run.cliCommandId}` : "IN_PROCESS_JVM"}
                    </span>
                    <span
                      className={cn(
                        "inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-bold",
                        run.allPassed ? "bg-emerald-100 text-emerald-700" : "bg-rose-100 text-rose-700"
                      )}
                    >
                      {run.allPassed ? <CheckCircle2 className="h-3 w-3" /> : <XCircle className="h-3 w-3" />}
                      {run.allPassed ? "PASS" : "FAIL"}
                    </span>
                  </div>
                  <span className="font-mono text-[11px] text-slate-500 tabular-nums">
                    {run.totalDurationMs}ms · {formatKstDateTime(run.executedAtIso)}
                  </span>
                </div>

                <p className="text-slate-700">{run.summary}</p>

                {Object.keys(run.measuredMetrics).length > 0 && (
                  <div className="flex flex-wrap gap-1.5">
                    {Object.entries(run.measuredMetrics).map(([k, v]) => (
                      <span
                        key={k}
                        className="inline-flex items-center gap-1 rounded-md bg-white border border-slate-200 px-2 py-0.5 font-mono text-[10px] text-slate-700"
                      >
                        <span className="text-slate-500">{k}=</span>
                        <span className="font-bold text-slate-900">{v}</span>
                      </span>
                    ))}
                  </div>
                )}

                <div className="flex items-center justify-between gap-2 text-[11px] text-slate-500">
                  <code className="font-mono truncate">{run.reproCommand}</code>
                  <span className="font-mono shrink-0">runId={run.runId}</span>
                </div>
              </div>
            ))}
          </div>
        )}

        {/* Infinite Scroll Sentinel & Accessible Load-More Trigger */}
        <div ref={sentinelRef} data-testid="infinite-scroll-sentinel" className="pt-2 flex items-center justify-center">
          {historyHasNext ? (
            <button
              type="button"
              disabled={loadingHistory}
              onClick={() => void loadHistoryPage(historyCursorSeq, false, engineFilter)}
              className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-4 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50 cursor-pointer"
            >
              <RefreshCw className={cn("h-3.5 w-3.5", loadingHistory && "animate-spin")} />
              {loadingHistory
                ? "다음 키셋 커서 페이지 로드 중..."
                : `이전 이력 더 불러오기 (cursorSeq < ${historyCursorSeq})`}
            </button>
          ) : (
            <p className="text-[11px] font-medium text-slate-500">
              모든 실행 이력을 불러왔습니다 ({visibleHistoryItems.length}건 · 키셋 커서 끝)
            </p>
          )}
        </div>
      </section>

      {/* Structural Limits & Trade-offs */}
      {report && report.architecturalLimits.length > 0 && (
        <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
          <div className="flex items-center gap-2">
            <ShieldAlert className="h-4 w-4 text-amber-600" />
            <h2 className="text-sm font-bold text-slate-900">
              해결되지 않는 동시성 · 분산 시스템 4대 구조적 한계와 트레이드오프
            </h2>
          </div>
          <p className="text-xs text-slate-500 leading-relaxed">
            동시성 문제에는 일관성·처리량·지연 시간·단순성을 동시에 충족하는 만능 해법이 없습니다. 아래 네 가지 경계는
            의도적으로 인지하고, 사후 대사와 멱등성으로 피해를 격리합니다.
          </p>
          <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
            {report.architecturalLimits.map((limit) => (
              <div
                key={limit.id}
                className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-2 text-xs"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-bold text-slate-900">
                    {limit.id}. {limit.title}
                  </span>
                  <span className="rounded-md bg-amber-100 px-2 py-0.5 text-[10px] font-semibold text-amber-800">
                    {limit.scope}
                  </span>
                </div>
                <p className="text-slate-600 leading-relaxed">
                  <span className="font-semibold text-slate-800">남는 한계: </span>
                  {limit.remainingLimit}
                </p>
                <p className="text-slate-600 leading-relaxed">
                  <span className="font-semibold text-slate-800">완화 원칙: </span>
                  {limit.mitigationPrinciple}
                </p>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Reproducible CLI Commands */}
      {report && report.reproducibleCommands.length > 0 && (
        <section className="bg-slate-950 rounded-2xl border border-slate-800 p-5 text-slate-200 space-y-3">
          <div className="flex items-center gap-2 text-xs font-semibold text-slate-200">
            <Terminal className="h-4 w-4 text-emerald-400" />
            명령줄 재현 명령어 (Makefile · Python CLI)
          </div>
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-3">
            {report.reproducibleCommands.map((cmd) => (
              <div
                key={cmd.id}
                className="rounded-xl bg-white/[0.04] border border-white/10 p-3.5 space-y-1.5"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="text-xs font-semibold text-indigo-300">{cmd.label}</span>
                  <button
                    type="button"
                    onClick={() => void handleCopyCommand(cmd.command)}
                    className="inline-flex items-center gap-1 rounded-md border border-white/15 bg-white/[0.05] px-2 py-0.5 text-[10px] font-semibold text-slate-200 hover:bg-white/10 cursor-pointer"
                  >
                    <Copy className="h-3 w-3" />
                    복사
                  </button>
                </div>
                <pre className="font-mono text-[11px] text-emerald-300 whitespace-pre-wrap break-all">
                  {cmd.command}
                </pre>
                <p className="text-[11px] text-slate-400 leading-relaxed">{cmd.description}</p>
              </div>
            ))}
          </div>
        </section>
      )}
    </div>
  );
}
