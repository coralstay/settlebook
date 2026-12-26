// ---
// title: frontend/src/features/analytics/hooks/use-ux-ab-queries.ts
// description: 'UX 분석 실험실의 A/B 실험 목록·통계 리포트·런타임 제어·유입 퍼널 4종 조회 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] useUxAbReport(313줄)에서 4개 비동기 조회 리소스를 분리해 조회와 변경 책임을 독립시킨다.
// [동작] accessToken·experimentKey·windowDays를 기준으로 실험 목록, A/B 리포트, 런타임 제어, 유입 요약을 조회한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 테넌트가 소속된 인증 세션에서만 활성화된다.

"use client";

import {
  apiClient,
  type AcquisitionFunnelSummaryView,
  type ExperimentRolloutControlView,
  type TenantAbExperimentView,
  type UxAbReportView,
} from "@/api/client";
import { useAsyncResource } from "@/hooks/use-async-resource";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

interface UseUxAbQueriesOptions {
  readonly accessToken: string | null;
  readonly hasTenant: boolean;
  readonly scopedTenantId: string | null;
  readonly tenantScopeKey: string;
  readonly experimentKey: string;
  readonly windowDays: number;
  readonly notifyError: (message: string) => void;
}

function loadWithToken<Result>(
  accessToken: string | null,
  fetcher: (token: string) => Promise<Result>
): Promise<Result> {
  if (!accessToken) {
    return Promise.reject(new Error("인증 세션이 필요합니다."));
  }
  return fetcher(accessToken);
}

export function useUxAbQueries({
  accessToken,
  hasTenant,
  scopedTenantId,
  tenantScopeKey,
  experimentKey,
  windowDays,
  notifyError,
}: UseUxAbQueriesOptions) {
  const accessTokenRef = useStableAccessToken(accessToken);
  const isEnabled = Boolean(accessToken) && hasTenant;

  const experimentsResource = useAsyncResource<TenantAbExperimentView[]>({
    enabled: isEnabled,
    queryKey: `ux-ab-experiments:${tenantScopeKey}`,
    load: (signal) =>
      loadWithToken(accessTokenRef.current, (token) =>
        scopedTenantId
          ? apiClient.listTenantExperiments(token, signal, scopedTenantId)
          : apiClient.listTenantExperiments(token, signal)
      ),
    fallbackError: "테넌트별 A/B 실험 목록 조회에 실패했습니다.",
    onError: notifyError,
  });

  const reportResource = useAsyncResource<UxAbReportView>({
    enabled: isEnabled,
    queryKey: `ux-ab:${tenantScopeKey}:${experimentKey}:${windowDays}`,
    load: (signal) =>
      loadWithToken(accessTokenRef.current, (token) =>
        scopedTenantId
          ? apiClient.getUxAbReport(token, experimentKey, windowDays, signal, scopedTenantId)
          : apiClient.getUxAbReport(token, experimentKey, windowDays, signal)
      ),
    fallbackError: "UX · OpenFeature A/B 리포트 조회에 실패했습니다.",
    onError: notifyError,
  });

  const controlResource = useAsyncResource<ExperimentRolloutControlView>({
    enabled: isEnabled,
    queryKey: `ux-ab-control:${tenantScopeKey}:${experimentKey}`,
    load: (signal) =>
      loadWithToken(accessTokenRef.current, (token) =>
        scopedTenantId
          ? apiClient.getExperimentControl(token, experimentKey, signal, scopedTenantId)
          : apiClient.getExperimentControl(token, experimentKey, signal)
      ),
    fallbackError: "OpenFeature A/B 런타임 제어 상태 조회에 실패했습니다.",
    onError: notifyError,
  });

  const acquisitionSummaryResource = useAsyncResource<AcquisitionFunnelSummaryView>({
    enabled: isEnabled,
    queryKey: `ux-acquisition-summary:${tenantScopeKey}:${windowDays}`,
    load: (signal) =>
      loadWithToken(accessTokenRef.current, (token) =>
        scopedTenantId
          ? apiClient.getAcquisitionSummary(token, windowDays, signal, scopedTenantId)
          : apiClient.getAcquisitionSummary(token, windowDays, signal)
      ),
    fallbackError: "유입 귀속 퍼널 요약 조회에 실패했습니다.",
    onError: notifyError,
  });

  return {
    experimentsResource,
    reportResource,
    controlResource,
    acquisitionSummaryResource,
  };
}
