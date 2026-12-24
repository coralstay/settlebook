// ---
// title: frontend/src/features/ledgers/components/ledger-t-account-row.tsx
// description: '복식부기 원장 테이블의 확장형 행과 차변(DEBIT)·대변(CREDIT) T-계정 상세 분개 패널 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] ledgers/page.tsx 내부의 중첩 JSX와 중복된 차변·대변 렌더링을 독립 컴포넌트로 분리해
//   사람이 T-계정 대차평형(DEBIT == CREDIT) 구조를 얕은 들여쓰기로 한눈에 읽을 수 있도록 만든다.
// [동작] 원장 요약 행을 클릭하거나 Enter/Space 키로 토글하면 하위 차변·대변 2열 T-계정 명세를 펼친다.
// [확인] src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 개별 분개 행의 인라인 수정은 불변 복식부기 원장 정책에 따라 제공하지 않는다.

"use client";

import { Fragment } from "react";
import { AlertTriangle, CheckCircle2, ChevronDown, ChevronUp } from "lucide-react";
import type { LedgerEntryView, LedgerLineView } from "@/api/types";
import { cn, formatKrw, formatKstDateTime } from "@/lib/format";

interface LedgerTAccountRowProps {
  entry: LedgerEntryView;
  isOpen: boolean;
  onToggle: (entryId: string) => void;
}

function BalanceStatusBadge({ balanced }: { readonly balanced: boolean }) {
  return (
    <span
      className={cn(
        "inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-bold",
        balanced ? "bg-emerald-50 text-emerald-700" : "bg-rose-100 text-rose-700"
      )}
    >
      {balanced ? <CheckCircle2 className="h-3 w-3" /> : <AlertTriangle className="h-3 w-3" />}
      {balanced ? "BALANCED" : "UNBALANCED"}
    </span>
  );
}

export function LedgerTAccountRow({ entry, isOpen, onToggle }: LedgerTAccountRowProps) {
  const debits = entry.lines.filter((line) => line.entrySide === "DEBIT");
  const credits = entry.lines.filter((line) => line.entrySide === "CREDIT");
  const balanced = entry.totalDebitKrw === entry.totalCreditKrw;

  return (
    <Fragment>
      <tr
        tabIndex={0}
        aria-expanded={isOpen}
        onClick={() => onToggle(entry.id)}
        onKeyDown={(event) => {
          if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            onToggle(entry.id);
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
              entry.entryType === "REVERSAL" ? "bg-rose-100 text-rose-700" : "bg-indigo-100 text-indigo-700"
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
          <BalanceStatusBadge balanced={balanced} />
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
              <LedgerSideColumn
                title="차변 (DEBIT)"
                totalKrw={entry.totalDebitKrw}
                lines={debits}
                accent="indigo"
              />
              <LedgerSideColumn
                title="대변 (CREDIT)"
                totalKrw={entry.totalCreditKrw}
                lines={credits}
                accent="emerald"
              />
            </div>
          </td>
        </tr>
      )}
    </Fragment>
  );
}

interface LedgerSideColumnProps {
  title: string;
  totalKrw: number;
  lines: LedgerLineView[];
  accent: "indigo" | "emerald";
}

function LedgerSideColumn({ title, totalKrw, lines, accent }: LedgerSideColumnProps) {
  const borderClass = accent === "indigo" ? "border-indigo-200/70" : "border-emerald-200/70";
  const labelClass = accent === "indigo" ? "text-indigo-700" : "text-emerald-700";
  const codeClass = accent === "indigo" ? "text-indigo-600" : "text-emerald-600";

  return (
    <div className={cn("rounded-xl border bg-white p-4", borderClass)}>
      <div className="flex items-center justify-between border-b border-slate-100 pb-2 mb-2.5">
        <span className={cn("text-xs font-bold", labelClass)}>{title}</span>
        <span className="text-xs font-bold tabular-nums text-slate-900">합계 {formatKrw(totalKrw)}</span>
      </div>
      <div className="space-y-2">
        {lines.map((line) => (
          <div key={line.lineNo} className="flex items-start justify-between gap-2 text-xs">
            <div>
              <span className={cn("font-mono text-[11px] mr-1.5", codeClass)}>{line.accountCode}</span>
              <span className="font-semibold text-slate-800">{line.accountName}</span>
              {line.memo && <p className="text-[11px] text-slate-400 mt-0.5">{line.memo}</p>}
            </div>
            <span className="font-semibold tabular-nums text-slate-900 shrink-0">
              {formatKrw(line.amountKrw)}
            </span>
          </div>
        ))}
      </div>
    </div>
  );
}
