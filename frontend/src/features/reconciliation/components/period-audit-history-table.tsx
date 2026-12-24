// ---
// title: frontend/src/features/reconciliation/components/period-audit-history-table.tsx
// description: '회계 기간 마감·해제 불변 감사 이력 테이블 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] AccountingPeriodPanel에서 감사 이력 테이블을 분리해 마감 제어 폼과 감사 로그 조회 표의 책임을 나눈다.
// [동작] AccountingPeriodEventView 배열을 받아 마감·해제 구분 배지와 처리자·시각을 표로 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 최근 감사 이벤트 목록을 서버 반환 순서대로 표시한다.

"use client";

import type { AccountingPeriodStatusView } from "@/api/client";
import { cn, formatKstDateTime } from "@/lib/format";

type PeriodAuditEvent = AccountingPeriodStatusView["recentEvents"][number];

export function PeriodAuditHistoryTable({
  events,
}: {
  readonly events: readonly PeriodAuditEvent[];
}) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
      <h3 className="text-sm font-bold text-slate-900 mb-4">회계 기간 마감·해제 불변 감사 이력</h3>
      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
              <th className="py-2.5 pr-3">구분</th>
              <th className="py-2.5 pr-3">적용 마감일</th>
              <th className="py-2.5 pr-3">직전 마감일</th>
              <th className="py-2.5 pr-3">승인 모드</th>
              <th className="py-2.5 pr-3">사유</th>
              <th className="py-2.5 pr-3">처리자</th>
              <th className="py-2.5">처리 시각</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-xs">
            {events.length === 0 ? (
              <tr>
                <td colSpan={7} className="py-8 text-center text-slate-400">
                  회계 기간 마감·해제 감사 이력이 없습니다.
                </td>
              </tr>
            ) : (
              events.map((periodEvent) => (
                <tr key={periodEvent.id} className="hover:bg-slate-50/70">
                  <td className="py-3 pr-3">
                    <span
                      className={cn(
                        "inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                        periodEvent.action === "CLOSED"
                          ? "bg-indigo-100 text-indigo-700"
                          : "bg-amber-100 text-amber-800"
                      )}
                    >
                      {periodEvent.action}
                    </span>
                  </td>
                  <td className="py-3 pr-3 font-mono font-semibold text-slate-800">
                    {periodEvent.closedThroughDate ?? "전체 개방"}
                  </td>
                  <td className="py-3 pr-3 font-mono text-slate-500">
                    {periodEvent.previousClosedThroughDate ?? "-"}
                  </td>
                  <td className="py-3 pr-3 font-mono text-[11px] text-slate-600">{periodEvent.approvalMode}</td>
                  <td className="py-3 pr-3 text-slate-700">{periodEvent.reason}</td>
                  <td className="py-3 pr-3 text-[11px] text-slate-600">{periodEvent.actorEmail}</td>
                  <td className="py-3 font-mono text-[11px] text-slate-500">
                    {formatKstDateTime(periodEvent.createdAt)}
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
