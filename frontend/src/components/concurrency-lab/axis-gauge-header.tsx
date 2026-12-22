// ---
// title: frontend/src/components/concurrency-lab/axis-gauge-header.tsx
// description: '동시성 4축 트레이드오프(일관성·처리량·지연 시간·단순성) 실시간 무게중심 고정 헤더 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 고정 4축 게이지 헤더를 순수 프레젠테이션 컴포넌트로 분리해 ConcurrencyLabConsole의 인지 부하를 낮춘다.
// [동작] 선택된 실험 제목·전략 결과·A/B/C 미리보기 전환 콜백을 받아 4축 지표 카드를 렌더링한다.
// [확인] src/app/concurrency-lab/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 실행 이력이 없는 초기 상태에서는 안내 문구와 대시(-)를 표시한다.

"use client";

import { Gauge } from "lucide-react";
import type {
  ConcurrencyLabVariantResultView,
  SingleConcurrencyLabVariantId,
} from "@/api/client";
import { simplicityGradeLabel } from "@/components/concurrency-lab/concurrency-lab-catalog";
import { VARIANT_ORDER } from "@/components/concurrency-lab/use-concurrency-lab";
import { cn } from "@/lib/format";

interface AxisGaugeHeaderProps {
  readonly experimentShortTitle: string;
  readonly focusedVariant: SingleConcurrencyLabVariantId;
  readonly focusedResult: ConcurrencyLabVariantResultView | null;
  readonly onSelectVariant: (variant: SingleConcurrencyLabVariantId) => void;
}

export function AxisGaugeHeader({
  experimentShortTitle,
  focusedVariant,
  focusedResult,
  onSelectVariant,
}: AxisGaugeHeaderProps) {
  return (
    <section
      data-testid="sticky-4axis-header"
      aria-label="트레이드오프 4축 무게중심 고정 헤더"
      className="sticky top-16 z-20 rounded-2xl border border-slate-200/80 bg-white/95 backdrop-blur-md p-4 shadow-sm space-y-3"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Gauge className="h-4 w-4 text-indigo-600" />
          <h2 className="text-xs font-bold text-slate-900">
            트레이드오프 4축 무게중심 실시간 게이지 — {experimentShortTitle} ·{" "}
            <span className="text-indigo-700">{focusedResult?.variantTitle ?? `${focusedVariant}안`}</span>
          </h2>
        </div>
        <div className="inline-flex items-center gap-1" role="group" aria-label="무게중심 전략 미리보기 선택">
          {VARIANT_ORDER.map((v) => (
            <button
              key={v}
              type="button"
              data-testid={`focus-variant-${v}`}
              aria-pressed={focusedVariant === v}
              onClick={() => onSelectVariant(v)}
              className={cn(
                "rounded-lg px-2.5 py-1 text-[11px] font-bold border transition cursor-pointer",
                focusedVariant === v
                  ? "bg-indigo-600 border-indigo-600 text-white"
                  : "bg-slate-50 border-slate-200 text-slate-600 hover:border-indigo-300"
              )}
            >
              {v}안 보기
            </button>
          ))}
        </div>
      </div>

      <div className="grid grid-cols-2 xl:grid-cols-4 gap-2.5">
        <div
          data-testid="axis-gauge-CONSISTENCY"
          className={cn(
            "rounded-xl border px-3 py-2.5",
            focusedResult?.axes.consistencyPassed === false
              ? "border-rose-300 bg-rose-50/70"
              : "border-emerald-200 bg-emerald-50/60"
          )}
        >
          <div className="flex items-center justify-between gap-1">
            <span className="text-[11px] font-bold text-slate-800">1. 일관성 (Consistency)</span>
            <span
              className={cn(
                "rounded px-1.5 py-0.2 font-mono text-[10px] font-bold",
                focusedResult?.axes.consistencyPassed === false
                  ? "bg-rose-200 text-rose-800"
                  : "bg-emerald-200 text-emerald-800"
              )}
            >
              {focusedResult
                ? focusedResult.axes.consistencyPassed
                  ? "PASS · 0위반"
                  : `FAIL · ${focusedResult.axes.consistencyViolations}위반`
                : "대기"}
            </span>
          </div>
          <p className="mt-1 text-[11px] font-semibold text-slate-800 line-clamp-2">
            {focusedResult?.axes.consistencySummary ?? "실험을 실행하거나 기준 결과를 확인하세요."}
          </p>
        </div>

        <div data-testid="axis-gauge-THROUGHPUT" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
          <div className="flex items-center justify-between gap-1">
            <span className="text-[11px] font-bold text-slate-800">2. 처리량 (Throughput)</span>
            <span className="rounded bg-indigo-100 px-1.5 py-0.2 font-mono text-[10px] font-bold text-indigo-800 tabular-nums">
              {focusedResult ? `${focusedResult.axes.throughputOpsPerSec}건/초` : "-"}
            </span>
          </div>
          <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">
            {focusedResult?.axes.throughputSummary ?? "-"}
          </p>
        </div>

        <div data-testid="axis-gauge-LATENCY" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
          <div className="flex items-center justify-between gap-1">
            <span className="text-[11px] font-bold text-slate-800">3. 지연 시간 (Latency)</span>
            <span className="rounded bg-amber-100 px-1.5 py-0.2 font-mono text-[10px] font-bold text-amber-800 tabular-nums">
              {focusedResult ? `p95 ${focusedResult.axes.latencyP95Ms}ms` : "-"}
            </span>
          </div>
          <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">
            {focusedResult?.axes.latencySummary ?? "-"}
          </p>
        </div>

        <div data-testid="axis-gauge-SIMPLICITY" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
          <div className="flex items-center justify-between gap-1">
            <span className="text-[11px] font-bold text-slate-800">4. 단순성 (Simplicity)</span>
            <span className="rounded bg-slate-200 px-1.5 py-0.2 font-mono text-[10px] font-bold text-slate-700">
              {focusedResult ? simplicityGradeLabel(focusedResult.axes.simplicityGrade) : "-"}
            </span>
          </div>
          <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">
            {focusedResult?.axes.simplicitySummary ?? "-"}
          </p>
        </div>
      </div>
    </section>
  );
}
