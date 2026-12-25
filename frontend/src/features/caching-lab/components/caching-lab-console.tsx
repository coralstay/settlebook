// ---
// title: frontend/src/features/caching-lab/components/caching-lab-console.tsx
// description: '6계층 캐싱 전략·실시간 관측·라이브 벤치마크·금융 API 근거를 통합 제공하는 캐싱 실험실 메인 콘솔'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 브라우저부터 PostgreSQL 18까지 캐싱 설계, 실시간 적중률, 라이브 스탬피드·Key-Only 풀링 실측,
//   그리고 산업 표준 재무 API 근거와 검증 매트릭스를 하나의 전용 실험실 화면에서 확인해야 한다.
// [동작] useCachingLab 훅과 CachingLayerDiagram·LiveTelemetryAndBenchmark·LatencyBudgetAndEvidence를 조합한다.
// [확인] src/app/labs/caching/page.test.tsx 및 Playwright E2E로 검증한다.
// [한계] 벤치마크 쓰기 실행은 관리자 권한(TENANT_ADMIN·SUPER_ADMIN)으로 제한된다.

"use client";

import { AlertTriangle, Layers } from "lucide-react";
import { CachingLayerDiagram } from "@/features/caching-lab/components/caching-layer-diagram";
import { LatencyBudgetAndEvidence } from "@/features/caching-lab/components/latency-budget-and-evidence";
import { LiveTelemetryAndBenchmark } from "@/features/caching-lab/components/live-telemetry-and-benchmark";
import { useCachingLab } from "@/features/caching-lab/hooks/use-caching-lab";

export function CachingLabConsole() {
  const {
    telemetry,
    loading,
    errorMessage,
    runningScenario,
    benchmarkHistory,
    canRunBenchmark,
    refreshTelemetry,
    executeBenchmark,
  } = useCachingLab();

  return (
    <div className="space-y-6" data-track-section="caching-lab-console">
      <section className="rounded-2xl border border-indigo-200/80 bg-gradient-to-r from-indigo-50/80 via-white to-emerald-50/70 p-6 space-y-2">
        <div className="inline-flex items-center gap-1.5 rounded-full bg-indigo-600 px-3 py-1 text-[11px] font-semibold text-white">
          <Layers className="h-3.5 w-3.5" />
          6-Layer Caching Strategy · Key-Only Pull · ms / &lt;= 2,000 ms Budget
        </div>
        <h2 className="text-xl font-bold text-slate-900">
          브라우저부터 PostgreSQL 18까지 6계층 캐싱 전략과 실측 검증
        </h2>
        <p className="text-xs leading-relaxed text-slate-600 max-w-4xl">
          열린 금액·미마감 원장·주문·실시간 대사는 글로벌 금융 API 표준(Stripe·PayPal·Coinbase·Wise·FAPI 2.0)에 따라
          <strong> Cache-Control: no-store, private + CDN-Cache-Control: no-store</strong>로 브라우저·공유 캐시를 전면 차단합니다.
          허용된 저변동 설정 3종과 완전 마감 월 고정 키(<code>month:YYYY-MM</code>)는 단일 캐시 권위 계층(Tier 0 로컬 32 MiB / Tier 1 중앙 Valkey 단독)과
          <strong> 3대 핵심 제어 지표(cache_fallthrough_ratio · db_saturation · shed_rate)</strong>로 단순 제어합니다.
        </p>
      </section>

      {errorMessage && (
        <div
          role="alert"
          className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-3 text-xs text-rose-800 flex items-center gap-2"
        >
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{errorMessage}</span>
        </div>
      )}

      <LiveTelemetryAndBenchmark
        telemetry={telemetry}
        loading={loading}
        runningScenario={runningScenario}
        benchmarkHistory={benchmarkHistory}
        canRunBenchmark={canRunBenchmark}
        onRefresh={refreshTelemetry}
        onRunBenchmark={(scenario, concurrency) => void executeBenchmark(scenario, concurrency)}
      />

      <CachingLayerDiagram />
      <LatencyBudgetAndEvidence />
    </div>
  );
}
