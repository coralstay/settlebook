// ---
// title: frontend/src/features/overview/components/overview-console.tsx
// description: '핵심 정산 KPI, Recharts 일별·플랫폼별 매출·비용 차트, 대사·회로 차단기 현황 대시보드 콘솔'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2027-01-01'
// ---
// [왜] app/page.tsx를 얇은 라우트 진입점으로 유지하고 대시보드 조합 UI를 overview 피처에 응집시킨다.
// [동작] useOverviewDashboard와 useTenantExperimentSlot 결과를 받아 상단 액션 바·A/B 배너·KPI 카드·차트·최근 원장·역할별 온보딩 패널을 렌더링한다.
// [확인] src/app/page.test.tsx, src/features/overview/model/overview-aggregates.test.ts, src/features/overview/model/role-onboarding-guide.test.tsx 및 e2e/dashboard.spec.ts로 검증한다.
// [한계] 차트 집계 기간은 당월 1일부터 오늘(Asia/Seoul 기준)로 고정되며 수동 새로고침을 사용한다.

"use client";

import dynamic from "next/dynamic";
import Link from "next/link";
import { Download, FlaskConical } from "lucide-react";
import { SnapshotRefreshControl } from "@/components/common/snapshot-refresh-control";
import { useTenantExperimentSlot } from "@/features/analytics";
import { OverviewAbBanner } from "@/features/overview/components/overview-ab-banner";
import { OverviewKpiCards } from "@/features/overview/components/overview-kpi-cards";
import { OverviewOnboardingPanel } from "@/features/overview/components/overview-onboarding-panel";
import { PlatformAndStoreSidebar } from "@/features/overview/components/platform-and-store-sidebar";
import { RecentLedgersTable } from "@/features/overview/components/recent-ledgers-table";
import { useOverviewDashboard } from "@/features/overview/hooks/use-overview-dashboard";
import { monthStartKstIso, todayKstIso } from "@/lib/format";

const DailySalesTrendChart = dynamic(
  () =>
    import("@/features/overview/components/daily-sales-trend-chart").then(
      (chartModule) => chartModule.DailySalesTrendChart
    ),
  {
    ssr: false,
    loading: () => (
      <section
        aria-label="일별 배달 매출 차트 불러오는 중"
        className="xl:col-span-8 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs"
      >
        <div className="h-80 rounded-xl bg-slate-100 animate-pulse" />
      </section>
    ),
  }
);

export function OverviewConsole() {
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
          <SnapshotRefreshControl
            lastFetchedAt={dashboard.lastFetchedAt}
            loading={dashboard.loading}
            onRefresh={() => void dashboard.reload()}
            trackId="dashboard-refresh"
            buttonVariant="primary"
          />
        </div>
      </div>

      <OverviewAbBanner
        variant={insightLayoutVariant}
        revision={dashboard.capabilities?.revision}
        effectiveFeeRatePercent={dashboard.effectiveFeeRatePercent}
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

      <OverviewOnboardingPanel role={dashboard.userRole} hasFeature={dashboard.hasFeature} />
    </div>
  );
}
