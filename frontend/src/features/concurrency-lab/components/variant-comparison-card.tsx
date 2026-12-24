// ---
// title: frontend/src/features/concurrency-lab/components/variant-comparison-card.tsx
// description: '동시성 4축 실험실의 개별 전략(A/B/C안) 4축 실측 결과·원시 지표·관찰 소견 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ConcurrencyLabConsole의 A/B/C 반복 렌더링 콜백(CC 18)을 독립 카드 컴포넌트로 분리해
//   카드 자체와 상위 콘솔 모두의 순환 복잡도를 7 이하로 낮춘다.
// [동작] 전략 메타데이터와 최신 실측 결과를 받아 4축 비교표·원시 메트릭·관찰 소견 및 단건 실행 버튼을 렌더링한다.
// [확인] src/app/concurrency-lab/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 실행 이력이 없는 전략은 점선 안내 카드를 표시한다.

"use client";

import { AlertTriangle, CheckCircle2, Lock, Play } from "lucide-react";
import type {
  ConcurrencyLabVariantResultView,
  SingleConcurrencyLabExperimentId,
  SingleConcurrencyLabVariantId,
} from "@/api/client";
import { simplicityGradeLabel } from "@/features/concurrency-lab/model/concurrency-lab-catalog";
import { cn } from "@/lib/format";

interface VariantMetaSummary {
  readonly focus: string;
  readonly label: string;
  readonly shortDesc: string;
}

interface VariantComparisonCardProps {
  readonly experimentId: SingleConcurrencyLabExperimentId;
  readonly variantId: SingleConcurrencyLabVariantId;
  readonly variantMeta: VariantMetaSummary;
  readonly result: ConcurrencyLabVariantResultView | null;
  readonly isFocused: boolean;
  readonly isRunningThis: boolean;
  readonly canExecuteLab: boolean;
  readonly disableRunButton: boolean;
  readonly loadingHistory: boolean;
  readonly onFocus: () => void;
  readonly onRun: () => void;
}

function VariantResultMetrics({
  result,
}: {
  readonly result: ConcurrencyLabVariantResultView;
}) {
  const passed = result.axes.consistencyPassed;
  return (
    <div className="space-y-2 text-xs">
      <div className="rounded-xl border border-slate-200 bg-white divide-y divide-slate-100">
        <div className="p-2.5 flex items-start justify-between gap-2">
          <span className="font-semibold text-slate-600 shrink-0">1. 일관성</span>
          <span className={cn("text-right font-semibold", passed ? "text-emerald-700" : "text-rose-700")}>
            {passed ? "PASS · " : "FAIL(실격) · "}
            {result.axes.consistencySummary}
          </span>
        </div>
        <div className="p-2.5 flex items-start justify-between gap-2">
          <span className="font-semibold text-slate-600 shrink-0">2. 처리량</span>
          <span className="text-right text-slate-800">{result.axes.throughputSummary}</span>
        </div>
        <div className="p-2.5 flex items-start justify-between gap-2">
          <span className="font-semibold text-slate-600 shrink-0">3. 지연 시간</span>
          <span className="text-right text-slate-800">{result.axes.latencySummary}</span>
        </div>
        <div className="p-2.5 flex items-start justify-between gap-2">
          <span className="font-semibold text-slate-600 shrink-0">4. 단순성</span>
          <span className="text-right text-amber-800">
            [{simplicityGradeLabel(result.axes.simplicityGrade)}] {result.axes.simplicitySummary}
          </span>
        </div>
      </div>

      <div className="flex flex-wrap gap-1">
        {Object.entries(result.rawMetrics).map(([metricKey, metricValue]) => (
          <span
            key={metricKey}
            className="inline-flex items-center gap-1 rounded bg-slate-100 border border-slate-200 px-1.5 py-0.5 font-mono text-[10px] text-slate-700"
          >
            <span className="text-slate-500">{metricKey}=</span>
            <span className="font-bold text-slate-900">{metricValue}</span>
          </span>
        ))}
      </div>

      <ul className="space-y-1 text-[11px] text-slate-600 list-disc pl-4">
        {result.observations.map((observation, index) => (
          <li key={index}>{observation}</li>
        ))}
      </ul>
    </div>
  );
}

function VariantResultFooter({ result }: { readonly result: ConcurrencyLabVariantResultView }) {
  const passed = result.axes.consistencyPassed;
  return (
    <div className="pt-2 border-t border-slate-100 flex items-center justify-between text-[10px] text-slate-500 font-mono">
      <span className="inline-flex items-center gap-1">
        {passed ? (
          <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600" />
        ) : (
          <AlertTriangle className="h-3.5 w-3.5 text-rose-600" />
        )}
        {passed ? "일관성 통과" : "일관성 위반"}
      </span>
      <span>소요 {result.durationMs}ms</span>
    </div>
  );
}

function resolveVariantCardCopy(
  result: ConcurrencyLabVariantResultView | null,
  variantMeta: VariantMetaSummary,
  loadingHistory: boolean,
  variantId: SingleConcurrencyLabVariantId
) {
  return {
    headingTitle: result ? result.variantTitle : variantMeta.label,
    strategyDescription: result ? result.controlStrategy : variantMeta.shortDesc,
    emptyPlaceholder: loadingHistory
      ? "실측 데이터를 불러오는 중..."
      : `${variantId}안 실행 버튼을 눌러 실제 PostgreSQL 18 결과를 측정하세요.`,
  };
}

export function VariantComparisonCard({
  experimentId,
  variantId,
  variantMeta,
  result,
  isFocused,
  isRunningThis,
  canExecuteLab,
  disableRunButton,
  loadingHistory,
  onFocus,
  onRun,
}: VariantComparisonCardProps) {
  const cardCopy = resolveVariantCardCopy(result, variantMeta, loadingHistory, variantId);

  return (
    <article
      data-testid={`variant-card-${experimentId}-${variantId}`}
      onClick={onFocus}
      className={cn(
        "rounded-2xl border p-4 flex flex-col justify-between space-y-3 transition cursor-pointer",
        isFocused
          ? "border-indigo-500 bg-indigo-50/30 ring-2 ring-indigo-500/15"
          : "border-slate-200 bg-white hover:border-indigo-300"
      )}
    >
      <div className="space-y-3">
        <div className="flex items-start justify-between gap-2">
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="rounded-md bg-indigo-100 px-2 py-0.5 font-mono text-[11px] font-bold text-indigo-800">
                {variantId}안
              </span>
              <span className="rounded-full bg-slate-100 border border-slate-200 px-2 py-0.5 text-[10px] font-semibold text-slate-600">
                {variantMeta.focus}
              </span>
            </div>
            <h3 className="text-xs font-bold text-slate-900">{cardCopy.headingTitle}</h3>
          </div>

          <button
            type="button"
            disabled={disableRunButton}
            onClick={(event) => {
              event.stopPropagation();
              onRun();
            }}
            className="shrink-0 inline-flex items-center gap-1 rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-1.5 text-[11px] font-semibold text-indigo-700 hover:bg-indigo-100 disabled:opacity-40 cursor-pointer"
          >
            {canExecuteLab ? <Play className="h-3 w-3" /> : <Lock className="h-3 w-3" />}
            {isRunningThis ? "실행 중..." : `${variantId}안 실행`}
          </button>
        </div>

        <p className="text-[11px] text-slate-600 leading-relaxed">
          <span className="font-semibold text-slate-800">제어 전략: </span>
          {cardCopy.strategyDescription}
        </p>

        {result ? (
          <VariantResultMetrics result={result} />
        ) : (
          <div className="rounded-xl border border-dashed border-slate-200 p-4 text-center text-[11px] text-slate-500">
            {cardCopy.emptyPlaceholder}
          </div>
        )}
      </div>

      {result && <VariantResultFooter result={result} />}
    </article>
  );
}
