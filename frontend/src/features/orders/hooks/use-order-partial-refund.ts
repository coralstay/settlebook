// ---
// title: frontend/src/features/orders/hooks/use-order-partial-refund.ts
// description: '선택된 주문의 부분 환불 입력 폼 상태와 멱등 실행 명령을 캡슐화하는 전용 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-27'
// ---
// [왜] useOrdersConsole의 18개 상태 중 부분 환불 폼·실행 책임을 독립 훅으로 분리해
//   검색·목록 상태와 변경 명령의 응집도를 높인다.
// [동작] 부분 환불 날짜·금액·멱등 키·사유 상태를 관리하고 검증 후 POST /api/v1/orders/{id}/partial-refund를 호출한다.
// [확인] src/app/orders/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 전액 취소는 배달 플랫폼 웹훅 경로로만 처리하며 이 훅은 부분 환불 보정만 담당한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { apiClient, type OrderDetailView } from "@/api/client";
import {
  buildNextRefundIdempotencyKey,
  formatPartialRefundNotice,
  validatePartialRefundDraft,
} from "@/features/orders/model/order-refund-helpers";
import { toErrorMessage } from "@/lib/errors";
import { todayKstIso } from "@/lib/format";

export interface OrderPartialRefundFormState {
  readonly refundDate: string;
  readonly refundAmount: string;
  readonly refundIdempotencyKey: string;
  readonly refundReason: string;
  readonly submittingRefund: boolean;
  readonly setRefundDate: (value: string) => void;
  readonly setRefundAmount: (value: string) => void;
  readonly setRefundIdempotencyKey: (value: string) => void;
  readonly setRefundReason: (value: string) => void;
  readonly submitPartialRefund: () => Promise<void>;
}

interface UseOrderPartialRefundOptions {
  readonly accessToken: string | null;
  readonly canWrite: boolean;
  readonly orderDetail: OrderDetailView | null;
  readonly notify: (kind: "success" | "error" | "info", message: string) => void;
  readonly onAfterRefund: (orderId: string) => Promise<void>;
}

function canStartPartialRefund(
  accessToken: string | null,
  canWrite: boolean,
  orderDetail: OrderDetailView | null,
  isSubmitting: boolean
): orderDetail is OrderDetailView {
  return Boolean(accessToken && canWrite && orderDetail && !isSubmitting);
}

export function useOrderPartialRefund({
  accessToken,
  canWrite,
  orderDetail,
  notify,
  onAfterRefund,
}: UseOrderPartialRefundOptions) {
  const [refundDate, setRefundDate] = useState(todayKstIso());
  const [refundAmount, setRefundAmount] = useState("5000");
  const [refundReason, setRefundReason] = useState("");
  const [refundIdempotencyKey, setRefundIdempotencyKey] = useState(`pref-${todayKstIso()}-01`);
  const [submittingRefund, setSubmittingRefund] = useState(false);
  const submittingRef = useRef(false);
  const activeOrderIdRef = useRef<string | null>(orderDetail?.order.id ?? null);

  useEffect(() => {
    activeOrderIdRef.current = orderDetail?.order.id ?? null;
  }, [orderDetail?.order.id]);

  const syncIdempotencyKeyForDetail = useCallback((loadedDetail: OrderDetailView) => {
    setRefundIdempotencyKey(buildNextRefundIdempotencyKey(loadedDetail));
  }, []);

  const submitPartialRefund = useCallback(async () => {
    if (!canStartPartialRefund(accessToken, canWrite, orderDetail, submittingRef.current) || !accessToken) {
      return;
    }
    const validation = validatePartialRefundDraft({
      refundDate,
      refundAmount,
      refundReason,
      refundIdempotencyKey,
    });
    if (!validation.ok) {
      notify("error", validation.errorMessage);
      return;
    }
    const targetOrderId = orderDetail.order.id;
    submittingRef.current = true;
    setSubmittingRefund(true);
    try {
      const refundResult = await apiClient.createPartialRefund(accessToken, targetOrderId, validation.payload);
      notify(
        "success",
        formatPartialRefundNotice(
          refundResult.duplicateIgnored,
          refundResult.refundAmountKrw,
          refundResult.remainingRefundableKrw
        )
      );
      if (activeOrderIdRef.current === targetOrderId) {
        setRefundReason("");
      }
      await onAfterRefund(targetOrderId);
    } catch (error) {
      notify("error", toErrorMessage(error, "부분 환불 실행에 실패했습니다."));
    } finally {
      submittingRef.current = false;
      setSubmittingRefund(false);
    }
  }, [
    accessToken,
    canWrite,
    notify,
    onAfterRefund,
    orderDetail,
    refundAmount,
    refundDate,
    refundIdempotencyKey,
    refundReason,
  ]);

  const refundForm: OrderPartialRefundFormState = {
    refundDate,
    refundAmount,
    refundIdempotencyKey,
    refundReason,
    submittingRefund,
    setRefundDate,
    setRefundAmount,
    setRefundIdempotencyKey,
    setRefundReason,
    submitPartialRefund,
  };

  return { refundForm, syncIdempotencyKeyForDetail };
}
