// ---
// title: frontend/src/features/admin/hooks/use-admin-directory-actions.ts
// description: '관리자 콘솔의 매장 등록/상태 변경과 사용자 생성/활성화/잠금 해제/MFA 초기화 액션 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 매장·사용자 디렉토리 변경 액션을 운영 작업(비밀키 회전·보존 정리)과 분리해
//   훅당 책임과 총 순환 복잡도를 낮춘다.
// [동작] 각 관리자 API 호출 성공 시 로컬 목록 상태를 즉시 갱신하고 결과 토스트를 발행한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 쓰기 권한 최종 강제는 백엔드 @PreAuthorize에 의존한다.

"use client";

import { type Dispatch, type SetStateAction, useCallback } from "react";
import { apiClient, type AdminStoreView, type AdminUserView } from "@/api/client";
import { toErrorMessage } from "@/lib/errors";

interface UseAdminDirectoryActionsOptions {
  readonly accessToken: string | null;
  readonly canWrite: boolean;
  readonly setStores: Dispatch<SetStateAction<AdminStoreView[]>>;
  readonly setUsers: Dispatch<SetStateAction<AdminUserView[]>>;
  readonly notify: (kind: "success" | "error" | "info", message: string) => void;
}

function replaceById<Item extends { readonly id: string }>(
  items: Item[],
  updated: Item
): Item[] {
  return items.map((existing) => (existing.id === updated.id ? updated : existing));
}

export function useAdminDirectoryActions({
  accessToken,
  canWrite,
  setStores,
  setUsers,
  notify,
}: UseAdminDirectoryActionsOptions) {
  const createStore = useCallback(
    async (payload: { storeCode: string; name: string; businessRegistrationNo: string }) => {
      if (!accessToken || !canWrite) return;
      try {
        const createdStore = await apiClient.createAdminStore(accessToken, payload);
        setStores((previousStores) => [...previousStores, createdStore]);
        notify("success", `매장 ${createdStore.name} (${createdStore.storeCode}) 등록을 완료했습니다.`);
      } catch (error) {
        notify("error", toErrorMessage(error, "매장 등록에 실패했습니다."));
      }
    },
    [accessToken, canWrite, notify, setStores]
  );

  const toggleStoreStatus = useCallback(
    async (store: AdminStoreView, nextStatus: "ACTIVE" | "INACTIVE" | "CLOSED") => {
      if (!accessToken || !canWrite) return;
      try {
        const updatedStore = await apiClient.updateAdminStore(accessToken, store.id, {
          name: store.name,
          businessRegistrationNo: store.businessRegistrationNo,
          status: nextStatus,
        });
        setStores((previousStores) => replaceById(previousStores, updatedStore));
        notify("success", `매장 ${updatedStore.storeCode} 상태를 ${updatedStore.status}(으)로 변경했습니다.`);
      } catch (error) {
        notify("error", toErrorMessage(error, "매장 상태 변경에 실패했습니다."));
      }
    },
    [accessToken, canWrite, notify, setStores]
  );

  const createUser = useCallback(
    async (payload: {
      email: string;
      password: string;
      role: "TENANT_ADMIN" | "FINANCE_VIEWER";
    }) => {
      if (!accessToken || !canWrite) return;
      try {
        const createdUser = await apiClient.createAdminUser(accessToken, payload);
        setUsers((previousUsers) => [...previousUsers, createdUser]);
        notify("success", `사용자 ${createdUser.email} (${createdUser.role}) 계정을 생성했습니다.`);
      } catch (error) {
        notify("error", toErrorMessage(error, "사용자 생성에 실패했습니다."));
      }
    },
    [accessToken, canWrite, notify, setUsers]
  );

  const toggleUserEnabled = useCallback(
    async (targetUser: AdminUserView) => {
      if (!accessToken || !canWrite) return;
      try {
        const updatedUser = await apiClient.updateAdminUser(accessToken, targetUser.id, {
          role: targetUser.role,
          enabled: !targetUser.enabled,
        });
        setUsers((previousUsers) => replaceById(previousUsers, updatedUser));
        notify("success", `사용자 ${updatedUser.email} 계정을 ${updatedUser.enabled ? "활성화" : "비활성화"}했습니다.`);
      } catch (error) {
        notify("error", toErrorMessage(error, "사용자 상태 변경에 실패했습니다."));
      }
    },
    [accessToken, canWrite, notify, setUsers]
  );

  const unlockUser = useCallback(
    async (targetUser: AdminUserView) => {
      if (!accessToken || !canWrite) return;
      try {
        const updatedUser = await apiClient.unlockAdminUser(accessToken, targetUser.id);
        setUsers((previousUsers) => replaceById(previousUsers, updatedUser));
        notify("success", `사용자 ${updatedUser.email}의 로그인 잠금을 해제했습니다.`);
      } catch (error) {
        notify("error", toErrorMessage(error, "계정 잠금 해제에 실패했습니다."));
      }
    },
    [accessToken, canWrite, notify, setUsers]
  );

  const resetUserMfa = useCallback(
    async (targetUser: AdminUserView) => {
      if (!accessToken || !canWrite) return;
      try {
        const updatedUser = await apiClient.resetAdminUserMfa(accessToken, targetUser.id);
        setUsers((previousUsers) => replaceById(previousUsers, updatedUser));
        notify("success", `사용자 ${updatedUser.email}의 2차 인증(TOTP)을 초기화하고 기존 세션을 폐기했습니다.`);
      } catch (error) {
        notify("error", toErrorMessage(error, "2차 인증 초기화에 실패했습니다."));
      }
    },
    [accessToken, canWrite, notify, setUsers]
  );

  return {
    createStore,
    toggleStoreStatus,
    createUser,
    toggleUserEnabled,
    unlockUser,
    resetUserMfa,
  };
}
