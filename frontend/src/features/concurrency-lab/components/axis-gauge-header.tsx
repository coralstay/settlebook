// ---
// title: frontend/src/features/concurrency-lab/components/axis-gauge-header.tsx
// description: '동시성 4축 트레이드오프(일관성·처리량·지연 시간·단순성) 실시간 무게중심 고정 헤더 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 고정 4축 게이지 헤더의 널 폴백 분기를 axis-gauge-view.ts로 위임해
//   프레젠테이션 컴포넌트의 순환 복잡도를 4 이하로 낮춘다.
// [동작] buildAxisGaugeView로 4축 표시 모델을 투영해 sticky 헤더에 렌더링한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 실행 이력이 없는 초기 상태에서는 안내 문구와 대시(-)를 표시한다.

"use client";

import { Gauge } from "lucide-react";
import type {
  ConcurrencyLabVariantResultView,
  SingleConcurrencyLabVariantId,
} from "@/api/client";
import { buildAxisGaugeView } from "@/features/concurrency-lab/model/axis-gauge-view";
import { VARIANT_ORDER } from "@/features/concurrency-lab/hooks/use-concurrency-lab";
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
  const gauge = buildAxisGaugeView(focusedVariant, focusedResult);
  const consistencyCardClass = gauge.consistencyFailed
    ? "border-rose-300 bg-rose-50/70"
    : "border-emerald-200 bg-emerald-50/60";
  const consistencyBadgeClass = gauge.consistencyFailed
    ? "bg-rose-200 text-rose-800"
    : "bg-emerald-200 text-emerald-800";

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
            <span className="text-indigo-700">{gauge.variantTitle}</span>
          </h2>
        </div>
        <div className="inline-flex items-center gap-1" role="group" aria-label="무게중심 전략 미리보기 선택">
          {VARIANT_ORDER.map((variantId) => (
            <button
              key={variantId}
              type="button"
              data-testid={`focus-variant-${variantId}`}
              aria-pressed={focusedVariant === variantId}
              onClick={() => onSelectVariant(variantId)}
              className={cn(
                "rounded-lg px-2.5 py-1 text-[11px] font-bold border transition cursor-pointer",
                focusedVariant === variantId
                  ? "bg-indigo-600 border-indigo-600 text-white"
                  : "bg-slate-50 border-slate-200 text-slate-600 hover:border-indigo-300"
              )}
            >
              {variantId}안 보기
            </button>
          ))}
        </div>
      </div>

      <div className="grid grid-cols-2 xl:grid-cols-4 gap-2.5">
        <div
          data-testid="axis-gauge-CONSISTENCY"
          className={cn("rounded-xl border px-3 py-2.5", consistencyCardClass)}
        >
          <div className="flex items-center justify-between gap-1">
            <span className="text-[11px] font-bold text-slate-800">1. 일관성 (Consistency)</span>
            <span className={cn("rounded px-1.5 py-0.2 font-mono text-[10px] font-bold", consistencyBadgeClass)}>
              {gauge.consistencyBadge}
            </span>
          </div>
          <p className="mt-1 text-[11px] font-semibold text-slate-800 line-clamp-2">
            {gauge.consistencySummary}
          </p>
        </div>

        <div data-testid="axis-gauge-THROUGHPUT" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
          <div className="flex items-center justify-between gap-1">
            <span className="text-[11px] font-bold text-slate-800">2. 처리량 (Throughput)</span>
            <span className="rounded bg-indigo-100 px-1.5 py-0.2 font-mono text-[10px] font-bold text-indigo-800 tabular-nums">
              {gauge.throughputBadge}
            </span>
          </div>
          <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">{gauge.throughputSummary}</p>
        </div>

        <div data-testid="axis-gauge-LATENCY" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
          <div className="flex items-center justify-between gap-1">
            <span className="text-[11px] font-bold text-slate-800">3. 지연 시간 (Latency)</span>
            <span className="rounded bg-amber-100 px-1.5 py-0.2 font-mono text-[10px] font-bold text-amber-800 tabular-nums">
              {gauge.latencyBadge}
            </span>
          </div>
          <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">{gauge.latencySummary}</p>
        </div>

        <div data-testid="axis-gauge-SIMPLICITY" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
          <div className="flex items-center justify-between gap-1">
            <span className="text-[11px] font-bold text-slate-800">4. 단순성 (Simplicity)</span>
            <span className="rounded bg-slate-200 px-1.5 py-0.2 font-mono text-[10px] font-bold text-slate-700">
              {gauge.simplicityBadge}
            </span>
          </div>
          <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">{gauge.simplicitySummary}</p>
        </div>
      </div>
    </section>
  );
}
