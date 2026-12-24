// ---
// title: frontend/src/features/vouchers/components/circuit-breaker-banner.tsx
// description: 'Resilience4j 외부 회계 전표 회로 차단기 실시간 상태 배너 및 일괄 재전송/갱신 도구 막대 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] vouchers/page.tsx에서 회로 차단기 텔레메트리 표현 분기를 분리해 조건부 클래스와 널 폴백을
//   단일 뷰 모델 계산으로 응집시킨다.
// [동작] CircuitBreakerStatus를 받아 CLOSED/비정상 시각 스타일과 호출 통계를 표시하고
//   일괄 재전송 및 새로고침 콜백을 연결한다.
// [확인] src/app/vouchers/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 읽기 전용 권한에서는 일괄 재전송 버튼이 잠금 상태로 비활성화된다.

"use client";

import { Lock, RefreshCw, RotateCcw, ShieldAlert, ShieldCheck } from "lucide-react";
import type { CircuitBreakerStatus } from "@/api/client";
import { cn } from "@/lib/format";

interface CircuitBreakerBannerProps {
  readonly circuitBreaker: CircuitBreakerStatus | null;
  readonly canWrite: boolean;
  readonly loading: boolean;
  readonly replayBusy: boolean;
  readonly replayingBatch: boolean;
  readonly onReplayBatch: () => void;
  readonly onRefresh: () => void;
}

function buildBreakerView(circuitBreaker: CircuitBreakerStatus | null) {
  const isClosed = circuitBreaker !== null && circuitBreaker.state === "CLOSED";
  const palette = isClosed
    ? {
        surfaceClass: "bg-emerald-50/60 border-emerald-200",
        iconBoxClass: "bg-emerald-100 text-emerald-700",
        badgeClass: "bg-emerald-600 text-white",
      }
    : {
        surfaceClass: "bg-amber-50/70 border-amber-200",
        iconBoxClass: "bg-amber-100 text-amber-700",
        badgeClass: "bg-amber-600 text-white",
      };
  if (circuitBreaker === null) {
    return {
      isClosed,
      ...palette,
      name: "accounting-erp",
      state: "LOADING",
      successfulCalls: 0,
      failedCalls: 0,
      notPermittedCalls: 0,
      failureRateLabel: "측정 대기",
    };
  }
  return {
    isClosed,
    ...palette,
    name: circuitBreaker.name,
    state: circuitBreaker.state,
    successfulCalls: circuitBreaker.successfulCalls,
    failedCalls: circuitBreaker.failedCalls,
    notPermittedCalls: circuitBreaker.notPermittedCalls,
    failureRateLabel:
      circuitBreaker.failureRate >= 0 ? `${circuitBreaker.failureRate.toFixed(1)}%` : "측정 대기",
  };
}

export function CircuitBreakerBanner({
  circuitBreaker,
  canWrite,
  loading,
  replayBusy,
  replayingBatch,
  onReplayBatch,
  onRefresh,
}: CircuitBreakerBannerProps) {
  const breakerView = buildBreakerView(circuitBreaker);

  return (
    <section
      className={cn(
        "rounded-2xl border p-5 shadow-xs flex flex-wrap items-center justify-between gap-4",
        breakerView.surfaceClass
      )}
    >
      <div className="flex items-center gap-3.5">
        <div className={cn("h-11 w-11 rounded-2xl flex items-center justify-center", breakerView.iconBoxClass)}>
          {breakerView.isClosed ? (
            <ShieldCheck className="h-6 w-6" />
          ) : (
            <ShieldAlert className="h-6 w-6" />
          )}
        </div>
        <div>
          <div className="flex items-center gap-2">
            <h2 className="text-sm font-bold text-slate-900">
              Resilience4j 회로 차단기 ({breakerView.name})
            </h2>
            <span className={cn("rounded-full px-2.5 py-0.5 text-[10px] font-bold", breakerView.badgeClass)}>
              {breakerView.state}
            </span>
          </div>
          <p className="text-xs text-slate-600 mt-1 tabular-nums">
            성공 {breakerView.successfulCalls}건 · 실패 {breakerView.failedCalls}건 · 즉시 차단{" "}
            {breakerView.notPermittedCalls}건 · 실패율 {breakerView.failureRateLabel}
          </p>
        </div>
      </div>

      <div className="flex items-center gap-2">
        <button
          type="button"
          disabled={!canWrite || replayBusy}
          onClick={onReplayBatch}
          className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-4 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-40 transition cursor-pointer"
        >
          {canWrite ? <RotateCcw className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
          {replayingBatch ? "재전송 중..." : "실패·보관 일괄 재전송"}
        </button>
        <button
          type="button"
          onClick={onRefresh}
          disabled={loading}
          className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
        >
          <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
          갱신
        </button>
      </div>
    </section>
  );
}
