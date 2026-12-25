// ---
// title: frontend/src/features/orders/components/order-linked-records.tsx
// description: '개별 주문에 연결된 불변 복식부기 원장 분개와 회계 ERP 전표 표를 표시하는 상세 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] OrderDetailPanel에서 원장 분개 목록과 연결 ERP 전표 테이블 렌더링을 분리해 각 컴포넌트 길이를 150줄 미만으로 유지한다.
// [동작] OrderDetailView의 ledgerEntries와 vouchers를 차변/대변 T-계정 블록과 전표 표로 렌더링한다.
// [확인] src/app/orders/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 읽기 전용 추적 표시 컴포넌트이며 전표 재전송 액션은 /vouchers 화면에서 수행한다.

"use client";

import { FileSpreadsheet } from "lucide-react";
import type { OrderDetailView } from "@/api/types";
import { formatKrw, formatKstDateTime } from "@/lib/format";

interface OrderLinkedRecordsProps {
  readonly ledgerEntries: OrderDetailView["ledgerEntries"];
  readonly vouchers: OrderDetailView["vouchers"];
}

export function OrderLinkedRecords({ ledgerEntries, vouchers }: OrderLinkedRecordsProps) {
  return (
    <>
      <div className="space-y-3">
        <h4 className="text-xs font-bold text-slate-900">연결된 불변 복식부기 원장 ({ledgerEntries.length}건)</h4>
        {ledgerEntries.map((entry) => (
          <div key={entry.id} className="rounded-xl border border-slate-200 p-4 space-y-2.5">
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
              <div className="flex items-center gap-2">
                <span className="rounded-md bg-indigo-50 px-2 py-0.5 font-mono text-[10px] font-bold text-indigo-700">
                  {entry.entryType}
                </span>
                <span className="font-mono text-slate-700">{entry.businessDate}</span>
                <span className="text-slate-600">{entry.description}</span>
              </div>
              <span className="font-mono font-bold text-slate-900 tabular-nums">
                차변 {formatKrw(entry.totalDebitKrw)} / 대변 {formatKrw(entry.totalCreditKrw)}
              </span>
            </div>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-2 text-[11px]">
              {(["DEBIT", "CREDIT"] as const).map((entrySide) => (
                <div key={entrySide} className="rounded-lg bg-slate-50 p-2.5 space-y-1">
                  <p className="font-semibold text-slate-500">
                    {entrySide === "DEBIT" ? "차변 (DEBIT)" : "대변 (CREDIT)"}
                  </p>
                  {entry.lines
                    .filter((line) => line.entrySide === entrySide)
                    .map((line) => (
                      <div key={line.lineNo} className="flex justify-between gap-2">
                        <span className="text-slate-700">
                          <code className="font-mono text-slate-500">{line.accountCode}</code> {line.accountName}
                        </span>
                        <span className="font-mono font-semibold tabular-nums">{formatKrw(line.amountKrw)}</span>
                      </div>
                    ))}
                </div>
              ))}
            </div>
          </div>
        ))}
      </div>

      <div className="space-y-2.5">
        <h4 className="text-xs font-bold text-slate-900 flex items-center gap-1.5">
          <FileSpreadsheet className="h-3.5 w-3.5 text-indigo-600" />
          연결된 회계 ERP 전표 ({vouchers.length}건)
        </h4>
        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse text-xs">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2 pr-3">영업일</th>
                <th className="py-2 pr-3">유형</th>
                <th className="py-2 pr-3">상태</th>
                <th className="py-2 pr-3">외부 전표번호</th>
                <th className="py-2 pr-3 text-right">금액</th>
                <th className="py-2">전송 시각</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {vouchers.map((voucher) => (
                <tr key={voucher.id}>
                  <td className="py-2 pr-3 font-mono">{voucher.businessDate}</td>
                  <td className="py-2 pr-3 font-mono text-[11px]">{voucher.entryType}</td>
                  <td className="py-2 pr-3 font-mono text-[11px] font-bold">{voucher.status}</td>
                  <td className="py-2 pr-3 font-mono text-[11px] text-slate-600">{voucher.externalVoucherNo ?? "-"}</td>
                  <td className="py-2 pr-3 text-right tabular-nums font-semibold">
                    {formatKrw(voucher.totalAmountKrw)}
                  </td>
                  <td className="py-2 font-mono text-[11px] text-slate-500">
                    {voucher.sentAt ? formatKstDateTime(voucher.sentAt) : "-"}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </>
  );
}
