// ---
// title: frontend/src/features/admin/components/immutable-audit-log-table.tsx
// description: 'V10 행 수준 보안(RLS) 불변 보안 감사 로그 필터 및 이력 테이블 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ComplianceAuditTab에서 감사 분류 필터와 결과 배지 매핑을 분리해 컴포넌트 복잡도를 낮춘다.
// [동작] 감사 분류 선택과 로딩·빈 상태·마스킹된 감사 로그 행을 표로 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 최근 100건 범위로 표시하며 대량 조회는 CSV 내보내기를 사용한다.

"use client";

import type { SecurityAuditLogView } from "@/api/types";
import { cn, formatKstDateTime } from "@/lib/format";

const AUDIT_CATEGORIES = [
  "",
  "AUTH",
  "ACCESS_CONTROL",
  "SECRET_MANAGEMENT",
  "DATA_EXPORT",
  "ACCOUNTING_CONTROL",
] as const;

const OUTCOME_BADGE_CLASS: Readonly<Record<string, string>> = {
  SUCCESS: "bg-emerald-100 text-emerald-700",
  FAILURE: "bg-amber-100 text-amber-800",
  LOCKED: "bg-rose-100 text-rose-700",
  DENIED: "bg-rose-100 text-rose-700",
};

interface ImmutableAuditLogTableProps {
  readonly category: string;
  readonly isLoading: boolean;
  readonly logs: readonly SecurityAuditLogView[];
  readonly onCategoryChange: (nextCategory: string) => void;
}

function AuditLogBody({
  isLoading,
  logs,
}: {
  readonly isLoading: boolean;
  readonly logs: readonly SecurityAuditLogView[];
}) {
  if (isLoading && logs.length === 0) {
    return (
      <tr>
        <td colSpan={6} className="py-6 text-center text-slate-400">
          불변 감사 로그를 불러오는 중...
        </td>
      </tr>
    );
  }
  if (logs.length === 0) {
    return (
      <tr>
        <td colSpan={6} className="py-6 text-center text-slate-400">
          조회된 감사 로그가 없습니다.
        </td>
      </tr>
    );
  }
  return (
    <>
      {logs.map((row) => {
        const badgeClass = OUTCOME_BADGE_CLASS[row.outcome] ?? "bg-slate-100 text-slate-700";
        return (
          <tr key={row.id}>
            <td className="py-2.5 pr-3 font-mono text-[11px] text-slate-500 whitespace-nowrap">
              {formatKstDateTime(row.createdAt)}
            </td>
            <td className="py-2.5 pr-3">
              <span className="font-mono text-[10px] text-indigo-700 font-semibold block">
                {row.eventCategory}
              </span>
              <span className="font-mono text-slate-800">{row.action}</span>
            </td>
            <td className="py-2.5 pr-3 font-mono text-slate-700">
              {row.actorEmailMasked} <span className="text-slate-400">({row.actorRole})</span>
            </td>
            <td className="py-2.5 pr-3 font-mono text-[11px] text-slate-500">{row.clientIp}</td>
            <td className="py-2.5 pr-3">
              <span className={cn("rounded-full px-2 py-0.5 text-[10px] font-bold", badgeClass)}>
                {row.outcome}
              </span>
            </td>
            <td className="py-2.5 font-mono text-[11px] text-slate-600 break-all">{row.detail ?? "-"}</td>
          </tr>
        );
      })}
    </>
  );
}

export function ImmutableAuditLogTable({
  category,
  isLoading,
  logs,
  onCategoryChange,
}: ImmutableAuditLogTableProps) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-sm font-bold text-slate-900">불변 보안 감사 로그 (V10 RLS · 위변조 차단)</h2>
        <label className="inline-flex items-center gap-2 text-xs">
          <span className="font-semibold text-slate-600">감사 분류</span>
          <select
            value={category}
            onChange={(event) => onCategoryChange(event.target.value)}
            className="rounded-xl border border-slate-200 bg-white px-3 py-1.5 text-xs"
          >
            {AUDIT_CATEGORIES.map((categoryOption) => (
              <option key={categoryOption || "ALL"} value={categoryOption}>
                {categoryOption || "전체 분류"}
              </option>
            ))}
          </select>
        </label>
      </div>

      <div className="overflow-x-auto">
        <table className="w-full text-left text-xs border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
              <th className="py-2 pr-3">시각 (KST)</th>
              <th className="py-2 pr-3">분류 · 행위</th>
              <th className="py-2 pr-3">수행자 (마스킹)</th>
              <th className="py-2 pr-3">접속 IP</th>
              <th className="py-2 pr-3">결과</th>
              <th className="py-2">상세</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            <AuditLogBody isLoading={isLoading} logs={logs} />
          </tbody>
        </table>
      </div>
    </section>
  );
}
