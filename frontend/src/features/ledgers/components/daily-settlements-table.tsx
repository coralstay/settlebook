// ---
// title: frontend/src/features/ledgers/components/daily-settlements-table.tsx
// description: '점포별·플랫폼별 일일 정산 집계 테이블 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] ledgers/page.tsx에서 일일 정산 집계 테이블 마크업을 분리해 300줄 이하 파일 경계를 유지한다.
// [동작] DailySettlementView 배열을 받아 매출·수수료·로열티·쿠폰·부가세·순정산액을 표로 표시한다.
// [확인] src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 정렬 기능 없이 백엔드 반환 순서를 그대로 렌더링한다.

"use client";

import type { DailySettlementView } from "@/api/client";
import { cn, formatKrw } from "@/lib/format";

interface DailySettlementsTableProps {
  readonly rows: readonly DailySettlementView[];
}

export function DailySettlementsTable({ rows }: DailySettlementsTableProps) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
      <div className="flex items-center justify-between mb-4">
        <div>
          <h2 className="text-sm font-bold text-slate-900">점포별 · 플랫폼별 일일 정산 집계</h2>
          <p className="text-xs text-slate-500 mt-0.5">
            당일 주문 완료 및 취소 역분개가 조회 시점 기준으로 합산된 점포 단위 정산표
          </p>
        </div>
        <span className="text-xs font-semibold text-slate-500">{rows.length}건</span>
      </div>

      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
              <th className="py-2.5 pr-3">영업일</th>
              <th className="py-2.5 pr-3">점포</th>
              <th className="py-2.5 pr-3">플랫폼</th>
              <th className="py-2.5 pr-3 text-right">주문/취소</th>
              <th className="py-2.5 pr-3 text-right">총매출</th>
              <th className="py-2.5 pr-3 text-right">중개수수료</th>
              <th className="py-2.5 pr-3 text-right">로열티</th>
              <th className="py-2.5 pr-3 text-right">본사/점포쿠폰</th>
              <th className="py-2.5 pr-3 text-right">부가세</th>
              <th className="py-2.5 text-right">순정산액</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-xs">
            {rows.length === 0 ? (
              <tr>
                <td colSpan={10} className="py-8 text-center text-slate-400">
                  선택한 기간의 일별 정산 집계가 없습니다.
                </td>
              </tr>
            ) : (
              rows.map((settlement) => (
                <tr key={settlement.id} className="hover:bg-slate-50/70">
                  <td className="py-3 pr-3 font-mono text-slate-600">{settlement.businessDate}</td>
                  <td className="py-3 pr-3 font-semibold text-slate-800">{settlement.storeName}</td>
                  <td className="py-3 pr-3">
                    <span
                      className={cn(
                        "inline-flex rounded-md px-2 py-0.5 text-[10px] font-bold",
                        settlement.platformCode === "BAEMIN_SIM"
                          ? "bg-indigo-50 text-indigo-700"
                          : "bg-emerald-50 text-emerald-700"
                      )}
                    >
                      {settlement.platformCode}
                    </span>
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums text-slate-600">
                    {settlement.orderCount} / {settlement.cancelledCount}
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums font-medium">
                    {formatKrw(settlement.grossSalesKrw)}
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums text-slate-600">
                    {formatKrw(settlement.platformFeeKrw)}
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums text-slate-600">
                    {formatKrw(settlement.royaltyFeeKrw)}
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums text-slate-600">
                    {formatKrw(settlement.couponHqKrw + settlement.couponStoreKrw)}
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums text-slate-600">
                    {formatKrw(settlement.vatAmountKrw)}
                  </td>
                  <td className="py-3 text-right tabular-nums font-bold text-emerald-700">
                    {formatKrw(settlement.netSettlementKrw)}
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </section>
  );
}
