// ---
// title: frontend/src/app/page.tsx
// description: '핵심 정산 KPI, Recharts 일별·플랫폼별 매출·비용 차트, 대사·회로 차단기 실시간 현황을 보여주는 통합 대시보드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] 경영진과 재무 운영자가 로그인 직후 당월 매출·수수료·순정산액과 대사·회로 차단기 현황을 한눈에 보되
//   페이지 컴포넌트는 훅과 프레젠테이션 섹션 조합에만 집중하도록 분리한다.
// [동작] useOverviewDashboard가 5개 API 병렬 조회와 집계·CSV 내보내기를 처리하고,
//   OverviewAbBanner·OverviewKpiCards·DailySalesTrendChart·PlatformAndStoreSidebar·RecentLedgersTable을 조립한다.
// [확인] src/app/page.test.tsx, src/lib/overview-aggregates.test.ts 및 e2e/dashboard.spec.ts로 검증한다.
// [한계] 차트 집계 기간은 당월 1일부터 오늘(Asia/Seoul 기준)로 고정되며 수동 새로고침을 사용한다.

"use client";

import Link from "next/link";
import { Download, FlaskConical, RefreshCw } from "lucide-react";
import { DailySalesTrendChart } from "@/components/overview/daily-sales-trend-chart";
import { OverviewAbBanner } from "@/components/overview/overview-ab-banner";
import { OverviewKpiCards } from "@/components/overview/overview-kpi-cards";
import { PlatformAndStoreSidebar } from "@/components/overview/platform-and-store-sidebar";
import { RecentLedgersTable } from "@/components/overview/recent-ledgers-table";
import { useOverviewDashboard } from "@/components/overview/use-overview-dashboard";
import { useTenantExperimentSlot } from "@/hooks/use-tenant-experiment-slot";
import { cn, monthStartKstIso, todayKstIso } from "@/lib/format";

export default function OverviewPage() {
  const dashboard = useOverviewDashboard();
  const { variant: insightLayoutVariant, observeVisibility: observeInsightSlot } = useTenantExperimentSlot(
    "dashboard_insight_layout",
    "control"
  );

  return (
    <div className="space-y-6" data-track-section="dashboard-overview">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-xs font-medium text-slate-500">
          당월 누적 집계 ({monthStartKstIso()} ~ {todayKstIso()}) · 활성 점포 {dashboard.stores.length}개
        </p>
        <div className="flex items-center gap-2">
          <button
            type="button"
            data-track-id="dashboard-export-csv"
            onClick={() => void dashboard.handleExportOverviewCsv()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3.5 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition cursor-pointer"
          >
            <Download className="h-3.5 w-3.5 text-emerald-600" />
            정산 CSV
          </button>
          {dashboard.hasFeature("chaos_simulator") && (
            <Link
              href="/labs/simulator"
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
            onClick={() => void dashboard.reload()}
            disabled={dashboard.loading}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 transition cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", dashboard.loading && "animate-spin")} />
            새로고침
          </button>
        </div>
      </div>

      <OverviewAbBanner
        variant={insightLayoutVariant}
        revision={dashboard.capabilities?.revision}
        effectiveFeeRatePct={dashboard.effectiveFeeRatePct}
        latestReconStatus={dashboard.latestRecon?.status ?? null}
        showReconciliationCta={dashboard.hasFeature("reconciliation_audit")}
        observeVisibility={observeInsightSlot}
      />

      <OverviewKpiCards
        kpis={dashboard.kpis}
        latestRecon={dashboard.latestRecon}
        circuitBreaker={dashboard.circuitBreaker}
      />

      <div className="grid grid-cols-1 xl:grid-cols-12 gap-6">
        <DailySalesTrendChart data={dashboard.chartData} />
        <PlatformAndStoreSidebar
          totalGross={dashboard.kpis.gross}
          platformBreakdown={dashboard.platformBreakdown}
          stores={dashboard.stores}
        />
      </div>

      <RecentLedgersTable ledgers={dashboard.ledgers} />
    </div>
  );
}
