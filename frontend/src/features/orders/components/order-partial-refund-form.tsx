// ---
// title: frontend/src/features/orders/components/order-partial-refund-form.tsx
// description: '선택 주문의 부분 환불(ADJUSTMENT) 입력 필드와 멱등 실행 버튼을 담당하는 폼 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] OrderDetailPanel(266줄·12 props)에서 부분 환불 입력 폼을 분리해 컴포넌트 길이와 props 표면을 줄인다.
// [동작] OrderPartialRefundFormState를 받아 환불 영업일·금액·멱등 키·사유 입력과 실행 버튼을 렌더링한다.
// [확인] src/app/orders/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 잔여 환불 가능액 검증과 회계 기간 마감 차단은 백엔드 API가 최종 강제한다.

"use client";

import { Lock, RotateCcw } from "lucide-react";
import type { OrderPartialRefundFormState } from "@/features/orders/hooks/use-order-partial-refund";

interface OrderPartialRefundFormProps {
  readonly canWrite: boolean;
  readonly remainingRefundableKrw: number;
  readonly refundForm: OrderPartialRefundFormState;
}

export function OrderPartialRefundForm({
  canWrite,
  remainingRefundableKrw,
  refundForm,
}: OrderPartialRefundFormProps) {
  return (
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
            value={refundForm.refundDate}
            onChange={(event) => refundForm.setRefundDate(event.target.value)}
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
            max={remainingRefundableKrw}
            value={refundForm.refundAmount}
            onChange={(event) => refundForm.setRefundAmount(event.target.value)}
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
            value={refundForm.refundIdempotencyKey}
            onChange={(event) => refundForm.setRefundIdempotencyKey(event.target.value)}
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
            value={refundForm.refundReason}
            onChange={(event) => refundForm.setRefundReason(event.target.value)}
            className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs text-slate-800"
          />
        </div>
      </div>
      <button
        type="button"
        disabled={!canWrite || refundForm.submittingRefund || remainingRefundableKrw <= 0}
        onClick={() => void refundForm.submitPartialRefund()}
        className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 cursor-pointer"
      >
        {canWrite ? <RotateCcw className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
        {refundForm.submittingRefund ? "부분 환불 처리 중..." : "부분 환불 실행"}
      </button>
    </div>
  );
}
