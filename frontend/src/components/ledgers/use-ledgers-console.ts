// ---
// title: frontend/src/components/ledgers/use-ledgers-console.ts
// description: '일일 정산 집계·복식부기 원장 키셋 커서 탐색 및 CSV 내보내기 상태를 관리하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] ledgers/page.tsx에 중복돼 있던 초기 로딩 useEffect와 수동 조회 fetchAll을 단일 로더로 통합하고,
//   커서 스택·CSV 내보내기 로직을 분리해 페이지의 순환 복잡도를 낮춘다.
// [동작] 기간 필터(from~to)와 키셋 커서(date, id)로 일별 정산과 원장 페이지를 AbortController 보호 아래 조회한다.
// [확인] src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 백엔드 15건 단위 키셋 페이지네이션과 CSV 상한(500일별/2,000전표)을 따른다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { apiClient, type DailySettlementView, type KeysetLedgerPage } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { triggerCsvDownload } from "@/lib/csv-download";
import { toErrorMessage } from "@/lib/errors";
import { monthStartKstIso, todayKstIso } from "@/lib/format";
import { useStableAccessToken } from "@/lib/use-stable-access-token";

interface CursorPoint {
  readonly date: string | null;
  readonly id: string | null;
}

const ROOT_CURSOR: CursorPoint = { date: null, id: null };

function isInvertedDateRange(from: string, to: string): boolean {
  return Boolean(from && to && from > to);
}

interface FetchLedgerSnapshotOptions {
  readonly accessToken: string;
  readonly from: string;
  readonly to: string;
  readonly cursor: CursorPoint;
  readonly includeDaily: boolean;
  readonly signal: AbortSignal;
}

async function fetchLedgerSnapshot({
  accessToken,
  from,
  to,
  cursor,
  includeDaily,
  signal,
}: FetchLedgerSnapshotOptions): Promise<{
  dailyRows: DailySettlementView[] | null;
  ledgerPage: KeysetLedgerPage;
}> {
  const ledgerQuery = { from, to, cursorDate: cursor.date, cursorId: cursor.id, limit: 15 };
  if (includeDaily) {
    const [dailyRows, ledgerPage] = await Promise.all([
      apiClient.listDailySettlements(accessToken, from, to, signal),
      apiClient.listLedgersKeyset(accessToken, ledgerQuery, signal),
    ]);
    return { dailyRows, ledgerPage };
  }
  const ledgerPage = await apiClient.listLedgersKeyset(accessToken, ledgerQuery, signal);
  return { dailyRows: null, ledgerPage };
}

async function downloadLedgerReportCsv(
  accessToken: string,
  kind: "daily" | "ledgers",
  from: string,
  to: string
): Promise<string> {
  const csvText =
    kind === "daily"
      ? await apiClient.downloadDailySettlementsCsv(accessToken, from, to)
      : await apiClient.downloadLedgersCsv(accessToken, from, to);
  const prefix = kind === "daily" ? "daily-settlements" : "ledgers";
  const filename = `${prefix}_${from || "all"}_${to || "all"}.csv`;
  triggerCsvDownload(filename, csvText);
  return filename;
}

export function useLedgersConsole() {
  const { session, notify } = useAuth();
  const [from, setFrom] = useState(monthStartKstIso());
  const [to, setTo] = useState(todayKstIso());
  const [loading, setLoading] = useState(false);

  const [daily, setDaily] = useState<DailySettlementView[]>([]);
  const [page, setPage] = useState<KeysetLedgerPage | null>(null);
  const [cursorStack, setCursorStack] = useState<CursorPoint[]>([ROOT_CURSOR]);
  const [expandedId, setExpandedId] = useState<string | null>(null);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const abortRef = useRef<AbortController | null>(null);
  const userId = session?.userId ?? null;

  const fetchAll = useCallback(
    async (cursor: CursorPoint, includeDaily: boolean): Promise<boolean> => {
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
        if (snapshot.dailyRows !== null) {
          setDaily(snapshot.dailyRows);
        }
        setPage(snapshot.ledgerPage);
        return true;
      } catch (error) {
        if (controller.signal.aborted) return false;
        notify("error", toErrorMessage(error, "원장 조회에 실패했습니다."));
        return false;
      } finally {
        if (abortRef.current === controller) {
          setLoading(false);
        }
      }
    },
    [accessTokenRef, from, to, notify]
  );

  // Trigger initial & date-range fetch on userId/date change only (not on background 13.5-min token refresh)
  useEffect(() => {
    const accessToken = accessTokenRef.current;
    if (!userId || !accessToken || isInvertedDateRange(from, to)) return;
    let cancelled = false;
    const controller = new AbortController();
    abortRef.current?.abort();
    abortRef.current = controller;

    void fetchLedgerSnapshot({
      accessToken,
      from,
      to,
      cursor: ROOT_CURSOR,
      includeDaily: true,
      signal: controller.signal,
    })
      .then((snapshot) => {
        if (cancelled) return;
        if (snapshot.dailyRows !== null) setDaily(snapshot.dailyRows);
        setPage(snapshot.ledgerPage);
        setCursorStack([ROOT_CURSOR]);
        setExpandedId(null);
      })
      .catch((error: unknown) => {
        if (cancelled || controller.signal.aborted) return;
        notify("error", toErrorMessage(error, "원장 조회에 실패했습니다."));
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [accessTokenRef, userId, from, to, notify]);

  const handleSearch = useCallback(() => {
    if (isInvertedDateRange(from, to)) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    setExpandedId(null);
    setCursorStack([ROOT_CURSOR]);
    void fetchAll(ROOT_CURSOR, true);
  }, [fetchAll, from, notify, to]);

  const handleNextPage = useCallback(async () => {
    if (!page?.hasNext || !page.nextCursorDate || !page.nextCursorId) return;
    const nextCursor: CursorPoint = { date: page.nextCursorDate, id: page.nextCursorId };
    const loaded = await fetchAll(nextCursor, false);
    if (loaded) {
      setCursorStack((prev) => [...prev, nextCursor]);
      setExpandedId(null);
    }
  }, [fetchAll, page]);

  const handlePrevPage = useCallback(async () => {
    if (cursorStack.length <= 1) return;
    const trimmed = cursorStack.slice(0, -1);
    const previousCursor = trimmed.at(-1);
    if (!previousCursor) return;
    const loaded = await fetchAll(previousCursor, false);
    if (loaded) {
      setCursorStack(trimmed);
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
