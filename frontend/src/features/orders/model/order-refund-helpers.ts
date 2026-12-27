// ---
// title: frontend/src/features/orders/model/order-refund-helpers.ts
// description: '주문 검색 필터 조립·부분 환불 입력 검증·멱등 키 생성을 수행하는 순수 도메인 도우미'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] useOrdersConsole 훅에서 필터 조건 조립과 부분 환불 입력 검증 분기를 순수 함수로 분리해
//   훅의 순환 복잡도를 7 이하로 제어한다.
// [동작] 비어 있지 않은 검색 조건만 API 쿼리 객체로 조립하고, 부분 환불 금액·사유·멱등 키 유효성을 검증한다.
// [확인] src/features/orders/model/order-refund-helpers.test.ts 및 src/app/orders/page.test.tsx로 검증한다.
// [한계] 금액 검증은 정수 원화(KRW) 기준 1원 이상 여부만 판정하며 잔여 환불 가능액 비교는 백엔드가 최종 강제한다.

import type { OrderDetailView } from "@/api/types";
import { formatKrw } from "@/lib/format";

export interface OrderFilterInputs {
  readonly fromDate: string;
  readonly toDate: string;
  readonly storeId: string;
  readonly platformCode: string;
  readonly statusFilter: string;
  readonly queryText: string;
}

export interface PartialRefundDraft {
  readonly refundDate: string;
  readonly refundAmount: string;
  readonly refundReason: string;
  readonly refundIdempotencyKey: string;
}

export type PartialRefundValidationResult =
  | { readonly ok: false; readonly errorMessage: string }
  | {
      readonly ok: true;
      readonly payload: {
        readonly businessDate: string;
        readonly refundAmountKrw: number;
        readonly reason: string;
        readonly idempotencyKey: string;
      };
    };

export function buildOrderListFilters(inputs: OrderFilterInputs) {
  const filters: {
    from?: string;
    to?: string;
    storeId?: string;
    platformCode?: string;
    status?: string;
    query?: string;
    limit: number;
  } = { limit: 100 };
  if (inputs.fromDate) filters.from = inputs.fromDate;
  if (inputs.toDate) filters.to = inputs.toDate;
  if (inputs.storeId) filters.storeId = inputs.storeId;
  if (inputs.platformCode) filters.platformCode = inputs.platformCode;
  if (inputs.statusFilter) filters.status = inputs.statusFilter;
  const trimmedQuery = inputs.queryText.trim();
  if (trimmedQuery) filters.query = trimmedQuery;
  return filters;
}

const STRICT_DECIMAL_INTEGER_PATTERN = /^\d+$/;
const ISO_CALENDAR_DATE_PATTERN = /^(\d{4})-(\d{2})-(\d{2})$/;
const MAX_REFUND_REASON_LENGTH = 400;
const MAX_REFUND_IDEMPOTENCY_KEY_LENGTH = 64;

function isValidIsoCalendarDate(value: string): boolean {
  const match = ISO_CALENDAR_DATE_PATTERN.exec(value);
  if (!match) {
    return false;
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const utcDate = new Date(Date.UTC(year, month - 1, day));
  return (
    utcDate.getUTCFullYear() === year &&
    utcDate.getUTCMonth() === month - 1 &&
    utcDate.getUTCDate() === day
  );
}

function validateRefundTextFields(reason: string, idempotencyKey: string): string | null {
  if (!reason || !idempotencyKey) {
    return "부분 환불 사유와 멱등 키를 모두 입력해야 합니다.";
  }
  if (reason.length > MAX_REFUND_REASON_LENGTH) {
    return "부분 환불 사유는 400자 이하여야 합니다.";
  }
  if (idempotencyKey.length > MAX_REFUND_IDEMPOTENCY_KEY_LENGTH) {
    return "부분 환불 멱등 키는 64자 이하여야 합니다.";
  }
  return null;
}

export function validatePartialRefundDraft(draft: PartialRefundDraft): PartialRefundValidationResult {
  const trimmedAmount = draft.refundAmount.trim();
  const parsedAmountKrw = STRICT_DECIMAL_INTEGER_PATTERN.test(trimmedAmount)
    ? Number(trimmedAmount)
    : Number.NaN;
  if (!Number.isSafeInteger(parsedAmountKrw) || parsedAmountKrw < 1) {
    return { ok: false, errorMessage: "부분 환불 금액(원)은 1원 이상의 정수여야 합니다." };
  }
  const trimmedRefundDate = draft.refundDate.trim();
  if (!isValidIsoCalendarDate(trimmedRefundDate)) {
    return { ok: false, errorMessage: "부분 환불 기준 영업일(YYYY-MM-DD)을 정확히 입력해야 합니다." };
  }
  const trimmedReason = draft.refundReason.trim();
  const trimmedIdempotencyKey = draft.refundIdempotencyKey.trim();
  const textFieldError = validateRefundTextFields(trimmedReason, trimmedIdempotencyKey);
  if (textFieldError !== null) {
    return { ok: false, errorMessage: textFieldError };
  }
  return {
    ok: true,
    payload: {
      businessDate: trimmedRefundDate,
      refundAmountKrw: parsedAmountKrw,
      reason: trimmedReason,
      idempotencyKey: trimmedIdempotencyKey,
    },
  };
}

export function buildNextRefundIdempotencyKey(detail: OrderDetailView): string {
  return `pref-${detail.order.externalOrderId.slice(-12)}-${detail.ledgerEntries.length + 1}`;
}

export function formatPartialRefundNotice(
  duplicateIgnored: boolean,
  refundAmountKrw: number,
  remainingRefundableKrw: number
): string {
  if (duplicateIgnored) {
    return `동일 멱등 키의 기존 부분 환불 결과를 반환했습니다 (${formatKrw(refundAmountKrw)}).`;
  }
  return `부분 환불 ${formatKrw(refundAmountKrw)} 처리 완료 (잔여 환불 가능액 ${formatKrw(remainingRefundableKrw)}).`;
}
