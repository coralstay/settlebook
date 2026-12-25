// ---
// title: frontend/src/features/overview/components/platform-and-store-sidebar.tsx
// description: '배달 플랫폼별 매출 구성 비율과 등록 가맹점 목록을 표시하는 대시보드 우측 패널'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 플랫폼별 비중 막대와 가맹점 현황 카드를 대시보드 본문에서 분리해 가독성을 높인다.
// [동작] 플랫폼별 매출·주문건수·수수료 요약과 등록 가맹점 상태 카드를 렌더링한다.
// [확인] npm run build(Next.js 프로덕션 빌드)로 검증한다. Vitest 회귀 테스트 src/features/overview/components/overview-components.test.tsx도 실행한다.
// [한계] 가맹점별 상세 필터링 클릭 동작은 포함하지 않는다.

"use client";

import { CheckCircle2, Store } from "lucide-react";
import type { StoreView } from "@/api/client";
import { cn, formatKrw } from "@/lib/format";

export interface PlatformBreakdownEntry {
  platformCode: string;
  gross: number;
  orders: number;
  fee: number;
}

interface PlatformAndStoreSidebarProps {
  totalGross: number;
  platformBreakdown: PlatformBreakdownEntry[];
  stores: StoreView[];
}

export function PlatformAndStoreSidebar({
  totalGross,
  platformBreakdown,
  stores,
}: PlatformAndStoreSidebarProps) {
  return (
    <section className="xl:col-span-4 space-y-6">
      <div className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
        <h2 className="text-sm font-bold text-slate-900 mb-4">배달 플랫폼별 매출 구성</h2>
        {platformBreakdown.length === 0 ? (
          <p className="text-xs text-slate-500">집계 데이터가 없습니다.</p>
        ) : (
          <div className="space-y-3.5">
            {platformBreakdown.map((stat) => {
              const sharePercent = totalGross > 0 ? Math.round((stat.gross / totalGross) * 100) : 0;
              return (
                <div key={stat.platformCode} className="space-y-1.5">
                  <div className="flex items-center justify-between text-xs">
                    <span className="font-semibold text-slate-800">{stat.platformCode}</span>
                    <span className="tabular-nums text-slate-600">
                      {formatKrw(stat.gross)} ({sharePercent}%)
                    </span>
                  </div>
                  <div className="h-2 rounded-full bg-slate-100 overflow-hidden">
                    <div
                      className={cn(
                        "h-full rounded-full",
                        stat.platformCode === "BAEMIN_SIM" ? "bg-indigo-600" : "bg-emerald-500"
                      )}
                      style={{ width: `${Math.max(4, sharePercent)}%` }}
                    />
                  </div>
                  <p className="text-[11px] text-slate-400 tabular-nums">
                    주문 {stat.orders}건 · 플랫폼 중개수수료 {formatKrw(stat.fee)}
                  </p>
                </div>
              );
            })}
          </div>
        )}
      </div>

      <div className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
        <div className="flex items-center gap-2 mb-3">
          <Store className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">등록 가맹점 ({stores.length})</h2>
        </div>
        <div className="space-y-2">
          {stores.map((store) => (
            <div
              key={store.id}
              className="flex items-center justify-between rounded-xl bg-slate-50 border border-slate-100 px-3.5 py-2.5"
            >
              <div>
                <p className="text-xs font-semibold text-slate-800">{store.name}</p>
                <p className="text-[11px] text-slate-500 font-mono">
                  {store.storeCode} · {store.businessRegistrationNo}
                </p>
              </div>
              <span className="inline-flex items-center gap-1 rounded-full bg-emerald-50 px-2 py-0.5 text-[10px] font-semibold text-emerald-700">
                <CheckCircle2 className="h-3 w-3" />
                {store.status}
              </span>
            </div>
          ))}
        </div>
      </div>
    </section>
  );
}
