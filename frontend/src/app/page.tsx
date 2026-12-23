// ---
// title: frontend/src/app/page.tsx
// description: '핵심 정산 KPI, Recharts 일별·플랫폼별 매출·비용 차트, 대사·회로 차단기 실시간 현황을 보여주는 통합 대시보드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] 경영진과 재무 운영자가 로그인 직후 당월 매출·수수료·순정산액, 플랫폼별 비중, 최근 대사·회로 차단기 상태를 한눈에 보되 각 섹션 컴포넌트를 명확히 분리한다.
// [동작] Promise.all로 5개 API를 병렬 조회해 lib/overview-aggregates의 순수 함수로 KPI·영업일 오름차순 시계열·총매출 내림차순 플랫폼 집계를 계산하고 OverviewKpiCards, DailySalesTrendChart, PlatformAndStoreSidebar, RecentLedgersTable에 전달한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 배포 대시보드 검증으로 확인한다. Vitest 회귀 테스트 src/app/page.test.tsx·src/lib/overview-aggregates.test.ts도 실행한다.
// [한계] 차트 집계 기간은 당월 1일부터 오늘(Asia/Seoul 기준)로 고정되며 실시간 웹소켓 푸시 대신 수동 새로고침을 사용한다.

"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Download, FlaskConical, Gauge, RefreshCw, Scale } from "lucide-react";
import {
  apiClient,
  CircuitBreakerStatus,
  DailySettlementView,
  LedgerEntryView,
  ReconciliationRunView,
  StoreView,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { DailySalesTrendChart } from "@/components/overview/daily-sales-trend-chart";
import { OverviewKpiCards } from "@/components/overview/overview-kpi-cards";
import { PlatformAndStoreSidebar } from "@/components/overview/platform-and-store-sidebar";
import { RecentLedgersTable } from "@/components/overview/recent-ledgers-table";
import { useTenantExperimentSlot } from "@/hooks/use-tenant-experiment-slot";
import { triggerCsvDownload } from "@/lib/csv-download";
import { cn, monthStartKstIso, todayKstIso } from "@/lib/format";
import { buildDailyChartData, buildPlatformBreakdown, summarizeKpis } from "@/lib/overview-aggregates";

export default function OverviewPage() {
  const { session, capabilities, hasFeature, notify } = useAuth();
  const { variant: insightLayoutVariant, observeVisibility: observeInsightSlot } = useTenantExperimentSlot(
    "dashboard_insight_layout",
    "control"
  );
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
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "대시보드 데이터 조회에 실패했습니다.");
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
      .catch((error: unknown) => {
        if (!cancelled) {
          notify("error", error instanceof Error ? error.message : "대시보드 데이터 조회에 실패했습니다.");
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [userId, notify]);

  const kpis = useMemo(() => summarizeKpis(daily), [daily]);
  const chartData = useMemo(() => buildDailyChartData(daily), [daily]);
  const platformBreakdown = useMemo(() => buildPlatformBreakdown(daily), [daily]);
  const effectiveFeeRatePct = useMemo(() => {
    if (kpis.gross <= 0) return "0.0";
    const totalCost = Math.max(0, kpis.gross - kpis.net);
    return ((totalCost / kpis.gross) * 100).toFixed(1);
  }, [kpis.gross, kpis.net]);

  async function handleExportOverviewCsv() {
    const token = accessTokenRef.current;
    if (!token) return;
    const from = monthStartKstIso();
    const to = todayKstIso();
    try {
      const csvText = await apiClient.downloadDailySettlementsCsv(token, from, to);
      triggerCsvDownload(`daily-settlements_${from}_${to}.csv`, csvText);
      notify("success", `당월 일별 정산 CSV (${from}~${to}) 다운로드를 시작했습니다.`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "정산 CSV 다운로드에 실패했습니다.");
    }
  }

  return (
    <div className="space-y-6" data-track-section="dashboard-overview">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-xs font-medium text-slate-500">
          당월 누적 집계 ({monthStartKstIso()} ~ {todayKstIso()}) · 활성 점포 {stores.length}개
        </p>
        <div className="flex items-center gap-2">
          <button
            type="button"
            data-track-id="dashboard-export-csv"
            onClick={() => void handleExportOverviewCsv()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3.5 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition cursor-pointer"
          >
            <Download className="h-3.5 w-3.5 text-emerald-600" />
            정산 CSV
          </button>
          {hasFeature("chaos_simulator") && (
            <Link
              href="/simulator"
              data-track-id="dashboard-open-simulator"
              className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3.5 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition"
            >
              <FlaskConical className="h-3.5 w-3.5 text-indigo-600" />
              배달 주문 시뮬레이션
            </Link>
          )}
          <button
            type="button"
            data-track-id="dashboard-refresh"
            onClick={() => void load()}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 transition cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
            새로고침
          </button>
        </div>
      </div>

      {insightLayoutVariant === "treatment" ? (
        <section
          ref={observeInsightSlot}
          data-testid="ab-treatment-insight-banner"
          data-track-section="ab-insight-banner"
          className="rounded-2xl border border-indigo-200/80 bg-gradient-to-r from-indigo-50/90 via-white to-emerald-50/70 px-5 py-4 flex flex-wrap items-center justify-between gap-4"
        >
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <span className="inline-flex items-center rounded-full bg-indigo-600 px-2.5 py-0.5 text-[10px] font-semibold text-white">
                OpenFeature A/B · treatment
              </span>
              {typeof capabilities?.revision === "string" && capabilities.revision.trim().length > 0 && (
                <span className="text-[11px] font-mono text-slate-500">api rev {capabilities.revision}</span>
              )}
            </div>
            <p className="text-sm font-semibold text-slate-900">
              실효 공제율 {effectiveFeeRatePct}% · 최근 3자 대사 상태{" "}
              <span className="text-indigo-700">{recons[0]?.status ?? "미실행"}</span>
            </p>
            <p className="text-xs text-slate-600">
              읽기 전용 대시보드 실험 변형입니다(복식부기 원장 및 정산 금액 계산 불변).
            </p>
          </div>
          {hasFeature("reconciliation_audit") && (
            <div className="flex items-center gap-2">
              <Link
                href="/reconciliation"
                data-track-id="ab-treatment-recon-cta"
                data-track-conversion="dashboard_ab_cta"
                className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-indigo-200 px-3 py-2 text-xs font-semibold text-indigo-700 hover:bg-indigo-50 transition"
              >
                <Scale className="h-3.5 w-3.5" />
                3자 대사 점검
              </Link>
              <Link
                href="/concurrency-lab"
                data-track-id="ab-treatment-lab-cta"
                data-track-conversion="dashboard_ab_cta"
                className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition"
              >
                <Gauge className="h-3.5 w-3.5" />
                동시성 제어 실험실
              </Link>
            </div>
          )}
        </section>
      ) : (
        hasFeature("reconciliation_audit") && (
          <div
            ref={observeInsightSlot}
            data-testid="ab-control-quick-bar"
            data-track-section="ab-control-bar"
            className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200/80 bg-white px-4 py-2.5 text-xs text-slate-600"
          >
            <span>
              OpenFeature A/B · <strong className="text-slate-900">control</strong> · 당월 실효 공제율 {effectiveFeeRatePct}%
            </span>
            <Link
              href="/reconciliation"
              data-track-id="ab-control-recon-cta"
              data-track-conversion="dashboard_ab_cta"
              className="inline-flex items-center gap-1 font-semibold text-indigo-700 hover:text-indigo-900"
            >
              <Scale className="h-3.5 w-3.5" />
              3자 대사 바로가기
            </Link>
          </div>
        )
      )}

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
