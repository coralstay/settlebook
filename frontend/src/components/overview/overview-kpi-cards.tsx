// ---
// title: frontend/src/components/overview/overview-kpi-cards.tsx
// description: '대시보드 상단 4개 핵심 KPI 카드(당월 총매출·순정산·3자 대사·회로 차단기) 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-15'
// ---
// [왜] 대시보드 페이지의 상단 KPI 요약 카드 4종을 분리해 페이지 레이아웃 가독성을 높인다.
// [동작] 누적 매출·순정산·수수료·건수, 최근 대사 결과, 회로 차단기 상태를 받아 4열 반응형 카드로 렌더링한다.
// [확인] npm run build(Next.js 프로덕션 빌드)로 검증한다. Vitest 회귀 테스트 src/components/overview/overview-components.test.tsx도 실행한다.
// [한계] 전기 대비 증감률 비교 지표는 포함하지 않는다.

"use client";

import { Scale, ShieldAlert, ShieldCheck, TrendingUp, Wallet } from "lucide-react";
import type { CircuitBreakerStatus, ReconciliationRunView } from "@/api/client";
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
              latestRecon?.status === "MISMATCHED" ? "bg-rose-50" : "bg-emerald-50"
            )}
          >
            <Scale
              className={cn(
                "h-4 w-4",
                latestRecon?.status === "MISMATCHED" ? "text-rose-600" : "text-emerald-600"
              )}
            />
          </span>
        </div>
        <div className="mt-3 flex items-baseline gap-2">
          <p className="text-2xl font-bold text-slate-900 tabular-nums">
            {latestRecon ? formatKrw(latestRecon.discrepancyKrw) : "실행 이력 없음"}
          </p>
          {latestRecon && (
            <span
              className={cn(
                "rounded-full px-2 py-0.5 text-[10px] font-bold",
                latestRecon.status === "MATCHED"
                  ? "bg-emerald-100 text-emerald-700"
                  : "bg-rose-100 text-rose-700"
              )}
            >
              {latestRecon.status}
            </span>
          )}
        </div>
        <p className="mt-1.5 text-xs text-slate-500">
          {latestRecon ? `기준 영업일 ${latestRecon.businessDate}` : "3자 대사 탭에서 실행 가능"}
        </p>
      </div>

      <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
        <div className="flex items-center justify-between">
          <span className="text-xs font-semibold text-slate-500">회계 전표 회로 차단기</span>
          <span
            className={cn(
              "h-8 w-8 rounded-xl flex items-center justify-center",
              circuitBreaker?.state === "CLOSED" ? "bg-emerald-50" : "bg-amber-50"
            )}
          >
            {circuitBreaker?.state === "CLOSED" ? (
              <ShieldCheck className="h-4 w-4 text-emerald-600" />
            ) : (
              <ShieldAlert className="h-4 w-4 text-amber-600" />
            )}
          </span>
        </div>
        <p
          className={cn(
            "mt-3 text-2xl font-bold tracking-tight",
            circuitBreaker?.state === "CLOSED" ? "text-emerald-700" : "text-amber-700"
          )}
        >
          {circuitBreaker?.state ?? "LOADING"}
        </p>
        <p className="mt-1.5 text-xs text-slate-500 tabular-nums">
          성공 {circuitBreaker?.successfulCalls ?? 0} · 실패 {circuitBreaker?.failedCalls ?? 0} · 차단{" "}
          {circuitBreaker?.notPermittedCalls ?? 0}
        </p>
      </div>
    </div>
  );
}
