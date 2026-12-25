// ---
// title: frontend/src/features/caching-lab/components/control-plane-metrics-panel.tsx
// description: '단일 캐시 권위 계층 3대 핵심 제어 지표(cache_fallthrough_ratio·db_saturation·shed_rate) 카드와 접힘 진단 드릴다운'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 경보 제어와 기본 관측 화면을 3대 핵심 제어 지표로 단순화하고, 네임스페이스별 제거 원인은
//   기본 화면을 가리지 않는 접힘 진단 드릴다운으로 분리해 300줄·복잡도 8 이내를 유지해야 한다.
// [동작] CachingTelemetryView에서 3대 제어 지표 카드와 <details> 진단 테이블을 렌더링한다.
// [확인] src/app/labs/caching/page.test.tsx, frontend-architecture.test.ts 및 Playwright E2E로 검증한다.
// [한계] 플릿 전체 합산 수치는 Cloud Monitoring에서 집계하며, 본 패널은 현재 연결된 API 인스턴스 기준 5분 창을 표시한다.

"use client";

import type { CachingTelemetryView } from "@/api/types";

type ControlMetricSeverity = "HEALTHY" | "WARNING" | "CRITICAL";

function severityBadgeClass(severity: ControlMetricSeverity): string {
  if (severity === "HEALTHY") {
    return "border-emerald-200 bg-emerald-100 text-emerald-800";
  }
  if (severity === "WARNING") {
    return "border-amber-200 bg-amber-100 text-amber-800";
  }
  return "border-rose-200 bg-rose-100 text-rose-800";
}

function classifyThreshold(
  valuePercent: number,
  warningThreshold: number,
  criticalThreshold: number
): ControlMetricSeverity {
  if (valuePercent > criticalThreshold) {
    return "CRITICAL";
  }
  if (valuePercent > warningThreshold) {
    return "WARNING";
  }
  return "HEALTHY";
}

function resolveFallthroughSeverity(telemetry: CachingTelemetryView): ControlMetricSeverity {
  if (telemetry.l4bEnabled && !telemetry.l4bHealthy) {
    return "CRITICAL";
  }
  return classifyThreshold(telemetry.controlPlane.cacheFallthroughRatioPercent, 15.0, 25.0);
}

function formatValkeyStatus(telemetry: CachingTelemetryView): string {
  if (!telemetry.l4bEnabled) {
    return "비활성(Tier 0)";
  }
  return telemetry.l4bHealthy ? "HEALTHY" : "FAIL_OPEN_L6";
}

export function ControlPlaneMetricsPanel({ telemetry }: { readonly telemetry: CachingTelemetryView }) {
  const { controlPlane, databaseBufferStats } = telemetry;
  const fallthroughSeverity = resolveFallthroughSeverity(telemetry);
  const dbSaturationSeverity = classifyThreshold(controlPlane.dbSaturationPercent, 70.0, 80.0);
  const shedRateSeverity = classifyThreshold(controlPlane.shedRatePercent, 0.5, 2.0);
  const localHeapMiB = (controlPlane.localHeapWeightBytes / (1024 * 1024)).toFixed(2);
  const maxHeapMiB = (controlPlane.localHeapMaxWeightBytes / (1024 * 1024)).toFixed(0);

  return (
    <div className="space-y-3.5">
      <div
        className="grid grid-cols-1 md:grid-cols-3 gap-3.5 text-xs"
        data-testid="control-plane-3-metrics"
      >
        <article
          className="rounded-xl border border-slate-200 bg-slate-50/70 p-4 space-y-2"
          data-testid="control-metric-card"
        >
          <div className="flex items-center justify-between gap-2">
            <span className="font-mono font-bold text-slate-800">1. cache_fallthrough_ratio</span>
            <span
              className={`rounded-full border px-2 py-0.5 text-[10px] font-mono font-semibold ${severityBadgeClass(fallthroughSeverity)}`}
            >
              {fallthroughSeverity}
            </span>
          </div>
          <p className="font-mono text-2xl font-bold text-indigo-700">
            {controlPlane.cacheFallthroughRatioPercent.toFixed(2)}%
          </p>
          <p className="text-[11px] text-slate-600">
            5분 L6 폴스루 {controlPlane.cacheFallthroughWindowCount} /{" "}
            {controlPlane.cacheableWindowRequestCount}건 (정상 &lt;= 15% · 경고 &gt; 25%)
          </p>
          <p className="text-[11px] text-slate-500">
            Valkey {formatValkeyStatus(telemetry)} · 로컬 힙 {localHeapMiB} / {maxHeapMiB} MiB
          </p>
        </article>

        <article
          className="rounded-xl border border-slate-200 bg-slate-50/70 p-4 space-y-2"
          data-testid="control-metric-card"
        >
          <div className="flex items-center justify-between gap-2">
            <span className="font-mono font-bold text-slate-800">2. db_saturation</span>
            <span
              className={`rounded-full border px-2 py-0.5 text-[10px] font-mono font-semibold ${severityBadgeClass(dbSaturationSeverity)}`}
            >
              {dbSaturationSeverity}
            </span>
          </div>
          <p className="font-mono text-2xl font-bold text-emerald-700">
            {controlPlane.dbSaturationPercent.toFixed(2)}%
          </p>
          <p className="text-[11px] text-slate-600">
            활성 커넥션 {databaseBufferStats.activeBackends} / 상한 {controlPlane.dbMaxConnections} (경고 &gt; 70% ·
            치명 &gt; 80%)
          </p>
          <p className="text-[11px] text-slate-500">
            PostgreSQL 18 버퍼 히트{" "}
            <span className="font-mono font-semibold text-emerald-700" data-testid="pg-buffer-hit-ratio">
              {databaseBufferStats.bufferHitRatioPercent.toFixed(2)}%
            </span>
          </p>
        </article>

        <article
          className="rounded-xl border border-slate-200 bg-slate-50/70 p-4 space-y-2"
          data-testid="control-metric-card"
        >
          <div className="flex items-center justify-between gap-2">
            <span className="font-mono font-bold text-slate-800">3. shed_rate</span>
            <span
              className={`rounded-full border px-2 py-0.5 text-[10px] font-mono font-semibold ${severityBadgeClass(shedRateSeverity)}`}
            >
              {shedRateSeverity}
            </span>
          </div>
          <p className="font-mono text-2xl font-bold text-slate-900">
            {controlPlane.shedRatePercent.toFixed(2)}%
          </p>
          <p className="text-[11px] text-slate-600">
            503·429 차단 {controlPlane.shedRequestCount}건 (정상 0% · 경고 &gt; 0.5%)
          </p>
          <p className="text-[11px] text-slate-500">
            읽기 {telemetry.readStatementTimeoutMillis}ms / 팔로워 {controlPlane.followerWaitTimeoutMillis}ms · 열린
            병합 {telemetry.openFinancialCoalescedReads}건
          </p>
        </article>
      </div>

      <details className="rounded-xl border border-slate-200 bg-slate-50/50 px-3.5 py-2.5 text-xs">
        <summary className="cursor-pointer font-semibold text-slate-700 select-none">
          진단 드릴다운 (네임스페이스 {telemetry.namespaces.length}종 · 무효화 신호{" "}
          {telemetry.totalInvalidationSignals}건 · CDN 퍼지 {telemetry.totalCdnTagPurges}건 · 노드{" "}
          {telemetry.instanceId})
        </summary>
        <div className="mt-3 overflow-x-auto">
          <table className="w-full text-left text-[11px] border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-slate-500">
                <th className="py-1.5 pr-3">네임스페이스</th>
                <th className="py-1.5 pr-3">5분 적중률 (요청)</th>
                <th className="py-1.5 pr-3">로컬 항목</th>
                <th className="py-1.5 pr-3">제거 (만료/용량/무효화)</th>
                <th className="py-1.5">단일 비행 병합</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 font-mono text-slate-700">
              {telemetry.namespaces.map((namespaceStats) => (
                <tr key={namespaceStats.namespaceKey}>
                  <td className="py-1.5 pr-3 font-semibold text-slate-900">{namespaceStats.namespaceKey}</td>
                  <td className="py-1.5 pr-3">
                    {namespaceStats.windowHitRatePercent.toFixed(1)}% ({namespaceStats.windowRequestCount})
                  </td>
                  <td className="py-1.5 pr-3">{namespaceStats.estimatedSize}</td>
                  <td className="py-1.5 pr-3">
                    {namespaceStats.expiredRemovalCount} / {namespaceStats.sizeEvictionCount} /{" "}
                    {namespaceStats.explicitInvalidationCount}
                  </td>
                  <td className="py-1.5">{namespaceStats.stampedeCoalescedCount}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </div>
  );
}
