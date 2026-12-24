// ---
// title: frontend/src/features/analytics/hooks/use-ux-ab-queries.ts
// description: 'UX 분석 실험실의 A/B 실험 목록·통계 리포트·런타임 제어·유입 퍼널 4종 조회 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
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

interface UseUxAbQueriesOptions {
  readonly accessToken: string | null;
  readonly hasTenant: boolean;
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
  experimentKey,
  windowDays,
  notifyError,
}: UseUxAbQueriesOptions) {
  const isEnabled = Boolean(accessToken) && hasTenant;
  const tokenKey = accessToken ?? "";

  const experimentsResource = useAsyncResource<TenantAbExperimentView[]>({
    enabled: isEnabled,
    queryKey: `ux-ab-experiments:${tokenKey}`,
    load: (signal) => loadWithToken(accessToken, (token) => apiClient.listTenantExperiments(token, signal)),
    fallbackError: "테넌트별 A/B 실험 목록 조회에 실패했습니다.",
    onError: notifyError,
  });

  const reportResource = useAsyncResource<UxAbReportView>({
    enabled: isEnabled,
    queryKey: `ux-ab:${tokenKey}:${experimentKey}:${windowDays}`,
    load: (signal) =>
      loadWithToken(accessToken, (token) =>
        apiClient.getUxAbReport(token, experimentKey, windowDays, signal)
      ),
    fallbackError: "UX · OpenFeature A/B 리포트 조회에 실패했습니다.",
    onError: notifyError,
  });

  const controlResource = useAsyncResource<ExperimentRolloutControlView>({
    enabled: isEnabled,
    queryKey: `ux-ab-control:${tokenKey}:${experimentKey}`,
    load: (signal) =>
      loadWithToken(accessToken, (token) => apiClient.getExperimentControl(token, experimentKey, signal)),
    fallbackError: "OpenFeature A/B 런타임 제어 상태 조회에 실패했습니다.",
    onError: notifyError,
  });

  const acquisitionSummaryResource = useAsyncResource<AcquisitionFunnelSummaryView>({
    enabled: isEnabled,
    queryKey: `ux-acquisition-summary:${tokenKey}:${windowDays}`,
    load: (signal) =>
      loadWithToken(accessToken, (token) => apiClient.getAcquisitionSummary(token, windowDays, signal)),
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
