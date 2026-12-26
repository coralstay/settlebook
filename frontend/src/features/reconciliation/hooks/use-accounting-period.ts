// ---
// title: frontend/src/features/reconciliation/hooks/use-accounting-period.ts
// description: '회계 기간 마감 상태·매장 목록 조회와 마감·해제·수동 보정 전표 발행 명령을 캡슐화하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] AccountingPeriodPanel에서 비동기 로딩·중복 제출 방지·오류 알림 로직을 분리하고
//   입력 검증을 period-validation.ts로 위임해 훅 복잡도를 7 이하로 관리한다.
// [동작] useAsyncResource로 회계 기간 상태와 매장 목록을 병렬 조회하고, useAsyncAction으로 마감·해제·
//   수동 보정 분개 발행 명령을 안전하게 실행한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 쓰기 권한 최종 검증은 백엔드 @PreAuthorize가 강제한다.

"use client";

import { apiClient, type AccountingPeriodStatusView, type StoreView } from "@/api/client";
import { useAuth } from "@/features/auth";
import {
  formatManualAdjustmentNotice,
  type ManualAdjustmentDraft,
  toManualAdjustmentRequest,
  validateManualAdjustmentDraft,
} from "@/features/reconciliation/model/period-validation";
import { useAsyncAction } from "@/hooks/use-async-action";
import { useAsyncResource } from "@/hooks/use-async-resource";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

export type { ManualAdjustmentDraft };

interface PeriodSnapshot {
  readonly status: AccountingPeriodStatusView;
  readonly stores: StoreView[];
}

async function fetchPeriodSnapshot(accessToken: string | null): Promise<PeriodSnapshot> {
  if (!accessToken) {
    throw new Error("인증 세션이 없습니다.");
  }
  const [status, stores] = await Promise.all([
    apiClient.getAccountingPeriods(accessToken),
    apiClient.listStores(accessToken),
  ]);
  return { status, stores };
}

function unwrapPeriodSnapshot(snapshot: PeriodSnapshot | null) {
  if (snapshot === null) {
    return { status: null, stores: [] as StoreView[] };
  }
  return snapshot;
}

export function useAccountingPeriod() {
  const { session, activeTenantId, canWrite, notify } = useAuth();
  const accessToken = session?.accessToken ?? null;
  const accessTokenRef = useStableAccessToken(accessToken);
  const onError = (message: string) => notify("error", message);

  const resource = useAsyncResource<PeriodSnapshot>({
    enabled: accessToken !== null,
    queryKey: `accounting-period:${session?.userId ?? "anonymous"}:${activeTenantId ?? "self"}`,
    load: () => fetchPeriodSnapshot(accessTokenRef.current),
    fallbackError: "회계 기간 상태 조회에 실패했습니다.",
    onError,
  });

  const closePeriodAction = useAsyncAction(
    async (closeDate: string, reason: string) => {
      if (!accessToken || !canWrite) return false;
      const periodEvent = await apiClient.closeAccountingPeriod(accessToken, closeDate, reason);
      notify("success", `${periodEvent.closedThroughDate ?? closeDate} 기준 회계 기간 마감이 확정되었습니다.`);
      resource.reload();
      return true;
    },
    { fallbackError: "회계 기간 마감에 실패했습니다.", onError }
  );

  const reopenPeriodAction = useAsyncAction(
    async (reason: string) => {
      if (!accessToken || !canWrite) return false;
      await apiClient.reopenAccountingPeriod(accessToken, null, reason);
      notify("success", "회계 기간 잠금이 전체 해제되었습니다 (불변 감사 로그 기록 완료).");
      resource.reload();
      return true;
    },
    { fallbackError: "회계 기간 마감 해제에 실패했습니다.", onError }
  );

  const createAdjustmentAction = useAsyncAction(
    async (draft: ManualAdjustmentDraft) => {
      if (!accessToken || !canWrite) return false;
      const result = await apiClient.createManualAdjustment(
        accessToken,
        toManualAdjustmentRequest(draft)
      );
      notify(
        "success",
        formatManualAdjustmentNotice(result.duplicateIgnored, result.amountKrw, result.approvalMode)
      );
      return true;
    },
    { fallbackError: "수동 보정 전표 기장에 실패했습니다.", onError }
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
    const validationError = validateManualAdjustmentDraft(draft);
    if (validationError !== null) {
      notify("error", validationError);
      return Promise.resolve(false);
    }
    return createAdjustmentAction.run(draft);
  }

  const snapshot = unwrapPeriodSnapshot(resource.data);

  return {
    canWrite,
    status: snapshot.status,
    stores: snapshot.stores,
    isLoading: resource.isLoading,
    reload: resource.reload,
    submittingPeriod: closePeriodAction.isRunning || reopenPeriodAction.isRunning,
    submittingAdj: createAdjustmentAction.isRunning,
    closePeriod,
    reopenPeriod,
    createAdjustment,
  };
}
