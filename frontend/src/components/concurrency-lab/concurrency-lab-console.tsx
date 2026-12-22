// ---
// title: frontend/src/components/concurrency-lab/concurrency-lab-console.tsx
// description: '동시성 4축 트레이드오프 실험실(이론 서두·고정 4축 게이지·1~3장 아키텍처·4장 A/B/C 라이브 비교·5장 키셋 이력) 조합 콘솔'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-22'
// ---
// [왜] 897줄 단일 콘솔을 피처 훅(useConcurrencyLab)과 4개 순수 프레젠테이션 섹션으로 분해해
//   240줄 이내의 읽기 쉬운 조합 컨테이너로 유지한다.
// [동작] useConcurrencyLab 상태를 받아 TheoryIntroBanner, AxisGaugeHeader, ArchitectureGuideChapters,
//   4장 A/B/C 라이브 비교 카드, RunHistoryTimeline을 순서대로 조합 렌더링한다.
// [확인] src/app/concurrency-lab/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 라이브 실행은 비운영 환경(settlebook.experiment.enabled=true)과 관리자(TENANT_ADMIN) 권한에서 동작한다.

"use client";

import { AlertTriangle, CheckCircle2, FlaskConical, Lock, Play } from "lucide-react";
import { AxisGaugeHeader } from "@/components/concurrency-lab/axis-gauge-header";
import {
  CONCURRENCY_LAB_EXPERIMENTS,
  simplicityGradeLabel,
} from "@/components/concurrency-lab/concurrency-lab-catalog";
import { RunHistoryTimeline } from "@/components/concurrency-lab/run-history-timeline";
import {
  ArchitectureGuideChapters,
  TheoryIntroBanner,
} from "@/components/concurrency-lab/theory-and-architecture-sections";
import { useConcurrencyLab, VARIANT_ORDER } from "@/components/concurrency-lab/use-concurrency-lab";
import { cn } from "@/lib/format";

export function ConcurrencyLabConsole() {
  const lab = useConcurrencyLab();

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

      {/* CHAPTER 4: Live 4-Axis Weight-Focus Comparison Lab */}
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
              disabled={!lab.canExecuteLab || lab.runningKey !== null}
              onClick={() => void lab.runExperiment(lab.selectedExp, "COMPARE_ALL")}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
            >
              {lab.canExecuteLab ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
              {lab.runningKey === `${lab.selectedExp}:COMPARE_ALL`
                ? `${lab.selectedExp} A·B·C 실행 중...`
                : `${lab.selectedExp} A·B·C 3종 동시 비교 실행`}
            </button>
            <button
              type="button"
              disabled={!lab.canExecuteLab || lab.runningKey !== null}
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
          {CONCURRENCY_LAB_EXPERIMENTS.map((exp) => {
            const active = lab.selectedExp === exp.id;
            return (
              <button
                key={exp.id}
                type="button"
                role="tab"
                data-testid={`exp-tab-${exp.id}`}
                aria-selected={active}
                onClick={() => lab.setSelectedExp(exp.id)}
                className={cn(
                  "rounded-xl border px-3.5 py-2 text-xs font-semibold transition cursor-pointer",
                  active
                    ? "bg-indigo-600 border-indigo-600 text-white shadow-xs"
                    : "bg-slate-50 border-slate-200 text-slate-700 hover:border-indigo-300"
                )}
              >
                {exp.shortTitle}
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
          {VARIANT_ORDER.map((variantId, idx) => {
            const result = lab.activeResults[idx];
            const vMeta = lab.activeMeta.variants[variantId];
            const isFocused = lab.focusedVariant === variantId;
            const isRunningThis =
              lab.runningKey === `${lab.selectedExp}:${variantId}` ||
              lab.runningKey === `${lab.selectedExp}:COMPARE_ALL` ||
              lab.runningKey === "ALL:COMPARE_ALL";

            return (
              <article
                key={`${lab.selectedExp}-${variantId}`}
                data-testid={`variant-card-${lab.selectedExp}-${variantId}`}
                onClick={() => lab.setFocusedVariant(variantId)}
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
                          {vMeta.focus}
                        </span>
                      </div>
                      <h3 className="text-xs font-bold text-slate-900">
                        {result?.variantTitle ?? vMeta.label}
                      </h3>
                    </div>

                    <button
                      type="button"
                      disabled={!lab.canExecuteLab || lab.runningKey !== null}
                      onClick={(e) => {
                        e.stopPropagation();
                        void lab.runExperiment(lab.selectedExp, variantId);
                      }}
                      className="shrink-0 inline-flex items-center gap-1 rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-1.5 text-[11px] font-semibold text-indigo-700 hover:bg-indigo-100 disabled:opacity-40 cursor-pointer"
                    >
                      {lab.canExecuteLab ? <Play className="h-3 w-3" /> : <Lock className="h-3 w-3" />}
                      {isRunningThis ? "실행 중..." : `${variantId}안 실행`}
                    </button>
                  </div>

                  <p className="text-[11px] text-slate-600 leading-relaxed">
                    <span className="font-semibold text-slate-800">제어 전략: </span>
                    {result?.controlStrategy ?? vMeta.shortDesc}
                  </p>

                  {result ? (
                    <div className="space-y-2 text-xs">
                      <div className="rounded-xl border border-slate-200 bg-white divide-y divide-slate-100">
                        <div className="p-2.5 flex items-start justify-between gap-2">
                          <span className="font-semibold text-slate-600 shrink-0">1. 일관성</span>
                          <span
                            className={cn(
                              "text-right font-semibold",
                              result.axes.consistencyPassed ? "text-emerald-700" : "text-rose-700"
                            )}
                          >
                            {result.axes.consistencyPassed ? "PASS · " : "FAIL(실격) · "}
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
                        {Object.entries(result.rawMetrics).map(([k, v]) => (
                          <span
                            key={k}
                            className="inline-flex items-center gap-1 rounded bg-slate-100 border border-slate-200 px-1.5 py-0.5 font-mono text-[10px] text-slate-700"
                          >
                            <span className="text-slate-500">{k}=</span>
                            <span className="font-bold text-slate-900">{v}</span>
                          </span>
                        ))}
                      </div>

                      <ul className="space-y-1 text-[11px] text-slate-600 list-disc pl-4">
                        {result.observations.map((obs, oIdx) => (
                          <li key={oIdx}>{obs}</li>
                        ))}
                      </ul>
                    </div>
                  ) : (
                    <div className="rounded-xl border border-dashed border-slate-200 p-4 text-center text-[11px] text-slate-500">
                      {lab.loadingHistory ? "실측 데이터를 불러오는 중..." : `${variantId}안 실행 버튼을 눌러 실제 PostgreSQL 18 결과를 측정하세요.`}
                    </div>
                  )}
                </div>

                {result && (
                  <div className="pt-2 border-t border-slate-100 flex items-center justify-between text-[10px] text-slate-500 font-mono">
                    <span className="inline-flex items-center gap-1">
                      {result.axes.consistencyPassed ? (
                        <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600" />
                      ) : (
                        <AlertTriangle className="h-3.5 w-3.5 text-rose-600" />
                      )}
                      {result.axes.consistencyPassed ? "일관성 통과" : "일관성 위반"}
                    </span>
                    <span>소요 {result.durationMs}ms</span>
                  </div>
                )}
              </article>
            );
          })}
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
