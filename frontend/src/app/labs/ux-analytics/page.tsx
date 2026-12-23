// ---
// title: frontend/src/app/labs/ux-analytics/page.tsx
// description: '퍼스트파티 UX 태깅(클릭·스크롤·분노 클릭·Web Vitals)과 백엔드 OpenFeature A/B z-검정 리포트를 통합 확인하는 실험실 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 프론트엔드 UX 태깅과 OpenFeature A/B 통계 리포트 조합 화면에서 상단 제어 바를
//   UxAnalyticsToolbar로 분리해 페이지 본문의 순환 복잡도를 7 이하로 유지한다.
// [동작] useUxAbReport 훅 상태를 받아 UxAnalyticsToolbar, TenantExperimentRegistryCard,
//   ExperimentRolloutControlCard, AbComparisonPanel, SampleSizeCalculatorCard, AcquisitionFunnelCard, LiveTagStreamCard를 조합한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright UX A/B 리포트 E2E로 검증한다.
// [한계] 테넌트 소속 세션 기준 행 수준 보안(RLS) 리포트를 제공하며 전체 테넌트 횡단 집계는 포함하지 않는다.

"use client";

import { AbComparisonPanel } from "@/components/analytics/ab-comparison-panel";
import { AcquisitionFunnelCard } from "@/components/analytics/acquisition-funnel-card";
import { ExperimentRolloutControlCard } from "@/components/analytics/experiment-rollout-control-card";
import { LiveTagStreamCard } from "@/components/analytics/live-tag-stream-card";
import { SampleSizeCalculatorCard } from "@/components/analytics/sample-size-calculator-card";
import { TenantExperimentRegistryCard } from "@/components/analytics/tenant-experiment-registry-card";
import { useUxAbReport } from "@/components/analytics/use-ux-ab-report";
import { UxAnalyticsToolbar } from "@/components/analytics/ux-analytics-toolbar";

function resolveReportLists(report: ReturnType<typeof useUxAbReport>["report"]) {
  if (report === null) {
    return { topElements: [], routeBreakdown: [] };
  }
  return { topElements: report.topElements, routeBreakdown: report.routeBreakdown };
}

export default function UxAnalyticsLabPage() {
  const reportState = useUxAbReport();
  const reportLists = resolveReportLists(reportState.report);

  return (
    <div className="space-y-6" data-track-section="ux-analytics-lab">
      <UxAnalyticsToolbar
        experimentKey={reportState.experimentKey}
        assignedVariant={reportState.assignedVariant}
        cohortId={reportState.telemetry.cohortId}
        pendingCount={reportState.telemetry.pendingCount}
        flushedCount={reportState.telemetry.flushedCount}
        telemetryEnabled={reportState.telemetry.enabled}
        hasTenant={reportState.hasTenant}
        hasReport={reportState.report !== null}
        simulating={reportState.simulating}
        flushing={reportState.flushing}
        isLoading={reportState.isLoading}
        exportingCsv={reportState.exportingCsv}
        windowDays={reportState.windowDays}
        onToggleConsent={() => reportState.telemetry.setEnabled(!reportState.telemetry.enabled)}
        onSimulateBurst={reportState.simulateSampleBurst}
        onFlushAndRefresh={reportState.flushAndRefresh}
        onWindowDaysChange={reportState.setWindowDays}
        onExportCsv={reportState.exportCsv}
        onExportJson={reportState.exportJsonReport}
      />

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
        topElements={reportLists.topElements}
        routeBreakdown={reportLists.routeBreakdown}
        recentEvents={reportState.telemetry.recentEvents}
      />
    </div>
  );
}
