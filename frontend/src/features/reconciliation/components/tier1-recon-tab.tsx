// ---
// title: frontend/src/features/reconciliation/components/tier1-recon-tab.tsx
// description: '1계층 3자 차액 대사 실행 막대, 최근 대사 3단계 흐름 카드 및 대사 실행 감사 이력 테이블'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] reconciliation/page.tsx에 집중된 1계층 대사 제어·흐름 카드·이력 테이블(320줄, CC 24)을
//   독립 탭 컴포넌트로 분리해 페이지와 각 하위 카드의 인지 부하를 낮춘다.
// [동작] 기준 영업일 선택·실행 버튼, 최근 대사 결과 3자 비교 카드, 과거 실행 이력 표를 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/operations.spec.ts로 검증한다.
// [한계] 불일치 자동 재전송은 지원하지 않으며 회계 전표 화면에서 수동 수행한다.

"use client";

import { AlertTriangle, ArrowRight, CheckCircle2, Lock, Play, RefreshCw, Scale } from "lucide-react";
import type { ReconciliationRunView } from "@/api/client";
import { cn, formatKrw, formatKstDateTime } from "@/lib/format";

function buildVoucherIssueSummary(details: ReconciliationRunView["details"]) {
  const pendingCount = details.pendingVoucherCount ?? 0;
  const failedCount = details.failedVoucherCount ?? 0;
  const deadLetterCount = details.deadLetterVoucherCount ?? 0;
  return { pendingCount, failedCount, deadLetterCount };
}

function LatestReconFlowCard({ latestRun }: { readonly latestRun: ReconciliationRunView }) {
  const isMatched = latestRun.status === "MATCHED";
  const isZeroDiscrepancy = latestRun.discrepancyKrw === 0;
  const isInFlightSuppressed =
    latestRun.details.reasonCode === "PIPELINE_IN_FLIGHT" && latestRun.details.alertable === false;
  const voucherIssues = buildVoucherIssueSummary(latestRun.details);

  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Scale className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">
            최근 대사 검증 결과 ({latestRun.businessDate})
          </h2>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {isInFlightSuppressed && (
            <span className="inline-flex items-center rounded-full border border-amber-200 bg-amber-50 px-2.5 py-0.5 text-[11px] font-semibold text-amber-800">
              진행 중 유예 (PIPELINE_IN_FLIGHT · 경보 억제)
            </span>
          )}
          <span
            className={cn(
              "inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-bold",
              isMatched
                ? "bg-emerald-50 text-emerald-700 border border-emerald-200"
                : "bg-rose-50 text-rose-700 border border-rose-200"
            )}
          >
            {isMatched ? <CheckCircle2 className="h-3.5 w-3.5" /> : <AlertTriangle className="h-3.5 w-3.5" />}
            {isMatched ? "3자 완전 일치 (MATCHED)" : "불일치 감지 (MISMATCHED)"}
          </span>
        </div>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-7 gap-3 items-center">
        <div className="md:col-span-2 rounded-xl border border-slate-200 bg-slate-50 p-4">
          <p className="text-[11px] font-semibold text-slate-500">1. 배달 플랫폼 정규화 주문 순액</p>
          <p className="mt-2 text-xl font-bold text-slate-900 tabular-nums">
            {formatKrw(latestRun.platformTotalKrw)}
          </p>
        </div>
        <div className="hidden md:flex justify-center text-slate-300">
          <ArrowRight className="h-5 w-5" />
        </div>
        <div className="md:col-span-2 rounded-xl border border-indigo-200 bg-indigo-50/40 p-4">
          <p className="text-[11px] font-semibold text-indigo-700">2. 불변 복식부기 원장 순액</p>
          <p className="mt-2 text-xl font-bold text-indigo-950 tabular-nums">
            {formatKrw(latestRun.ledgerTotalKrw)}
          </p>
          <p className="mt-1 text-[11px] text-slate-500 tabular-nums">
            원분개 {formatKrw(latestRun.details.ledgerOriginalKrw)} − 역분개{" "}
            {formatKrw(latestRun.details.ledgerReversalKrw)}
          </p>
        </div>
        <div className="hidden md:flex justify-center text-slate-300">
          <ArrowRight className="h-5 w-5" />
        </div>
        <div
          className={cn(
            "md:col-span-2 rounded-xl border p-4",
            isZeroDiscrepancy ? "border-emerald-200 bg-emerald-50/40" : "border-rose-200 bg-rose-50/50"
          )}
        >
          <p className="text-[11px] font-semibold text-slate-600">3. 회계 ERP 전송 완료 합계</p>
          <p className="mt-2 text-xl font-bold text-slate-900 tabular-nums">
            {formatKrw(latestRun.erpVoucherTotalKrw)}
          </p>
          <p
            className={cn(
              "mt-1 text-[11px] font-bold tabular-nums",
              isZeroDiscrepancy ? "text-emerald-700" : "text-rose-700"
            )}
          >
            차액: {formatKrw(latestRun.discrepancyKrw)} (대기 {voucherIssues.pendingCount} · 실패{" "}
            {voucherIssues.failedCount} · 보관 {voucherIssues.deadLetterCount})
          </p>
        </div>
      </div>
    </section>
  );
}

function ReconciliationHistoryRow({
  reconciliationRun,
}: {
  readonly reconciliationRun: ReconciliationRunView;
}) {
  const voucherIssues = buildVoucherIssueSummary(reconciliationRun.details);
  const isMatched = reconciliationRun.status === "MATCHED";
  const isZeroDiscrepancy = reconciliationRun.discrepancyKrw === 0;

  return (
    <tr className="hover:bg-slate-50/70">
      <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{reconciliationRun.businessDate}</td>
      <td className="py-3 pr-3">
        <span
          className={cn(
            "inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold",
            isMatched ? "bg-emerald-100 text-emerald-700" : "bg-rose-100 text-rose-700"
          )}
        >
          {reconciliationRun.status}
        </span>
      </td>
      <td className="py-3 pr-3 text-right tabular-nums">{formatKrw(reconciliationRun.platformTotalKrw)}</td>
      <td className="py-3 pr-3 text-right tabular-nums font-medium">
        {formatKrw(reconciliationRun.ledgerTotalKrw)}
      </td>
      <td className="py-3 pr-3 text-right tabular-nums font-medium">
        {formatKrw(reconciliationRun.erpVoucherTotalKrw)}
      </td>
      <td
        className={cn(
          "py-3 pr-3 text-right tabular-nums font-bold",
          isZeroDiscrepancy ? "text-emerald-700" : "text-rose-700"
        )}
      >
        {formatKrw(reconciliationRun.discrepancyKrw)}
      </td>
      <td className="py-3 pr-3 text-right tabular-nums text-slate-500">
        {voucherIssues.pendingCount} / {voucherIssues.failedCount} / {voucherIssues.deadLetterCount}
      </td>
      <td className="py-3 font-mono text-[11px] text-slate-500">
        {formatKstDateTime(reconciliationRun.executedAt)}
      </td>
    </tr>
  );
}

interface Tier1ReconTabProps {
  readonly canWrite: boolean;
  readonly businessDate: string;
  readonly onBusinessDateChange: (nextDate: string) => void;
  readonly reconciliationRuns: readonly ReconciliationRunView[];
  readonly latestRun: ReconciliationRunView | null;
  readonly loading: boolean;
  readonly running: boolean;
  readonly onLoadRuns: () => void;
  readonly onRunReconciliation: () => void;
}

export function Tier1ReconTab({
  canWrite,
  businessDate,
  onBusinessDateChange,
  reconciliationRuns,
  latestRun,
  loading,
  running,
  onLoadRuns,
  onRunReconciliation,
}: Tier1ReconTabProps) {
  return (
    <div className="space-y-6">
      <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs flex flex-wrap items-end justify-between gap-4">
        <div className="flex flex-wrap items-end gap-3">
          <div>
            <label className="block text-[11px] font-semibold text-slate-500 mb-1">대사 기준 영업일</label>
            <input
              type="date"
              value={businessDate}
              onChange={(event) => onBusinessDateChange(event.target.value)}
              className="rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
            />
          </div>
          <button
            type="button"
            disabled={!canWrite || running}
            onClick={onRunReconciliation}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
          >
            {canWrite ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
            {running ? "대사 계산 중..." : "3자 차액 대사 실행"}
          </button>
        </div>

        <button
          type="button"
          onClick={onLoadRuns}
          disabled={loading}
          className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
        >
          <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
          이력 갱신
        </button>
      </section>

      {latestRun && <LatestReconFlowCard latestRun={latestRun} />}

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
              {reconciliationRuns.length === 0 ? (
                <tr>
                  <td colSpan={8} className="py-10 text-center text-slate-400">
                    실행된 대사 이력이 없습니다. 상단에서 영업일을 선택해 대사를 실행해 보세요.
                  </td>
                </tr>
              ) : (
                reconciliationRuns.map((reconciliationRun) => (
                  <ReconciliationHistoryRow
                    key={reconciliationRun.id}
                    reconciliationRun={reconciliationRun}
                  />
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
