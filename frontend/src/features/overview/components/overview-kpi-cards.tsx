// ---
// title: frontend/src/features/overview/components/overview-kpi-cards.tsx
// description: '대시보드 상단 4개 핵심 KPI 카드(당월 총매출·순정산·3자 대사·회로 차단기) 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 대시보드 페이지의 상단 KPI 요약 카드 4종을 분리하고 널 안전 분기를 overview-kpi-view.ts로 위임해
//   프레젠테이션 마크업의 가독성과 낮은 순환 복잡도를 유지한다.
// [동작] 누적 매출·순정산·수수료·건수, 최근 대사 결과, 회로 차단기 상태를 뷰 모델로 투영해 4열 카드로 렌더링한다.
// [확인] src/features/overview/components/overview-components.test.tsx 및 e2e/dashboard.spec.ts로 검증한다.
// [한계] 전기 대비 증감률 비교 지표는 포함하지 않는다.

"use client";

import { Scale, ShieldAlert, ShieldCheck, TrendingUp, Wallet } from "lucide-react";
import type { CircuitBreakerStatus, ReconciliationRunView } from "@/api/client";
import { buildBreakerCardView, buildReconCardView } from "@/features/overview/model/overview-kpi-view";
import { cn, formatKrw } from "@/lib/format";

export interface OverviewKpiSummary {
  gross: number;
  fees: number;
  net: number;
  orders: number;
  cancels: number;
}

interface OverviewKpiCardsProps {
  kpis: OverviewKpiSummary;
  latestRecon: ReconciliationRunView | null;
  circuitBreaker: CircuitBreakerStatus | null;
}

export function OverviewKpiCards({ kpis, latestRecon, circuitBreaker }: OverviewKpiCardsProps) {
  const reconView = buildReconCardView(latestRecon);
  const breakerView = buildBreakerCardView(circuitBreaker);

  return (
    <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
      <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
        <div className="flex items-center justify-between">
          <span className="text-xs font-semibold text-slate-500">당월 배달 총매출</span>
          <span className="h-8 w-8 rounded-xl bg-indigo-50 flex items-center justify-center">
            <TrendingUp className="h-4 w-4 text-indigo-600" />
          </span>
        </div>
        <p className="mt-3 text-2xl font-bold text-slate-900 tabular-nums">{formatKrw(kpis.gross)}</p>
        <p className="mt-1.5 text-xs text-slate-500 tabular-nums">
          완료 {kpis.orders.toLocaleString("ko-KR")}건 · 취소 {kpis.cancels.toLocaleString("ko-KR")}건
        </p>
      </div>

      <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
        <div className="flex items-center justify-between">
          <span className="text-xs font-semibold text-slate-500">가맹점 순정산 예정액</span>
          <span className="h-8 w-8 rounded-xl bg-emerald-50 flex items-center justify-center">
            <Wallet className="h-4 w-4 text-emerald-600" />
          </span>
        </div>
        <p className="mt-3 text-2xl font-bold text-emerald-700 tabular-nums">{formatKrw(kpis.net)}</p>
        <p className="mt-1.5 text-xs text-slate-500 tabular-nums">수수료·로열티 합계 {formatKrw(kpis.fees)}</p>
      </div>

      <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
        <div className="flex items-center justify-between">
          <span className="text-xs font-semibold text-slate-500">최근 3자 차액 대사</span>
          <span
            className={cn(
              "h-8 w-8 rounded-xl flex items-center justify-center",
              reconView.isMismatched ? "bg-rose-50" : "bg-emerald-50"
            )}
          >
            <Scale
              className={cn("h-4 w-4", reconView.isMismatched ? "text-rose-600" : "text-emerald-600")}
            />
          </span>
        </div>
        <div className="mt-3 flex items-baseline gap-2">
          <p className="text-2xl font-bold text-slate-900 tabular-nums">{reconView.headline}</p>
          {reconView.statusBadge && (
            <span
              className={cn(
                "rounded-full px-2 py-0.5 text-[10px] font-bold",
                reconView.isMatched ? "bg-emerald-100 text-emerald-700" : "bg-rose-100 text-rose-700"
              )}
            >
              {reconView.statusBadge}
            </span>
          )}
        </div>
        <p className="mt-1.5 text-xs text-slate-500">{reconView.subtitle}</p>
      </div>

      <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
        <div className="flex items-center justify-between">
          <span className="text-xs font-semibold text-slate-500">회계 전표 회로 차단기</span>
          <span
            className={cn(
              "h-8 w-8 rounded-xl flex items-center justify-center",
              breakerView.isClosed ? "bg-emerald-50" : "bg-amber-50"
            )}
          >
            {breakerView.isClosed ? (
              <ShieldCheck className="h-4 w-4 text-emerald-600" />
            ) : (
              <ShieldAlert className="h-4 w-4 text-amber-600" />
            )}
          </span>
        </div>
        <p
          className={cn(
            "mt-3 text-2xl font-bold tracking-tight",
            breakerView.isClosed ? "text-emerald-700" : "text-amber-700"
          )}
        >
          {breakerView.stateLabel}
        </p>
        <p className="mt-1.5 text-xs text-slate-500 tabular-nums">{breakerView.callsSummary}</p>
      </div>
    </div>
  );
}
