// ---
// title: frontend/src/features/ledgers/components/ledger-filter-bar.tsx
// description: '원장·일별 정산 기간 필터와 일별 정산/복식부기 원장 CSV 내보내기 도구 막대 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ledgers/page.tsx에서 기간 검색과 CSV 다운로드 액션 막대를 분리해 페이지 본문을 얕게 유지한다.
// [동작] 시작·종료 영업일 입력과 기간 조회·일별 정산 CSV·복식부기 원장 CSV 콜백을 제공한다.
// [확인] src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 점포별 필터는 백엔드 확장 범위로 남겨둔다.

"use client";

import { Download, Search } from "lucide-react";

interface LedgerFilterBarProps {
  readonly from: string;
  readonly to: string;
  readonly loading: boolean;
  readonly onFromChange: (nextFrom: string) => void;
  readonly onToChange: (nextTo: string) => void;
  readonly onSearch: () => void;
  readonly onExportDailyCsv: () => void;
  readonly onExportLedgersCsv: () => void;
}

export function LedgerFilterBar({
  from,
  to,
  loading,
  onFromChange,
  onToChange,
  onSearch,
  onExportDailyCsv,
  onExportLedgersCsv,
}: LedgerFilterBarProps) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs flex flex-wrap items-end gap-3">
      <div>
        <label htmlFor="ledger-from" className="block text-[11px] font-semibold text-slate-500 mb-1">
          시작 영업일
        </label>
        <input
          id="ledger-from"
          type="date"
          value={from}
          onChange={(event) => onFromChange(event.target.value)}
          className="rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
        />
      </div>
      <div>
        <label htmlFor="ledger-to" className="block text-[11px] font-semibold text-slate-500 mb-1">
          종료 영업일
        </label>
        <input
          id="ledger-to"
          type="date"
          value={to}
          onChange={(event) => onToChange(event.target.value)}
          className="rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
        />
      </div>
      <button
        type="button"
        onClick={onSearch}
        disabled={loading}
        className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 transition cursor-pointer"
      >
        <Search className="h-3.5 w-3.5" />
        기간 조회
      </button>
      <button
        type="button"
        onClick={onExportDailyCsv}
        disabled={loading}
        className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-60 transition cursor-pointer"
      >
        <Download className="h-3.5 w-3.5 text-indigo-600" />
        일별 정산 CSV
      </button>
      <button
        type="button"
        onClick={onExportLedgersCsv}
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
  );
}
