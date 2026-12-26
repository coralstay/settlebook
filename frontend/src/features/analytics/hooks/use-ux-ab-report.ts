// ---
// title: frontend/src/features/analytics/hooks/use-ux-ab-report.ts
// description: 'UX 태깅·OpenFeature A/B 리포트 조회와 실험 제어·내보내기를 조합하는 파사드 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 조회 훅(useUxAbQueries)과 변경 훅(useUxAbMutations)을 단일 파사드 훅으로 조합해
//   호출부 인터페이스를 유지하면서 각 파일의 복잡도와 길이를 엄격히 제한한다.
// [동작] 선택된 experimentKey·windowDays 상태를 보관하고 조회 결과와 액션 핸들러를 통합 반환한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright UX A/B 리포트 E2E로 검증한다.
// [한계] 조회 기간은 1~90일 프리셋(7/14/30일) 단위로 전환한다.

"use client";

import { useCallback, useState } from "react";
import { useUxAbMutations } from "@/features/analytics/hooks/use-ux-ab-mutations";
import { useUxAbQueries } from "@/features/analytics/hooks/use-ux-ab-queries";
import { useUxTelemetry } from "@/features/analytics/components/ux-telemetry-provider";
import { useAuth } from "@/features/auth";

export const REPORT_WINDOW_PRESETS = [7, 14, 30] as const;

function resolveAnalyticsTenantScope(
  session: ReturnType<typeof useAuth>["session"],
  activeTenantId: string | null
) {
  if (!session) {
    return {
      accessToken: null,
      scopedTenantId: null,
      hasTenant: false,
      tenantScopeKey: "anon:none",
    };
  }
  const scopedTenantId = session.role === "SUPER_ADMIN" ? activeTenantId : null;
  const effectiveTenantId = activeTenantId ?? session.tenantId;
  return {
    accessToken: session.accessToken,
    scopedTenantId,
    hasTenant: Boolean(effectiveTenantId),
    tenantScopeKey: `${session.userId}:${effectiveTenantId ?? "none"}`,
  };
}

export function useUxAbReport() {
  const { session, activeTenantId, canWrite, experimentVariant, refreshCapabilities, notify } = useAuth();
  const telemetry = useUxTelemetry();
  const [windowDays, setWindowDays] = useState<number>(14);
  const [experimentKey, setExperimentKey] = useState<string>("dashboard_insight_layout");
  const { accessToken, scopedTenantId, hasTenant, tenantScopeKey } = resolveAnalyticsTenantScope(
    session,
    activeTenantId
  );
  const notifyError = useCallback((message: string) => notify("error", message), [notify]);

  const { experimentsResource, reportResource, controlResource, acquisitionSummaryResource } =
    useUxAbQueries({
      accessToken,
      hasTenant,
      scopedTenantId,
      tenantScopeKey,
      experimentKey,
      windowDays,
      notifyError,
    });

  const mutations = useUxAbMutations({
    accessToken,
    hasTenant,
    scopedTenantId,
    experimentKey,
    windowDays,
    sessionId: telemetry.sessionId,
    report: reportResource.data,
    setExperimentKey,
    reloadExperiments: experimentsResource.reload,
    reloadReport: reportResource.reload,
    reloadControl: controlResource.reload,
    reloadAcquisition: acquisitionSummaryResource.reload,
    flushTelemetryNow: telemetry.flushNow,
    refreshCapabilities,
    notify,
  });

  const experiments = experimentsResource.data ?? [];
  const selectedExperiment = experiments.find((experiment) => experiment.experimentKey === experimentKey);
  const defaultControlVariant = selectedExperiment ? selectedExperiment.controlVariant : "control";

  return {
    experimentKey,
    setExperimentKey,
    experiments,
    assignedVariant: experimentVariant(experimentKey, defaultControlVariant),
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
    ...mutations,
  };
}
