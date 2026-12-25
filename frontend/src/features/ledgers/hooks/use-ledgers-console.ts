// ---
// title: frontend/src/features/ledgers/hooks/use-ledgers-console.ts
// description: '일일 정산 집계·복식부기 원장 키셋 커서 탐색 및 CSV 내보내기 상태를 관리하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 초기 로딩과 수동/커서 조회를 단일 executeFetch 로더로 통합하고 공용 isInvertedDateRange를 재사용해
//   중복 로직과 훅 크기를 줄인다.
// [동작] 기간 필터(from~to)와 키셋 커서(date, id)로 일별 정산과 원장 페이지를 AbortController 보호 아래 조회한다.
// [확인] src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 백엔드 15건 단위 키셋 페이지네이션과 CSV 상한(500일별/2,000전표)을 따른다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import type { DailySettlementView, KeysetLedgerPage } from "@/api/types";
import { useAuth } from "@/features/auth";
import {
  type CursorPoint,
  downloadLedgerReportCsv,
  fetchLedgerSnapshot,
  ROOT_CURSOR,
} from "@/features/ledgers/model/ledger-export-helpers";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";
import { toErrorMessage } from "@/lib/errors";
import { isInvertedDateRange, monthStartKstIso, todayKstIso } from "@/lib/format";

export function useLedgersConsole() {
  const { session, notify } = useAuth();
  const [from, setFrom] = useState(monthStartKstIso());
  const [to, setTo] = useState(todayKstIso());
  const [loading, setLoading] = useState(false);

  const [daily, setDaily] = useState<DailySettlementView[]>([]);
  const [page, setPage] = useState<KeysetLedgerPage | null>(null);
  const [cursorStack, setCursorStack] = useState<CursorPoint[]>([ROOT_CURSOR]);
  const [expandedId, setExpandedId] = useState<string | null>(null);
  const [lastFetchedAt, setLastFetchedAt] = useState<string | null>(null);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const abortRef = useRef<AbortController | null>(null);
  const userId = session?.userId ?? null;

  const applySnapshot = useCallback(
    (
      snapshot: { dailyRows: DailySettlementView[] | null; ledgerPage: KeysetLedgerPage },
      resetCursorState: boolean
    ) => {
      if (snapshot.dailyRows !== null) setDaily(snapshot.dailyRows);
      setPage(snapshot.ledgerPage);
      setLastFetchedAt(new Date().toISOString());
      if (resetCursorState) {
        setCursorStack([ROOT_CURSOR]);
        setExpandedId(null);
      }
    },
    []
  );

  const fetchAll = useCallback(
    async (cursor: CursorPoint, includeDaily: boolean, resetCursorState: boolean): Promise<boolean> => {
      const accessToken = accessTokenRef.current;
      if (!accessToken) return false;
      abortRef.current?.abort();
      const controller = new AbortController();
      abortRef.current = controller;
      setLoading(true);
      try {
        const snapshot = await fetchLedgerSnapshot({
          accessToken,
          from,
          to,
          cursor,
          includeDaily,
          signal: controller.signal,
        });
        if (controller.signal.aborted) return false;
        applySnapshot(snapshot, resetCursorState);
        return true;
      } catch (error) {
        if (!controller.signal.aborted) {
          notify("error", toErrorMessage(error, "원장 조회에 실패했습니다."));
        }
        return false;
      } finally {
        if (abortRef.current === controller) setLoading(false);
      }
    },
    [accessTokenRef, applySnapshot, from, to, notify]
  );

  useEffect(() => {
    if (!userId || !accessTokenRef.current || isInvertedDateRange(from, to)) return;
    void fetchAll(ROOT_CURSOR, true, true);
    return () => {
      abortRef.current?.abort();
    };
  }, [accessTokenRef, userId, from, to, fetchAll]);

  const handleSearch = useCallback(() => {
    if (isInvertedDateRange(from, to)) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    void fetchAll(ROOT_CURSOR, true, true);
  }, [fetchAll, from, notify, to]);

  const handleNextPage = useCallback(async () => {
    if (!page?.hasNext || !page.nextCursorDate || !page.nextCursorId) return;
    const nextCursor: CursorPoint = { date: page.nextCursorDate, id: page.nextCursorId };
    if (await fetchAll(nextCursor, false, false)) {
      setCursorStack((previousStack) => [...previousStack, nextCursor]);
      setExpandedId(null);
    }
  }, [fetchAll, page]);

  const handlePrevPage = useCallback(async () => {
    if (cursorStack.length <= 1) return;
    const trimmedStack = cursorStack.slice(0, -1);
    const previousCursor = trimmedStack.at(-1);
    if (!previousCursor) return;
    if (await fetchAll(previousCursor, false, false)) {
      setCursorStack(trimmedStack);
      setExpandedId(null);
    }
  }, [cursorStack, fetchAll]);

  const handleExportCsv = useCallback(
    async (kind: "daily" | "ledgers") => {
      const accessToken = accessTokenRef.current;
      if (!accessToken) return;
      if (isInvertedDateRange(from, to)) {
        notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
        return;
      }
      try {
        const filename = await downloadLedgerReportCsv(accessToken, kind, from, to);
        notify("success", `${filename} 다운로드를 시작했습니다.`);
      } catch (error) {
        notify("error", toErrorMessage(error, "CSV 내보내기에 실패했습니다."));
      }
    },
    [accessTokenRef, from, notify, to]
  );

  const toggleExpandedRow = useCallback((entryId: string) => {
    setExpandedId((previousId) => (previousId === entryId ? null : entryId));
  }, []);

  return {
    from,
    setFrom,
    to,
    setTo,
    loading,
    lastFetchedAt,
    daily,
    page,
    pageNumber: cursorStack.length,
    canGoPrev: cursorStack.length > 1,
    canGoNext: Boolean(page?.hasNext),
    expandedId,
    toggleExpandedRow,
    handleSearch,
    handleNextPage,
    handlePrevPage,
    handleExportCsv,
  };
}
