// ---
// title: frontend/src/features/vouchers/components/voucher-table.tsx
// description: '전표 상태 필터 버튼 막대와 회계 전표 발행·재전송 목록 테이블 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] vouchers/page.tsx에서 상태 배지 매핑·테이블 행 렌더링을 분리해 조건 분기를 조회 맵으로 치환한다.
// [동작] 상태 필터 선택과 전표 행별 전송 시각·오류·단건 재전송 버튼을 렌더링한다.
// [확인] src/app/vouchers/page.test.tsx 및 src/test/dp-state-graph.test.ts로 검증한다.
// [한계] 정렬 및 컬럼 숨김 기능은 포함하지 않는다.

"use client";

import { RotateCcw } from "lucide-react";
import type { VoucherView } from "@/api/client";
import { cn, formatKrw, formatKstDateTime } from "@/lib/format";

export interface VoucherStatusFilterOption {
  readonly value: string;
  readonly label: string;
}

const VOUCHER_STATUS_BADGE_CLASS: Readonly<Record<string, string>> = {
  SENT: "bg-emerald-100 text-emerald-700",
  PENDING: "bg-indigo-100 text-indigo-700",
  FAILED: "bg-amber-100 text-amber-800",
  DEAD_LETTER: "bg-rose-100 text-rose-700",
};

interface VoucherTableRowProps {
  readonly voucher: VoucherView;
  readonly canWrite: boolean;
  readonly replayBusy: boolean;
  readonly onReplayOne: (voucherId: string) => void;
}

function VoucherTableRow({ voucher, canWrite, replayBusy, onReplayOne }: VoucherTableRowProps) {
  const statusBadgeClass = VOUCHER_STATUS_BADGE_CLASS[voucher.status] ?? "bg-slate-100 text-slate-700";

  return (
    <tr className="hover:bg-slate-50/80">
      <td className="py-3 pr-3 font-mono text-slate-600">{voucher.businessDate}</td>
      <td className="py-3 pr-3">
        <span className={cn("inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold", statusBadgeClass)}>
          {voucher.status}
        </span>
      </td>
      <td className="py-3 pr-3 font-semibold text-slate-700">{voucher.entryType}</td>
      <td className="py-3 pr-3 text-right tabular-nums font-bold text-slate-900">
        {formatKrw(voucher.totalAmountKrw)}
      </td>
      <td className="py-3 pr-3 font-mono text-indigo-700 font-semibold">
        {voucher.externalVoucherNo ?? "-"}
      </td>
      <td className="py-3 pr-3 font-mono text-[11px] text-slate-500 max-w-[200px] truncate">
        {voucher.idempotencyKey}
      </td>
      <td className="py-3 pr-3 text-right tabular-nums text-slate-600">{voucher.attemptCount}</td>
      <td className="py-3 pr-3 max-w-[240px] truncate">
        {voucher.lastError ? (
          <span className="text-rose-600 text-[11px]" title={voucher.lastError}>
            {voucher.lastError}
          </span>
        ) : (
          <span className="font-mono text-[11px] text-slate-500">
            {formatKstDateTime(voucher.sentAt)}
          </span>
        )}
      </td>
      <td className="py-3 text-right">
        {voucher.status !== "SENT" ? (
          <button
            type="button"
            disabled={!canWrite || replayBusy}
            onClick={() => onReplayOne(voucher.id)}
            className="inline-flex items-center gap-1 rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-1 text-[11px] font-semibold text-indigo-700 hover:bg-indigo-100 disabled:opacity-40 cursor-pointer"
          >
            <RotateCcw className="h-3 w-3" />
            재전송
          </button>
        ) : (
          <span className="text-[11px] text-slate-400">완료</span>
        )}
      </td>
    </tr>
  );
}

interface VoucherTableProps {
  readonly statusFilters: readonly VoucherStatusFilterOption[];
  readonly activeFilter: string;
  readonly vouchers: readonly VoucherView[];
  readonly canWrite: boolean;
  readonly replayBusy: boolean;
  readonly onFilterChange: (nextFilter: string) => void;
  readonly onReplayOne: (voucherId: string) => void;
}

export function VoucherTable({
  statusFilters,
  activeFilter,
  vouchers,
  canWrite,
  replayBusy,
  onFilterChange,
  onReplayOne,
}: VoucherTableProps) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap gap-1.5">
          {statusFilters.map((item) => (
            <button
              key={item.value}
              type="button"
              aria-pressed={activeFilter === item.value}
              onClick={() => onFilterChange(item.value)}
              className={cn(
                "rounded-xl px-3 py-1.5 text-xs font-semibold transition cursor-pointer",
                activeFilter === item.value
                  ? "bg-indigo-600 text-white"
                  : "bg-slate-100 text-slate-600 hover:bg-slate-200"
              )}
            >
              {item.label}
            </button>
          ))}
        </div>
        <span className="text-xs font-semibold text-slate-500">{vouchers.length}건</span>
      </div>

      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
              <th className="py-2.5 pr-3">영업일</th>
              <th className="py-2.5 pr-3">상태</th>
              <th className="py-2.5 pr-3">유형</th>
              <th className="py-2.5 pr-3 text-right">전표 금액</th>
              <th className="py-2.5 pr-3">외부 회계 전표 번호</th>
              <th className="py-2.5 pr-3">멱등 키</th>
              <th className="py-2.5 pr-3 text-right">시도</th>
              <th className="py-2.5 pr-3">전송 시각 / 오류</th>
              <th className="py-2.5 text-right">조치</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-xs">
            {vouchers.length === 0 ? (
              <tr>
                <td colSpan={9} className="py-10 text-center text-slate-400">
                  표시할 회계 전표가 없습니다.
                </td>
              </tr>
            ) : (
              vouchers.map((voucher) => (
                <VoucherTableRow
                  key={voucher.id}
                  voucher={voucher}
                  canWrite={canWrite}
                  replayBusy={replayBusy}
                  onReplayOne={onReplayOne}
                />
              ))
            )}
          </tbody>
        </table>
      </div>
    </section>
  );
}
