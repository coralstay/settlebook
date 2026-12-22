// ---
// title: frontend/src/components/reconciliation/use-accounting-period.ts
// description: '회계 기간 마감 상태·매장 목록 조회와 마감·해제·수동 보정 전표 발행 명령을 캡슐화하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] AccountingPeriodPanel에서 비동기 로딩·중복 제출 방지·오류 알림 로직을 분리해
//   회계 기간 UI를 간결하고 읽기 쉬운 조합 컴포넌트로 유지한다.
// [동작] useAsyncResource로 회계 기간 상태와 매장 목록을 병렬 조회하고, useAsyncAction으로 마감·해제·
//   수동 보정 분개 발행 명령을 안전하게 실행한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 쓰기 권한 최종 검증은 백엔드 @PreAuthorize가 강제한다.

"use client";

import { apiClient, type AccountingPeriodStatusView, type StoreView } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { useAsyncAction } from "@/hooks/use-async-action";
import { useAsyncResource } from "@/hooks/use-async-resource";
import { formatKrw } from "@/lib/format";

interface PeriodSnapshot {
  readonly status: AccountingPeriodStatusView;
  readonly stores: StoreView[];
}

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

export function useAccountingPeriod() {
  const { session, canWrite, notify } = useAuth();
  const accessToken = session?.accessToken ?? null;

  const resource = useAsyncResource<PeriodSnapshot>({
    enabled: accessToken !== null,
    queryKey: accessToken ?? "anonymous",
    load: async () => {
      if (!accessToken) {
        throw new Error("인증 세션이 없습니다.");
      }
      const [status, stores] = await Promise.all([
        apiClient.getAccountingPeriods(accessToken),
        apiClient.listStores(accessToken),
      ]);
      return { status, stores };
    },
    fallbackError: "회계 기간 상태 조회에 실패했습니다.",
    onError: (msg) => notify("error", msg),
  });

  const closePeriodAction = useAsyncAction(
    async (closeDate: string, reason: string) => {
      if (!accessToken || !canWrite) return false;
      const ev = await apiClient.closeAccountingPeriod(accessToken, closeDate, reason);
      notify("success", `${ev.closedThroughDate ?? closeDate} 기준 회계 기간 마감이 확정되었습니다.`);
      resource.reload();
      return true;
    },
    { fallbackError: "회계 기간 마감에 실패했습니다.", onError: (msg) => notify("error", msg) }
  );

  const reopenPeriodAction = useAsyncAction(
    async (reason: string) => {
      if (!accessToken || !canWrite) return false;
      await apiClient.reopenAccountingPeriod(accessToken, null, reason);
      notify("success", "회계 기간 잠금이 전체 해제되었습니다 (불변 감사 로그 기록 완료).");
      resource.reload();
      return true;
    },
    { fallbackError: "회계 기간 마감 해제에 실패했습니다.", onError: (msg) => notify("error", msg) }
  );

  const createAdjustmentAction = useAsyncAction(
    async (draft: ManualAdjustmentDraft) => {
      if (!accessToken || !canWrite) return false;
      const res = await apiClient.createManualAdjustment(accessToken, {
        storeId: draft.storeId,
        businessDate: draft.businessDate,
        debitAccountCode: draft.debitAccountCode.trim(),
        debitAccountName: draft.debitAccountName.trim(),
        creditAccountCode: draft.creditAccountCode.trim(),
        creditAccountName: draft.creditAccountName.trim(),
        amountKrw: Math.trunc(draft.amountKrw),
        reason: draft.reason.trim(),
        idempotencyKey: draft.idempotencyKey.trim(),
      });
      notify(
        "success",
        res.duplicateIgnored
          ? `동일 멱등 키의 기존 보정 전표를 반환했습니다 (${formatKrw(res.amountKrw)}).`
          : `수동 보정 전표(ADJUSTMENT)가 기장되었습니다 (${formatKrw(res.amountKrw)}, ${res.approvalMode}).`
      );
      return true;
    },
    { fallbackError: "수동 보정 전표 기장에 실패했습니다.", onError: (msg) => notify("error", msg) }
  );

  function closePeriod(closeDate: string, reason: string): Promise<boolean | undefined> {
    if (!accessToken || !canWrite) return Promise.resolve(false);
    const trimmed = reason.trim();
    if (!trimmed) {
      notify("error", "회계 기간 마감 사유를 입력해야 합니다.");
      return Promise.resolve(false);
    }
    return closePeriodAction.run(closeDate, trimmed);
  }

  function reopenPeriod(reason: string): Promise<boolean | undefined> {
    if (!accessToken || !canWrite) return Promise.resolve(false);
    const trimmed = reason.trim();
    if (!trimmed) {
      notify("error", "회계 기간 마감 해제 사유를 입력해야 합니다.");
      return Promise.resolve(false);
    }
    return reopenPeriodAction.run(trimmed);
  }

  function createAdjustment(draft: ManualAdjustmentDraft): Promise<boolean | undefined> {
    if (!accessToken || !canWrite) return Promise.resolve(false);
    if (!draft.storeId || !Number.isFinite(draft.amountKrw) || draft.amountKrw <= 0) {
      notify("error", "매장과 양수 금액(원)을 정확히 입력하세요.");
      return Promise.resolve(false);
    }
    if (!draft.reason.trim() || !draft.idempotencyKey.trim()) {
      notify("error", "보정 사유와 멱등 키를 모두 입력해야 합니다.");
      return Promise.resolve(false);
    }
    return createAdjustmentAction.run(draft);
  }

  return {
    canWrite,
    status: resource.data?.status ?? null,
    stores: resource.data?.stores ?? [],
    isLoading: resource.isLoading,
    reload: resource.reload,
    submittingPeriod: closePeriodAction.isRunning || reopenPeriodAction.isRunning,
    submittingAdj: createAdjustmentAction.isRunning,
    closePeriod,
    reopenPeriod,
    createAdjustment,
  };
}
