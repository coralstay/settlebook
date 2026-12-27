// ---
// title: frontend/src/features/orders/model/order-refund-helpers.test.ts
// description: '주문 검색 필터 조립·부분 환불 입력 검증·멱등 키 생성 순수 도우미 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-27'
// ---
// [왜] 부분 환불 입력 검증과 멱등 키 생성 규칙을 UI 렌더링 없이 결정적으로 검증해 회귀를 방지한다.
// [동작] 필터 조립, 0원/빈 사유/정상 금액 절삭 검증, 멱등 키 포맷과 중복 알림 문자열을 단언한다.
// [확인] npm --prefix frontend run test -- src/features/orders/model/order-refund-helpers.test.ts
// [한계] 잔여 환불 가능액 한도 검증은 백엔드 도메인 테스트가 담당한다.

import { describe, expect, it } from "vitest";
import type { OrderDetailView } from "@/api/types";
import {
  buildNextRefundIdempotencyKey,
  buildOrderListFilters,
  formatPartialRefundNotice,
  validatePartialRefundDraft,
} from "./order-refund-helpers";

describe("order-refund-helpers", () => {
  it("builds order list filters omitting blank fields and trimming queryText", () => {
    const filters = buildOrderListFilters({
      fromDate: "2026-12-01",
      toDate: "",
      storeId: "store-1",
      platformCode: "",
      statusFilter: "COMPLETED",
      queryText: "  ORD-123  ",
    });

    expect(filters).toEqual({
      limit: 100,
      from: "2026-12-01",
      storeId: "store-1",
      status: "COMPLETED",
      query: "ORD-123",
    });
  });

  it("rejects non-positive, fractional, or blank reason/idempotency key drafts", () => {
    expect(
      validatePartialRefundDraft({
        refundDate: "2026-12-25",
        refundAmount: "0",
        refundReason: "오배송",
        refundIdempotencyKey: "pref-1",
      })
    ).toEqual({ ok: false, errorMessage: "부분 환불 금액(원)은 1원 이상의 정수여야 합니다." });

    expect(
      validatePartialRefundDraft({
        refundDate: "2026-12-25",
        refundAmount: "0.5",
        refundReason: "오배송",
        refundIdempotencyKey: "pref-1",
      })
    ).toEqual({ ok: false, errorMessage: "부분 환불 금액(원)은 1원 이상의 정수여야 합니다." });

    expect(
      validatePartialRefundDraft({
        refundDate: "2026-12-25",
        refundAmount: "12500.9",
        refundReason: "오배송",
        refundIdempotencyKey: "pref-1",
      })
    ).toEqual({ ok: false, errorMessage: "부분 환불 금액(원)은 1원 이상의 정수여야 합니다." });

    for (const invalidAmount of ["1e21", "99999999999999999999", "0x10", "1000.0"]) {
      expect(
        validatePartialRefundDraft({
          refundDate: "2026-12-25",
          refundAmount: invalidAmount,
          refundReason: "오배송",
          refundIdempotencyKey: "pref-1",
        })
      ).toEqual({ ok: false, errorMessage: "부분 환불 금액(원)은 1원 이상의 정수여야 합니다." });
    }

    for (const invalidDate of ["   ", "not-a-date", "2026-02-30", "2026-13-01"]) {
      expect(
        validatePartialRefundDraft({
          refundDate: invalidDate,
          refundAmount: "5000",
          refundReason: "오배송",
          refundIdempotencyKey: "pref-1",
        })
      ).toEqual({ ok: false, errorMessage: "부분 환불 기준 영업일(YYYY-MM-DD)을 정확히 입력해야 합니다." });
    }

    expect(
      validatePartialRefundDraft({
        refundDate: "2026-12-25",
        refundAmount: "5000",
        refundReason: "   ",
        refundIdempotencyKey: "pref-1",
      })
    ).toEqual({ ok: false, errorMessage: "부분 환불 사유와 멱등 키를 모두 입력해야 합니다." });

    expect(
      validatePartialRefundDraft({
        refundDate: "2026-12-25",
        refundAmount: "5000",
        refundReason: "사".repeat(401),
        refundIdempotencyKey: "pref-1",
      })
    ).toEqual({ ok: false, errorMessage: "부분 환불 사유는 400자 이하여야 합니다." });

    expect(
      validatePartialRefundDraft({
        refundDate: "2026-12-25",
        refundAmount: "5000",
        refundReason: "오배송",
        refundIdempotencyKey: "k".repeat(65),
      })
    ).toEqual({ ok: false, errorMessage: "부분 환불 멱등 키는 64자 이하여야 합니다." });
  });

  it("normalizes valid integer partial refund payload by trimming fields", () => {
    const result = validatePartialRefundDraft({
      refundDate: "2026-12-25",
      refundAmount: " 12500 ",
      refundReason: "  음료 누락  ",
      refundIdempotencyKey: "  pref-order-1  ",
    });

    expect(result).toEqual({
      ok: true,
      payload: {
        businessDate: "2026-12-25",
        refundAmountKrw: 12500,
        reason: "음료 누락",
        idempotencyKey: "pref-order-1",
      },
    });
  });

  it("builds deterministic next idempotency key and formats duplicate vs fresh refund notices", () => {
    const detail = {
      order: { externalOrderId: "ORD-BAEMIN-202612250001" },
      ledgerEntries: [{}, {}],
    } as unknown as OrderDetailView;

    expect(buildNextRefundIdempotencyKey(detail)).toBe("pref-202612250001-3");
    expect(formatPartialRefundNotice(true, 3000, 17000)).toContain("동일 멱등 키");
    expect(formatPartialRefundNotice(false, 3000, 17000)).toContain("17,000원");
  });
});
