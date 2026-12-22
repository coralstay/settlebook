// ---
// title: frontend/src/api/analytics-api.ts
// description: '퍼스트파티 UX 태깅 이벤트 배치 전송과 OpenFeature A/B 실험 통계 리포트(JSON·CSV) 조회 API 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 프론트엔드 UX 태깅 수집기와 실험실 리포트 콘솔이 원시 fetch 없이 http-core 단일 인증·타임아웃 파이프라인을
//   통해 백엔드 /api/v1/analytics 엔드포인트를 호출해야 한다.
// [동작] X-Settlebook-Cohort 헤더를 실어 POST /api/v1/analytics/events를 호출하고,
//   GET /api/v1/analytics/reports/ab-summary 및 .csv 엔드포인트로 리포트를 조회·다운로드한다.
// [확인] src/api/client.test.ts, src/lib/ux-telemetry/tracker.test.ts 및 Playwright E2E로 검증한다.
// [한계] 오프라인 브라우징 큐잉은 지원하지 않으며 일시 전송 오류는 UX 흐름을 방해하지 않도록 호출자에서 흡수한다.

import { API_BASE, getOrCreateStickyCohortId, requestJson, requestTextWithAuthRetry } from "./http-core";
import type {
  AcquisitionFunnelSummaryView,
  AnalyticsTenantScopeView,
  CreateTenantExperimentRequest,
  ExperimentLifecycleRequest,
  ExperimentRolloutControlView,
  IngestUxTelemetryRequest,
  IngestUxTelemetryResponse,
  PublicTenantPortalView,
  RecordPublicAcquisitionRequest,
  RecordPublicAcquisitionResponse,
  TenantAbExperimentView,
  TenantUxReportBundleView,
  UpdateExperimentRolloutRequest,
  UpdateTenantExperimentRequest,
  UxAbReportView,
} from "./types";

export const analyticsApi = {
  ingestUxEvents(
    token: string,
    payload: IngestUxTelemetryRequest,
    options?: { keepalive?: boolean; cohortOverride?: string | null }
  ): Promise<IngestUxTelemetryResponse> {
    const cohortId = options?.cohortOverride ?? getOrCreateStickyCohortId();
    const headers: Record<string, string> = {};
    if (cohortId) {
      headers["X-Settlebook-Cohort"] = cohortId;
    }
    return requestJson<IngestUxTelemetryResponse>(
      `${API_BASE}/api/v1/analytics/events`,
      {
        method: "POST",
        headers,
        body: JSON.stringify(payload),
        keepalive: options?.keepalive ?? false,
      },
      token
    );
  },

  getUxAbReport(
    token: string,
    experimentKey = "dashboard_insight_layout",
    days = 14,
    signal?: AbortSignal
  ): Promise<UxAbReportView> {
    const params = new URLSearchParams({
      experimentKey,
      days: String(days),
    });
    return requestJson<UxAbReportView>(
      `${API_BASE}/api/v1/analytics/reports/ab-summary?${params.toString()}`,
      { signal: signal ?? null },
      token
    );
  },

  downloadUxAbReportCsv(
    token: string,
    experimentKey = "dashboard_insight_layout",
    days = 14
  ): Promise<string> {
    const params = new URLSearchParams({
      experimentKey,
      days: String(days),
    });
    return requestTextWithAuthRetry(
      `${API_BASE}/api/v1/analytics/reports/ab-summary.csv?${params.toString()}`,
      token,
      "UX A/B 리포트 CSV 내보내기 실패"
    );
  },

  listAnalyticsTenants(token: string, signal?: AbortSignal): Promise<AnalyticsTenantScopeView[]> {
    return requestJson<AnalyticsTenantScopeView[]>(
      `${API_BASE}/api/v1/analytics/tenants`,
      { signal: signal ?? null },
      token
    );
  },

  getTenantReportBundle(
    token: string,
    days = 14,
    tenantId?: string,
    signal?: AbortSignal
  ): Promise<TenantUxReportBundleView> {
    const params = new URLSearchParams({ days: String(days) });
    if (tenantId) {
      params.set("tenantId", tenantId);
    }
    return requestJson<TenantUxReportBundleView>(
      `${API_BASE}/api/v1/analytics/reports/tenant-bundle?${params.toString()}`,
      { signal: signal ?? null },
      token
    );
  },

  listTenantExperiments(token: string, signal?: AbortSignal): Promise<TenantAbExperimentView[]> {
    return requestJson<TenantAbExperimentView[]>(
      `${API_BASE}/api/v1/analytics/experiments`,
      { signal: signal ?? null },
      token
    );
  },

  createTenantExperiment(
    token: string,
    payload: CreateTenantExperimentRequest
  ): Promise<TenantAbExperimentView> {
    return requestJson<TenantAbExperimentView>(
      `${API_BASE}/api/v1/analytics/experiments`,
      {
        method: "POST",
        body: JSON.stringify(payload),
      },
      token
    );
  },

  updateTenantExperiment(
    token: string,
    experimentKey: string,
    updatePayload: UpdateTenantExperimentRequest
  ): Promise<TenantAbExperimentView> {
    return requestJson<TenantAbExperimentView>(
      `${API_BASE}/api/v1/analytics/experiments/${encodeURIComponent(experimentKey)}`,
      {
        method: "PATCH",
        body: JSON.stringify(updatePayload),
      },
      token
    );
  },

  archiveTenantExperiment(
    token: string,
    experimentKey: string,
    lifecycleRequest: ExperimentLifecycleRequest = {}
  ): Promise<TenantAbExperimentView> {
    return requestJson<TenantAbExperimentView>(
      `${API_BASE}/api/v1/analytics/experiments/${encodeURIComponent(experimentKey)}/archive`,
      {
        method: "POST",
        body: JSON.stringify(lifecycleRequest),
      },
      token
    );
  },

  restoreTenantExperiment(
    token: string,
    experimentKey: string,
    lifecycleRequest: ExperimentLifecycleRequest = {}
  ): Promise<TenantAbExperimentView> {
    return requestJson<TenantAbExperimentView>(
      `${API_BASE}/api/v1/analytics/experiments/${encodeURIComponent(experimentKey)}/restore`,
      {
        method: "POST",
        body: JSON.stringify(lifecycleRequest),
      },
      token
    );
  },

  getExperimentControl(
    token: string,
    experimentKey = "dashboard_insight_layout",
    signal?: AbortSignal
  ): Promise<ExperimentRolloutControlView> {
    return requestJson<ExperimentRolloutControlView>(
      `${API_BASE}/api/v1/analytics/experiments/${encodeURIComponent(experimentKey)}/control`,
      { signal: signal ?? null },
      token
    );
  },

  updateExperimentControl(
    token: string,
    experimentKey: string,
    payload: UpdateExperimentRolloutRequest
  ): Promise<ExperimentRolloutControlView> {
    return requestJson<ExperimentRolloutControlView>(
      `${API_BASE}/api/v1/analytics/experiments/${encodeURIComponent(experimentKey)}/control`,
      {
        method: "PUT",
        body: JSON.stringify(payload),
      },
      token
    );
  },

  getPublicTenantPortal(tenantCode: string, signal?: AbortSignal): Promise<PublicTenantPortalView> {
    return requestJson<PublicTenantPortalView>(
      `${API_BASE}/api/v1/public/tenants/${encodeURIComponent(tenantCode)}`,
      { signal: signal ?? null }
    );
  },

  recordPublicAcquisition(
    acquisitionRequest: RecordPublicAcquisitionRequest
  ): Promise<RecordPublicAcquisitionResponse> {
    return requestJson<RecordPublicAcquisitionResponse>(`${API_BASE}/api/v1/public/analytics/acquisition`, {
      method: "POST",
      body: JSON.stringify(acquisitionRequest),
    });
  },

  getAcquisitionSummary(
    token: string,
    days = 14,
    signal?: AbortSignal
  ): Promise<AcquisitionFunnelSummaryView> {
    const queryParams = new URLSearchParams({ days: String(days) });
    return requestJson<AcquisitionFunnelSummaryView>(
      `${API_BASE}/api/v1/analytics/reports/acquisition-summary?${queryParams.toString()}`,
      { signal: signal ?? null },
      token
    );
  },
};
