// ---
// title: frontend/src/features/caching-lab/components/live-telemetry-and-benchmark.tsx
// description: '단일 캐시 권위 계층 3대 핵심 제어 지표 섹션과 3종 라이브 캐싱 벤치마크 실행 UI'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 운영 판단에 필요한 3대 핵심 제어 지표 패널과 실제 스레드·PostgreSQL 18 라이브 벤치마크 실행 도구를
//   간결한 단일 진입점으로 제공해야 한다.
// [동작] ControlPlaneMetricsPanel로 3대 핵심 지표와 접힘 진단을 표시하고, 3종 벤치마크 실행 버튼과 결과를 렌더링한다.
// [확인] src/app/labs/caching/page.test.tsx 및 Playwright E2E(e2e/labs-ux-and-seo.spec.ts)로 검증한다.
// [한계] 벤치마크 버튼은 쓰기 권한(TENANT_ADMIN·SUPER_ADMIN)이 있는 세션에서만 활성화된다.

"use client";

import { Activity, Play, RefreshCw, Zap } from "lucide-react";
import type {
  CacheBenchmarkResultView,
  CacheBenchmarkScenarioId,
  CachingTelemetryView,
} from "@/api/types";
import { ControlPlaneMetricsPanel } from "@/features/caching-lab/components/control-plane-metrics-panel";

interface LiveTelemetryAndBenchmarkProps {
  telemetry: CachingTelemetryView | null;
  loading: boolean;
  runningScenario: CacheBenchmarkScenarioId | null;
  benchmarkHistory: CacheBenchmarkResultView[];
  canRunBenchmark: boolean;
  onRefresh: () => void;
  onRunBenchmark: (scenario: CacheBenchmarkScenarioId, concurrency?: number) => void;
}

const BENCHMARK_BUTTONS: readonly {
  readonly scenario: CacheBenchmarkScenarioId;
  readonly label: string;
  readonly concurrency?: number;
  readonly description: string;
}[] = [
  {
    scenario: "STAMPEDE_SINGLE_FLIGHT",
    label: "20스레드 스탬피드 단일 비행 실측",
    concurrency: 20,
    description: "동시 20건 캐시 미스 -> L6 DB 조회 1회 병합 확인",
  },
  {
    scenario: "KEY_ONLY_PULL_CYCLE",
    label: "Key-Only 무효화(0B) -> Pull 실측",
    description: "Miss -> Cache Hit -> 0B 무효화 -> Lazy Pull 4단계",
  },
  {
    scenario: "OPEN_FINANCIAL_BYPASS",
    label: "열린 금액 캐시 우회(Bypass) 실측",
    concurrency: 5,
    description: "미마감 정산 5건 전부 L4 우회(L6 실시간 조회) 검증",
  },
];

export function LiveTelemetryAndBenchmark({
  telemetry,
  loading,
  runningScenario,
  benchmarkHistory,
  canRunBenchmark,
  onRefresh,
  onRunBenchmark,
}: LiveTelemetryAndBenchmarkProps) {
  return (
    <div className="space-y-5">
      <section
        className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4"
        aria-label="3대 핵심 제어 지표"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-2">
            <Activity className="h-4 w-4 text-indigo-600" />
            <h3 className="text-sm font-bold text-slate-900">
              단일 제어점 3대 핵심 지표 (Single-Tier Control Plane)
            </h3>
            {telemetry && (
              <span className="rounded-full border border-indigo-200 bg-indigo-50 px-2.5 py-0.5 font-mono text-[11px] font-semibold text-indigo-800">
                {telemetry.controlPlane.cacheMode}
              </span>
            )}
          </div>
          <button
            type="button"
            onClick={onRefresh}
            disabled={loading}
            data-track-id="caching-lab-refresh-telemetry"
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
            지표 새로고침
          </button>
        </div>

        {telemetry && <ControlPlaneMetricsPanel telemetry={telemetry} />}
      </section>

      <section
        className="rounded-2xl border border-emerald-200/80 bg-white p-5 space-y-4"
        aria-label="라이브 캐싱 벤치마크 실행"
      >
        <div className="flex items-center gap-2">
          <Zap className="h-4 w-4 text-emerald-600" />
          <h3 className="text-sm font-bold text-slate-900">
            실제 스레드 · PostgreSQL 18 라이브 캐싱 벤치마크 실행
          </h3>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
          {BENCHMARK_BUTTONS.map((buttonItem) => {
            const isRunning = runningScenario === buttonItem.scenario;
            return (
              <button
                key={buttonItem.scenario}
                type="button"
                disabled={!canRunBenchmark || runningScenario !== null}
                onClick={() => onRunBenchmark(buttonItem.scenario, buttonItem.concurrency)}
                data-track-id={`caching-bench-${buttonItem.scenario.toLowerCase()}`}
                className="rounded-xl border border-slate-200 bg-slate-50 hover:bg-emerald-50 hover:border-emerald-300 p-3.5 text-left transition disabled:opacity-50 space-y-1.5"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="text-xs font-bold text-slate-900">{buttonItem.label}</span>
                  <Play className="h-3.5 w-3.5 text-emerald-600 shrink-0" />
                </div>
                <p className="text-[11px] text-slate-600 leading-snug">
                  {isRunning ? "실측 실행 중..." : buttonItem.description}
                </p>
              </button>
            );
          })}
        </div>

        {benchmarkHistory.length > 0 && (
          <div className="space-y-2" data-testid="caching-benchmark-results">
            {benchmarkHistory.map((result, index) => (
              <div
                key={`${result.scenario}-${result.executedAt}-${index}`}
                className="rounded-xl border border-emerald-200 bg-emerald-50/50 p-3.5 text-xs space-y-1.5"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-mono font-bold text-emerald-950">{result.scenario}</span>
                  <span className="rounded-full bg-emerald-600 px-2.5 py-0.5 text-[10px] font-bold text-white">
                    {result.withinTwoSecondCeiling ? "PASS (<= 2,000 ms)" : "EXCEEDED"}
                  </span>
                </div>
                <p className="text-slate-800 font-medium">{result.verdictSummary}</p>
                <p className="font-mono text-[11px] text-slate-600">
                  요청 {result.totalRequests}건 · DB 로더 {result.databaseLoaderCalls}회 · L4a {result.l4aHitCount} ·
                  L4b {result.l4bHitCount} · 우회 {result.bypassOpenFinancialCount} · 무효화{" "}
                  {result.invalidationPayloadBytes}B · best {result.bestLatencyMillis.toFixed(2)}ms / p95{" "}
                  {result.p95LatencyMillis.toFixed(2)}ms / worst {result.worstLatencyMillis.toFixed(2)}ms
                </p>
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
