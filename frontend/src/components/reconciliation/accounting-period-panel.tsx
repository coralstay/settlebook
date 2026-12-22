// ---
// title: frontend/src/components/reconciliation/accounting-period-panel.tsx
// description: '회계 기간 마감 잠금·해제 감사 원장 관리 및 수동 보정 전표(ADJUSTMENT) 발행 패널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-22'
// ---
// [왜] 회계 기간 잠금·해제 제어와 불변 감사 이력 표시를 수동 보정 폼·데이터 훅과 분리해
//   200줄 내외의 읽기 쉬운 조합 패널로 유지한다.
// [동작] useAccountingPeriod 훅으로 기간 상태·매장 목록을 조회하고 마감/해제 카드, ManualAdjustmentForm,
//   마감·해제 불변 감사 이력 테이블을 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 2인 승인(DUAL_APPROVED) 모드는 OpenFeature 플래그 활성화 시 백엔드에서 강제된다.

"use client";

import { useState } from "react";
import { CalendarCheck, Lock, RefreshCw, ShieldCheck, Unlock } from "lucide-react";
import { ManualAdjustmentForm } from "@/components/reconciliation/manual-adjustment-form";
import { useAccountingPeriod } from "@/components/reconciliation/use-accounting-period";
import { cn, formatKstDateTime, todayKstIso } from "@/lib/format";

export function AccountingPeriodPanel() {
  const period = useAccountingPeriod();
  const [closeDate, setCloseDate] = useState(todayKstIso());
  const [closeReason, setCloseReason] = useState("");
  const [reopenReason, setReopenReason] = useState("");

  async function handleClose() {
    const ok = await period.closePeriod(closeDate, closeReason);
    if (ok) {
      setCloseReason("");
    }
  }

  async function handleReopen() {
    const ok = await period.reopenPeriod(reopenReason);
    if (ok) {
      setReopenReason("");
    }
  }

  const { status } = period;

  return (
    <div className="space-y-6">
      <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <CalendarCheck className="h-4 w-4 text-indigo-600" />
            <h2 className="text-sm font-bold text-slate-900">회계 기간 마감 잠금 (Accounting Period Close)</h2>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <span className="inline-flex items-center gap-1 rounded-full border border-indigo-200 bg-indigo-50 px-2.5 py-0.5 text-[11px] font-semibold text-indigo-700">
              <ShieldCheck className="h-3 w-3" />
              승인 정책: {status?.approvalMode ?? "SOLO_SELF_APPROVED"} (단독 운영자 즉시 실행 + 불변 감사)
            </span>
            <button
              type="button"
              onClick={period.reload}
              disabled={period.isLoading}
              className="inline-flex items-center gap-1 rounded-xl border border-slate-200 bg-white px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              <RefreshCw className={cn("h-3 w-3", period.isLoading && "animate-spin")} />
              새로고침
            </button>
          </div>
        </div>

        <div className="rounded-xl border border-slate-200 bg-slate-50 p-4 flex flex-wrap items-center justify-between gap-3">
          <div>
            <p className="text-[11px] font-semibold text-slate-500">현재 마감 확정 기준일</p>
            <p className="mt-1 text-lg font-bold text-slate-900 font-mono">
              {status?.closedThroughDate ? `${status.closedThroughDate} 까지 잠금` : "미마감 (전체 영업일 개방)"}
            </p>
            <p className="mt-1 text-[11px] text-slate-500">
              마감 기준일 이하의 완료 주문·수동 보정은 차단되며, 마감 이후 도착한 지연 취소(LATE_CANCEL)는 마감 다음 개방일로 자동 역분개됩니다.
            </p>
          </div>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <div className="rounded-xl border border-slate-200 p-4 space-y-3">
            <h3 className="text-xs font-bold text-slate-800 flex items-center gap-1.5">
              <Lock className="h-3.5 w-3.5 text-indigo-600" />
              회계 기간 마감 확정
            </h3>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              <div>
                <label htmlFor="period-close-date" className="block text-[11px] font-semibold text-slate-500 mb-1">
                  마감 기준일
                </label>
                <input
                  id="period-close-date"
                  type="date"
                  value={closeDate}
                  onChange={(e) => setCloseDate(e.target.value)}
                  className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
                />
              </div>
              <div>
                <label htmlFor="period-close-reason" className="block text-[11px] font-semibold text-slate-500 mb-1">
                  마감 사유 (필수)
                </label>
                <input
                  id="period-close-reason"
                  type="text"
                  placeholder="예: 12월 2주차 정산 마감 확정"
                  value={closeReason}
                  onChange={(e) => setCloseReason(e.target.value)}
                  className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
                />
              </div>
            </div>
            <button
              type="button"
              disabled={!period.canWrite || period.submittingPeriod}
              onClick={() => void handleClose()}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 cursor-pointer"
            >
              <Lock className="h-3.5 w-3.5" />
              회계 기간 마감 잠금
            </button>
          </div>

          <div className="rounded-xl border border-slate-200 p-4 space-y-3">
            <h3 className="text-xs font-bold text-slate-800 flex items-center gap-1.5">
              <Unlock className="h-3.5 w-3.5 text-amber-600" />
              마감 잠금 해제 (감사 기록 필수)
            </h3>
            <div>
              <label htmlFor="period-reopen-reason" className="block text-[11px] font-semibold text-slate-500 mb-1">
                해제 사유 (필수 · DB 불변 원장에 영구 보존)
              </label>
              <input
                id="period-reopen-reason"
                type="text"
                placeholder="예: 정산 오기 수정 후 재마감 예정"
                value={reopenReason}
                onChange={(e) => setReopenReason(e.target.value)}
                className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
              />
            </div>
            <button
              type="button"
              disabled={!period.canWrite || period.submittingPeriod || !status?.closedThroughDate}
              onClick={() => void handleReopen()}
              className="inline-flex items-center gap-1.5 rounded-xl border border-amber-300 bg-amber-50 px-3.5 py-2 text-xs font-semibold text-amber-800 hover:bg-amber-100 disabled:opacity-40 cursor-pointer"
            >
              <Unlock className="h-3.5 w-3.5" />
              마감 잠금 전체 해제
            </button>
          </div>
        </div>
      </section>

      <ManualAdjustmentForm
        stores={period.stores}
        canWrite={period.canWrite}
        submitting={period.submittingAdj}
        onSubmit={period.createAdjustment}
      />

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
              {!status || status.recentEvents.length === 0 ? (
                <tr>
                  <td colSpan={7} className="py-8 text-center text-slate-400">
                    회계 기간 마감·해제 감사 이력이 없습니다.
                  </td>
                </tr>
              ) : (
                status.recentEvents.map((ev) => (
                  <tr key={ev.id} className="hover:bg-slate-50/70">
                    <td className="py-3 pr-3">
                      <span
                        className={cn(
                          "inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                          ev.action === "CLOSED" ? "bg-indigo-100 text-indigo-700" : "bg-amber-100 text-amber-800"
                        )}
                      >
                        {ev.action}
                      </span>
                    </td>
                    <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{ev.closedThroughDate ?? "전체 개방"}</td>
                    <td className="py-3 pr-3 font-mono text-slate-500">{ev.previousClosedThroughDate ?? "-"}</td>
                    <td className="py-3 pr-3 font-mono text-[11px] text-slate-600">{ev.approvalMode}</td>
                    <td className="py-3 pr-3 text-slate-700">{ev.reason}</td>
                    <td className="py-3 pr-3 text-[11px] text-slate-600">{ev.actorEmail}</td>
                    <td className="py-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(ev.createdAt)}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
