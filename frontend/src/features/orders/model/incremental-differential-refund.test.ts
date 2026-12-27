// ---
// title: frontend/src/features/orders/model/incremental-differential-refund.test.ts
// description: '프론트엔드 부분 환불 입력 검증·주문 필터 조립·증분 멱등 키 생성·안내 문자열의 차분·증분 속성 기반 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 부분 환불 금액·영업일·사유·멱등 키 검증이 백엔드 계약(YYYY-MM-DD 실존 달력 날짜, 사유 400자, 멱등 키 64자,
//   안전 정수 1원 이상)과 어긋나거나 증분 멱등 키·필터 조립·중복 안내 문구가 깨지면 잘못된 원장 보정 요청이 전송된다.
// [동작] fast-check로 (1) 정규식을 공유하지 않는 독립 코드 포인트·BigInt·달력 연월일 오라클과 validatePartialRefundDraft를
//   500회 차분 대조하고, (2) buildNextRefundIdempotencyKey의 64자 상한·단조 유일성·포맷, formatPartialRefundNotice의
//   신규/중복 양분기 원화 포맷, buildOrderListFilters의 공백 생략·트림 계약을 검증한다.
// [확인] cd frontend && npx vitest run src/features/orders/model/incremental-differential-refund.test.ts
// [한계] 백엔드 영속 부가세 안분과 행 잠금 경합은 백엔드 IncrementalProjectionAndDeltaParityIntegrationTest가 검증한다.

import { describe, expect, it } from "vitest";
import * as fc from "fast-check";
import type { OrderDetailView, OrderLedgerView } from "@/api/types";
import { formatKrw } from "@/lib/format";
import {
  buildNextRefundIdempotencyKey,
  buildOrderListFilters,
  formatPartialRefundNotice,
  validatePartialRefundDraft,
  type OrderFilterInputs,
  type PartialRefundDraft,
} from "./order-refund-helpers";

function isAsciiDigitString(text: string): boolean {
  if (text.length === 0) {
    return false;
  }
  for (let index = 0; index < text.length; index += 1) {
    const codePoint = text.charCodeAt(index);
    if (codePoint < 48 || codePoint > 57) {
      return false;
    }
  }
  return true;
}

function daysInGregorianMonth(year: number, month: number): number {
  if (month === 2) {
    const isLeapYear = (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0;
    return isLeapYear ? 29 : 28;
  }
  if (month === 4 || month === 6 || month === 9 || month === 11) {
    return 30;
  }
  return 31;
}

function referenceIsValidIsoDate(text: string): boolean {
  if (text.length !== 10 || text[4] !== "-" || text[7] !== "-") {
    return false;
  }
  const yearText = text.slice(0, 4);
  const monthText = text.slice(5, 7);
  const dayText = text.slice(8, 10);
  if (!isAsciiDigitString(yearText) || !isAsciiDigitString(monthText) || !isAsciiDigitString(dayText)) {
    return false;
  }
  const year = Number(yearText);
  const month = Number(monthText);
  const day = Number(dayText);
  if (month < 1 || month > 12) {
    return false;
  }
  return day >= 1 && day <= daysInGregorianMonth(year, month);
}

/**
 * Independent backend-contract oracle using ASCII code-point scanning, BigInt bounds,
 * and pure Gregorian calendar math (shares ZERO regex or Date-object logic with validatePartialRefundDraft).
 */
function referenceValidatePartialRefundDraft(draft: PartialRefundDraft):
  | { readonly ok: false }
  | {
      readonly ok: true;
      readonly businessDate: string;
      readonly refundAmountKrw: number;
      readonly reason: string;
      readonly idempotencyKey: string;
    } {
  const trimmedAmount = draft.refundAmount.trim();
  if (!isAsciiDigitString(trimmedAmount)) {
    return { ok: false };
  }
  const bigIntAmount = BigInt(trimmedAmount);
  if (bigIntAmount < 1n || bigIntAmount > BigInt(Number.MAX_SAFE_INTEGER)) {
    return { ok: false };
  }
  const trimmedDate = draft.refundDate.trim();
  if (!referenceIsValidIsoDate(trimmedDate)) {
    return { ok: false };
  }
  const trimmedReason = draft.refundReason.trim();
  const trimmedKey = draft.refundIdempotencyKey.trim();
  if (trimmedReason.length === 0 || trimmedKey.length === 0) {
    return { ok: false };
  }
  if (trimmedReason.length > 400 || trimmedKey.length > 64) {
    return { ok: false };
  }
  return {
    ok: true,
    businessDate: trimmedDate,
    refundAmountKrw: Number(bigIntAmount),
    reason: trimmedReason,
    idempotencyKey: trimmedKey,
  };
}

function makeSyntheticOrderDetail(externalOrderId: string, ledgerEntryCount: number): OrderDetailView {
  const ledgerEntries: OrderLedgerView[] = Array.from({ length: ledgerEntryCount }, (_, index) => ({
    id: `entry-${index + 1}`,
    businessDate: "2026-12-12",
    ruleVersion: 1,
    entryType: index === 0 ? "ORIGINAL" : "ADJUSTMENT",
    reversedEntryId: null,
    totalDebitKrw: 1000,
    totalCreditKrw: 1000,
    description: `ledger-${index + 1}`,
    postedAt: "2026-12-12T00:00:00Z",
    lines: [],
  }));
  return {
    order: {
      id: "order-1",
      storeId: "store-1",
      storeCode: "ST-001",
      storeName: "검증 점포",
      businessDate: "2026-12-12",
      platformCode: "BAEMIN_SIM",
      externalOrderId,
      orderStatus: "COMPLETED",
      orderedAt: "2026-12-12T00:00:00Z",
      grossAmountKrw: 50000,
      deliveryFeeKrw: 3000,
      platformCouponKrw: 0,
      hqCouponKrw: 0,
      storeCouponKrw: 0,
      vatExemptKrw: 0,
      netPaymentKrw: 53000,
    },
    totalRefundedKrw: 0,
    remainingRefundableKrw: 53000,
    ledgerEntries,
    vouchers: [],
  };
}

describe("Partial refund helpers differential and incremental verification", () => {
  it("matches independent BigInt and Gregorian calendar oracle across 500 valid and adversarial inputs", async () => {
    const amountCandidates = fc.oneof(
      fc.bigInt({ min: -1000n, max: BigInt(Number.MAX_SAFE_INTEGER) + 1000n }).map((value) => value.toString()),
      fc.constantFrom(
        "",
        "   ",
        "0",
        "000",
        "000123",
        " 4500 ",
        "-100",
        "+100",
        "1000.0",
        "1000.5",
        "1e5",
        "1e21",
        "0x10",
        "0b101",
        "0o77",
        "1_000",
        "9007199254740991",
        "9007199254740992",
        "Infinity",
        "NaN"
      ),
      fc.string({ maxLength: 24 })
    );

    const dateCandidates = fc.oneof(
      fc.constantFrom(
        "",
        "   ",
        "not-a-date",
        "2026-02-28",
        "2026-02-29",
        "2024-02-29",
        "2026-02-30",
        "2026-04-31",
        "2026-13-01",
        "2026-00-10",
        " 2026-12-31 ",
        "2027-01-01"
      ),
      fc.string({ maxLength: 16 })
    );

    const reasonCandidates = fc.oneof(
      fc.constantFrom("", "  ", "부분 환불", "사".repeat(400), "사".repeat(401)),
      fc.string({ maxLength: 24 })
    );

    const idempotencyKeyCandidates = fc.oneof(
      fc.constantFrom("", "   ", "pref-key-1", "k".repeat(64), "k".repeat(65)),
      fc.string({ maxLength: 24 })
    );

    await fc.assert(
      fc.property(
        fc.record({
          refundDate: dateCandidates,
          refundAmount: amountCandidates,
          refundReason: reasonCandidates,
          refundIdempotencyKey: idempotencyKeyCandidates,
        }),
        (draft) => {
          const production = validatePartialRefundDraft(draft);
          const reference = referenceValidatePartialRefundDraft(draft);
          expect(production.ok).toBe(reference.ok);
          if (production.ok && reference.ok) {
            expect(production.payload.businessDate).toBe(reference.businessDate);
            expect(production.payload.refundAmountKrw).toBe(reference.refundAmountKrw);
            expect(production.payload.reason).toBe(reference.reason);
            expect(production.payload.idempotencyKey).toBe(reference.idempotencyKey);
          } else if (!production.ok) {
            expect(production.errorMessage.trim().length).toBeGreaterThan(0);
          }
        }
      ),
      { numRuns: 500 }
    );
  });

  it("generates monotonic <=64-char idempotency keys and formats both fresh and duplicate KRW notices", async () => {
    await fc.assert(
      fc.property(
        fc.stringMatching(/^[A-Za-z0-9_-]{1,80}$/),
        fc.integer({ min: 1, max: 12 }),
        fc.integer({ min: 1, max: 500_000 }),
        fc.integer({ min: 0, max: 500_000 }),
        (externalOrderId, stepCount, refundAmountKrw, remainingAmountKrw) => {
          const seenIdempotencyKeys = new Set<string>();
          for (let stepIndex = 0; stepIndex < stepCount; stepIndex += 1) {
            const ledgerCount = stepIndex + 1;
            const detail = makeSyntheticOrderDetail(externalOrderId, ledgerCount);
            const generatedKey = buildNextRefundIdempotencyKey(detail);

            expect(generatedKey).toBe(`pref-${externalOrderId.slice(-12)}-${ledgerCount + 1}`);
            expect(generatedKey.length).toBeLessThanOrEqual(64);
            expect(seenIdempotencyKeys.has(generatedKey)).toBe(false);
            seenIdempotencyKeys.add(generatedKey);

            const validated = validatePartialRefundDraft({
              refundDate: "2026-12-12",
              refundAmount: String(refundAmountKrw),
              refundReason: `분할 환불 ${stepIndex + 1}회차`,
              refundIdempotencyKey: generatedKey,
            });
            expect(validated.ok).toBe(true);
          }

          const freshNotice = formatPartialRefundNotice(false, refundAmountKrw, remainingAmountKrw);
          expect(freshNotice).toContain(formatKrw(refundAmountKrw));
          expect(freshNotice).toContain(formatKrw(remainingAmountKrw));
          expect(freshNotice).toContain("처리 완료");

          const duplicateNotice = formatPartialRefundNotice(true, refundAmountKrw, remainingAmountKrw);
          expect(duplicateNotice).toContain(formatKrw(refundAmountKrw));
          expect(duplicateNotice).toContain("동일 멱등 키");
        }
      ),
      { numRuns: 300 }
    );
  });

  it("builds order list query filters omitting empty values and trimming query text", async () => {
    await fc.assert(
      fc.property(
        fc.record<OrderFilterInputs>({
          fromDate: fc.constantFrom("", "2026-12-01"),
          toDate: fc.constantFrom("", "2026-12-31"),
          storeId: fc.constantFrom("", "store-1"),
          platformCode: fc.constantFrom("", "BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM"),
          statusFilter: fc.constantFrom("", "COMPLETED", "PARTIALLY_CANCELLED", "CANCELLED"),
          queryText: fc.oneof(fc.constantFrom("", "   ", "  ORD-99  "), fc.string({ maxLength: 20 })),
        }),
        (inputs) => {
          const filters = buildOrderListFilters(inputs);
          expect(filters.limit).toBe(100);
          expect(filters.from).toBe(inputs.fromDate || undefined);
          expect(filters.to).toBe(inputs.toDate || undefined);
          expect(filters.storeId).toBe(inputs.storeId || undefined);
          expect(filters.platformCode).toBe(inputs.platformCode || undefined);
          expect(filters.status).toBe(inputs.statusFilter || undefined);
          const trimmedQuery = inputs.queryText.trim();
          expect(filters.query).toBe(trimmedQuery.length > 0 ? trimmedQuery : undefined);
        }
      ),
      { numRuns: 300 }
    );
  });
});
