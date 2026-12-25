// ---
// title: frontend/src/features/caching-lab/components/live-telemetry-and-benchmark.tsx
// description: 'L4a Caffeine·L4b Valkey·L6 PostgreSQL 버퍼 히트율 실시간 관측 및 스탬피드·Key-Only 풀링·열린 금액 우회 벤치마크 UI'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 정적 계층도만으로는 실제 런타임 적중률, PostgreSQL 버퍼 히트율, 20스레드 스탬피드 단일 비행(DB 1회),
//   Key-Only 0바이트 무효화, 열린 금액 우회 여부를 운영자가 직접 확인·재현할 수 없다.
// [동작] CachingTelemetryView 요약 지표·네임스페이스 4종·최근 Key-Only/CDN 무효화 이력과 3종 벤치마크 실행 버튼을 렌더링한다.
// [확인] src/app/labs/caching/page.test.tsx 및 Playwright E2E로 검증한다.
// [한계] 벤치마크 버튼은 쓰기 권한(TENANT_ADMIN·SUPER_ADMIN)이 있는 세션에서만 활성화된다.

"use client";

import { Activity, Play, RefreshCw, Zap } from "lucide-react";
import type {
  CacheBenchmarkResultView,
  CacheBenchmarkScenarioId,
  CacheHealthStatus,
  CachingTelemetryView,
  NamespaceStatsView,
} from "@/api/types";

function healthBadgeStyle(status: CacheHealthStatus): string {
  if (status === "HEALTHY") {
    return "bg-emerald-100 text-emerald-800 border-emerald-200";
  }
  if (status === "LOW_VOLUME") {
    return "bg-slate-100 text-slate-700 border-slate-200";
  }
  return "bg-rose-100 text-rose-800 border-rose-200";
}

function NamespaceHealthCard({ namespaceStats }: { readonly namespaceStats: NamespaceStatsView }) {
  return (
    <article className="rounded-xl border border-slate-200 bg-white p-3.5 space-y-1.5">
      <div className="flex items-center justify-between gap-1">
        <span className="font-mono font-bold text-slate-900 text-[11px]">{namespaceStats.namespaceKey}</span>
        <span className="rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-semibold text-slate-700">
          TTL {namespaceStats.baseTtlSeconds}s
        </span>
      </div>
      <div className="flex items-baseline justify-between gap-2">
        <p className="text-lg font-mono font-bold text-indigo-700">
          {namespaceStats.windowHitRatePercent.toFixed(1)}%
        </p>
        <span
          className={`rounded-full border px-2 py-0.5 text-[10px] font-mono font-semibold ${healthBadgeStyle(namespaceStats.healthStatus)}`}
        >
          {namespaceStats.healthStatus}
        </span>
      </div>
      <p className="text-[11px] text-slate-600">
        5분 윈도 {namespaceStats.windowRequestCount}건 (목표 {namespaceStats.targetHitRatePercent.toFixed(0)}%) · 누적{" "}
        {namespaceStats.hitRatePercent.toFixed(1)}%
      </p>
      <p className="text-[10px] text-slate-600">
        제거 원인: 만료 {namespaceStats.expiredRemovalCount} · 용량 {namespaceStats.sizeEvictionCount} · 무효화{" "}
        {namespaceStats.explicitInvalidationCount}
      </p>
      <p className="text-[10px] text-slate-500">
        항목 {namespaceStats.estimatedSize}/{namespaceStats.maxEntries} · 단일 비행 병합{" "}
        {namespaceStats.stampedeCoalescedCount} · {namespaceStats.recommendedAction}
      </p>
    </article>
  );
}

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
    description: "Miss -> L4a Hit -> 0B Key-Only 무효화 -> Lazy Pull 4단계",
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
      <section className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4" aria-label="실시간 캐시 텔레메트리">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Activity className="h-4 w-4 text-emerald-600" />
            <h3 className="text-sm font-bold text-slate-900">
              실시간 백엔드 캐시 · PostgreSQL 18 버퍼 텔레메트리
            </h3>
          </div>
          <button
            type="button"
            onClick={onRefresh}
            disabled={loading}
            data-track-id="caching-lab-refresh-telemetry"
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
            텔레메트리 새로고침
          </button>
        </div>

        {telemetry && (
          <>
            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3 text-xs">
              <div className="rounded-xl border border-slate-200 bg-slate-50 p-3 space-y-1">
                <p className="text-slate-500">L4b 분산 캐시 어댑터</p>
                <p className="font-mono font-bold text-slate-900 break-words">{telemetry.l4bProvider}</p>
                <p className="text-[11px] text-emerald-700">
                  상태: {telemetry.l4bHealthy ? "HEALTHY" : "FAIL_OPEN_L6"} · 노드 {telemetry.instanceId}
                </p>
              </div>
              <div className="rounded-xl border border-slate-200 bg-slate-50 p-3 space-y-1">
                <p className="text-slate-500">읽기 Fail-Fast / Warm 상한</p>
                <p className="font-mono text-base font-bold text-slate-900">
                  {telemetry.readStatementTimeoutMillis} ms / {telemetry.worstCaseWarmCeilingMillis} ms
                </p>
                <p className="text-[11px] text-slate-600">초과 시 HTTP 503 Retry-After: 2</p>
              </div>
              <div className="rounded-xl border border-slate-200 bg-slate-50 p-3 space-y-1">
                <p className="text-slate-500">PostgreSQL 18 Shared Buffer Hit</p>
                <p className="font-mono text-base font-bold text-emerald-700" data-testid="pg-buffer-hit-ratio">
                  {telemetry.databaseBufferStats.bufferHitRatioPercent.toFixed(2)}%
                </p>
                <p className="text-[11px] text-slate-600">
                  hit {telemetry.databaseBufferStats.blocksHit.toLocaleString()} / read{" "}
                  {telemetry.databaseBufferStats.blocksRead.toLocaleString()}
                </p>
              </div>
              <div className="rounded-xl border border-slate-200 bg-slate-50 p-3 space-y-1">
                <p className="text-slate-500">Key-Only 무효화 · CDN 퍼지 · 열린 병합</p>
                <p className="font-mono text-base font-bold text-indigo-700">
                  {telemetry.totalInvalidationSignals}건 / {telemetry.totalCdnTagPurges}건 /{" "}
                  {telemetry.openFinancialCoalescedReads}건
                </p>
                <p className="text-[11px] text-slate-600">전송 페이로드 0B · 열린 금융 저장 0ms</p>
              </div>
            </div>

            <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-3 text-xs">
              {telemetry.namespaces.map((namespaceStats) => (
                <NamespaceHealthCard key={namespaceStats.namespaceKey} namespaceStats={namespaceStats} />
              ))}
            </div>
          </>
        )}
      </section>

      <section className="rounded-2xl border border-emerald-200/80 bg-white p-5 space-y-4" aria-label="라이브 캐싱 벤치마크 실행">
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
