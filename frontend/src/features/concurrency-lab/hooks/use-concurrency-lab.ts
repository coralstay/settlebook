// ---
// title: frontend/src/features/concurrency-lab/hooks/use-concurrency-lab.ts
// description: '동시성 4축 실험실의 A/B/C 라이브 실행·최신 결과 집계·이력 훅을 조합하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 키셋 페이지네이션·무한 스크롤 로직을 useConcurrencyLabHistory로 분리해
//   실행 제어와 선택 실험 상태 집계에만 집중한다.
// [동작] A/B/C 또는 일괄 실행 결과를 실험+전략별 최신 맵(latestByKey)에 병합하고 이력 첫 페이지를 재조회한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 라이브 실행은 canWrite 및 chaos_simulator 기능 플래그가 활성화된 관리자 세션에서만 가능하다.

"use client";

import { useCallback, useRef, useState } from "react";
import {
  apiClient,
  type ConcurrencyLabExperimentId,
  type ConcurrencyLabRunRecordView,
  type ConcurrencyLabVariantId,
  type ConcurrencyLabVariantResultView,
  type SingleConcurrencyLabExperimentId,
  type SingleConcurrencyLabVariantId,
} from "@/api/client";
import { useAuth } from "@/features/auth";
import { useConcurrencyLabHistory } from "@/features/concurrency-lab/hooks/use-concurrency-lab-history";
import { CONCURRENCY_LAB_EXPERIMENTS_BY_ID } from "@/features/concurrency-lab/model/concurrency-lab-catalog";
import { mergeLatestVariantResults } from "@/features/concurrency-lab/model/concurrency-lab-helpers";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";
import { toErrorMessage } from "@/lib/errors";

export const VARIANT_ORDER: readonly SingleConcurrencyLabVariantId[] = ["A", "B", "C"];

function resolveFocusedVariantResult(
  latestByKey: Record<string, ConcurrencyLabVariantResultView>,
  selectedExperiment: SingleConcurrencyLabExperimentId,
  focusedVariant: SingleConcurrencyLabVariantId,
  activeResults: readonly (ConcurrencyLabVariantResultView | null)[]
): ConcurrencyLabVariantResultView | null {
  return (
    latestByKey[`${selectedExperiment}:${focusedVariant}`] ??
    activeResults.find((result) => result !== null) ??
    null
  );
}

export function useConcurrencyLab() {
  const { session, canWrite, hasFeature, notify } = useAuth();
  const [selectedExperiment, setSelectedExperiment] = useState<SingleConcurrencyLabExperimentId>("EXP1");
  const [focusedVariant, setFocusedVariant] = useState<SingleConcurrencyLabVariantId>("C");
  const [runningKey, setRunningKey] = useState<string | null>(null);
  const [latestByKey, setLatestByKey] = useState<Record<string, ConcurrencyLabVariantResultView>>({});

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const latestSequenceByKeyRef = useRef<Record<string, number>>({});
  const runningRef = useRef(false);
  const canExecuteLab = canWrite && hasFeature("chaos_simulator");

  const absorbResults = useCallback((records: readonly ConcurrencyLabRunRecordView[]) => {
    setLatestByKey((previousMap) =>
      mergeLatestVariantResults(previousMap, latestSequenceByKeyRef.current, records)
    );
  }, []);

  const history = useConcurrencyLabHistory({
    userId: session?.userId ?? null,
    accessTokenRef,
    onAbsorbResults: absorbResults,
    notify,
  });

  async function runExperiment(
    experimentId: ConcurrencyLabExperimentId,
    variant: ConcurrencyLabVariantId
  ) {
    if (!session || !canExecuteLab || runningRef.current) return;
    runningRef.current = true;
    setRunningKey(`${experimentId}:${variant}`);
    try {
      const record = await apiClient.runConcurrencyLab(session.accessToken, experimentId, variant);
      absorbResults([record]);
      if (variant !== "COMPARE_ALL") setFocusedVariant(variant);
      if (experimentId !== "ALL") setSelectedExperiment(experimentId);
      const passCount = record.results.filter((result) => result.axes.consistencyPassed).length;
      notify(
        "success",
        `${experimentId} (${variant}) 실측 완료 · 일관성 통과 ${passCount}/${record.results.length} · ${record.totalDurationMs}ms`
      );
      await history.reloadCurrentFilter();
    } catch (error) {
      notify("error", toErrorMessage(error, "동시성 제어 4축 실험 실행에 실패했습니다."));
    } finally {
      runningRef.current = false;
      setRunningKey(null);
    }
  }

  const activeMeta = CONCURRENCY_LAB_EXPERIMENTS_BY_ID[selectedExperiment];
  const activeResults = VARIANT_ORDER.map(
    (variantId) => latestByKey[`${selectedExperiment}:${variantId}`] ?? null
  );
  const focusedResult = resolveFocusedVariantResult(
    latestByKey,
    selectedExperiment,
    focusedVariant,
    activeResults
  );

  return {
    canExecuteLab,
    selectedExperiment,
    setSelectedExperiment,
    focusedVariant,
    setFocusedVariant,
    runningKey,
    activeMeta,
    activeResults,
    focusedResult,
    ...history,
    runExperiment,
  };
}
