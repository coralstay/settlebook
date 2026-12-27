// ---
// title: frontend/src/features/analytics/hooks/use-ux-ab-mutations.ts
// description: 'OpenFeature A/B 비율 제어·UX 태그 플러시/시뮬레이션·CSV/JSON 내보내기 및 실험 CRUD 조합 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] 실험 레지스트리 CRUD를 useTenantExperimentCrud로 분리하고 이 훅은 런타임 비율 제어·
//   텔레메트리 플러시/버스트·CSV/JSON 내보내기 조합에 집중시킨다.
// [동작] useAsyncAction으로 비율 변경·플러시·샘플 전송·CSV 내보내기를 실행하고 useTenantExperimentCrud 결과를 합쳐 반환한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 샘플 태그 버스트는 /labs/ux-analytics 경로 기준 고정 3종 이벤트(클릭·스크롤·전환)를 전송한다.

"use client";

import {
  apiClient,
  type ExperimentRolloutAction,
  type UxAbReportView,
  type UxTelemetryEventInput,
} from "@/api/client";
import { useTenantExperimentCrud } from "@/features/analytics/hooks/use-tenant-experiment-crud";
import { useAsyncAction } from "@/hooks/use-async-action";
import { triggerCsvDownload } from "@/lib/csv-download";

interface UseUxAbMutationsOptions {
  readonly accessToken: string | null;
  readonly hasTenant: boolean;
  readonly scopedTenantId: string | null;
  readonly experimentKey: string;
  readonly windowDays: number;
  readonly sessionId: string;
  readonly report: UxAbReportView | null;
  readonly setExperimentKey: (nextKey: string) => void;
  readonly reloadExperiments: () => void;
  readonly reloadReport: () => void;
  readonly reloadControl: () => void;
  readonly reloadAcquisition: () => void;
  readonly flushTelemetryNow: () => Promise<number>;
  readonly refreshCapabilities: () => Promise<void>;
  readonly notify: (kind: "success" | "error" | "info", message: string) => void;
}

function buildSampleBurstEvents(sessionId: string, experimentKey: string): UxTelemetryEventInput[] {
  return [
    {
      sessionId,
      routePath: "/labs/ux-analytics",
      eventType: "UI_CLICK",
      trackId: "lab-sample-ab-trigger",
      trackSection: "ux-analytics-lab",
      elementRole: "button",
      experimentKey,
      viewportBucket: "DESKTOP",
    },
    {
      sessionId,
      routePath: "/labs/ux-analytics",
      eventType: "SCROLL_DEPTH",
      scrollDepthPct: 75,
      experimentKey,
      viewportBucket: "DESKTOP",
    },
    {
      sessionId,
      routePath: "/labs/ux-analytics",
      eventType: "CTA_CONVERSION",
      trackId: "lab-sample-ab-conversion",
      trackSection: "ux-analytics-lab",
      elementRole: "button",
      experimentKey,
      viewportBucket: "DESKTOP",
    },
  ];
}

export function useUxAbMutations(options: UseUxAbMutationsOptions) {
  const {
    accessToken,
    hasTenant,
    scopedTenantId,
    experimentKey,
    windowDays,
    sessionId,
    report,
    setExperimentKey,
    reloadExperiments,
    reloadReport,
    reloadControl,
    reloadAcquisition,
    flushTelemetryNow,
    refreshCapabilities,
    notify,
  } = options;
  const onError = (message: string) => notify("error", message);
  const canCallTenantApi = Boolean(accessToken) && hasTenant;

  const crudActions = useTenantExperimentCrud({
    accessToken,
    hasTenant,
    scopedTenantId,
    setExperimentKey,
    reloadExperiments,
    reloadReport,
    reloadControl,
    refreshCapabilities,
    notify,
  });

  const updateControlAction = useAsyncAction(
    async (action: ExperimentRolloutAction, rolloutPercentage: number | null, changeReason: string) => {
      if (!canCallTenantApi || !accessToken) return;
      const rolloutPayload = {
        action,
        rolloutPercentage,
        reason: changeReason.trim() || null,
      };
      const updatedControl = scopedTenantId
        ? await apiClient.updateExperimentControl(accessToken, experimentKey, rolloutPayload, scopedTenantId)
        : await apiClient.updateExperimentControl(accessToken, experimentKey, rolloutPayload);
      reloadExperiments();
      reloadControl();
      await refreshCapabilities();
      reloadReport();
      notify(
        "success",
        `OpenFeature A/B 비율이 Treatment ${updatedControl.rolloutPercentage}% (${updatedControl.status})로 즉시 반영되었습니다.`
      );
    },
    { fallbackError: "OpenFeature A/B 런타임 제어 반영에 실패했습니다.", onError }
  );

  const flushAndRefreshAction = useAsyncAction(
    async () => {
      const flushedEventCount = await flushTelemetryNow();
      reloadReport();
      reloadAcquisition();
      notify(
        "success",
        flushedEventCount > 0
          ? `대기 중 UX 태그 ${flushedEventCount}건을 백엔드로 전송하고 A/B 리포트를 갱신했습니다.`
          : "최신 백엔드 A/B 리포트를 새로고침했습니다."
      );
    },
    { fallbackError: "UX 이벤트 플러시에 실패했습니다.", onError }
  );

  const simulateConversionAction = useAsyncAction(
    async () => {
      if (!canCallTenantApi || !accessToken) return;
      const burstPayload = { events: buildSampleBurstEvents(sessionId, experimentKey) };
      if (scopedTenantId) {
        await apiClient.ingestUxEvents(accessToken, burstPayload, { tenantId: scopedTenantId });
      } else {
        await apiClient.ingestUxEvents(accessToken, burstPayload);
      }
      reloadReport();
      notify(
        "success",
        "현재 OpenFeature 코호트 변형에 샘플 클릭·스크롤·전환 3건을 기록하고 리포트를 갱신했습니다."
      );
    },
    { fallbackError: "샘플 UX 태그 전송에 실패했습니다.", onError }
  );

  const exportCsvAction = useAsyncAction(
    async () => {
      if (!canCallTenantApi || !accessToken) return;
      const csvContent = scopedTenantId
        ? await apiClient.downloadUxAbReportCsv(accessToken, experimentKey, windowDays, scopedTenantId)
        : await apiClient.downloadUxAbReportCsv(accessToken, experimentKey, windowDays);
      triggerCsvDownload(`ux-ab-report_${experimentKey}_${windowDays}d.csv`, csvContent);
      notify("success", `OpenFeature A/B 리포트 CSV(${windowDays}일) 다운로드를 시작했습니다.`);
    },
    { fallbackError: "UX A/B CSV 다운로드에 실패했습니다.", onError }
  );

  function exportJsonReport() {
    if (!report) return;
    const jsonText = JSON.stringify(report, null, 2);
    triggerCsvDownload(
      `ux-ab-report_${experimentKey}_${windowDays}d.json`,
      jsonText,
      "application/json;charset=utf-8;"
    );
    notify("success", "현재 A/B 통계 리포트 JSON 다운로드를 시작했습니다.");
  }

  return {
    ...crudActions,
    flushing: flushAndRefreshAction.isRunning,
    simulating: simulateConversionAction.isRunning,
    exportingCsv: exportCsvAction.isRunning,
    updatingControl: updateControlAction.isRunning,
    flushAndRefresh: () => void flushAndRefreshAction.run(),
    simulateSampleBurst: () => void simulateConversionAction.run(),
    exportCsv: () => void exportCsvAction.run(),
    applyRolloutControl: (
      action: ExperimentRolloutAction,
      rolloutPercentage: number | null,
      changeReason: string
    ) => void updateControlAction.run(action, rolloutPercentage, changeReason),
    exportJsonReport,
  };
}
