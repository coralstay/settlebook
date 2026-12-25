// ---
// title: frontend/src/features/overview/components/recent-ledgers-table.tsx
// description: '대시보드 하단 최근 불변 복식부기 원장 요약 표 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 최근 복식부기 원장 표를 독립 컴포넌트로 분리해 대시보드 페이지를 간결하게 유지한다.
// [동작] 최근 기입된 원장 항목의 영업일·분개 유형·적용 규칙 버전·차변·대변·적요를 표로 렌더링한다.
// [확인] npm run build(Next.js 프로덕션 빌드)로 검증한다. Vitest 회귀 테스트 src/features/overview/components/overview-components.test.tsx도 실행한다.
// [한계] 개별 분개선 펼치기는 전체 원장 페이지(/ledgers)에서 제공한다.

"use client";

import Link from "next/link";
import { ArrowRight, BookOpen } from "lucide-react";
import type { LedgerEntryView } from "@/api/client";
import { cn, formatKrw } from "@/lib/format";

export function RecentLedgersTable({ ledgers }: { ledgers: LedgerEntryView[] }) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
      <div className="flex items-center justify-between mb-4">
        <div className="flex items-center gap-2">
          <BookOpen className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">최근 기입된 불변 복식부기 원장</h2>
        </div>
        <Link
          href="/ledgers"
          className="inline-flex items-center gap-1 text-xs font-semibold text-indigo-600 hover:text-indigo-700"
        >
          전체 원장 · T-계정 보기
          <ArrowRight className="h-3.5 w-3.5" />
        </Link>
      </div>

      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500 uppercase">
              <th className="py-2.5 pr-4">영업일</th>
              <th className="py-2.5 pr-4">유형</th>
              <th className="py-2.5 pr-4">적용 규칙</th>
              <th className="py-2.5 pr-4 text-right">차변 합계</th>
              <th className="py-2.5 pr-4 text-right">대변 합계</th>
              <th className="py-2.5">적요</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-xs">
            {ledgers.length === 0 ? (
              <tr>
                <td colSpan={6} className="py-8 text-center text-slate-400">
                  기입된 원장이 없습니다.
                </td>
              </tr>
            ) : (
              ledgers.map((entry) => (
                <tr key={entry.id} className="hover:bg-slate-50/80">
                  <td className="py-3 pr-4 font-mono text-slate-600">{entry.businessDate}</td>
                  <td className="py-3 pr-4">
                    <span
                      className={cn(
                        "inline-flex rounded-full px-2 py-0.5 text-[10px] font-bold",
                        entry.entryType === "REVERSAL"
                          ? "bg-rose-100 text-rose-700"
                          : "bg-indigo-100 text-indigo-700"
                      )}
                    >
                      {entry.entryType}
                    </span>
                  </td>
                  <td className="py-3 pr-4 font-mono text-slate-600">v{entry.ruleVersion}</td>
                  <td className="py-3 pr-4 text-right font-semibold tabular-nums text-slate-900">
                    {formatKrw(entry.totalDebitKrw)}
                  </td>
                  <td className="py-3 pr-4 text-right font-semibold tabular-nums text-slate-900">
                    {formatKrw(entry.totalCreditKrw)}
                  </td>
                  <td className="py-3 text-slate-600 truncate max-w-md">{entry.description}</td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </section>
  );
}
