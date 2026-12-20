// ---
// title: frontend/src/components/reconciliation/accounting-period-panel.tsx
// description: '회계 기간 마감 잠금·해제 감사 원장 관리 및 단독 운영자 수동 보정 전표(ADJUSTMENT) 발행 패널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] 마감된 영업일의 과거 원장·대사 집계를 잠가 변조를 방지하고, 단독 운영자가 필수 사유·불변 감사 기록으로
//   마감 해제 및 수동 보정 전표(ADJUSTMENT)를 안전하게 발행할 수 있어야 한다.
// [동작] GET /api/v1/accounting/periods 및 GET /api/v1/reports/stores로 현재 마감 기준일·승인 모드·매장 목록을 표시하고,
//   마감 확정·해제 및 2행 균형 수동 보정 분개 발행 요청을 실행한 뒤 이력을 갱신한다.
// [확인] src/app/reconciliation/page.test.tsx 및 npm run typecheck / npm run lint / npm run build로 검증한다.
// [한계] 2인 승인(DUAL_APPROVED) 모드는 현재 단독 운영자 기본값(SOLO_SELF_APPROVED) 아래 비활성화되어 있다.

"use client";

import { useCallback, useEffect, useState } from "react";
import { CalendarCheck, FilePlus2, Lock, RefreshCw, ShieldCheck, Unlock } from "lucide-react";
import { AccountingPeriodStatusView, apiClient, StoreView } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { cn, formatKrw, formatKstDateTime, todayKstIso } from "@/lib/format";

export function AccountingPeriodPanel() {
  const { session, canWrite, notify } = useAuth();
  const [status, setStatus] = useState<AccountingPeriodStatusView | null>(null);
  const [stores, setStores] = useState<StoreView[]>([]);
  const [loading, setLoading] = useState(false);

  const [closeDate, setCloseDate] = useState(todayKstIso());
  const [closeReason, setCloseReason] = useState("");
  const [reopenReason, setReopenReason] = useState("");
  const [submittingPeriod, setSubmittingPeriod] = useState(false);

  const [storeId, setStoreId] = useState("");
  const [adjDate, setAdjDate] = useState(todayKstIso());
  const [debitCode, setDebitCode] = useState("1080");
  const [debitName, setDebitName] = useState("외상매출금(플랫폼)");
  const [creditCode, setCreditCode] = useState("4010");
  const [creditName, setCreditName] = useState("과세매출");
  const [amountKrw, setAmountKrw] = useState("10000");
  const [adjReason, setAdjReason] = useState("");
  const [idempotencyKey, setIdempotencyKey] = useState(`adj-${todayKstIso()}-01`);
  const [submittingAdj, setSubmittingAdj] = useState(false);

  const loadData = useCallback(async () => {
    if (!session) return;
    setLoading(true);
    try {
      const [periodStatus, storeList] = await Promise.all([
        apiClient.getAccountingPeriods(session.accessToken),
        apiClient.listStores(session.accessToken),
      ]);
      setStatus(periodStatus);
      setStores(storeList);
      const firstStore = storeList[0];
      if (firstStore) {
        setStoreId((prev) => prev || firstStore.id);
      }
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "회계 기간 상태 조회에 실패했습니다.");
    } finally {
      setLoading(false);
    }
  }, [session, notify]);

  useEffect(() => {
    if (!session) return;
    let cancelled = false;
    void Promise.all([
      apiClient.getAccountingPeriods(session.accessToken),
      apiClient.listStores(session.accessToken),
    ])
      .then(([periodStatus, storeList]) => {
        if (cancelled) return;
        setStatus(periodStatus);
        setStores(storeList);
        const firstStore = storeList[0];
        if (firstStore) {
          setStoreId((prev) => prev || firstStore.id);
        }
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          notify("error", err instanceof Error ? err.message : "회계 기간 상태 조회에 실패했습니다.");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [session, notify]);

  async function handleClosePeriod() {
    if (!session || !canWrite) return;
    if (!closeReason.trim()) {
      notify("error", "회계 기간 마감 사유를 입력해야 합니다.");
      return;
    }
    setSubmittingPeriod(true);
    try {
      const ev = await apiClient.closeAccountingPeriod(session.accessToken, closeDate, closeReason.trim());
      notify("success", `${ev.closedThroughDate ?? closeDate} 기준 회계 기간 마감이 확정되었습니다.`);
      setCloseReason("");
      await loadData();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "회계 기간 마감에 실패했습니다.");
    } finally {
      setSubmittingPeriod(false);
    }
  }

  async function handleReopenPeriod() {
    if (!session || !canWrite) return;
    if (!reopenReason.trim()) {
      notify("error", "회계 기간 마감 해제 사유를 입력해야 합니다.");
      return;
    }
    setSubmittingPeriod(true);
    try {
      await apiClient.reopenAccountingPeriod(session.accessToken, null, reopenReason.trim());
      notify("success", "회계 기간 잠금이 전체 해제되었습니다 (불변 감사 로그 기록 완료).");
      setReopenReason("");
      await loadData();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "회계 기간 마감 해제에 실패했습니다.");
    } finally {
      setSubmittingPeriod(false);
    }
  }

  async function handleCreateAdjustment() {
    if (!session || !canWrite) return;
    const parsedAmount = Number(amountKrw);
    if (!storeId || !Number.isFinite(parsedAmount) || parsedAmount <= 0) {
      notify("error", "매장과 양수 금액(원)을 정확히 입력하세요.");
      return;
    }
    if (!adjReason.trim() || !idempotencyKey.trim()) {
      notify("error", "보정 사유와 멱등 키를 모두 입력해야 합니다.");
      return;
    }
    setSubmittingAdj(true);
    try {
      const res = await apiClient.createManualAdjustment(session.accessToken, {
        storeId,
        businessDate: adjDate,
        debitAccountCode: debitCode.trim(),
        debitAccountName: debitName.trim(),
        creditAccountCode: creditCode.trim(),
        creditAccountName: creditName.trim(),
        amountKrw: Math.trunc(parsedAmount),
        reason: adjReason.trim(),
        idempotencyKey: idempotencyKey.trim(),
      });
      notify(
        "success",
        res.duplicateIgnored
          ? `동일 멱등 키의 기존 보정 전표를 반환했습니다 (${formatKrw(res.amountKrw)}).`
          : `수동 보정 전표(ADJUSTMENT)가 기장되었습니다 (${formatKrw(res.amountKrw)}, ${res.approvalMode}).`
      );
      setAdjReason("");
      setIdempotencyKey(`adj-${adjDate}-${Date.now().toString(36).slice(-4)}`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "수동 보정 전표 기장에 실패했습니다.");
    } finally {
      setSubmittingAdj(false);
    }
  }

  return (
    <div className="space-y-6">
      {/* Period Lock Status & Controls */}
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
              onClick={() => void loadData()}
              disabled={loading}
              className="inline-flex items-center gap-1 rounded-xl border border-slate-200 bg-white px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              <RefreshCw className={cn("h-3 w-3", loading && "animate-spin")} />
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
              disabled={!canWrite || submittingPeriod}
              onClick={() => void handleClosePeriod()}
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
              disabled={!canWrite || submittingPeriod || !status?.closedThroughDate}
              onClick={() => void handleReopenPeriod()}
              className="inline-flex items-center gap-1.5 rounded-xl border border-amber-300 bg-amber-50 px-3.5 py-2 text-xs font-semibold text-amber-800 hover:bg-amber-100 disabled:opacity-40 cursor-pointer"
            >
              <Unlock className="h-3.5 w-3.5" />
              마감 잠금 전체 해제
            </button>
          </div>
        </div>
      </section>

      {/* Manual ADJUSTMENT Double-Entry Form */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-4">
        <div className="flex items-center gap-2">
          <FilePlus2 className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">단독 운영자 수동 보정 전표 발행 (ADJUSTMENT · 복식부기 2행)</h2>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
          <div>
            <label htmlFor="adj-store" className="block text-[11px] font-semibold text-slate-500 mb-1">
              대상 매장
            </label>
            <select
              id="adj-store"
              value={storeId}
              onChange={(e) => setStoreId(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
            >
              {stores.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name} ({s.storeCode})
                </option>
              ))}
            </select>
          </div>
          <div>
            <label htmlFor="adj-date" className="block text-[11px] font-semibold text-slate-500 mb-1">
              개방 영업일
            </label>
            <input
              id="adj-date"
              type="date"
              value={adjDate}
              onChange={(e) => setAdjDate(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="adj-amount" className="block text-[11px] font-semibold text-slate-500 mb-1">
              보정 금액 (KRW)
            </label>
            <input
              id="adj-amount"
              type="number"
              min={1}
              value={amountKrw}
              onChange={(e) => setAmountKrw(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 tabular-nums"
            />
          </div>
          <div>
            <label htmlFor="adj-idem" className="block text-[11px] font-semibold text-slate-500 mb-1">
              멱등 키 (중복 방지)
            </label>
            <input
              id="adj-idem"
              type="text"
              value={idempotencyKey}
              onChange={(e) => setIdempotencyKey(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono text-xs text-slate-800"
            />
          </div>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
          <div>
            <label htmlFor="adj-debit-code" className="block text-[11px] font-semibold text-slate-500 mb-1">
              차변 계정코드
            </label>
            <input
              id="adj-debit-code"
              type="text"
              value={debitCode}
              onChange={(e) => setDebitCode(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="adj-debit-name" className="block text-[11px] font-semibold text-slate-500 mb-1">
              차변 계정명
            </label>
            <input
              id="adj-debit-name"
              type="text"
              value={debitName}
              onChange={(e) => setDebitName(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="adj-credit-code" className="block text-[11px] font-semibold text-slate-500 mb-1">
              대변 계정코드
            </label>
            <input
              id="adj-credit-code"
              type="text"
              value={creditCode}
              onChange={(e) => setCreditCode(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="adj-credit-name" className="block text-[11px] font-semibold text-slate-500 mb-1">
              대변 계정명
            </label>
            <input
              id="adj-credit-name"
              type="text"
              value={creditName}
              onChange={(e) => setCreditName(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
        </div>

        <div className="flex flex-wrap items-end gap-3">
          <div className="flex-1 min-w-[240px]">
            <label htmlFor="adj-reason" className="block text-[11px] font-semibold text-slate-500 mb-1">
              보정 사유 (필수 · 원장 적요에 기록)
            </label>
            <input
              id="adj-reason"
              type="text"
              placeholder="예: 배달앱 프로모션 수수료 정정 차액 반영"
              value={adjReason}
              onChange={(e) => setAdjReason(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
          <button
            type="button"
            disabled={!canWrite || submittingAdj}
            onClick={() => void handleCreateAdjustment()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 cursor-pointer"
          >
            <FilePlus2 className="h-3.5 w-3.5" />
            {submittingAdj ? "보정 전표 기장 중..." : "수동 보정 전표 발행"}
          </button>
        </div>
      </section>

      {/* Period Audit History Table */}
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
