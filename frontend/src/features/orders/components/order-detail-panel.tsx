// ---
// title: frontend/src/features/orders/components/order-detail-panel.tsx
// description: '개별 주문 1:1 요약 카드, 부분 환불 폼, 연결 원장·전표를 조합하는 주문 상세 패널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 주문 상세 패널을 3개 응집 props(detail·canWrite·refundForm)와 하위 컴포넌트로 분리해
//   컴포넌트 길이(<=100줄)와 인지 부하를 낮춘다.
// [동작] OrderDetailView 요약 지표 카드, OrderPartialRefundForm, OrderLinkedRecords를 조합 렌더링한다.
// [확인] src/app/orders/page.test.tsx 및 npm run verify로 검증한다.
// [한계] 전액 취소는 배달 플랫폼 원본 웹훅(ORDER_CANCELLED) 경로를 통해서만 처리한다.

"use client";

import type { OrderDetailView, OrderSummaryView } from "@/api/types";
import { OrderLinkedRecords } from "@/features/orders/components/order-linked-records";
import { OrderPartialRefundForm } from "@/features/orders/components/order-partial-refund-form";
import type { OrderPartialRefundFormState } from "@/features/orders/hooks/use-order-partial-refund";
import { cn, formatKrw } from "@/lib/format";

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
  readonly detail: OrderDetailView;
  readonly canWrite: boolean;
  readonly refundForm: OrderPartialRefundFormState;
}

export function OrderDetailPanel({ detail, canWrite, refundForm }: OrderDetailPanelProps) {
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

      <OrderPartialRefundForm
        canWrite={canWrite}
        remainingRefundableKrw={detail.remainingRefundableKrw}
        refundForm={refundForm}
      />

      <OrderLinkedRecords ledgerEntries={detail.ledgerEntries} vouchers={detail.vouchers} />
    </section>
  );
}
