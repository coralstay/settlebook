// ---
// title: frontend/src/features/reconciliation/model/period-validation.test.ts
// description: '수동 보정 전표(ADJUSTMENT) 입력 검증·요청 정규화·알림 포맷 순수 함수 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 수동 보정 전표 입력 검증과 공백 제거·정수 절삭 규칙을 UI 없이 빠르게 검증한다.
// [동작] 누락 매장·비양수 금액·공백 사유 차단 및 정상 요청 변환과 중복 알림 메시지를 단언한다.
// [확인] npm --prefix frontend run test -- src/features/reconciliation/model/period-validation.test.ts
// [한계] 회계 마감일 잠금 검사는 백엔드 AccountingPeriodService가 수행한다.

import { describe, expect, it } from "vitest";
import {
  formatManualAdjustmentNotice,
  toManualAdjustmentRequest,
  validateManualAdjustmentDraft,
  type ManualAdjustmentDraft,
} from "./period-validation";

const BASE_DRAFT: ManualAdjustmentDraft = {
  storeId: "store-1",
  businessDate: "2026-12-25",
  debitAccountCode: " 1080 ",
  debitAccountName: " 외상매출금 ",
  creditAccountCode: " 4010 ",
  creditAccountName: " 과세매출 ",
  amountKrw: 15000.7,
  reason: " 프로모션 차액 정정 ",
  idempotencyKey: " adj-2026-12-25-01 ",
};

describe("period-validation", () => {
  it("validates required storeId, positive amount, reason, and idempotencyKey", () => {
    expect(validateManualAdjustmentDraft({ ...BASE_DRAFT, storeId: "" })).toBe(
      "매장과 양수 금액(원)을 정확히 입력하세요."
    );
    expect(validateManualAdjustmentDraft({ ...BASE_DRAFT, amountKrw: -100 })).toBe(
      "매장과 양수 금액(원)을 정확히 입력하세요."
    );
    expect(validateManualAdjustmentDraft({ ...BASE_DRAFT, reason: "  " })).toBe(
      "보정 사유와 멱등 키를 모두 입력해야 합니다."
    );
    expect(validateManualAdjustmentDraft(BASE_DRAFT)).toBeNull();
  });

  it("trims account fields and truncates KRW amount to integer", () => {
    expect(toManualAdjustmentRequest(BASE_DRAFT)).toEqual({
      storeId: "store-1",
      businessDate: "2026-12-25",
      debitAccountCode: "1080",
      debitAccountName: "외상매출금",
      creditAccountCode: "4010",
      creditAccountName: "과세매출",
      amountKrw: 15000,
      reason: "프로모션 차액 정정",
      idempotencyKey: "adj-2026-12-25-01",
    });
  });

  it("formats duplicate vs posted manual adjustment notices", () => {
    expect(formatManualAdjustmentNotice(true, 10000, "SOLO_OPERATOR")).toContain("동일 멱등 키");
    expect(formatManualAdjustmentNotice(false, 10000, "SOLO_OPERATOR")).toContain("SOLO_OPERATOR");
  });
});
