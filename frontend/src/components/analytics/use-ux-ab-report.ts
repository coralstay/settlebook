// ---
// title: frontend/src/components/analytics/use-ux-ab-report.ts
// description: 'UX 태깅·OpenFeature A/B 리포트 조회, CSV/JSON 다운로드 및 테스트 태그 버스트 전송을 조율하는 코로케이트 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] UX 분석 실험실 페이지에서 비동기 리포트 조회·CSV 다운로드·수동 플러시·샘플 시뮬레이션 상태 로직을
//   표현 컴포넌트와 분리해 가독성과 테스트 용이성을 높인다.
// [동작] useAsyncResource로 GET /api/v1/analytics/reports/ab-summary를 조회하고, useAsyncAction으로
//   CSV 다운로드·JSON 내보내기·수동 이벤트 플러시 및 A/B 테스트 클릭 시뮬레이션 요청을 중복 실행 없이 처리한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright UX A/B 리포트 E2E로 검증한다.
// [한계] 조회 기간은 1~90일 프리셋(7/14/30일) 단위로 전환한다.

"use client";

import { useState } from "react";
import {
  apiClient,
  type AcquisitionFunnelSummaryView,
  type CreateTenantExperimentRequest,
  type ExperimentRolloutAction,
  type ExperimentRolloutControlView,
  type TenantAbExperimentView,
  type UpdateTenantExperimentRequest,
  type UxAbReportView,
} from "@/api/client";
import { useUxTelemetry } from "@/components/analytics/ux-telemetry-provider";
import { useAuth } from "@/components/auth-provider";
import { useAsyncAction } from "@/hooks/use-async-action";
import { useAsyncResource } from "@/hooks/use-async-resource";
import { triggerCsvDownload } from "@/lib/csv-download";

export const REPORT_WINDOW_PRESETS = [7, 14, 30] as const;

export function useUxAbReport() {
  const { session, canWrite, experimentVariant, refreshCapabilities, notify } = useAuth();
  const telemetry = useUxTelemetry();
  const [windowDays, setWindowDays] = useState<number>(14);
  const [experimentKey, setExperimentKey] = useState<string>("dashboard_insight_layout");
  const accessToken = session?.accessToken ?? null;
  const hasTenant = Boolean(session?.tenantId);

  const experimentsResource = useAsyncResource<TenantAbExperimentView[]>({
    enabled: Boolean(accessToken) && hasTenant,
    queryKey: `ux-ab-experiments:${accessToken ?? ""}`,
    load: (signal) => {
      if (!accessToken) {
        return Promise.reject(new Error("인증 세션이 필요합니다."));
      }
      return apiClient.listTenantExperiments(accessToken, signal);
    },
    fallbackError: "테넌트별 A/B 실험 목록 조회에 실패했습니다.",
    onError: (errorMessage) => notify("error", errorMessage),
  });

  const reportResource = useAsyncResource<UxAbReportView>({
    enabled: Boolean(accessToken) && hasTenant,
    queryKey: `ux-ab:${accessToken ?? ""}:${experimentKey}:${windowDays}`,
    load: (signal) => {
      if (!accessToken) {
        return Promise.reject(new Error("인증 세션이 필요합니다."));
      }
      return apiClient.getUxAbReport(accessToken, experimentKey, windowDays, signal);
    },
    fallbackError: "UX · OpenFeature A/B 리포트 조회에 실패했습니다.",
    onError: (errorMessage) => notify("error", errorMessage),
  });

  const controlResource = useAsyncResource<ExperimentRolloutControlView>({
    enabled: Boolean(accessToken) && hasTenant,
    queryKey: `ux-ab-control:${accessToken ?? ""}:${experimentKey}`,
    load: (signal) => {
      if (!accessToken) {
        return Promise.reject(new Error("인증 세션이 필요합니다."));
      }
      return apiClient.getExperimentControl(accessToken, experimentKey, signal);
    },
    fallbackError: "OpenFeature A/B 런타임 제어 상태 조회에 실패했습니다.",
    onError: (errorMessage) => notify("error", errorMessage),
  });

  const acquisitionSummaryResource = useAsyncResource<AcquisitionFunnelSummaryView>({
    enabled: Boolean(accessToken) && hasTenant,
    queryKey: `ux-acquisition-summary:${accessToken ?? ""}:${windowDays}`,
    load: (signal) => {
      if (!accessToken) {
        return Promise.reject(new Error("인증 세션이 필요합니다."));
      }
      return apiClient.getAcquisitionSummary(accessToken, windowDays, signal);
    },
    fallbackError: "유입 귀속 퍼널 요약 조회에 실패했습니다.",
    onError: (errorMessage) => notify("error", errorMessage),
  });

  const createExperimentAction = useAsyncAction(
    async (createRequest: CreateTenantExperimentRequest) => {
      if (!accessToken || !hasTenant) return false;
      const createdExperiment = await apiClient.createTenantExperiment(accessToken, createRequest);
      setExperimentKey(createdExperiment.experimentKey);
      experimentsResource.reload();
      await refreshCapabilities();
      notify(
        "success",
        `새 테넌트 A/B 실험(${createdExperiment.experimentKey})이 등록되어 OpenFeature 평가에 즉시 활성화되었습니다.`
      );
      return true;
    },
    {
      fallbackError: "새 테넌트 A/B 실험 등록에 실패했습니다.",
      onError: (errorMessage) => notify("error", errorMessage),
    }
  );

  const updateExperimentAction = useAsyncAction(
    async (targetKey: string, updatePayload: UpdateTenantExperimentRequest) => {
      if (!accessToken || !hasTenant) return false;
      await apiClient.updateTenantExperiment(accessToken, targetKey, updatePayload);
      experimentsResource.reload();
      reportResource.reload();
      notify("success", `테넌트 A/B 실험(${targetKey}) 메타데이터를 수정했습니다.`);
      return true;
    },
    {
      fallbackError: "테넌트 A/B 실험 수정에 실패했습니다.",
      onError: (errorMessage) => notify("error", errorMessage),
    }
  );

  const archiveExperimentAction = useAsyncAction(
    async (targetKey: string) => {
      if (!accessToken || !hasTenant) return false;
      await apiClient.archiveTenantExperiment(accessToken, targetKey, { reason: "console-archive" });
      experimentsResource.reload();
      controlResource.reload();
      await refreshCapabilities();
      notify("success", `테넌트 A/B 실험(${targetKey})을 보관(ARCHIVED) 처리했습니다.`);
      return true;
    },
    {
      fallbackError: "테넌트 A/B 실험 보관에 실패했습니다.",
      onError: (errorMessage) => notify("error", errorMessage),
    }
  );

  const restoreExperimentAction = useAsyncAction(
    async (targetKey: string) => {
      if (!accessToken || !hasTenant) return false;
      await apiClient.restoreTenantExperiment(accessToken, targetKey, {
        rolloutPercentage: 50,
        reason: "console-restore",
      });
      experimentsResource.reload();
      controlResource.reload();
      await refreshCapabilities();
      notify("success", `테넌트 A/B 실험(${targetKey})을 50% 비율로 복구했습니다.`);
      return true;
    },
    {
      fallbackError: "테넌트 A/B 실험 복구에 실패했습니다.",
      onError: (errorMessage) => notify("error", errorMessage),
    }
  );

  const updateControlAction = useAsyncAction(
    async (action: ExperimentRolloutAction, rolloutPercentage: number | null, changeReason: string) => {
      if (!accessToken || !hasTenant) return;
      const updatedControl = await apiClient.updateExperimentControl(accessToken, experimentKey, {
        action,
        rolloutPercentage,
        reason: changeReason.trim() || null,
      });
      experimentsResource.reload();
      controlResource.reload();
      await refreshCapabilities();
      reportResource.reload();
      notify(
        "success",
        `OpenFeature A/B 비율이 Treatment ${updatedControl.rolloutPercentage}% (${updatedControl.status})로 즉시 반영되었습니다.`
      );
    },
    {
      fallbackError: "OpenFeature A/B 런타임 제어 반영에 실패했습니다.",
      onError: (errorMessage) => notify("error", errorMessage),
    }
  );

  const flushAndRefreshAction = useAsyncAction(
    async () => {
      const flushedEventCount = await telemetry.flushNow();
      reportResource.reload();
      acquisitionSummaryResource.reload();
      notify(
        "success",
        flushedEventCount > 0
          ? `대기 중 UX 태그 ${flushedEventCount}건을 백엔드로 전송하고 A/B 리포트를 갱신했습니다.`
          : "최신 백엔드 A/B 리포트를 새로고침했습니다."
      );
    },
    { fallbackError: "UX 이벤트 플러시에 실패했습니다.", onError: (errorMessage) => notify("error", errorMessage) }
  );

  const simulateConversionAction = useAsyncAction(
    async () => {
      if (!accessToken || !hasTenant) return;
      await apiClient.ingestUxEvents(accessToken, {
        events: [
          {
            sessionId: telemetry.sessionId,
            routePath: "/labs/ux-analytics",
            eventType: "UI_CLICK",
            trackId: "lab-sample-ab-trigger",
            trackSection: "ux-analytics-lab",
            elementRole: "button",
            experimentKey,
            viewportBucket: "DESKTOP",
          },
          {
            sessionId: telemetry.sessionId,
            routePath: "/labs/ux-analytics",
            eventType: "SCROLL_DEPTH",
            scrollDepthPct: 75,
            experimentKey,
            viewportBucket: "DESKTOP",
          },
          {
            sessionId: telemetry.sessionId,
            routePath: "/labs/ux-analytics",
            eventType: "CTA_CONVERSION",
            trackId: "lab-sample-ab-conversion",
            trackSection: "ux-analytics-lab",
            elementRole: "button",
            experimentKey,
            viewportBucket: "DESKTOP",
          },
        ],
      });
      reportResource.reload();
      notify("success", "현재 OpenFeature 코호트 변형에 샘플 클릭·스크롤·전환 3건을 기록하고 리포트를 갱신했습니다.");
    },
    { fallbackError: "샘플 UX 태그 전송에 실패했습니다.", onError: (errorMessage) => notify("error", errorMessage) }
  );

  const exportCsvAction = useAsyncAction(
    async () => {
      if (!accessToken || !hasTenant) return;
      const csvContent = await apiClient.downloadUxAbReportCsv(accessToken, experimentKey, windowDays);
      triggerCsvDownload(`ux-ab-report_${experimentKey}_${windowDays}d.csv`, csvContent);
      notify("success", `OpenFeature A/B 리포트 CSV(${windowDays}일) 다운로드를 시작했습니다.`);
    },
    { fallbackError: "UX A/B CSV 다운로드에 실패했습니다.", onError: (errorMessage) => notify("error", errorMessage) }
  );

  function exportJsonReport() {
    if (!reportResource.data) return;
    const jsonText = JSON.stringify(reportResource.data, null, 2);
    triggerCsvDownload(`ux-ab-report_${experimentKey}_${windowDays}d.json`, jsonText, "application/json;charset=utf-8;");
    notify("success", "현재 A/B 통계 리포트 JSON 다운로드를 시작했습니다.");
  }

  const experiments = experimentsResource.data ?? [];
  const selectedExperiment = experiments.find((experiment) => experiment.experimentKey === experimentKey);

  return {
    experimentKey,
    setExperimentKey,
    experiments,
    assignedVariant: experimentVariant(experimentKey, selectedExperiment?.controlVariant ?? "control"),
    canWrite,
    hasTenant,
    windowDays,
    setWindowDays,
    report: reportResource.data,
    control: controlResource.data,
    acquisitionSummary: acquisitionSummaryResource.data,
    isLoading: reportResource.isLoading,
    errorMessage: reportResource.errorMessage,
    telemetry,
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
    createExperiment: async (createRequest: CreateTenantExperimentRequest) => {
      const createdSuccessfully = await createExperimentAction.run(createRequest);
      return Boolean(createdSuccessfully);
    },
    updateExperiment: async (targetKey: string, updatePayload: UpdateTenantExperimentRequest) => {
      const updatedSuccessfully = await updateExperimentAction.run(targetKey, updatePayload);
      return Boolean(updatedSuccessfully);
    },
    archiveExperiment: async (targetKey: string) => {
      const archivedSuccessfully = await archiveExperimentAction.run(targetKey);
      return Boolean(archivedSuccessfully);
    },
    restoreExperiment: async (targetKey: string) => {
      const restoredSuccessfully = await restoreExperimentAction.run(targetKey);
      return Boolean(restoredSuccessfully);
    },
    applyRolloutControl: (action: ExperimentRolloutAction, rolloutPercentage: number | null, changeReason: string) =>
      void updateControlAction.run(action, rolloutPercentage, changeReason),
    exportJsonReport,
  };
}
