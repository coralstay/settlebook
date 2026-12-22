// ---
// title: frontend/src/components/concurrency-lab/use-concurrency-lab.ts
// description: '동시성 4축 실험실의 A/B/C 라이브 실행·최신 결과 집계·HTTP 키셋 커서 무한 스크롤 상태를 관리하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 897줄 거대 ConcurrencyLabConsole에서 HTTP 키셋 페이지네이션·IntersectionObserver·실측 실행 상태를
//   독립 피처 훅으로 분리해 프레젠테이션 섹션을 순수하게 만들고 React 19 가독성을 높인다.
// [동작] 필터·사용자 변경 시 첫 키셋 페이지를 조회하고, 센티넬 교차 시 다음 커서를 추가 병합하며,
//   A/B/C 또는 일괄 실행 결과를 실험+전략별 최신 맵(latestByKey)에 반영한다.
// [확인] src/app/concurrency-lab/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 라이브 실행은 canWrite 및 chaos_simulator 기능 플래그가 활성화된 관리자 세션에서만 가능하다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import {
  apiClient,
  type ConcurrencyLabExperimentId,
  type ConcurrencyLabRunRecordView,
  type ConcurrencyLabVariantId,
  type ConcurrencyLabVariantResultView,
  type SingleConcurrencyLabExperimentId,
  type SingleConcurrencyLabVariantId,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { CONCURRENCY_LAB_EXPERIMENTS_BY_ID } from "@/components/concurrency-lab/concurrency-lab-catalog";
import { toErrorMessage } from "@/hooks/use-async-resource";

const HISTORY_PAGE_SIZE = 3;
export const VARIANT_ORDER: readonly SingleConcurrencyLabVariantId[] = ["A", "B", "C"];

export function useConcurrencyLab() {
  const { session, canWrite, hasFeature, notify } = useAuth();
  const [selectedExp, setSelectedExp] = useState<SingleConcurrencyLabExperimentId>("EXP1");
  const [focusedVariant, setFocusedVariant] = useState<SingleConcurrencyLabVariantId>("C");
  const [historyFilter, setHistoryFilter] = useState<ConcurrencyLabExperimentId>("ALL");

  const [runningKey, setRunningKey] = useState<string | null>(null);
  const [latestByKey, setLatestByKey] = useState<Record<string, ConcurrencyLabVariantResultView>>({});

  const [historyItems, setHistoryItems] = useState<ConcurrencyLabRunRecordView[]>([]);
  const [historyHasNext, setHistoryHasNext] = useState(false);
  const [historyCursorSeq, setHistoryCursorSeq] = useState(0);
  const [historyTotalCount, setHistoryTotalCount] = useState(0);
  const [loadingHistory, setLoadingHistory] = useState(false);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const loadingHistoryRef = useRef(false);
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const userId = session?.userId ?? null;
  const canExecuteLab = canWrite && hasFeature("chaos_simulator");

  const latestSeqByKeyRef = useRef<Record<string, number>>({});
  const historyFilterRef = useRef<ConcurrencyLabExperimentId>(historyFilter);

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  useEffect(() => {
    historyFilterRef.current = historyFilter;
  }, [historyFilter]);

  const absorbResults = useCallback((records: readonly ConcurrencyLabRunRecordView[]) => {
    setLatestByKey((prev) => {
      const next = { ...prev };
      for (const rec of [...records].reverse()) {
        for (const res of rec.results) {
          const mapKey = `${res.experimentId}:${res.variant}`;
          const prevSeq = latestSeqByKeyRef.current[mapKey] ?? -1;
          if (rec.seq >= prevSeq) {
            latestSeqByKeyRef.current[mapKey] = rec.seq;
            next[mapKey] = res;
          }
        }
      }
      return next;
    });
  }, []);

  const historyGenRef = useRef(0);
  const runningRef = useRef(false);

  const loadHistoryPage = useCallback(
    async (cursorSeq: number, replace: boolean, filterExp: ConcurrencyLabExperimentId) => {
      const token = accessTokenRef.current;
      if (!token) return;
      if (!replace && loadingHistoryRef.current) return;
      const myGen = ++historyGenRef.current;
      loadingHistoryRef.current = true;
      setLoadingHistory(true);
      try {
        const page = await apiClient.listConcurrencyLabRuns(token, {
          cursorSeq,
          limit: HISTORY_PAGE_SIZE,
          experimentId: filterExp,
        });
        if (myGen !== historyGenRef.current) return;
        setHistoryHasNext(page.hasNext);
        setHistoryCursorSeq(page.nextCursorSeq);
        setHistoryTotalCount(page.totalCount);
        setHistoryItems((prev) => {
          if (replace) return page.items;
          const existingSeqs = new Set(prev.map((item) => item.seq));
          return [...prev, ...page.items.filter((item) => !existingSeqs.has(item.seq))];
        });
        absorbResults(page.items);
      } catch (err) {
        if (myGen !== historyGenRef.current) return;
        notify("error", toErrorMessage(err, "동시성 제어 4축 실험 이력 조회에 실패했습니다."));
      } finally {
        if (myGen === historyGenRef.current) {
          loadingHistoryRef.current = false;
          setLoadingHistory(false);
        }
      }
    },
    [absorbResults, notify]
  );

  useEffect(() => {
    if (!userId) return;
    void loadHistoryPage(0, true, historyFilter);
    return () => {
      historyGenRef.current += 1;
      loadingHistoryRef.current = false;
    };
  }, [userId, historyFilter, loadHistoryPage]);

  useEffect(() => {
    const node = sentinelRef.current;
    if (!node || !historyHasNext || typeof IntersectionObserver === "undefined") {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting) && !loadingHistoryRef.current) {
          void loadHistoryPage(historyCursorSeq, false, historyFilter);
        }
      },
      { rootMargin: "120px" }
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [historyHasNext, historyCursorSeq, historyFilter, loadHistoryPage]);

  async function runExperiment(experimentId: ConcurrencyLabExperimentId, variant: ConcurrencyLabVariantId) {
    if (!session || !canExecuteLab || runningRef.current) return;
    runningRef.current = true;
    const key = `${experimentId}:${variant}`;
    setRunningKey(key);
    try {
      const record = await apiClient.runConcurrencyLab(session.accessToken, experimentId, variant);
      absorbResults([record]);
      if (variant !== "COMPARE_ALL") {
        setFocusedVariant(variant);
      }
      if (experimentId !== "ALL") {
        setSelectedExp(experimentId);
      }
      const passCount = record.results.filter((r) => r.axes.consistencyPassed).length;
      notify(
        "success",
        `${experimentId} (${variant}) 실측 완료 · 일관성 통과 ${passCount}/${record.results.length} · ${record.totalDurationMs}ms`
      );
      await loadHistoryPage(0, true, historyFilterRef.current);
    } catch (err) {
      notify("error", toErrorMessage(err, "동시성 제어 4축 실험 실행에 실패했습니다."));
    } finally {
      runningRef.current = false;
      setRunningKey(null);
    }
  }

  const activeMeta = CONCURRENCY_LAB_EXPERIMENTS_BY_ID[selectedExp];
  const activeResults = VARIANT_ORDER.map((v) => latestByKey[`${selectedExp}:${v}`] ?? null);
  const focusedResult =
    latestByKey[`${selectedExp}:${focusedVariant}`] ??
    activeResults.find((r) => r !== null) ??
    null;

  return {
    canExecuteLab,
    selectedExp,
    setSelectedExp,
    focusedVariant,
    setFocusedVariant,
    historyFilter,
    setHistoryFilter,
    runningKey,
    activeMeta,
    activeResults,
    focusedResult,
    historyItems,
    historyHasNext,
    historyCursorSeq,
    historyTotalCount,
    loadingHistory,
    sentinelRef,
    loadNextPage: () => loadHistoryPage(historyCursorSeq, false, historyFilter),
    runExperiment,
  };
}
