// ---
// title: frontend/src/features/analytics/hooks/use-ux-ab-mutations.ts
// description: '테넌트 A/B 실험 CRUD·비율 제어·UX 태그 플러시/시뮬레이션·CSV/JSON 내보내기 액션 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] useUxAbReport에서 실험 생성·수정·보관·복구·비율 변경·내보내기 명령을 분리해
//   파일당 300줄·함수당 복잡도 7 이하 기준을 충족한다.
// [동작] 각 useAsyncAction이 백엔드 변경 API를 호출하고 관련 조회 리소스와 capabilities를 동기 갱신한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 샘플 태그 버스트는 /labs/ux-analytics 경로 기준 고정 3종 이벤트(클릭·스크롤·전환)를 전송한다.

"use client";

import {
  apiClient,
  type CreateTenantExperimentRequest,
  type ExperimentRolloutAction,
  type UpdateTenantExperimentRequest,
  type UxAbReportView,
  type UxTelemetryEventInput,
} from "@/api/client";
import { useAsyncAction } from "@/hooks/use-async-action";
import { triggerCsvDownload } from "@/lib/csv-download";

interface UseUxAbMutationsOptions {
  readonly accessToken: string | null;
  readonly hasTenant: boolean;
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

  const createExperimentAction = useAsyncAction(
    async (createRequest: CreateTenantExperimentRequest) => {
      if (!canCallTenantApi || !accessToken) return false;
      const created = await apiClient.createTenantExperiment(accessToken, createRequest);
      setExperimentKey(created.experimentKey);
      reloadExperiments();
      await refreshCapabilities();
      notify(
        "success",
        `새 테넌트 A/B 실험(${created.experimentKey})이 등록되어 OpenFeature 평가에 즉시 활성화되었습니다.`
      );
      return true;
    },
    { fallbackError: "새 테넌트 A/B 실험 등록에 실패했습니다.", onError }
  );

  const updateExperimentAction = useAsyncAction(
    async (targetKey: string, updatePayload: UpdateTenantExperimentRequest) => {
      if (!canCallTenantApi || !accessToken) return false;
      await apiClient.updateTenantExperiment(accessToken, targetKey, updatePayload);
      reloadExperiments();
      reloadReport();
      notify("success", `테넌트 A/B 실험(${targetKey}) 메타데이터를 수정했습니다.`);
      return true;
    },
    { fallbackError: "테넌트 A/B 실험 수정에 실패했습니다.", onError }
  );

  const archiveExperimentAction = useAsyncAction(
    async (targetKey: string) => {
      if (!canCallTenantApi || !accessToken) return false;
      await apiClient.archiveTenantExperiment(accessToken, targetKey, { reason: "console-archive" });
      reloadExperiments();
      reloadControl();
      await refreshCapabilities();
      notify("success", `테넌트 A/B 실험(${targetKey})을 보관(ARCHIVED) 처리했습니다.`);
      return true;
    },
    { fallbackError: "테넌트 A/B 실험 보관에 실패했습니다.", onError }
  );

  const restoreExperimentAction = useAsyncAction(
    async (targetKey: string) => {
      if (!canCallTenantApi || !accessToken) return false;
      await apiClient.restoreTenantExperiment(accessToken, targetKey, {
        rolloutPercentage: 50,
        reason: "console-restore",
      });
      reloadExperiments();
      reloadControl();
      await refreshCapabilities();
      notify("success", `테넌트 A/B 실험(${targetKey})을 50% 비율로 복구했습니다.`);
      return true;
    },
    { fallbackError: "테넌트 A/B 실험 복구에 실패했습니다.", onError }
  );

  const updateControlAction = useAsyncAction(
    async (action: ExperimentRolloutAction, rolloutPercentage: number | null, changeReason: string) => {
      if (!canCallTenantApi || !accessToken) return;
      const updatedControl = await apiClient.updateExperimentControl(accessToken, experimentKey, {
        action,
        rolloutPercentage,
        reason: changeReason.trim() || null,
      });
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
      await apiClient.ingestUxEvents(accessToken, {
        events: buildSampleBurstEvents(sessionId, experimentKey),
      });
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
      const csvContent = await apiClient.downloadUxAbReportCsv(accessToken, experimentKey, windowDays);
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
    flushing: flushAndRefreshAction.isRunning,
    simulating: simulateConversionAction.isRunning,
    exportingCsv: exportCsvAction.isRunning,
    updatingControl: updateControlAction.isRunning,
    creatingExperiment: createExperimentAction.isRunning,
    mutatingExperiment:
      updateExperimentAction.isRunning ||
      archiveExperimentAction.isRunning ||
      restoreExperimentAction.isRunning,
    flushAndRefresh: () => void flushAndRefreshAction.run(),
    simulateSampleBurst: () => void simulateConversionAction.run(),
    exportCsv: () => void exportCsvAction.run(),
    createExperiment: async (createRequest: CreateTenantExperimentRequest) =>
      Boolean(await createExperimentAction.run(createRequest)),
    updateExperiment: async (targetKey: string, updatePayload: UpdateTenantExperimentRequest) =>
      Boolean(await updateExperimentAction.run(targetKey, updatePayload)),
    archiveExperiment: async (targetKey: string) =>
      Boolean(await archiveExperimentAction.run(targetKey)),
    restoreExperiment: async (targetKey: string) =>
      Boolean(await restoreExperimentAction.run(targetKey)),
    applyRolloutControl: (
      action: ExperimentRolloutAction,
      rolloutPercentage: number | null,
      changeReason: string
    ) => void updateControlAction.run(action, rolloutPercentage, changeReason),
    exportJsonReport,
  };
}
