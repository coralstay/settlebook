// ---
// title: frontend/src/features/concurrency-lab/components/run-history-timeline.tsx
// description: '동시성 4축 실험실 5장 누적 실행 이력과 표준 HTTP 키셋 커서 무한 스크롤 센티넬 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 5장 누적 실행 이력 타임라인을 독립 프레젠테이션 컴포넌트로 분리해 ConcurrencyLabConsole을 간결하게 유지한다.
// [동작] 필터 토글, 키셋 페이지 이력 카드 목록, IntersectionObserver 센티넬 및 접근성 더 불러오기 버튼을 렌더링한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 실제 커서 조회와 중복 제거 병합은 useConcurrencyLab 훅이 담당한다.

"use client";

import type { RefObject } from "react";
import { CheckCircle2, History, RefreshCw, XCircle } from "lucide-react";
import type {
  ConcurrencyLabExperimentId,
  ConcurrencyLabRunRecordView,
} from "@/api/client";
import { cn, formatKstDateTime } from "@/lib/format";

interface RunHistoryTimelineProps {
  readonly items: readonly ConcurrencyLabRunRecordView[];
  readonly totalCount: number;
  readonly hasNext: boolean;
  readonly cursorSeq: number;
  readonly loading: boolean;
  readonly filter: ConcurrencyLabExperimentId;
  readonly sentinelRef: RefObject<HTMLDivElement | null>;
  readonly onChangeFilter: (next: ConcurrencyLabExperimentId) => void;
  readonly onLoadMore: () => Promise<void>;
}

export function RunHistoryTimeline({
  items,
  totalCount,
  hasNext,
  cursorSeq,
  loading,
  filter,
  sentinelRef,
  onChangeFilter,
  onLoadMore,
}: RunHistoryTimelineProps) {
  return (
    <section
      data-testid="chapter-5-infinite-history"
      className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <History className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">
            5장. 누적 4축 실험 실행 이력 (표준 HTTP 키셋 커서 무한 스크롤)
          </h2>
          <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[11px] font-semibold text-slate-600 tabular-nums">
            {items.length} / {totalCount}건 로드됨
          </span>
        </div>

        <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="이력 실험 필터">
          {(["ALL", "EXP1", "EXP2", "EXP3"] as const).map((item) => (
            <button
              key={item}
              type="button"
              aria-pressed={filter === item}
              onClick={() => onChangeFilter(item)}
              className={cn(
                "rounded-full px-2.5 py-1 text-[11px] font-semibold border transition cursor-pointer",
                filter === item
                  ? "bg-indigo-600 border-indigo-600 text-white"
                  : "bg-white border-slate-200 text-slate-600 hover:bg-slate-50"
              )}
            >
              {item === "ALL" ? "전체 실험" : item}
            </button>
          ))}
        </div>
      </div>

      {items.length === 0 ? (
        <p className="py-8 text-center text-xs text-slate-500">
          {loading ? "실행 이력을 불러오는 중..." : "조건에 맞는 실행 이력이 없습니다."}
        </p>
      ) : (
        <div className="space-y-3">
          {items.map((run) => (
            <div
              key={run.seq}
              data-testid={`concurrencylab-history-seq-${run.seq}`}
              className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-2.5 text-xs"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-mono text-[11px] font-bold text-slate-500">#{run.seq}</span>
                  <span className="rounded-md bg-indigo-50 border border-indigo-200 px-2 py-0.5 font-mono text-[11px] font-bold text-indigo-700">
                    {run.experimentId} · {run.variant}
                  </span>
                  <span className="font-mono text-[11px] text-slate-500">{run.runId}</span>
                </div>
                <span className="font-mono text-[11px] text-slate-500 tabular-nums">
                  {run.totalDurationMs}ms · {formatKstDateTime(run.executedAt)}
                </span>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-3 gap-2">
                {run.results.map((variantResult) => (
                  <div
                    key={`${run.seq}-${variantResult.experimentId}-${variantResult.variant}`}
                    className="rounded-lg border border-slate-200 bg-white p-2.5 space-y-1 text-[11px]"
                  >
                    <div className="flex items-center justify-between gap-1">
                      <span className="font-bold text-slate-900">
                        {variantResult.experimentId} · {variantResult.variant}안
                      </span>
                      <span
                        className={cn(
                          "inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.2 text-[10px] font-bold",
                          variantResult.axes.consistencyPassed
                            ? "bg-emerald-100 text-emerald-700"
                            : "bg-rose-100 text-rose-700"
                        )}
                      >
                        {variantResult.axes.consistencyPassed ? (
                          <CheckCircle2 className="h-3 w-3" />
                        ) : (
                          <XCircle className="h-3 w-3" />
                        )}
                        {variantResult.axes.consistencyPassed ? "PASS" : "FAIL"}
                      </span>
                    </div>
                    <p className="text-slate-600 truncate">{variantResult.axes.consistencySummary}</p>
                    <p className="font-mono text-[10px] text-slate-500">
                      {variantResult.axes.throughputOpsPerSec}건/초 · p95 {variantResult.axes.latencyP95Ms}ms · 단순성 {variantResult.axes.simplicityGrade}
                    </p>
                  </div>
                ))}
              </div>
            </div>
          ))}
        </div>
      )}

      <div ref={sentinelRef} data-testid="concurrencylab-scroll-sentinel" className="pt-2 flex items-center justify-center">
        {hasNext ? (
          <button
            type="button"
            disabled={loading}
            onClick={() => void onLoadMore()}
            className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-4 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50 cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
            {loading
              ? "다음 키셋 페이지 불러오는 중..."
              : `이전 실행 이력 더 불러오기 (cursorSeq < ${cursorSeq})`}
          </button>
        ) : (
          <p className="text-[11px] font-medium text-slate-500">
            모든 4축 실험 이력을 불러왔습니다 ({items.length}건 · 키셋 커서 끝)
          </p>
        )}
      </div>
    </section>
  );
}
