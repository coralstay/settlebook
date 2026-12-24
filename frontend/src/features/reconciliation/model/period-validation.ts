// ---
// title: frontend/src/features/reconciliation/model/period-validation.ts
// description: '회계 기간 마감·해제 사유 검증과 수동 보정 전표(ADJUSTMENT) 입력 검증·페이로드 변환 도우미'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] useAccountingPeriod 훅에서 입력 검증·페이로드 정규화·알림 메시지 조립 로직을 순수 함수로 분리해
//   훅 본문의 순환 복잡도를 7 이하로 유지한다.
// [동작] 수동 보정 전표 드래프트를 검증하고 API 요청 객체로 정규화한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 차변·대변 계정과목 유효성은 백엔드 도메인 규칙에서 최종 검증한다.

import { formatKrw } from "@/lib/format";

export interface ManualAdjustmentDraft {
  readonly storeId: string;
  readonly businessDate: string;
  readonly debitAccountCode: string;
  readonly debitAccountName: string;
  readonly creditAccountCode: string;
  readonly creditAccountName: string;
  readonly amountKrw: number;
  readonly reason: string;
  readonly idempotencyKey: string;
}

export function validateManualAdjustmentDraft(draft: ManualAdjustmentDraft): string | null {
  if (!draft.storeId || !Number.isFinite(draft.amountKrw) || draft.amountKrw <= 0) {
    return "매장과 양수 금액(원)을 정확히 입력하세요.";
  }
  if (!draft.reason.trim() || !draft.idempotencyKey.trim()) {
    return "보정 사유와 멱등 키를 모두 입력해야 합니다.";
  }
  return null;
}

export function toManualAdjustmentRequest(draft: ManualAdjustmentDraft) {
  return {
    storeId: draft.storeId,
    businessDate: draft.businessDate,
    debitAccountCode: draft.debitAccountCode.trim(),
    debitAccountName: draft.debitAccountName.trim(),
    creditAccountCode: draft.creditAccountCode.trim(),
    creditAccountName: draft.creditAccountName.trim(),
    amountKrw: Math.trunc(draft.amountKrw),
    reason: draft.reason.trim(),
    idempotencyKey: draft.idempotencyKey.trim(),
  };
}

export function formatManualAdjustmentNotice(
  duplicateIgnored: boolean,
  amountKrw: number,
  approvalMode: string
): string {
  if (duplicateIgnored) {
    return `동일 멱등 키의 기존 보정 전표를 반환했습니다 (${formatKrw(amountKrw)}).`;
  }
  return `수동 보정 전표(ADJUSTMENT)가 기장되었습니다 (${formatKrw(amountKrw)}, ${approvalMode}).`;
}
