// ---
// title: frontend/src/app/page.tsx
// description: '핵심 정산 KPI, Recharts 일별·플랫폼별 매출·비용 차트, 대사·회로 차단기 실시간 현황을 보여주는 통합 대시보드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 경영진과 재무 운영자가 로그인 직후 당월 매출·수수료·순정산액, 플랫폼별 비중, 최근 대사·회로 차단기 상태를 한눈에 보되 각 섹션 컴포넌트를 명확히 분리한다.
// [동작] Promise.all로 5개 API를 병렬 조회해 KPI·시계열·플랫폼 집계를 계산하고 OverviewKpiCards, DailySalesTrendChart, PlatformAndStoreSidebar, RecentLedgersTable에 전달한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 배포 대시보드 검증으로 확인한다.
// [한계] 차트 집계 기간은 당월 1일부터 오늘(Asia/Seoul 기준)로 고정되며 실시간 웹소켓 푸시 대신 수동 새로고침을 사용한다.

"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { FlaskConical, RefreshCw } from "lucide-react";
import {
  apiClient,
  CircuitBreakerStatus,
  DailySettlementView,
  LedgerEntryView,
  ReconciliationRunView,
  StoreView,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { DailyChartPoint, DailySalesTrendChart } from "@/components/overview/daily-sales-trend-chart";
import { OverviewKpiCards, OverviewKpiSummary } from "@/components/overview/overview-kpi-cards";
import {
  PlatformAndStoreSidebar,
  PlatformBreakdownEntry,
} from "@/components/overview/platform-and-store-sidebar";
import { RecentLedgersTable } from "@/components/overview/recent-ledgers-table";
import { cn, monthStartKstIso, todayKstIso } from "@/lib/format";

export default function OverviewPage() {
  const { session, notify } = useAuth();
  const [loading, setLoading] = useState(true);
  const [daily, setDaily] = useState<DailySettlementView[]>([]);
  const [ledgers, setLedgers] = useState<LedgerEntryView[]>([]);
  const [recons, setRecons] = useState<ReconciliationRunView[]>([]);
  const [circuitBreaker, setCircuitBreaker] = useState<CircuitBreakerStatus | null>(null);
  const [stores, setStores] = useState<StoreView[]>([]);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const userId = session?.userId ?? null;

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  const load = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token) return;
    setLoading(true);
    try {
      const from = monthStartKstIso();
      const to = todayKstIso();
      const [dailyRows, ledgerPage, reconRuns, cbStatus, storeList] = await Promise.all([
        apiClient.listDailySettlements(token, from, to),
        apiClient.listLedgersKeyset(token, from, to, null, null, 6),
        apiClient.listReconciliations(token),
        apiClient.circuitBreakerStatus(token),
        apiClient.listStores(token),
      ]);
      setDaily(dailyRows);
      setLedgers(ledgerPage.items);
      setRecons(reconRuns);
      setCircuitBreaker(cbStatus);
      setStores(storeList);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "대시보드 데이터 조회에 실패했습니다.");
    } finally {
      setLoading(false);
    }
  }, [notify]);

  useEffect(() => {
    if (!userId) return;
    const token = accessTokenRef.current;
    if (!token) return;
    let cancelled = false;
    const from = monthStartKstIso();
    const to = todayKstIso();

    void Promise.all([
      apiClient.listDailySettlements(token, from, to),
      apiClient.listLedgersKeyset(token, from, to, null, null, 6),
      apiClient.listReconciliations(token),
      apiClient.circuitBreakerStatus(token),
      apiClient.listStores(token),
    ])
      .then(([dailyRows, ledgerPage, reconRuns, cbStatus, storeList]) => {
        if (cancelled) return;
        setDaily(dailyRows);
        setLedgers(ledgerPage.items);
        setRecons(reconRuns);
        setCircuitBreaker(cbStatus);
        setStores(storeList);
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          notify("error", err instanceof Error ? err.message : "대시보드 데이터 조회에 실패했습니다.");
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [userId, notify]);

  const kpis = useMemo<OverviewKpiSummary>(
    () =>
      daily.reduce(
        (acc, row) => ({
          gross: acc.gross + row.grossSalesKrw,
          fees: acc.fees + row.platformFeeKrw + row.royaltyFeeKrw,
          net: acc.net + row.netSettlementKrw,
          orders: acc.orders + row.orderCount,
          cancels: acc.cancels + row.cancelledCount,
        }),
        { gross: 0, fees: 0, net: 0, orders: 0, cancels: 0 }
      ),
    [daily]
  );

  const chartData = useMemo<DailyChartPoint[]>(() => {
    const byDate = new Map<string, DailyChartPoint>();
    for (const row of daily) {
      const prev = byDate.get(row.businessDate) ?? {
        date: row.businessDate.slice(5),
        총매출: 0,
        순정산액: 0,
        수수료로열티: 0,
      };
      prev.총매출 += row.grossSalesKrw;
      prev.순정산액 += row.netSettlementKrw;
      prev.수수료로열티 += row.platformFeeKrw + row.royaltyFeeKrw;
      byDate.set(row.businessDate, prev);
    }
    return Array.from(byDate.entries())
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([, v]) => v);
  }, [daily]);

  const platformBreakdown = useMemo<PlatformBreakdownEntry[]>(() => {
    const byPlatform = new Map<string, PlatformBreakdownEntry>();
    for (const row of daily) {
      const cur = byPlatform.get(row.platformCode) ?? {
        platformCode: row.platformCode,
        gross: 0,
        orders: 0,
        fee: 0,
      };
      cur.gross += row.grossSalesKrw;
      cur.orders += row.orderCount;
      cur.fee += row.platformFeeKrw;
      byPlatform.set(row.platformCode, cur);
    }
    return Array.from(byPlatform.values());
  }, [daily]);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-xs font-medium text-slate-500">
          당월 누적 집계 ({monthStartKstIso()} ~ {todayKstIso()}) · 활성 점포 {stores.length}개
        </p>
        <div className="flex items-center gap-2">
          <Link
            href="/simulator"
            className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3.5 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition"
          >
            <FlaskConical className="h-3.5 w-3.5 text-indigo-600" />
            배달 주문 시뮬레이션
          </Link>
          <button
            type="button"
            onClick={() => void load()}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 transition cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
            새로고침
          </button>
        </div>
      </div>

      <OverviewKpiCards kpis={kpis} latestRecon={recons[0] ?? null} circuitBreaker={circuitBreaker} />

      <div className="grid grid-cols-1 xl:grid-cols-12 gap-6">
        <DailySalesTrendChart data={chartData} />
        <PlatformAndStoreSidebar
          totalGross={kpis.gross}
          platformBreakdown={platformBreakdown}
          stores={stores}
        />
      </div>

      <RecentLedgersTable ledgers={ledgers} />
    </div>
  );
}
