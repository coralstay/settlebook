// ---
// title: frontend/src/features/concurrency-lab/model/concurrency-lab-helpers.ts
// description: '동시성 4축 실험실의 최신 변형 결과 병합 및 키셋 이력 중복 제거 순수 도우미'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] useConcurrencyLab의 중첩 반복문(depth 3)과 이력 병합 분기를 순수 함수로 분해해
//   모든 함수가 중첩 깊이 2 이하·순환 복잡도 7 이하 기준을 충족하도록 만든다.
// [동작] 실행 이력 레코드를 오래된 순으로 순회해 실험:변형별 최신 결과를 갱신하고,
//   커서 페이징 시 중복 seq 없이 이력 배열을 병합한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] seqByKey 맵은 동일 세션 메모리 수명 주기 안에서만 유지된다.

import type {
  ConcurrencyLabRunRecordView,
  ConcurrencyLabVariantResultView,
} from "@/api/client";

function absorbSingleRunRecord(
  record: ConcurrencyLabRunRecordView,
  nextLatestMap: Record<string, ConcurrencyLabVariantResultView>,
  latestSeqByKey: Record<string, number>
): void {
  for (const variantResult of record.results) {
    const mapKey = `${variantResult.experimentId}:${variantResult.variant}`;
    const previousSeq = latestSeqByKey[mapKey] ?? -1;
    if (record.seq >= previousSeq) {
      latestSeqByKey[mapKey] = record.seq;
      nextLatestMap[mapKey] = variantResult;
    }
  }
}

export function mergeLatestVariantResults(
  previousLatestMap: Record<string, ConcurrencyLabVariantResultView>,
  latestSeqByKey: Record<string, number>,
  records: readonly ConcurrencyLabRunRecordView[]
): Record<string, ConcurrencyLabVariantResultView> {
  const nextLatestMap = { ...previousLatestMap };
  for (const record of [...records].reverse()) {
    absorbSingleRunRecord(record, nextLatestMap, latestSeqByKey);
  }
  return nextLatestMap;
}

export function mergeHistoryPageItems(
  previousItems: readonly ConcurrencyLabRunRecordView[],
  incomingItems: readonly ConcurrencyLabRunRecordView[],
  replace: boolean
): ConcurrencyLabRunRecordView[] {
  if (replace) {
    return [...incomingItems];
  }
  const existingSeqSet = new Set(previousItems.map((item) => item.seq));
  return [...previousItems, ...incomingItems.filter((item) => !existingSeqSet.has(item.seq))];
}
