// ---
// title: frontend/src/features/concurrency-lab/hooks/use-concurrency-lab-history.ts
// description: '동시성 4축 실험 이력의 키셋 커서 무한 스크롤·세대 가드·IntersectionObserver 상태를 관리하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] useConcurrencyLab(214줄)에서 HTTP 키셋 페이지네이션과 무한 스크롤 관찰자 로직을 분리해
//   실행 제어 훅과 이력 페이지네이션 훅의 단일 책임을 명확히 나눈다.
// [동작] 필터·사용자 변경 시 첫 페이지를 로드하고, 센티넬 요소 교차 시 다음 커서 페이지를 병합한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 페이지 크기는 3건으로 고정되며 중복 실행 시 세대 카운터로 이전 응답을 폐기한다.

"use client";

import { type RefObject, useCallback, useEffect, useRef, useState } from "react";
import {
  apiClient,
  type ConcurrencyLabExperimentId,
  type ConcurrencyLabRunRecordView,
} from "@/api/client";
import { mergeHistoryPageItems } from "@/features/concurrency-lab/model/concurrency-lab-helpers";
import { toErrorMessage } from "@/lib/errors";

const HISTORY_PAGE_SIZE = 3;

function shouldSkipHistoryFetch(
  accessToken: string | null,
  replace: boolean,
  isAlreadyLoading: boolean
): boolean {
  return !accessToken || (!replace && isAlreadyLoading);
}

interface UseConcurrencyLabHistoryOptions {
  readonly userId: string | null;
  readonly accessTokenRef: RefObject<string | null>;
  readonly onAbsorbResults: (records: readonly ConcurrencyLabRunRecordView[]) => void;
  readonly notify: (kind: "success" | "error" | "info", message: string) => void;
}

export function useConcurrencyLabHistory({
  userId,
  accessTokenRef,
  onAbsorbResults,
  notify,
}: UseConcurrencyLabHistoryOptions) {
  const [historyFilter, setHistoryFilter] = useState<ConcurrencyLabExperimentId>("ALL");
  const [historyItems, setHistoryItems] = useState<ConcurrencyLabRunRecordView[]>([]);
  const [historyHasNext, setHistoryHasNext] = useState(false);
  const [historyCursorSeq, setHistoryCursorSeq] = useState(0);
  const [historyTotalCount, setHistoryTotalCount] = useState(0);
  const [loadingHistory, setLoadingHistory] = useState(false);

  const loadingHistoryRef = useRef(false);
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const historyFilterRef = useRef<ConcurrencyLabExperimentId>(historyFilter);
  const historyGenerationRef = useRef(0);

  useEffect(() => {
    historyFilterRef.current = historyFilter;
  }, [historyFilter]);

  const loadHistoryPage = useCallback(
    async (cursorSeq: number, replace: boolean, filterExperiment: ConcurrencyLabExperimentId) => {
      const accessToken = accessTokenRef.current;
      if (shouldSkipHistoryFetch(accessToken, replace, loadingHistoryRef.current) || !accessToken) {
        return;
      }
      const currentGeneration = ++historyGenerationRef.current;
      loadingHistoryRef.current = true;
      setLoadingHistory(true);
      try {
        const page = await apiClient.listConcurrencyLabRuns(accessToken, {
          cursorSeq,
          limit: HISTORY_PAGE_SIZE,
          experimentId: filterExperiment,
        });
        if (currentGeneration !== historyGenerationRef.current) return;
        setHistoryHasNext(page.hasNext);
        setHistoryCursorSeq(page.nextCursorSeq);
        setHistoryTotalCount(page.totalCount);
        setHistoryItems((previousItems) => mergeHistoryPageItems(previousItems, page.items, replace));
        onAbsorbResults(page.items);
      } catch (error) {
        if (currentGeneration !== historyGenerationRef.current) return;
        notify("error", toErrorMessage(error, "동시성 제어 4축 실험 이력 조회에 실패했습니다."));
      } finally {
        if (currentGeneration === historyGenerationRef.current) {
          loadingHistoryRef.current = false;
          setLoadingHistory(false);
        }
      }
    },
    [accessTokenRef, notify, onAbsorbResults]
  );

  useEffect(() => {
    if (!userId) return;
    void loadHistoryPage(0, true, historyFilter);
    return () => {
      historyGenerationRef.current += 1;
      loadingHistoryRef.current = false;
    };
  }, [userId, historyFilter, loadHistoryPage]);

  useEffect(() => {
    const sentinelNode = sentinelRef.current;
    if (!sentinelNode || !historyHasNext || typeof IntersectionObserver === "undefined") {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting) && !loadingHistoryRef.current) {
          void loadHistoryPage(historyCursorSeq, false, historyFilter);
        }
      },
      { rootMargin: "120px" }
    );
    observer.observe(sentinelNode);
    return () => observer.disconnect();
  }, [historyHasNext, historyCursorSeq, historyFilter, loadHistoryPage]);

  const reloadCurrentFilter = useCallback(
    () => loadHistoryPage(0, true, historyFilterRef.current),
    [loadHistoryPage]
  );

  return {
    historyFilter,
    setHistoryFilter,
    historyItems,
    historyHasNext,
    historyCursorSeq,
    historyTotalCount,
    loadingHistory,
    sentinelRef,
    loadNextPage: () => loadHistoryPage(historyCursorSeq, false, historyFilter),
    reloadCurrentFilter,
  };
}
