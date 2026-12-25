// ---
// title: frontend/src/features/concurrency-lab/model/concurrency-lab-helpers.test.ts
// description: '동시성 4축 실험실 최신 결과 병합 및 키셋 커서 이력 중복 제거 순수 도우미 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 키셋 커서 무한 스크롤과 최신 실험 결과 맵 갱신 시 오래된 시퀀스가 최신 결과를 덮어쓰지 않고
//   중복 seq 항목이 목록에 두 번 렌더링되지 않음을 보장한다.
// [동작] 내림차순 이력 배열 병합 우선순위와 replace=true/false 중복 제거를 검증한다.
// [확인] npm --prefix frontend run test -- src/features/concurrency-lab/model/concurrency-lab-helpers.test.ts
// [한계] 실제 교차 관찰자(IntersectionObserver) 트리거는 페이지 테스트가 담당한다.

import { describe, expect, it } from "vitest";
import type {
  ConcurrencyLabRunRecordView,
  ConcurrencyLabVariantResultView,
} from "@/api/client";
import { mergeHistoryPageItems, mergeLatestVariantResults } from "./concurrency-lab-helpers";

function makeVariantResult(
  experimentId: "EXP1" | "EXP2" | "EXP3",
  variant: "A" | "B" | "C",
  throughputOpsPerSec: number
): ConcurrencyLabVariantResultView {
  return {
    experimentId,
    variant,
    variantTitle: `${variant}안`,
    controlStrategy: "TEST",
    weightFocus: "균형",
    durationMs: 100,
    axes: {
      consistencyPassed: true,
      consistencyViolations: 0,
      consistencySummary: "0위반",
      throughputOpsPerSec,
      throughputSummary: `${throughputOpsPerSec}건/초`,
      latencyP50Ms: 5,
      latencyP95Ms: 10,
      latencySummary: "p95 10ms",
      simplicityGrade: "HIGH",
      simplicitySummary: "단순",
    },
    rawMetrics: {},
    observations: [],
  };
}

function makeRunRecord(
  seq: number,
  results: ConcurrencyLabVariantResultView[]
): ConcurrencyLabRunRecordView {
  return {
    seq,
    runId: `run-${seq}`,
    experimentId: "EXP1",
    variant: "A",
    executedAt: "2026-12-25T00:00:00Z",
    totalDurationMs: 100,
    results,
  };
}

describe("concurrency-lab-helpers", () => {
  it("keeps the highest sequence result for each experiment:variant key", () => {
    const latestSeqByKey: Record<string, number> = {};
    const olderRecord = makeRunRecord(10, [makeVariantResult("EXP1", "A", 120)]);
    const newerRecord = makeRunRecord(12, [makeVariantResult("EXP1", "A", 240)]);

    const firstMerge = mergeLatestVariantResults({}, latestSeqByKey, [newerRecord, olderRecord]);
    expect(firstMerge["EXP1:A"]?.axes.throughputOpsPerSec).toBe(240);

    const stalePageMerge = mergeLatestVariantResults(firstMerge, latestSeqByKey, [
      makeRunRecord(5, [makeVariantResult("EXP1", "A", 50)]),
    ]);
    expect(stalePageMerge["EXP1:A"]?.axes.throughputOpsPerSec).toBe(240);
  });

  it("replaces or appends history items while deduplicating existing seq values", () => {
    const first = makeRunRecord(10, []);
    const second = makeRunRecord(9, []);
    const third = makeRunRecord(8, []);

    expect(mergeHistoryPageItems([first, second], [second, third], false).map((item) => item.seq)).toEqual([
      10,
      9,
      8,
    ]);
    expect(mergeHistoryPageItems([first, second], [third], true).map((item) => item.seq)).toEqual([8]);
  });
});
