// ---
// title: frontend/src/features/overview/hooks/use-overview-dashboard.ts
// description: '대시보드 5종 정산·대사·회로 차단기·점포 병렬 조회 및 KPI/차트 집계·CSV 내보내기 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] app/page.tsx에 중복돼 있던 초기 마운트 조회와 수동 새로고침 조회를 단일 스냅샷 로더로 통합하고
//   페이지 컴포넌트를 선언적 레이아웃 조합으로 단순화한다.
// [동작] 당월 1일~오늘(Asia/Seoul) 기준으로 5개 API를 병렬 호출해 일별 정산·원장·대사·회로 차단기·점포 상태를
//   초기 1회 로드하고, 수동 새로고침 시 동일 스냅샷을 재조회한다.
// [확인] src/app/page.test.tsx 및 e2e/dashboard.spec.ts(요청 횟수 단언 포함)로 검증한다.
// [한계] 백그라운드 자동 폴링은 의도적으로 수행하지 않고 수동 새로고침만 제공한다.

"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  apiClient,
  type CircuitBreakerStatus,
  type DailySettlementView,
  type LedgerEntryView,
  type ReconciliationRunView,
  type StoreView,
} from "@/api/client";
import { useAuth } from "@/features/auth";
import { triggerCsvDownload } from "@/lib/csv-download";
import { toErrorMessage } from "@/lib/errors";
import { monthStartKstIso, todayKstIso } from "@/lib/format";
import { buildDailyChartData, buildPlatformBreakdown, summarizeKpis } from "@/features/overview/model/overview-aggregates";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

const EMPTY_OVERVIEW_SNAPSHOT: OverviewSnapshot = {
  daily: [],
  ledgers: [],
  recons: [],
  circuitBreaker: null,
  stores: [],
};

interface OverviewSnapshot {
  readonly daily: DailySettlementView[];
  readonly ledgers: LedgerEntryView[];
  readonly recons: ReconciliationRunView[];
  readonly circuitBreaker: CircuitBreakerStatus | null;
  readonly stores: StoreView[];
}

async function fetchOverviewSnapshot(accessToken: string): Promise<OverviewSnapshot> {
  const from = monthStartKstIso();
  const to = todayKstIso();
  const [daily, ledgerPage, recons, circuitBreaker, stores] = await Promise.all([
    apiClient.listDailySettlements(accessToken, from, to),
    apiClient.listLedgersKeyset(accessToken, { from, to, cursorDate: null, cursorId: null, limit: 6 }),
    apiClient.listReconciliations(accessToken),
    apiClient.circuitBreakerStatus(accessToken),
    apiClient.listStores(accessToken),
  ]);
  return { daily, ledgers: ledgerPage.items, recons, circuitBreaker, stores };
}

function formatEffectiveFeeRatePercent(grossSalesKrw: number, netSettlementKrw: number): string {
  if (grossSalesKrw <= 0) {
    return "0.0";
  }
  const totalCostKrw = Math.max(0, grossSalesKrw - netSettlementKrw);
  return ((totalCostKrw / grossSalesKrw) * 100).toFixed(1);
}

function isActiveRequest(
  mountedRef: { readonly current: boolean },
  requestSequenceRef: { readonly current: number },
  requestSequence: number
): boolean {
  return mountedRef.current && requestSequence === requestSequenceRef.current;
}

export function useOverviewDashboard() {
  const { session, capabilities, hasFeature, notify } = useAuth();
  const [loading, setLoading] = useState(true);
  const [snapshot, setSnapshot] = useState<OverviewSnapshot>(EMPTY_OVERVIEW_SNAPSHOT);
  const [lastFetchedAt, setLastFetchedAt] = useState<string | null>(null);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const mountedRef = useRef(true);
  const requestSequenceRef = useRef(0);
  const principalKey = session ? `${session.userId}:${session.tenantId ?? ""}` : null;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const reload = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    const requestSequence = requestSequenceRef.current + 1;
    requestSequenceRef.current = requestSequence;
    setLoading(true);
    try {
      const loadedSnapshot = await fetchOverviewSnapshot(accessToken);
      if (isActiveRequest(mountedRef, requestSequenceRef, requestSequence)) {
        setSnapshot(loadedSnapshot);
        setLastFetchedAt(new Date().toISOString());
      }
    } catch (error) {
      if (isActiveRequest(mountedRef, requestSequenceRef, requestSequence)) {
        notify("error", toErrorMessage(error, "대시보드 데이터 조회에 실패했습니다."));
      }
    } finally {
      if (isActiveRequest(mountedRef, requestSequenceRef, requestSequence)) {
        setLoading(false);
      }
    }
  }, [accessTokenRef, notify]);

  useEffect(() => {
    const accessToken = accessTokenRef.current;
    if (!principalKey || !accessToken) return;
    const requestSequence = requestSequenceRef.current + 1;
    requestSequenceRef.current = requestSequence;
    let cancelled = false;
    const isStillCurrent = () =>
      !cancelled && isActiveRequest(mountedRef, requestSequenceRef, requestSequence);
    void fetchOverviewSnapshot(accessToken)
      .then((loadedSnapshot) => {
        if (isStillCurrent()) {
          setSnapshot(loadedSnapshot);
          setLastFetchedAt(new Date().toISOString());
        }
      })
      .catch((error: unknown) => {
        if (isStillCurrent()) {
          notify("error", toErrorMessage(error, "대시보드 데이터 조회에 실패했습니다."));
        }
      })
      .finally(() => {
        if (isStillCurrent()) {
          setLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [accessTokenRef, principalKey, notify]);

  const kpis = useMemo(() => summarizeKpis(snapshot.daily), [snapshot.daily]);
  const chartData = useMemo(() => buildDailyChartData(snapshot.daily), [snapshot.daily]);
  const platformBreakdown = useMemo(() => buildPlatformBreakdown(snapshot.daily), [snapshot.daily]);
  const effectiveFeeRatePercent = useMemo(
    () => formatEffectiveFeeRatePercent(kpis.gross, kpis.net),
    [kpis.gross, kpis.net]
  );

  const handleExportOverviewCsv = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    const from = monthStartKstIso();
    const to = todayKstIso();
    try {
      const csvText = await apiClient.downloadDailySettlementsCsv(accessToken, from, to);
      triggerCsvDownload(`daily-settlements_${from}_${to}.csv`, csvText);
      notify("success", `당월 일별 정산 CSV (${from}~${to}) 다운로드를 시작했습니다.`);
    } catch (error) {
      notify("error", toErrorMessage(error, "정산 CSV 다운로드에 실패했습니다."));
    }
  }, [accessTokenRef, notify]);

  return {
    userRole: session?.role ?? null,
    capabilities,
    hasFeature,
    loading,
    lastFetchedAt,
    ledgers: snapshot.ledgers,
    latestRecon: snapshot.recons[0] ?? null,
    circuitBreaker: snapshot.circuitBreaker,
    stores: snapshot.stores,
    kpis,
    chartData,
    platformBreakdown,
    effectiveFeeRatePercent,
    reload,
    handleExportOverviewCsv,
  };
}
