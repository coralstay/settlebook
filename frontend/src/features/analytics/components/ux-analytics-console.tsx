// ---
// title: frontend/src/features/analytics/components/ux-analytics-console.tsx
// description: '퍼스트파티 UX 태깅·OpenFeature A/B 리포트·실험 레지스트리·유입 퍼널 조합 콘솔'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] app/labs/ux-analytics/page.tsx(109줄)를 얇은 라우트 진입점으로 유지하고
//   UX 분석·A/B 실험 카드 조합을 analytics 피처에 응집시킨다.
// [동작] useUxAbReport 상태를 툴바·실험 레지스트리·롤아웃 제어·통계 비교·표본 계산기·유입 퍼널·실시간 스트림에 연결한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 테넌트 소속 세션 기준 행 수준 보안(RLS) 리포트를 제공하며 전체 테넌트 횡단 집계는 포함하지 않는다.

"use client";

import { AbComparisonPanel } from "@/features/analytics/components/ab-comparison-panel";
import { AcquisitionFunnelCard } from "@/features/analytics/components/acquisition-funnel-card";
import { ExperimentRolloutControlCard } from "@/features/analytics/components/experiment-rollout-control-card";
import { LiveTagStreamCard } from "@/features/analytics/components/live-tag-stream-card";
import { SampleSizeCalculatorCard } from "@/features/analytics/components/sample-size-calculator-card";
import { TenantExperimentRegistryCard } from "@/features/analytics/components/tenant-experiment-registry-card";
import { UxAnalyticsToolbar } from "@/features/analytics/components/ux-analytics-toolbar";
import { useUxAbReport } from "@/features/analytics/hooks/use-ux-ab-report";

function resolveReportLists(report: ReturnType<typeof useUxAbReport>["report"]) {
  if (report === null) {
    return { topElements: [], routeBreakdown: [] };
  }
  return { topElements: report.topElements, routeBreakdown: report.routeBreakdown };
}

export function UxAnalyticsConsole() {
  const reportState = useUxAbReport();
  const reportLists = resolveReportLists(reportState.report);

  return (
    <div className="space-y-6" data-track-section="ux-analytics-lab">
      <UxAnalyticsToolbar
        telemetry={{
          assignedVariant: reportState.assignedVariant,
          cohortId: reportState.telemetry.cohortId,
          pendingCount: reportState.telemetry.pendingCount,
          flushedCount: reportState.telemetry.flushedCount,
          enabled: reportState.telemetry.enabled,
        }}
        reportSummary={{
          experimentKey: reportState.experimentKey,
          hasTenant: reportState.hasTenant,
          hasReport: reportState.report !== null,
          windowDays: reportState.windowDays,
        }}
        activity={{
          simulating: reportState.simulating,
          flushing: reportState.flushing,
          isLoading: reportState.isLoading,
          exportingCsv: reportState.exportingCsv,
        }}
        actions={{
          onToggleConsent: () => reportState.telemetry.setEnabled(!reportState.telemetry.enabled),
          onSimulateBurst: reportState.simulateSampleBurst,
          onFlushAndRefresh: reportState.flushAndRefresh,
          onWindowDaysChange: reportState.setWindowDays,
          onExportCsv: reportState.exportCsv,
          onExportJson: reportState.exportJsonReport,
        }}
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
          permissions={{
            canWrite: reportState.canWrite,
            creating: reportState.creatingExperiment,
            mutatingExperiment: reportState.mutatingExperiment,
          }}
          actions={{
            onSelect: reportState.setExperimentKey,
            onCreate: reportState.createExperiment,
            onUpdate: reportState.updateExperiment,
            onArchive: reportState.archiveExperiment,
            onRestore: reportState.restoreExperiment,
          }}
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

      {reportState.acquisitionSummary && <AcquisitionFunnelCard summary={reportState.acquisitionSummary} />}

      <LiveTagStreamCard
        topElements={reportLists.topElements}
        routeBreakdown={reportLists.routeBreakdown}
        recentEvents={reportState.telemetry.recentEvents}
      />
    </div>
  );
}
