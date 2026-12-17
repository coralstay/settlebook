// ---
// title: frontend/src/app/reconciliation/page.tsx
// description: '배달 플랫폼·복식부기 원장·회계 전표 3자 차액 대사 탭과 동시성·3자 대사 실험 리포트·재현 탭 페이지'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-17'
// ---
// [왜] 정산 파이프라인의 3자 차액 대사 감사와, 그 옆 탭에서 동시성 호출 증폭·진행 중 오탐·3자 대사 사각지대
//   실측 리포트 열람 및 실시간 실험 재현을 한 업무 흐름 안에서 바로 전환·검증할 수 있어야 한다.
// [동작] 상단 탭(3자 차액 대사 / 동시성 문제 실험해보기)을 전환하며, 기본 탭은 POST /api/v1/reconciliations/run과
//   이력 테이블·PIPELINE_IN_FLIGHT 유예 상태를 표시하고, 실험 탭은 ConcurrencyExperimentLab을 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx(Vitest), e2e/operations.spec.ts, e2e/dp-exhaustive-paths.spec.ts(Playwright)로 검증한다.
// [한계] 다중 영업일 일괄 대사 예약과 불일치 건 자동 재전송 트리거는 별도 회계 전표 탭과 연계해 수동 수행한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { AlertTriangle, ArrowRight, CheckCircle2, FlaskConical, Lock, Play, RefreshCw, Scale } from "lucide-react";
import { apiClient, ReconciliationRunView } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { ConcurrencyExperimentLab } from "@/components/reconciliation/concurrency-experiment-lab";
import { cn, formatKrw, formatKstDateTime, todayKstIso } from "@/lib/format";

type ReconciliationTab = "audit" | "experiments";

export default function ReconciliationPage() {
  const { session, canWrite, notify } = useAuth();
  const [activeTab, setActiveTab] = useState<ReconciliationTab>("audit");
  const [businessDate, setBusinessDate] = useState(todayKstIso());
  const [runs, setRuns] = useState<ReconciliationRunView[]>([]);
  const [loading, setLoading] = useState(false);
  const [running, setRunning] = useState(false);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const userId = session?.userId ?? null;

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  const loadRuns = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token) return;
    setLoading(true);
    try {
      setRuns(await apiClient.listReconciliations(token));
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "대사 이력 조회에 실패했습니다.");
    } finally {
      setLoading(false);
    }
  }, [notify]);

  useEffect(() => {
    if (!userId) return;
    const token = accessTokenRef.current;
    if (!token) return;
    let cancelled = false;
    void apiClient
      .listReconciliations(token)
      .then((data) => {
        if (!cancelled) setRuns(data);
      })
      .catch((err: unknown) => {
        if (!cancelled) notify("error", err instanceof Error ? err.message : "대사 이력 조회에 실패했습니다.");
      });
    return () => {
      cancelled = true;
    };
  }, [userId, notify]);

  async function handleRun() {
    if (!session || !canWrite) return;
    setRunning(true);
    try {
      const result = await apiClient.runReconciliation(session.accessToken, businessDate);
      notify(
        result.status === "MATCHED" ? "success" : "error",
        `${result.businessDate} 3자 대사 결과: ${result.status} (차액 ${formatKrw(result.discrepancyKrw)})`
      );
      await loadRuns();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "3자 차액 대사 실행에 실패했습니다.");
    } finally {
      setRunning(false);
    }
  }

  const latest = runs[0] ?? null;

  return (
    <div className="space-y-6">
      {/* Side-by-Side Tab Bar: 3자 차액 대사 | 동시성 문제 실험해보기 */}
      <div
        role="tablist"
        aria-label="3자 대사 및 동시성 실험 탭"
        className="inline-flex flex-wrap items-center gap-1.5 rounded-2xl border border-slate-200/80 bg-white p-1.5 shadow-xs"
      >
        <button
          type="button"
          role="tab"
          aria-selected={activeTab === "audit"}
          onClick={() => setActiveTab("audit")}
          className={cn(
            "inline-flex items-center gap-2 rounded-xl px-4 py-2 text-xs font-semibold transition cursor-pointer",
            activeTab === "audit"
              ? "bg-indigo-600 text-white shadow-xs"
              : "text-slate-600 hover:bg-slate-100"
          )}
        >
          <Scale className="h-3.5 w-3.5" />
          3자 차액 대사
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={activeTab === "experiments"}
          onClick={() => setActiveTab("experiments")}
          className={cn(
            "inline-flex items-center gap-2 rounded-xl px-4 py-2 text-xs font-semibold transition cursor-pointer",
            activeTab === "experiments"
              ? "bg-indigo-600 text-white shadow-xs"
              : "text-slate-600 hover:bg-slate-100"
          )}
        >
          <FlaskConical className="h-3.5 w-3.5" />
          동시성 문제 실험해보기
        </button>
      </div>

      {activeTab === "experiments" ? (
        <ConcurrencyExperimentLab />
      ) : (
        <div className="space-y-6">
          {/* Control Bar */}
          <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs flex flex-wrap items-end justify-between gap-4">
            <div className="flex flex-wrap items-end gap-3">
              <div>
                <label className="block text-[11px] font-semibold text-slate-500 mb-1">대사 기준 영업일</label>
                <input
                  type="date"
                  value={businessDate}
                  onChange={(e) => setBusinessDate(e.target.value)}
                  className="rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
                />
              </div>
              <button
                type="button"
                disabled={!canWrite || running}
                onClick={() => void handleRun()}
                className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
              >
                {canWrite ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
                {running ? "대사 계산 중..." : "3자 차액 대사 실행"}
              </button>
            </div>

            <button
              type="button"
              onClick={() => void loadRuns()}
              disabled={loading}
              className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
              이력 갱신
            </button>
          </section>

          {/* Latest 3-Way Flow Visualization */}
          {latest && (
            <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <Scale className="h-4 w-4 text-indigo-600" />
                  <h2 className="text-sm font-bold text-slate-900">
                    최근 대사 검증 결과 ({latest.businessDate})
                  </h2>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  {latest.details.reasonCode === "PIPELINE_IN_FLIGHT" && latest.details.alertable === false && (
                    <span className="inline-flex items-center rounded-full border border-amber-200 bg-amber-50 px-2.5 py-0.5 text-[11px] font-semibold text-amber-800">
                      진행 중 유예 (PIPELINE_IN_FLIGHT · 경보 억제)
                    </span>
                  )}
                  <span
                    className={cn(
                      "inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-bold",
                      latest.status === "MATCHED"
                        ? "bg-emerald-50 text-emerald-700 border border-emerald-200"
                        : "bg-rose-50 text-rose-700 border border-rose-200"
                    )}
                  >
                    {latest.status === "MATCHED" ? (
                      <CheckCircle2 className="h-3.5 w-3.5" />
                    ) : (
                      <AlertTriangle className="h-3.5 w-3.5" />
                    )}
                    {latest.status === "MATCHED" ? "3자 완전 일치 (MATCHED)" : "불일치 감지 (MISMATCHED)"}
                  </span>
                </div>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-7 gap-3 items-center">
                <div className="md:col-span-2 rounded-xl border border-slate-200 bg-slate-50 p-4">
                  <p className="text-[11px] font-semibold text-slate-500">1. 배달 플랫폼 정규화 주문 순액</p>
                  <p className="mt-2 text-xl font-bold text-slate-900 tabular-nums">
                    {formatKrw(latest.platformTotalKrw)}
                  </p>
                </div>
                <div className="hidden md:flex justify-center text-slate-300">
                  <ArrowRight className="h-5 w-5" />
                </div>
                <div className="md:col-span-2 rounded-xl border border-indigo-200 bg-indigo-50/40 p-4">
                  <p className="text-[11px] font-semibold text-indigo-700">2. 불변 복식부기 원장 순액</p>
                  <p className="mt-2 text-xl font-bold text-indigo-950 tabular-nums">
                    {formatKrw(latest.ledgerTotalKrw)}
                  </p>
                  <p className="mt-1 text-[11px] text-slate-500 tabular-nums">
                    원분개 {formatKrw(latest.details.ledgerOriginalKrw)} − 역분개{" "}
                    {formatKrw(latest.details.ledgerReversalKrw)}
                  </p>
                </div>
                <div className="hidden md:flex justify-center text-slate-300">
                  <ArrowRight className="h-5 w-5" />
                </div>
                <div
                  className={cn(
                    "md:col-span-2 rounded-xl border p-4",
                    latest.discrepancyKrw === 0
                      ? "border-emerald-200 bg-emerald-50/40"
                      : "border-rose-200 bg-rose-50/50"
                  )}
                >
                  <p className="text-[11px] font-semibold text-slate-600">3. 회계 ERP 전송 완료 합계</p>
                  <p className="mt-2 text-xl font-bold text-slate-900 tabular-nums">
                    {formatKrw(latest.erpVoucherTotalKrw)}
                  </p>
                  <p
                    className={cn(
                      "mt-1 text-[11px] font-bold tabular-nums",
                      latest.discrepancyKrw === 0 ? "text-emerald-700" : "text-rose-700"
                    )}
                  >
                    차액: {formatKrw(latest.discrepancyKrw)} (대기 {latest.details.pendingVoucherCount ?? 0} · 실패{" "}
                    {latest.details.failedVoucherCount ?? 0} · 보관 {latest.details.deadLetterVoucherCount ?? 0})
                  </p>
                </div>
              </div>
            </section>
          )}

          {/* History Table */}
          <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
            <h2 className="text-sm font-bold text-slate-900 mb-4">대사 실행 감사 이력</h2>
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                    <th className="py-2.5 pr-3">기준 영업일</th>
                    <th className="py-2.5 pr-3">판정</th>
                    <th className="py-2.5 pr-3 text-right">배달 플랫폼 순액</th>
                    <th className="py-2.5 pr-3 text-right">복식부기 원장</th>
                    <th className="py-2.5 pr-3 text-right">회계 ERP 전송</th>
                    <th className="py-2.5 pr-3 text-right">차액</th>
                    <th className="py-2.5 pr-3 text-right">대기/실패/보관</th>
                    <th className="py-2.5">실행 시각</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 text-xs">
                  {runs.length === 0 ? (
                    <tr>
                      <td colSpan={8} className="py-10 text-center text-slate-400">
                        실행된 대사 이력이 없습니다. 상단에서 영업일을 선택해 대사를 실행해 보세요.
                      </td>
                    </tr>
                  ) : (
                    runs.map((r) => (
                      <tr key={r.id} className="hover:bg-slate-50/70">
                        <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{r.businessDate}</td>
                        <td className="py-3 pr-3">
                          <span
                            className={cn(
                              "inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                              r.status === "MATCHED"
                                ? "bg-emerald-100 text-emerald-700"
                                : "bg-rose-100 text-rose-700"
                            )}
                          >
                            {r.status}
                          </span>
                        </td>
                        <td className="py-3 pr-3 text-right tabular-nums">{formatKrw(r.platformTotalKrw)}</td>
                        <td className="py-3 pr-3 text-right tabular-nums font-medium">{formatKrw(r.ledgerTotalKrw)}</td>
                        <td className="py-3 pr-3 text-right tabular-nums font-medium">
                          {formatKrw(r.erpVoucherTotalKrw)}
                        </td>
                        <td
                          className={cn(
                            "py-3 pr-3 text-right tabular-nums font-bold",
                            r.discrepancyKrw === 0 ? "text-emerald-700" : "text-rose-700"
                          )}
                        >
                          {formatKrw(r.discrepancyKrw)}
                        </td>
                        <td className="py-3 pr-3 text-right tabular-nums text-slate-500">
                          {r.details.pendingVoucherCount ?? 0} / {r.details.failedVoucherCount ?? 0} /{" "}
                          {r.details.deadLetterVoucherCount ?? 0}
                        </td>
                        <td className="py-3 font-mono text-[11px] text-slate-500">
                          {formatKstDateTime(r.executedAt)}
                        </td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </section>
        </div>
      )}
    </div>
  );
}
