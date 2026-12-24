// ---
// title: frontend/src/features/orders/components/order-detail-panel.tsx
// description: '개별 주문 1:1 원장·전표 추적 상세와 부분 환불(ADJUSTMENT) 실행 폼 패널 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] orders/page.tsx에서 주문 목록 검색 책임과 개별 주문 1:1 추적·부분 환불 폼 책임을 분리해
//   각 파일의 길이를 250줄 수준으로 유지하고 가독성을 높인다.
// [동작] OrderDetailView를 받아 잔여 환불 가능액 요약 카드, 부분 환불 입력 폼, 연결 복식부기 원장,
//   연결 ERP 전표 테이블을 렌더링한다.
// [확인] src/app/orders/page.test.tsx 및 npm run verify로 검증한다.
// [한계] 전액 취소는 배달 플랫폼 원본 웹훅(ORDER_CANCELLED) 경로를 통해서만 처리한다.

"use client";

import { FileSpreadsheet, Lock, RotateCcw } from "lucide-react";
import type { OrderDetailView, OrderSummaryView } from "@/api/types";
import { cn, formatKrw, formatKstDateTime } from "@/lib/format";

export function OrderStatusBadge({ status }: { status: OrderSummaryView["orderStatus"] }) {
  return (
    <span
      className={cn(
        "inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold",
        status === "COMPLETED" && "bg-emerald-100 text-emerald-700",
        status === "PARTIALLY_CANCELLED" && "bg-amber-100 text-amber-800",
        status === "CANCELLED" && "bg-rose-100 text-rose-700",
        status === "ADJUSTED" && "bg-indigo-100 text-indigo-700"
      )}
    >
      {status}
    </span>
  );
}

interface OrderDetailPanelProps {
  detail: OrderDetailView;
  canWrite: boolean;
  refundDate: string;
  refundAmount: string;
  refundIdemKey: string;
  refundReason: string;
  submittingRefund: boolean;
  onRefundDateChange: (value: string) => void;
  onRefundAmountChange: (value: string) => void;
  onRefundIdemKeyChange: (value: string) => void;
  onRefundReasonChange: (value: string) => void;
  onSubmitPartialRefund: () => Promise<void>;
}

export function OrderDetailPanel({
  detail,
  canWrite,
  refundDate,
  refundAmount,
  refundIdemKey,
  refundReason,
  submittingRefund,
  onRefundDateChange,
  onRefundAmountChange,
  onRefundIdemKeyChange,
  onRefundReasonChange,
  onSubmitPartialRefund,
}: OrderDetailPanelProps) {
  return (
    <section className="bg-white rounded-2xl border border-indigo-200/80 p-6 shadow-xs space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 pb-4">
        <div>
          <h3 className="text-sm font-bold text-slate-900">
            주문 1:1 추적 상세 — <span className="font-mono text-indigo-700">{detail.order.externalOrderId}</span>
          </h3>
          <p className="text-xs text-slate-500 mt-0.5">
            {detail.order.storeName} ({detail.order.storeCode}) · {detail.order.platformCode} · 영업일{" "}
            {detail.order.businessDate}
          </p>
        </div>
        <OrderStatusBadge status={detail.order.orderStatus} />
      </div>

      <div className="grid grid-cols-2 md:grid-cols-4 gap-3 text-xs">
        <div className="rounded-xl border border-slate-200 bg-slate-50 p-3.5">
          <p className="text-[11px] font-semibold text-slate-500">원 주문 순결제액</p>
          <p className="mt-1 text-base font-bold tabular-nums text-slate-900">
            {formatKrw(detail.order.netPaymentKrw)}
          </p>
        </div>
        <div className="rounded-xl border border-amber-200 bg-amber-50/50 p-3.5">
          <p className="text-[11px] font-semibold text-amber-700">누적 환불액</p>
          <p className="mt-1 text-base font-bold tabular-nums text-amber-900">{formatKrw(detail.totalRefundedKrw)}</p>
        </div>
        <div className="rounded-xl border border-emerald-200 bg-emerald-50/50 p-3.5">
          <p className="text-[11px] font-semibold text-emerald-700">잔여 환불 가능액</p>
          <p className="mt-1 text-base font-bold tabular-nums text-emerald-900">
            {formatKrw(detail.remainingRefundableKrw)}
          </p>
        </div>
        <div className="rounded-xl border border-indigo-200 bg-indigo-50/50 p-3.5">
          <p className="text-[11px] font-semibold text-indigo-700">연결 원장 / 전표</p>
          <p className="mt-1 text-base font-bold tabular-nums text-indigo-900">
            {detail.ledgerEntries.length}건 / {detail.vouchers.length}건
          </p>
        </div>
      </div>

      {/* Partial Refund Form */}
      <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-4 space-y-3">
        <div className="flex items-center gap-1.5">
          <RotateCcw className="h-3.5 w-3.5 text-indigo-600" />
          <h4 className="text-xs font-bold text-slate-900">부분 환불 실행 (부가세 10% 자동 안분 · ADJUSTMENT 분개)</h4>
        </div>
        <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
          <div>
            <label htmlFor="pref-date" className="block text-[11px] font-semibold text-slate-500 mb-1">
              환불 기장 영업일
            </label>
            <input
              id="pref-date"
              type="date"
              value={refundDate}
              onChange={(e) => onRefundDateChange(e.target.value)}
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="pref-amount" className="block text-[11px] font-semibold text-slate-500 mb-1">
              환불 금액 (KRW)
            </label>
            <input
              id="pref-amount"
              type="number"
              min={1}
              max={detail.remainingRefundableKrw}
              value={refundAmount}
              onChange={(e) => onRefundAmountChange(e.target.value)}
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs text-slate-800 tabular-nums"
            />
          </div>
          <div>
            <label htmlFor="pref-idem" className="block text-[11px] font-semibold text-slate-500 mb-1">
              멱등 키
            </label>
            <input
              id="pref-idem"
              type="text"
              value={refundIdemKey}
              onChange={(e) => onRefundIdemKeyChange(e.target.value)}
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 font-mono text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="pref-reason" className="block text-[11px] font-semibold text-slate-500 mb-1">
              환불 사유 (필수)
            </label>
            <input
              id="pref-reason"
              type="text"
              placeholder="예: 사이드 메뉴 누락 부분 환불"
              value={refundReason}
              onChange={(e) => onRefundReasonChange(e.target.value)}
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs text-slate-800"
            />
          </div>
        </div>
        <button
          type="button"
          disabled={!canWrite || submittingRefund || detail.remainingRefundableKrw <= 0}
          onClick={() => void onSubmitPartialRefund()}
          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 cursor-pointer"
        >
          {canWrite ? <RotateCcw className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
          {submittingRefund ? "부분 환불 처리 중..." : "부분 환불 실행"}
        </button>
      </div>

      {/* Linked Double-Entry Ledgers */}
      <div className="space-y-3">
        <h4 className="text-xs font-bold text-slate-900">연결된 불변 복식부기 원장 ({detail.ledgerEntries.length}건)</h4>
        {detail.ledgerEntries.map((entry) => (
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
              <div className="rounded-lg bg-slate-50 p-2.5 space-y-1">
                <p className="font-semibold text-slate-500">차변 (DEBIT)</p>
                {entry.lines
                  .filter((line) => line.entrySide === "DEBIT")
                  .map((line) => (
                    <div key={line.lineNo} className="flex justify-between gap-2">
                      <span className="text-slate-700">
                        <code className="font-mono text-slate-500">{line.accountCode}</code> {line.accountName}
                      </span>
                      <span className="font-mono font-semibold tabular-nums">{formatKrw(line.amountKrw)}</span>
                    </div>
                  ))}
              </div>
              <div className="rounded-lg bg-slate-50 p-2.5 space-y-1">
                <p className="font-semibold text-slate-500">대변 (CREDIT)</p>
                {entry.lines
                  .filter((line) => line.entrySide === "CREDIT")
                  .map((line) => (
                    <div key={line.lineNo} className="flex justify-between gap-2">
                      <span className="text-slate-700">
                        <code className="font-mono text-slate-500">{line.accountCode}</code> {line.accountName}
                      </span>
                      <span className="font-mono font-semibold tabular-nums">{formatKrw(line.amountKrw)}</span>
                    </div>
                  ))}
              </div>
            </div>
          </div>
        ))}
      </div>

      {/* Linked ERP Vouchers */}
      <div className="space-y-2.5">
        <h4 className="text-xs font-bold text-slate-900 flex items-center gap-1.5">
          <FileSpreadsheet className="h-3.5 w-3.5 text-indigo-600" />
          연결된 회계 ERP 전표 ({detail.vouchers.length}건)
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
              {detail.vouchers.map((voucher) => (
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
    </section>
  );
}
