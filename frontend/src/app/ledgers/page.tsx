// ---
// title: frontend/src/app/ledgers/page.tsx
// description: '점포별 일일 정산 집계와 클릭 확장형 차변·대변 T-계정 복식부기 원장 키셋 탐색 페이지'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] 재무 담당자가 기간별 점포 정산 내역과 개별 복식부기 원장의 차변·대변 분개 균형(DEBIT == CREDIT)을
//   OFFSET 성능 저하 없는 키셋 커서 탐색으로 감사하고, Excel 호환 CSV 파일로 즉시 내보낼 수 있어야 한다.
// [동작] 기간 필터로 /api/v1/reports/daily-settlements와 /api/v1/reports/ledgers를 조회하고,
//   원장 행 클릭 시 T-계정 명세를 펼치며 일별 정산·복식부기 원장 CSV 내보내기 다운로드를 제공한다.
// [확인] npm run build, src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 계정과목별 검색 필터는 추후 확장 대상으로 남겨두었으며 CSV 내보내기는 서비스 상한(500일별/2,000전표)을 따른다.

"use client";

import { Fragment, useCallback, useEffect, useRef, useState } from "react";
import {
  AlertTriangle,
  CheckCircle2,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ChevronUp,
  Download,
  Search,
} from "lucide-react";
import { apiClient, DailySettlementView, KeysetLedgerPage } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { PageContextGuide } from "@/components/page-context-guide";
import { LEDGERS_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { triggerCsvDownload } from "@/lib/csv-download";
import { cn, formatKrw, formatKstDateTime, monthStartKstIso, todayKstIso } from "@/lib/format";

interface CursorPoint {
  date: string | null;
  id: string | null;
}

export default function LedgersPage() {
  const { session, notify } = useAuth();
  const [from, setFrom] = useState(monthStartKstIso());
  const [to, setTo] = useState(todayKstIso());
  const [loading, setLoading] = useState(false);

  const [daily, setDaily] = useState<DailySettlementView[]>([]);
  const [page, setPage] = useState<KeysetLedgerPage | null>(null);
  const [cursorStack, setCursorStack] = useState<CursorPoint[]>([{ date: null, id: null }]);
  const [expandedId, setExpandedId] = useState<string | null>(null);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const abortRef = useRef<AbortController | null>(null);
  const userId = session?.userId ?? null;

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  const fetchAll = useCallback(
    async (cursor: CursorPoint, resetDaily: boolean): Promise<boolean> => {
      const token = accessTokenRef.current;
      if (!token) return false;
      abortRef.current?.abort();
      const controller = new AbortController();
      abortRef.current = controller;
      setLoading(true);
      try {
        if (resetDaily) {
          const [d, l] = await Promise.all([
            apiClient.listDailySettlements(token, from, to, controller.signal),
            apiClient.listLedgersKeyset(token, from, to, cursor.date, cursor.id, 15, controller.signal),
          ]);
          setDaily(d);
          setPage(l);
        } else {
          const l = await apiClient.listLedgersKeyset(token, from, to, cursor.date, cursor.id, 15, controller.signal);
          setPage(l);
        }
        return true;
      } catch (err) {
        if (controller.signal.aborted) {
          return false;
        }
        notify("error", err instanceof Error ? err.message : "원장 조회에 실패했습니다.");
        return false;
      } finally {
        if (abortRef.current === controller) {
          setLoading(false);
        }
      }
    },
    [from, to, notify]
  );

  // Trigger initial & date-range fetch on userId/date change only (not on background 13.5-min token refresh)
  useEffect(() => {
    if (!userId) return;
    if (from && to && from > to) return;
    let cancelled = false;
    const token = accessTokenRef.current;
    if (!token) return;
    const controller = new AbortController();
    abortRef.current?.abort();
    abortRef.current = controller;

    void Promise.all([
      apiClient.listDailySettlements(token, from, to, controller.signal),
      apiClient.listLedgersKeyset(token, from, to, null, null, 15, controller.signal),
    ])
      .then(([d, l]) => {
        if (cancelled) return;
        setDaily(d);
        setPage(l);
        setCursorStack([{ date: null, id: null }]);
        setExpandedId(null);
      })
      .catch((err: unknown) => {
        if (cancelled || controller.signal.aborted) return;
        notify("error", err instanceof Error ? err.message : "원장 조회에 실패했습니다.");
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [userId, from, to, notify]);

  function handleSearch() {
    if (from && to && from > to) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    setExpandedId(null);
    setCursorStack([{ date: null, id: null }]);
    void fetchAll({ date: null, id: null }, true);
  }

  async function handleNextPage() {
    if (!page?.hasNext || !page.nextCursorDate || !page.nextCursorId) return;
    const nextCursor: CursorPoint = { date: page.nextCursorDate, id: page.nextCursorId };
    const ok = await fetchAll(nextCursor, false);
    if (ok) {
      setCursorStack((prev) => [...prev, nextCursor]);
      setExpandedId(null);
    }
  }

  async function handlePrevPage() {
    if (cursorStack.length <= 1) return;
    const trimmed = cursorStack.slice(0, -1);
    const prevCursor = trimmed.at(-1);
    if (!prevCursor) return;
    const ok = await fetchAll(prevCursor, false);
    if (ok) {
      setCursorStack(trimmed);
      setExpandedId(null);
    }
  }

  async function handleExportCsv(kind: "daily" | "ledgers") {
    const token = accessTokenRef.current;
    if (!token) return;
    if (from && to && from > to) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    try {
      const csvText =
        kind === "daily"
          ? await apiClient.downloadDailySettlementsCsv(token, from, to)
          : await apiClient.downloadLedgersCsv(token, from, to);
      const filename =
        kind === "daily"
          ? `daily-settlements_${from || "all"}_${to || "all"}.csv`
          : `ledgers_${from || "all"}_${to || "all"}.csv`;
      triggerCsvDownload(filename, csvText);
      notify("success", `${filename} 다운로드를 시작했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "CSV 내보내기에 실패했습니다.");
    }
  }

  return (
    <div className="space-y-6">
      <PageContextGuide guide={LEDGERS_CONTEXT_GUIDE} />

      {/* Filter Bar */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs flex flex-wrap items-end gap-3">
        <div>
          <label htmlFor="ledger-from" className="block text-[11px] font-semibold text-slate-500 mb-1">시작 영업일</label>
          <input
            id="ledger-from"
            type="date"
            value={from}
            onChange={(e) => setFrom(e.target.value)}
            className="rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
          />
        </div>
        <div>
          <label htmlFor="ledger-to" className="block text-[11px] font-semibold text-slate-500 mb-1">종료 영업일</label>
          <input
            id="ledger-to"
            type="date"
            value={to}
            onChange={(e) => setTo(e.target.value)}
            className="rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
          />
        </div>
        <button
          type="button"
          onClick={handleSearch}
          disabled={loading}
          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 transition cursor-pointer"
        >
          <Search className="h-3.5 w-3.5" />
          기간 조회
        </button>
        <button
          type="button"
          onClick={() => void handleExportCsv("daily")}
          disabled={loading}
          className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-60 transition cursor-pointer"
        >
          <Download className="h-3.5 w-3.5 text-indigo-600" />
          일별 정산 CSV
        </button>
        <button
          type="button"
          onClick={() => void handleExportCsv("ledgers")}
          disabled={loading}
          className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-60 transition cursor-pointer"
        >
          <Download className="h-3.5 w-3.5 text-emerald-600" />
          복식부기 원장 CSV
        </button>
        <p className="ml-auto text-[11px] text-slate-500">
          PostgreSQL 18 월별 RANGE 파티션 프루닝 + 복합 키셋 커서 탐색 (N+1 쿼리 0건)
        </p>
      </section>

      {/* Daily Store Settlements */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
        <div className="flex items-center justify-between mb-4">
          <div>
            <h2 className="text-sm font-bold text-slate-900">점포별 · 플랫폼별 일일 정산 집계</h2>
            <p className="text-xs text-slate-500 mt-0.5">
              당일 주문 완료 및 취소 역분개가 실시간 합산된 점포 단위 정산표
            </p>
          </div>
          <span className="text-xs font-semibold text-slate-500">{daily.length}건</span>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2.5 pr-3">영업일</th>
                <th className="py-2.5 pr-3">점포</th>
                <th className="py-2.5 pr-3">플랫폼</th>
                <th className="py-2.5 pr-3 text-right">주문/취소</th>
                <th className="py-2.5 pr-3 text-right">총매출</th>
                <th className="py-2.5 pr-3 text-right">중개수수료</th>
                <th className="py-2.5 pr-3 text-right">로열티</th>
                <th className="py-2.5 pr-3 text-right">본사/점포쿠폰</th>
                <th className="py-2.5 pr-3 text-right">부가세</th>
                <th className="py-2.5 text-right">순정산액</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-xs">
              {daily.length === 0 ? (
                <tr>
                  <td colSpan={10} className="py-8 text-center text-slate-400">
                    선택한 기간의 일별 정산 집계가 없습니다.
                  </td>
                </tr>
              ) : (
                daily.map((s) => (
                  <tr key={s.id} className="hover:bg-slate-50/70">
                    <td className="py-3 pr-3 font-mono text-slate-600">{s.businessDate}</td>
                    <td className="py-3 pr-3 font-semibold text-slate-800">{s.storeName}</td>
                    <td className="py-3 pr-3">
                      <span
                        className={cn(
                          "inline-flex rounded-md px-2 py-0.5 text-[10px] font-bold",
                          s.platformCode === "BAEMIN_SIM"
                            ? "bg-indigo-50 text-indigo-700"
                            : "bg-emerald-50 text-emerald-700"
                        )}
                      >
                        {s.platformCode}
                      </span>
                    </td>
                    <td className="py-3 pr-3 text-right tabular-nums text-slate-600">
                      {s.orderCount} / {s.cancelledCount}
                    </td>
                    <td className="py-3 pr-3 text-right tabular-nums font-medium">{formatKrw(s.grossSalesKrw)}</td>
                    <td className="py-3 pr-3 text-right tabular-nums text-slate-600">{formatKrw(s.platformFeeKrw)}</td>
                    <td className="py-3 pr-3 text-right tabular-nums text-slate-600">{formatKrw(s.royaltyFeeKrw)}</td>
                    <td className="py-3 pr-3 text-right tabular-nums text-slate-600">
                      {formatKrw(s.couponHqKrw + s.couponStoreKrw)}
                    </td>
                    <td className="py-3 pr-3 text-right tabular-nums text-slate-600">{formatKrw(s.vatAmountKrw)}</td>
                    <td className="py-3 text-right tabular-nums font-bold text-emerald-700">
                      {formatKrw(s.netSettlementKrw)}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>

      {/* Expandable Double-Entry T-Account Ledgers */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
        <div className="flex flex-wrap items-center justify-between gap-2 mb-4">
          <div>
            <h2 className="text-sm font-bold text-slate-900">불변 복식부기 원장 · 차변/대변 T-계정 상세</h2>
            <p className="text-xs text-slate-500 mt-0.5">
              행을 클릭하면 해당 전표의 차변(DEBIT)·대변(CREDIT) 상세 분개 라인이 펼쳐집니다.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <span className="text-xs text-slate-500">페이지 {cursorStack.length}</span>
            <button
              type="button"
              onClick={() => void handlePrevPage()}
              disabled={cursorStack.length <= 1 || loading}
              className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-40 cursor-pointer"
            >
              <ChevronLeft className="h-3.5 w-3.5" />
              이전
            </button>
            <button
              type="button"
              onClick={() => void handleNextPage()}
              disabled={!page?.hasNext || loading}
              className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-40 cursor-pointer"
            >
              다음 커서
              <ChevronRight className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2.5 w-8" />
                <th className="py-2.5 pr-3">영업일</th>
                <th className="py-2.5 pr-3">분개 유형</th>
                <th className="py-2.5 pr-3">규칙</th>
                <th className="py-2.5 pr-3 text-right">차변 합계</th>
                <th className="py-2.5 pr-3 text-right">대변 합계</th>
                <th className="py-2.5 pr-3">균형</th>
                <th className="py-2.5">적요 · 기입 시각</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-xs">
              {!page || page.items.length === 0 ? (
                <tr>
                  <td colSpan={8} className="py-10 text-center text-slate-400">
                    조회된 복식부기 원장이 없습니다.
                  </td>
                </tr>
              ) : (
                page.items.map((entry) => {
                  const isOpen = expandedId === entry.id;
                  const debits = entry.lines.filter((l) => l.entrySide === "DEBIT");
                  const credits = entry.lines.filter((l) => l.entrySide === "CREDIT");
                  const balanced = entry.totalDebitKrw === entry.totalCreditKrw;

                  return (
                    <Fragment key={entry.id}>
                      <tr
                        tabIndex={0}
                        aria-expanded={isOpen}
                        onClick={() => setExpandedId(isOpen ? null : entry.id)}
                        onKeyDown={(e) => {
                          if (e.key === "Enter" || e.key === " ") {
                            e.preventDefault();
                            setExpandedId(isOpen ? null : entry.id);
                          }
                        }}
                        className={cn(
                          "cursor-pointer transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500",
                          isOpen ? "bg-indigo-50/50" : "hover:bg-slate-50/80"
                        )}
                      >
                        <td className="py-3 pl-2 text-slate-400">
                          {isOpen ? <ChevronUp className="h-4 w-4" /> : <ChevronDown className="h-4 w-4" />}
                        </td>
                        <td className="py-3 pr-3 font-mono text-slate-600">{entry.businessDate}</td>
                        <td className="py-3 pr-3">
                          <span
                            className={cn(
                              "inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                              entry.entryType === "REVERSAL"
                                ? "bg-rose-100 text-rose-700"
                                : "bg-indigo-100 text-indigo-700"
                            )}
                          >
                            {entry.entryType}
                          </span>
                        </td>
                        <td className="py-3 pr-3 font-mono text-slate-600">v{entry.ruleVersion}</td>
                        <td className="py-3 pr-3 text-right tabular-nums font-semibold text-slate-900">
                          {formatKrw(entry.totalDebitKrw)}
                        </td>
                        <td className="py-3 pr-3 text-right tabular-nums font-semibold text-slate-900">
                          {formatKrw(entry.totalCreditKrw)}
                        </td>
                        <td className="py-3 pr-3">
                          <span
                            className={cn(
                              "inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-bold",
                              balanced ? "bg-emerald-50 text-emerald-700" : "bg-rose-100 text-rose-700"
                            )}
                          >
                            {balanced ? <CheckCircle2 className="h-3 w-3" /> : <AlertTriangle className="h-3 w-3" />}
                            {balanced ? "BALANCED" : "UNBALANCED"}
                          </span>
                        </td>
                        <td className="py-3">
                          <p className="text-slate-800 font-medium">{entry.description}</p>
                          <p className="text-[11px] text-slate-400 font-mono">
                            {formatKstDateTime(entry.postedAt)} · {entry.lines.length} lines
                          </p>
                        </td>
                      </tr>

                      {isOpen && (
                        <tr className="bg-slate-50/90">
                          <td colSpan={8} className="p-4">
                            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                              {/* DEBIT column */}
                              <div className="rounded-xl border border-indigo-200/70 bg-white p-4">
                                <div className="flex items-center justify-between border-b border-slate-100 pb-2 mb-2.5">
                                  <span className="text-xs font-bold text-indigo-700">차변 (DEBIT)</span>
                                  <span className="text-xs font-bold tabular-nums text-slate-900">
                                    합계 {formatKrw(entry.totalDebitKrw)}
                                  </span>
                                </div>
                                <div className="space-y-2">
                                  {debits.map((line) => (
                                    <div
                                      key={line.lineNo}
                                      className="flex items-start justify-between gap-2 text-xs"
                                    >
                                      <div>
                                        <span className="font-mono text-[11px] text-indigo-600 mr-1.5">
                                          {line.accountCode}
                                        </span>
                                        <span className="font-semibold text-slate-800">{line.accountName}</span>
                                        {line.memo && (
                                          <p className="text-[11px] text-slate-400 mt-0.5">{line.memo}</p>
                                        )}
                                      </div>
                                      <span className="font-semibold tabular-nums text-slate-900 shrink-0">
                                        {formatKrw(line.amountKrw)}
                                      </span>
                                    </div>
                                  ))}
                                </div>
                              </div>

                              {/* CREDIT column */}
                              <div className="rounded-xl border border-emerald-200/70 bg-white p-4">
                                <div className="flex items-center justify-between border-b border-slate-100 pb-2 mb-2.5">
                                  <span className="text-xs font-bold text-emerald-700">대변 (CREDIT)</span>
                                  <span className="text-xs font-bold tabular-nums text-slate-900">
                                    합계 {formatKrw(entry.totalCreditKrw)}
                                  </span>
                                </div>
                                <div className="space-y-2">
                                  {credits.map((line) => (
                                    <div
                                      key={line.lineNo}
                                      className="flex items-start justify-between gap-2 text-xs"
                                    >
                                      <div>
                                        <span className="font-mono text-[11px] text-emerald-600 mr-1.5">
                                          {line.accountCode}
                                        </span>
                                        <span className="font-semibold text-slate-800">{line.accountName}</span>
                                        {line.memo && (
                                          <p className="text-[11px] text-slate-400 mt-0.5">{line.memo}</p>
                                        )}
                                      </div>
                                      <span className="font-semibold tabular-nums text-slate-900 shrink-0">
                                        {formatKrw(line.amountKrw)}
                                      </span>
                                    </div>
                                  ))}
                                </div>
                              </div>
                            </div>
                          </td>
                        </tr>
                      )}
                    </Fragment>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
