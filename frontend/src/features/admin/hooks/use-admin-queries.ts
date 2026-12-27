// ---
// title: frontend/src/features/admin/hooks/use-admin-queries.ts
// description: '관리자 콘솔의 매장·사용자·웹훅 비밀키·운영 상태·테넌트 UI 프로필 조회를 담당하는 데이터 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] useAdminConsole에서 조회 상태와 AbortController 라이프사이클을 변경 액션과 분리해
//   단일 책임 원칙과 300줄·복잡도 7 이하 기준을 지킨다.
// [동작] 초기 마운트·수동 새로고침 시 4개 관리 API를 병렬 조회하고, ui-profile 탭 활성 시 프로필을 지연 조회한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 보안 감사 로그 조회는 useComplianceAudit 훅이 독립 관리한다.

"use client";

import { type RefObject, useCallback, useEffect, useRef, useState } from "react";
import {
  apiClient,
  type AdminStoreView,
  type AdminUserView,
  type OpsStatusView,
  type TenantUiProfileView,
  type WebhookSecretSummaryView,
} from "@/api/client";
import { toErrorMessage } from "@/lib/errors";

export type AdminTabId = "stores" | "users" | "secrets" | "ops" | "compliance" | "ui-profile";

interface UseAdminQueriesOptions {
  readonly accessTokenRef: RefObject<string | null>;
  readonly userId: string | null;
  readonly scopedTenantId: string | null;
  readonly canWrite: boolean;
  readonly activeTab: AdminTabId;
  readonly notifyError: (message: string) => void;
}

function fetchAdminConsoleData(accessToken: string, signal: AbortSignal) {
  return Promise.all([
    apiClient.listAdminStores(accessToken, signal),
    apiClient.listAdminUsers(accessToken, signal),
    apiClient.listWebhookSecrets(accessToken, signal),
    apiClient.getAdminOpsStatus(accessToken, signal),
  ]);
}

function replaceAbortController(controllerRef: { current: AbortController | null }): AbortController {
  controllerRef.current?.abort();
  const nextController = new AbortController();
  controllerRef.current = nextController;
  return nextController;
}

export function useAdminQueries({
  accessTokenRef,
  userId,
  scopedTenantId,
  canWrite,
  activeTab,
  notifyError,
}: UseAdminQueriesOptions) {
  const [loading, setLoading] = useState(false);
  const [stores, setStores] = useState<AdminStoreView[]>([]);
  const [users, setUsers] = useState<AdminUserView[]>([]);
  const [secrets, setSecrets] = useState<WebhookSecretSummaryView[]>([]);
  const [opsStatus, setOpsStatus] = useState<OpsStatusView | null>(null);
  const [uiProfile, setUiProfile] = useState<TenantUiProfileView | null>(null);
  const abortControllerRef = useRef<AbortController | null>(null);

  const loadAll = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken || !canWrite) return;
    const controller = replaceAbortController(abortControllerRef);
    setLoading(true);
    try {
      const [storeList, userList, secretList, statusSnapshot] = await fetchAdminConsoleData(
        accessToken,
        controller.signal
      );
      if (controller.signal.aborted) return;
      setStores(storeList);
      setUsers(userList);
      setSecrets(secretList);
      setOpsStatus(statusSnapshot);
    } catch (error) {
      if (!controller.signal.aborted) {
        notifyError(toErrorMessage(error, "운영 관리 데이터 조회에 실패했습니다."));
      }
    } finally {
      if (!controller.signal.aborted) {
        setLoading(false);
      }
    }
  }, [accessTokenRef, canWrite, notifyError]);

  const abortPendingLoad = useCallback(() => {
    abortControllerRef.current?.abort();
  }, []);

  useEffect(() => {
    if (!userId || !canWrite) return;
    void loadAll();
    return abortPendingLoad;
  }, [userId, canWrite, loadAll, abortPendingLoad]);

  useEffect(() => {
    const accessToken = accessTokenRef.current;
    if (activeTab !== "ui-profile" || !canWrite || !userId || !accessToken) return;
    const controller = new AbortController();
    apiClient
      .getTenantUiProfile(accessToken, scopedTenantId ?? undefined, controller.signal)
      .then((loadedProfile) => {
        if (!controller.signal.aborted) {
          setUiProfile(loadedProfile);
        }
      })
      .catch((error: unknown) => {
        if (!controller.signal.aborted) {
          notifyError(toErrorMessage(error, "테넌트 UI 프로필 조회에 실패했습니다."));
        }
      });
    return () => controller.abort();
  }, [activeTab, canWrite, userId, scopedTenantId, accessTokenRef, notifyError]);

  return {
    loading,
    stores,
    setStores,
    users,
    setUsers,
    secrets,
    opsStatus,
    uiProfile,
    setUiProfile,
    loadAll,
  };
}
