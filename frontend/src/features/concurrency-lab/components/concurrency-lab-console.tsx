// ---
// title: frontend/src/features/concurrency-lab/components/concurrency-lab-console.tsx
// description: '동시성 4축 트레이드오프 실험실(이론 서두·고정 4축 게이지·1~3장 아키텍처·4장 A/B/C 라이브 비교·5장 키셋 이력) 조합 콘솔'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 개별 전략 비교 카드를 VariantComparisonCard로 분리해 상위 조합 콘솔의 순환 복잡도를 7 이하로 유지한다.
// [동작] useConcurrencyLab 상태를 받아 TheoryIntroBanner, AxisGaugeHeader, ArchitectureGuideChapters,
//   4장 A/B/C 비교 그리드(VariantComparisonCard), RunHistoryTimeline을 순서대로 조합 렌더링한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 라이브 실행은 비운영 환경(settlebook.experiment.enabled=true)과 관리자(TENANT_ADMIN) 권한에서 동작한다.

"use client";

import { FlaskConical, Lock, Play } from "lucide-react";
import type { SingleConcurrencyLabExperimentId, SingleConcurrencyLabVariantId } from "@/api/client";
import { AxisGaugeHeader } from "@/features/concurrency-lab/components/axis-gauge-header";
import { CONCURRENCY_LAB_EXPERIMENTS } from "@/features/concurrency-lab/model/concurrency-lab-catalog";
import { RunHistoryTimeline } from "@/features/concurrency-lab/components/run-history-timeline";
import {
  ArchitectureGuideChapters,
  TheoryIntroBanner,
} from "@/features/concurrency-lab/components/theory-and-architecture-sections";
import { useConcurrencyLab, VARIANT_ORDER } from "@/features/concurrency-lab/hooks/use-concurrency-lab";
import { VariantComparisonCard } from "@/features/concurrency-lab/components/variant-comparison-card";
import { cn } from "@/lib/format";

function isVariantCurrentlyRunning(
  runningKey: string | null,
  selectedExperiment: SingleConcurrencyLabExperimentId,
  variantId: SingleConcurrencyLabVariantId
): boolean {
  return (
    runningKey === `${selectedExperiment}:${variantId}` ||
    runningKey === `${selectedExperiment}:COMPARE_ALL` ||
    runningKey === "ALL:COMPARE_ALL"
  );
}

export function ConcurrencyLabConsole() {
  const lab = useConcurrencyLab();
  const disableExecution = !lab.canExecuteLab || lab.runningKey !== null;

  return (
    <div className="space-y-6">
      <TheoryIntroBanner />

      <AxisGaugeHeader
        experimentShortTitle={lab.activeMeta.shortTitle}
        focusedVariant={lab.focusedVariant}
        focusedResult={lab.focusedResult}
        onSelectVariant={lab.setFocusedVariant}
      />

      <ArchitectureGuideChapters />

      <section
        data-testid="chapter-4-live-lab"
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-5"
      >
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <FlaskConical className="h-4 w-4 text-indigo-600" />
              <h2 className="text-sm font-bold text-slate-900">
                4장. 트레이드오프 4축 무게중심 라이브 비교 실험실 (PostgreSQL 18 · 표준 HTTP REST)
              </h2>
            </div>
            <p className="text-xs text-slate-500">
              별도 gRPC 포트 없이 표준 HTTP JSON API로 실제 PostgreSQL 18에서 A안·B안·C안을 직접 실행해 어느 축을 얻고 어느 축을 내주는지 비교합니다.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              disabled={disableExecution}
              onClick={() => void lab.runExperiment(lab.selectedExperiment, "COMPARE_ALL")}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
            >
              {lab.canExecuteLab ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
              {lab.runningKey === `${lab.selectedExperiment}:COMPARE_ALL`
                ? `${lab.selectedExperiment} A·B·C 실행 중...`
                : `${lab.selectedExperiment} A·B·C 3종 동시 비교 실행`}
            </button>
            <button
              type="button"
              disabled={disableExecution}
              onClick={() => void lab.runExperiment("ALL", "COMPARE_ALL")}
              className="inline-flex items-center gap-1.5 rounded-xl border border-indigo-200 bg-indigo-50 px-3.5 py-2 text-xs font-semibold text-indigo-700 hover:bg-indigo-100 disabled:opacity-40 transition cursor-pointer"
            >
              {lab.canExecuteLab ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
              {lab.runningKey === "ALL:COMPARE_ALL" ? "전체 9종 실측 중..." : "전체 3개 실험(9종) 일괄 실행"}
            </button>
          </div>
        </div>

        {!lab.canExecuteLab && (
          <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-xs font-medium text-amber-800">
            읽기 전용 권한이거나 시뮬레이터 기능이 비활성화되어 실측 비교 결과 열람만 가능합니다. 직접 실행은 관리자(TENANT_ADMIN) 계정에서 수행할 수 있습니다.
          </div>
        )}

        <div className="flex flex-wrap gap-2" role="tablist" aria-label="4축 비교 실험 선택">
          {CONCURRENCY_LAB_EXPERIMENTS.map((experiment) => {
            const active = lab.selectedExperiment === experiment.id;
            return (
              <button
                key={experiment.id}
                type="button"
                role="tab"
                data-testid={`exp-tab-${experiment.id}`}
                aria-selected={active}
                onClick={() => lab.setSelectedExperiment(experiment.id)}
                className={cn(
                  "rounded-xl border px-3.5 py-2 text-xs font-semibold transition cursor-pointer",
                  active
                    ? "bg-indigo-600 border-indigo-600 text-white shadow-xs"
                    : "bg-slate-50 border-slate-200 text-slate-700 hover:border-indigo-300"
                )}
              >
                {experiment.shortTitle}
              </button>
            );
          })}
        </div>

        <div className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-1.5 text-xs">
          <p className="font-bold text-slate-900">{lab.activeMeta.title}</p>
          <p className="text-slate-600">
            <span className="font-semibold text-slate-800">3자 대사 영향: </span>
            {lab.activeMeta.reconciliationLink}
          </p>
          <p className="text-slate-600">
            <span className="font-semibold text-slate-800">동일 워크로드 조건: </span>
            {lab.activeMeta.workloadSummary}
          </p>
        </div>

        <div className="grid grid-cols-1 xl:grid-cols-3 gap-4">
          {VARIANT_ORDER.map((variantId, index) => (
            <VariantComparisonCard
              key={`${lab.selectedExperiment}-${variantId}`}
              target={{
                experimentId: lab.selectedExperiment,
                variantId,
                variantMeta: lab.activeMeta.variants[variantId],
              }}
              result={lab.activeResults[index] ?? null}
              viewState={{
                isFocused: lab.focusedVariant === variantId,
                isRunningThis: isVariantCurrentlyRunning(lab.runningKey, lab.selectedExperiment, variantId),
                canExecuteLab: lab.canExecuteLab,
                disableRunButton: disableExecution,
                loadingHistory: lab.loadingHistory,
              }}
              actions={{
                onFocus: () => lab.setFocusedVariant(variantId),
                onRun: () => void lab.runExperiment(lab.selectedExperiment, variantId),
              }}
            />
          ))}
        </div>
      </section>

      <RunHistoryTimeline
        items={lab.historyItems}
        totalCount={lab.historyTotalCount}
        hasNext={lab.historyHasNext}
        cursorSeq={lab.historyCursorSeq}
        loading={lab.loadingHistory}
        filter={lab.historyFilter}
        sentinelRef={lab.sentinelRef}
        onChangeFilter={lab.setHistoryFilter}
        onLoadMore={lab.loadNextPage}
      />
    </div>
  );
}
