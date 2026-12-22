// ---
// title: frontend/src/app/labs/ux-analytics/page.tsx
// description: '퍼스트파티 UX 태깅(클릭·스크롤·분노 클릭·Web Vitals)과 백엔드 OpenFeature A/B z-검정 리포트를 통합 확인하는 실험실 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 프론트엔드 UX 태깅 이벤트가 어디에 저장·집계되며 백엔드 OpenFeature A/B 테스트 변형과 어떻게 결합해
//   통계 리포트로 산출되는지 외부 유료 SaaS 없이 인앱 콘솔과 CSV/JSON 내보내기로 즉시 확인할 수 있어야 한다.
// [동작] useUxAbReport 훅으로 백엔드 리포트와 실시간 세션 텔레메트리를 연결해 AbComparisonPanel과
//   LiveTagStreamCard를 조합하고, 수집 Opt-out 토글·수동 플러시·샘플 버스트·CSV/JSON 내보내기를 제공한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright UX A/B 리포트 E2E로 검증한다.
// [한계] 테넌트 소속 세션 기준 행 수준 보안(RLS) 리포트를 제공하며 전체 테넌트 횡단 집계는 포함하지 않는다.

"use client";

import Link from "next/link";
import { Activity, ArrowLeft, Download, FileJson, RefreshCw, Send, ShieldCheck } from "lucide-react";
import { AbComparisonPanel } from "@/components/analytics/ab-comparison-panel";
import { AcquisitionFunnelCard } from "@/components/analytics/acquisition-funnel-card";
import { ExperimentRolloutControlCard } from "@/components/analytics/experiment-rollout-control-card";
import { LiveTagStreamCard } from "@/components/analytics/live-tag-stream-card";
import { SampleSizeCalculatorCard } from "@/components/analytics/sample-size-calculator-card";
import { TenantExperimentRegistryCard } from "@/components/analytics/tenant-experiment-registry-card";
import { REPORT_WINDOW_PRESETS, useUxAbReport } from "@/components/analytics/use-ux-ab-report";
import { cn } from "@/lib/format";

export default function UxAnalyticsLabPage() {
  const reportState = useUxAbReport();

  return (
    <div className="space-y-6" data-track-section="ux-analytics-lab">
      <section className="rounded-2xl border border-indigo-200/80 bg-gradient-to-r from-indigo-50/80 via-white to-emerald-50/70 p-5 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-1.5 max-w-3xl">
            <div className="flex flex-wrap items-center gap-2">
              <Link
                href="/labs"
                data-track-id="ux-lab-back-to-hub"
                className="inline-flex items-center gap-1 text-[11px] font-semibold text-slate-600 hover:text-indigo-700"
              >
                <ArrowLeft className="h-3.5 w-3.5" />
                실험실 맵으로 돌아가기
              </Link>
              <span className="inline-flex items-center gap-1 rounded-full bg-indigo-600 px-2.5 py-0.5 text-[10px] font-semibold text-white">
                <Activity className="h-3 w-3" />
                퍼스트파티 $0 UX 태깅 · OpenFeature A/B 리포트
              </span>
            </div>
            <h2 className="text-lg font-bold text-slate-900">
              클릭 · 스크롤 · Web Vitals 태깅 → 백엔드 OpenFeature A/B 통계 리포트
            </h2>
            <p className="text-xs text-slate-600 leading-relaxed">
              외부 유료 분석 SaaS 없이 프론트엔드에서 수집한 시맨틱 클릭(<code className="font-mono">data-track-id</code>),
              스크롤 깊이(25/50/75/100%), 분노 클릭, 브라우저 네이티브 Web Vitals를{" "}
              <code className="font-mono text-indigo-700">POST /api/v1/analytics/events</code>로 전송하고, 서버가
              확정한 OpenFeature 변형(<code className="font-mono">{reportState.experimentKey}</code>)과 결합해{" "}
              <code className="font-mono text-indigo-700">GET /api/v1/analytics/reports/ab-summary</code>에서 즉시
              리포트를 산출합니다.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              data-track-id="ux-lab-toggle-consent"
              onClick={() => reportState.telemetry.setEnabled(!reportState.telemetry.enabled)}
              className={cn(
                "inline-flex items-center gap-1.5 rounded-xl border px-3 py-2 text-xs font-semibold transition cursor-pointer",
                reportState.telemetry.enabled
                  ? "bg-emerald-50 border-emerald-300 text-emerald-800"
                  : "bg-slate-100 border-slate-300 text-slate-600"
              )}
            >
              <ShieldCheck className="h-3.5 w-3.5" />
              {reportState.telemetry.enabled ? "UX 태깅 활성 (Opt-in)" : "UX 태깅 중지 (Opt-out)"}
            </button>
            <button
              type="button"
              data-track-id="ux-lab-simulate-burst"
              disabled={!reportState.hasTenant || reportState.simulating}
              onClick={reportState.simulateSampleBurst}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 transition cursor-pointer"
            >
              <Send className="h-3.5 w-3.5" />
              {reportState.simulating ? "전송 중..." : "샘플 A/B 전환 태그 전송"}
            </button>
            <button
              type="button"
              data-track-id="ux-lab-flush-refresh"
              disabled={reportState.flushing}
              onClick={reportState.flushAndRefresh}
              className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition cursor-pointer"
            >
              <RefreshCw className={cn("h-3.5 w-3.5", (reportState.flushing || reportState.isLoading) && "animate-spin")} />
              즉시 플러시 · 갱신
            </button>
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-indigo-100 text-[11px] font-mono text-slate-600">
          <div className="flex flex-wrap items-center gap-3">
            <span>할당 변형: <strong className="text-indigo-700">{reportState.assignedVariant}</strong></span>
            <span>코호트: <strong>{reportState.telemetry.cohortId ?? "tenant-default"}</strong></span>
            <span>대기 큐: <strong>{reportState.telemetry.pendingCount}건</strong></span>
            <span>세션 전송 완료: <strong>{reportState.telemetry.flushedCount}건</strong></span>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {REPORT_WINDOW_PRESETS.map((presetDays) => (
              <button
                key={presetDays}
                type="button"
                data-track-id={`ux-lab-window-${presetDays}d`}
                onClick={() => reportState.setWindowDays(presetDays)}
                className={cn(
                  "rounded-lg px-2.5 py-1 text-[11px] font-semibold transition cursor-pointer",
                  reportState.windowDays === presetDays
                    ? "bg-slate-900 text-white"
                    : "bg-white border border-slate-200 text-slate-600 hover:bg-slate-100"
                )}
              >
                최근 {presetDays}일
              </button>
            ))}
            <button
              type="button"
              data-track-id="ux-lab-export-csv"
              disabled={!reportState.hasTenant || reportState.exportingCsv}
              onClick={reportState.exportCsv}
              className="inline-flex items-center gap-1 rounded-lg bg-white border border-slate-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50 cursor-pointer"
            >
              <Download className="h-3 w-3 text-emerald-600" />
              CSV 리포트
            </button>
            <button
              type="button"
              data-track-id="ux-lab-export-json"
              disabled={!reportState.report}
              onClick={reportState.exportJsonReport}
              className="inline-flex items-center gap-1 rounded-lg bg-white border border-slate-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50 cursor-pointer"
            >
              <FileJson className="h-3 w-3 text-indigo-600" />
              JSON
            </button>
          </div>
        </div>
      </section>

      {reportState.errorMessage && (
        <div className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-3 text-xs text-rose-800">
          {reportState.errorMessage}
        </div>
      )}

      {reportState.hasTenant && (
        <TenantExperimentRegistryCard
          experiments={reportState.experiments}
          selectedExperimentKey={reportState.experimentKey}
          canWrite={reportState.canWrite}
          creating={reportState.creatingExperiment}
          mutatingExperiment={reportState.mutatingExperiment}
          onSelect={reportState.setExperimentKey}
          onCreate={reportState.createExperiment}
          onUpdate={reportState.updateExperiment}
          onArchive={reportState.archiveExperiment}
          onRestore={reportState.restoreExperiment}
        />
      )}

      {reportState.control && (
        <ExperimentRolloutControlCard
          key={reportState.control.experimentKey}
          control={reportState.control}
          canWrite={reportState.canWrite}
          updating={reportState.updatingControl}
          onApply={reportState.applyRolloutControl}
        />
      )}

      {reportState.report && <AbComparisonPanel report={reportState.report} />}

      <SampleSizeCalculatorCard />

      {reportState.acquisitionSummary && (
        <AcquisitionFunnelCard summary={reportState.acquisitionSummary} />
      )}

      <LiveTagStreamCard
        topElements={reportState.report?.topElements ?? []}
        routeBreakdown={reportState.report?.routeBreakdown ?? []}
        recentEvents={reportState.telemetry.recentEvents}
      />
    </div>
  );
}
