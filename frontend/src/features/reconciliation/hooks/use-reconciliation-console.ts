// ---
// title: frontend/src/features/reconciliation/hooks/use-reconciliation-console.ts
// description: '1계층 3자 차액 대사 이력 조회·대사 실행·탭 전환 상태를 캡슐화하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] reconciliation/page.tsx에서 1계층 대사 이력 조회와 실행 상태 부수효과를 분리해
//   페이지 컴포넌트를 3계층 탭·결과 시각화 렌더링에 집중시킨다.
// [동작] GET /api/v1/reconciliations와 POST /api/v1/reconciliations/run 호출을 관리하고,
//   최신 대사 스냅샷과 실행 핸들러를 제공한다.
// [확인] src/app/reconciliation/page.test.tsx(Vitest), e2e/operations.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 2계층 외부 정본 대사와 회계 기간 마감 상태는 각 하위 패널의 전용 훅이 독립 관리한다.

"use client";

import { useCallback, useEffect, useState } from "react";
import { apiClient, type ReconciliationRunView } from "@/api/client";
import { useAuth } from "@/features/auth";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";
import { toErrorMessage } from "@/lib/errors";
import { formatKrw, todayKstIso } from "@/lib/format";

export type ReconciliationTabId = "tier1" | "external" | "accounting";

export function useReconciliationConsole() {
  const { session, canWrite, notify } = useAuth();
  const [activeTab, setActiveTab] = useState<ReconciliationTabId>("tier1");
  const [businessDate, setBusinessDate] = useState(todayKstIso());
  const [reconciliationRuns, setReconciliationRuns] = useState<ReconciliationRunView[]>([]);
  const [loading, setLoading] = useState(false);
  const [running, setRunning] = useState(false);
  const [lastFetchedAt, setLastFetchedAt] = useState<string | null>(null);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const userId = session?.userId ?? null;

  const loadRuns = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    setLoading(true);
    try {
      setReconciliationRuns(await apiClient.listReconciliations(accessToken));
      setLastFetchedAt(new Date().toISOString());
    } catch (error) {
      notify("error", toErrorMessage(error, "대사 이력 조회에 실패했습니다."));
    } finally {
      setLoading(false);
    }
  }, [accessTokenRef, notify]);

  useEffect(() => {
    if (!userId) return;
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    let cancelled = false;
    void apiClient
      .listReconciliations(accessToken)
      .then((loadedRuns) => {
        if (!cancelled) {
          setReconciliationRuns(loadedRuns);
          setLastFetchedAt(new Date().toISOString());
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) notify("error", toErrorMessage(error, "대사 이력 조회에 실패했습니다."));
      });
    return () => {
      cancelled = true;
    };
  }, [accessTokenRef, userId, notify]);

  async function runReconciliation() {
    if (!session || !canWrite) return;
    setRunning(true);
    try {
      const reconciliationResult = await apiClient.runReconciliation(session.accessToken, businessDate);
      notify(
        reconciliationResult.status === "MATCHED" ? "success" : "error",
        `${reconciliationResult.businessDate} 3자 대사 결과: ${reconciliationResult.status} (차액 ${formatKrw(reconciliationResult.discrepancyKrw)})`
      );
      await loadRuns();
    } catch (error) {
      notify("error", toErrorMessage(error, "3자 차액 대사 실행에 실패했습니다."));
    } finally {
      setRunning(false);
    }
  }

  return {
    canWrite,
    activeTab,
    setActiveTab,
    businessDate,
    setBusinessDate,
    reconciliationRuns,
    latestRun: reconciliationRuns[0] ?? null,
    loading,
    running,
    lastFetchedAt,
    loadRuns,
    runReconciliation,
  };
}
