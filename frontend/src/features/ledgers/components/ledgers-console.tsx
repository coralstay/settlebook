// ---
// title: frontend/src/features/ledgers/components/ledgers-console.tsx
// description: '일별 정산 집계표와 복식부기 원장 키셋 탐색 테이블을 조합하는 원장 콘솔 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] app/ledgers/page.tsx를 얇은 라우트 진입점으로 유지하고 원장 콘솔 조합 UI를 ledgers 피처에 응집시킨다.
// [동작] useLedgersConsole 훅 상태를 받아 맥락 안내·필터 바·일별 정산표·키셋 복식부기 원장 표를 렌더링한다.
// [확인] src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 계정과목별 검색 필터는 추후 확장 대상으로 남겨두며 CSV 내보내기는 서비스 상한을 따른다.

"use client";

import { ChevronLeft, ChevronRight } from "lucide-react";
import { PageContextGuide } from "@/components/common/page-context-guide";
import { SnapshotRefreshControl } from "@/components/common/snapshot-refresh-control";
import { DailySettlementsTable } from "@/features/ledgers/components/daily-settlements-table";
import { LedgerFilterBar } from "@/features/ledgers/components/ledger-filter-bar";
import { LedgerTAccountRow } from "@/features/ledgers/components/ledger-t-account-row";
import { useLedgersConsole } from "@/features/ledgers/hooks/use-ledgers-console";
import { LEDGERS_CONTEXT_GUIDE } from "@/features/ledgers/model/context-guide";

export function LedgersConsole() {
  const consoleState = useLedgersConsole();
  const ledgerItems = consoleState.page?.items ?? [];

  return (
    <div className="space-y-6">
      <PageContextGuide guide={LEDGERS_CONTEXT_GUIDE} />

      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-xs font-medium text-slate-500">
          일별 정산과 복식부기 원장은 수동 조회 시점 기준으로 표시됩니다.
        </p>
        <SnapshotRefreshControl
          lastFetchedAt={consoleState.lastFetchedAt}
          loading={consoleState.loading}
          onRefresh={consoleState.handleSearch}
          trackId="ledgers-refresh"
        />
      </div>

      <LedgerFilterBar
        from={consoleState.from}
        to={consoleState.to}
        loading={consoleState.loading}
        onFromChange={consoleState.setFrom}
        onToChange={consoleState.setTo}
        onSearch={consoleState.handleSearch}
        onExportDailyCsv={() => void consoleState.handleExportCsv("daily")}
        onExportLedgersCsv={() => void consoleState.handleExportCsv("ledgers")}
      />

      <DailySettlementsTable rows={consoleState.daily} />

      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
        <div className="flex flex-wrap items-center justify-between gap-2 mb-4">
          <div>
            <h2 className="text-sm font-bold text-slate-900">불변 복식부기 원장 · 차변/대변 T-계정 상세</h2>
            <p className="text-xs text-slate-500 mt-0.5">
              행을 클릭하면 해당 전표의 차변(DEBIT)·대변(CREDIT) 상세 분개 라인이 펼쳐집니다.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <span className="text-xs text-slate-500">페이지 {consoleState.pageNumber}</span>
            <button
              type="button"
              onClick={() => void consoleState.handlePrevPage()}
              disabled={!consoleState.canGoPrev || consoleState.loading}
              className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-40 cursor-pointer"
            >
              <ChevronLeft className="h-3.5 w-3.5" />
              이전
            </button>
            <button
              type="button"
              onClick={() => void consoleState.handleNextPage()}
              disabled={!consoleState.canGoNext || consoleState.loading}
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
              {ledgerItems.length === 0 ? (
                <tr>
                  <td colSpan={8} className="py-10 text-center text-slate-400">
                    조회된 복식부기 원장이 없습니다.
                  </td>
                </tr>
              ) : (
                ledgerItems.map((entry) => (
                  <LedgerTAccountRow
                    key={entry.id}
                    entry={entry}
                    isOpen={consoleState.expandedId === entry.id}
                    onToggle={consoleState.toggleExpandedRow}
                  />
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
