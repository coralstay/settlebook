// ---
// title: frontend/src/features/caching-lab/hooks/use-caching-lab.ts
// description: '/labs/caching 실시간 텔레메트리 조회 및 3종 라이브 캐싱 벤치마크 실행 상태를 관리하는 커스텀 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 캐싱 전략 콘솔 UI에서 네트워크 상태·에러 처리·벤치마크 실행을 분리해 컴포넌트를 단순하게 유지한다.
// [동작] useAsyncResource로 /api/v1/labs/caching/telemetry를 선언형 조회하고,
//   executeBenchmark로 /api/v1/labs/caching/benchmark를 실행해 결과를 누적한다.
// [확인] src/app/labs/caching/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 벤치마크 실행은 TENANT_ADMIN 또는 SUPER_ADMIN 쓰기 권한이 있는 세션에서만 허용된다.

"use client";

import { useCallback, useState } from "react";
import { apiClient } from "@/api/client";
import type {
  CacheBenchmarkResultView,
  CacheBenchmarkScenarioId,
  CachingTelemetryView,
} from "@/api/types";
import { useAuth } from "@/features/auth";
import { useAsyncResource } from "@/hooks/use-async-resource";
import { toErrorMessage } from "@/lib/errors";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

export interface CachingLabControllerState {
  telemetry: CachingTelemetryView | null;
  loading: boolean;
  errorMessage: string | null;
  runningScenario: CacheBenchmarkScenarioId | null;
  benchmarkHistory: CacheBenchmarkResultView[];
  canRunBenchmark: boolean;
  refreshTelemetry: () => void;
  executeBenchmark: (scenario: CacheBenchmarkScenarioId, concurrency?: number) => Promise<void>;
}

export function useCachingLab(): CachingLabControllerState {
  const { session, canWrite, activeTenantId, notify } = useAuth();
  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const [runningScenario, setRunningScenario] = useState<CacheBenchmarkScenarioId | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [benchmarkHistory, setBenchmarkHistory] = useState<CacheBenchmarkResultView[]>([]);

  const telemetryResource = useAsyncResource<CachingTelemetryView>({
    enabled: Boolean(session?.accessToken),
    queryKey: `caching-telemetry:${session?.userId ?? "anon"}:${activeTenantId ?? "self"}`,
    load: (signal) => {
      const token = accessTokenRef.current ?? "";
      return apiClient.getCachingTelemetry(token, signal);
    },
    fallbackError: "캐싱 전략 텔레메트리 조회에 실패했습니다.",
  });

  const executeBenchmark = useCallback(
    async (scenario: CacheBenchmarkScenarioId, concurrency?: number) => {
      const token = accessTokenRef.current;
      if (!token || !canWrite) return;
      setRunningScenario(scenario);
      setActionError(null);
      try {
        const benchmarkResult = await apiClient.runCachingBenchmark(token, {
          scenario,
          ...(concurrency !== undefined ? { concurrency } : {}),
          tenantId: activeTenantId ?? null,
        });
        setBenchmarkHistory((previous) => [benchmarkResult, ...previous].slice(0, 6));
        notify("success", benchmarkResult.verdictSummary);
        telemetryResource.reload();
      } catch (caughtError: unknown) {
        const message = toErrorMessage(caughtError, "라이브 캐싱 벤치마크 실행에 실패했습니다.");
        setActionError(message);
        notify("error", message);
      } finally {
        setRunningScenario(null);
      }
    },
    [accessTokenRef, activeTenantId, canWrite, notify, telemetryResource]
  );

  return {
    telemetry: telemetryResource.data,
    loading: telemetryResource.isLoading,
    errorMessage: actionError ?? telemetryResource.errorMessage,
    runningScenario,
    benchmarkHistory,
    canRunBenchmark: canWrite,
    refreshTelemetry: telemetryResource.reload,
    executeBenchmark,
  };
}
