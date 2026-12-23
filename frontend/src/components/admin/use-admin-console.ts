// ---
// title: frontend/src/components/admin/use-admin-console.ts
// description: '관리자 콘솔(매장·사용자·웹훅 비밀키·보존 점검·테넌트 UI 프로필) 상태 조회와 쓰기 액션을 캡슐화하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] admin/page.tsx에 11개 상태 훅과 9개 변경 핸들러가 혼재되면 탭 레이아웃 가독성이 떨어지고
//   단일 책임이 흐려지므로 데이터 수명 주기·오류 알림·변경 로직을 전용 피처 훅으로 분리한다.
// [동작] AbortController 기반 병렬 조회(loadAll)와 UI 프로필 지연 조회를 관리하고,
//   매장·사용자·웹훅 비밀키 회전·보존 정리·UI 프로필 저장 핸들러를 선언적 페이지에 제공한다.
// [확인] src/app/admin/page.test.tsx(Vitest), e2e/admin-console.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 보안 감사 탭(ComplianceAuditTab)의 세부 상태는 기존 use-compliance-audit.ts 훅이 독립 관리한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import {
  apiClient,
  type AdminStoreView,
  type AdminUserView,
  type OpsStatusView,
  type RetentionPurgeSummary,
  type RotateWebhookSecretResponse,
  type TenantUiProfileView,
  type UpdateTenantUiProfileRequest,
  type WebhookSecretSummaryView,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { useStableAccessToken } from "@/lib/use-stable-access-token";

export type AdminTabId = "stores" | "users" | "secrets" | "ops" | "compliance" | "ui-profile";

export function useAdminConsole() {
  const { session, canWrite, refreshCapabilities, notify } = useAuth();
  const [activeTab, setActiveTab] = useState<AdminTabId>("stores");
  const [loading, setLoading] = useState(false);

  const [stores, setStores] = useState<AdminStoreView[]>([]);
  const [users, setUsers] = useState<AdminUserView[]>([]);
  const [secrets, setSecrets] = useState<WebhookSecretSummaryView[]>([]);
  const [opsStatus, setOpsStatus] = useState<OpsStatusView | null>(null);
  const [uiProfile, setUiProfile] = useState<TenantUiProfileView | null>(null);
  const [savingUiProfile, setSavingUiProfile] = useState(false);
  const [lastPurge, setLastPurge] = useState<RetentionPurgeSummary | null>(null);
  const [rotatedSecretOnce, setRotatedSecretOnce] = useState<RotateWebhookSecretResponse | null>(null);
  const [rotatingPlatform, setRotatingPlatform] = useState<string | null>(null);
  const [purging, setPurging] = useState(false);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const abortControllerRef = useRef<AbortController | null>(null);
  const userId = session?.userId ?? null;

  const loadAll = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken || !canWrite) return;
    abortControllerRef.current?.abort();
    const controller = new AbortController();
    abortControllerRef.current = controller;
    setLoading(true);
    try {
      const [storeList, userList, secretList, statusSnapshot] = await Promise.all([
        apiClient.listAdminStores(accessToken, controller.signal),
        apiClient.listAdminUsers(accessToken, controller.signal),
        apiClient.listWebhookSecrets(accessToken, controller.signal),
        apiClient.getAdminOpsStatus(accessToken, controller.signal),
      ]);
      if (controller.signal.aborted) return;
      setStores(storeList);
      setUsers(userList);
      setSecrets(secretList);
      setOpsStatus(statusSnapshot);
    } catch (error) {
      if (controller.signal.aborted) return;
      notify("error", error instanceof Error ? error.message : "운영 관리 데이터 조회에 실패했습니다.");
    } finally {
      if (!controller.signal.aborted) {
        setLoading(false);
      }
    }
  }, [accessTokenRef, canWrite, notify]);

  useEffect(() => {
    if (!userId || !canWrite) return;
    void loadAll();
    return () => {
      abortControllerRef.current?.abort();
    };
  }, [userId, canWrite, loadAll]);

  useEffect(() => {
    if (activeTab !== "ui-profile" || !canWrite || !userId) return;
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    const controller = new AbortController();
    apiClient
      .getTenantUiProfile(accessToken, undefined, controller.signal)
      .then((loadedProfile) => setUiProfile(loadedProfile))
      .catch((error: unknown) => {
        if (!controller.signal.aborted) {
          notify("error", error instanceof Error ? error.message : "테넌트 UI 프로필 조회에 실패했습니다.");
        }
      });
    return () => controller.abort();
  }, [activeTab, canWrite, userId, accessTokenRef, notify]);

  async function saveUiProfile(updateRequest: UpdateTenantUiProfileRequest) {
    if (!session || !canWrite) return;
    setSavingUiProfile(true);
    try {
      const updatedProfile = await apiClient.updateTenantUiProfile(session.accessToken, updateRequest);
      setUiProfile(updatedProfile);
      await refreshCapabilities();
      notify("success", `테넌트 UI 프로필(${updatedProfile.brandAccentToken} · v${updatedProfile.version})이 저장되었습니다.`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "테넌트 UI 프로필 저장에 실패했습니다.");
    } finally {
      setSavingUiProfile(false);
    }
  }

  async function createStore(payload: { storeCode: string; name: string; businessRegistrationNo: string }) {
    if (!session || !canWrite) return;
    try {
      const createdStore = await apiClient.createAdminStore(session.accessToken, payload);
      setStores((previousStores) => [...previousStores, createdStore]);
      notify("success", `매장 ${createdStore.name} (${createdStore.storeCode}) 등록을 완료했습니다.`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "매장 등록에 실패했습니다.");
    }
  }

  async function toggleStoreStatus(store: AdminStoreView, nextStatus: "ACTIVE" | "INACTIVE" | "CLOSED") {
    if (!session || !canWrite) return;
    try {
      const updatedStore = await apiClient.updateAdminStore(session.accessToken, store.id, {
        name: store.name,
        businessRegistrationNo: store.businessRegistrationNo,
        status: nextStatus,
      });
      setStores((previousStores) =>
        previousStores.map((existingStore) => (existingStore.id === updatedStore.id ? updatedStore : existingStore))
      );
      notify("success", `매장 ${updatedStore.storeCode} 상태를 ${updatedStore.status}(으)로 변경했습니다.`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "매장 상태 변경에 실패했습니다.");
    }
  }

  async function createUser(payload: {
    email: string;
    password: string;
    role: "TENANT_ADMIN" | "FINANCE_VIEWER";
  }) {
    if (!session || !canWrite) return;
    try {
      const createdUser = await apiClient.createAdminUser(session.accessToken, payload);
      setUsers((previousUsers) => [...previousUsers, createdUser]);
      notify("success", `사용자 ${createdUser.email} (${createdUser.role}) 계정을 생성했습니다.`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "사용자 생성에 실패했습니다.");
    }
  }

  async function toggleUserEnabled(targetUser: AdminUserView) {
    if (!session || !canWrite) return;
    try {
      const updatedUser = await apiClient.updateAdminUser(session.accessToken, targetUser.id, {
        role: targetUser.role,
        enabled: !targetUser.enabled,
      });
      setUsers((previousUsers) =>
        previousUsers.map((existingUser) => (existingUser.id === updatedUser.id ? updatedUser : existingUser))
      );
      notify("success", `사용자 ${updatedUser.email} 계정을 ${updatedUser.enabled ? "활성화" : "비활성화"}했습니다.`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "사용자 상태 변경에 실패했습니다.");
    }
  }

  async function unlockUser(targetUser: AdminUserView) {
    if (!session || !canWrite) return;
    try {
      const updatedUser = await apiClient.unlockAdminUser(session.accessToken, targetUser.id);
      setUsers((previousUsers) =>
        previousUsers.map((existingUser) => (existingUser.id === updatedUser.id ? updatedUser : existingUser))
      );
      notify("success", `사용자 ${updatedUser.email}의 로그인 잠금을 해제했습니다.`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "계정 잠금 해제에 실패했습니다.");
    }
  }

  async function resetUserMfa(targetUser: AdminUserView) {
    if (!session || !canWrite) return;
    try {
      const updatedUser = await apiClient.resetAdminUserMfa(session.accessToken, targetUser.id);
      setUsers((previousUsers) =>
        previousUsers.map((existingUser) => (existingUser.id === updatedUser.id ? updatedUser : existingUser))
      );
      notify("success", `사용자 ${updatedUser.email}의 2차 인증(TOTP)을 초기화하고 기존 세션을 폐기했습니다.`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "2차 인증 초기화에 실패했습니다.");
    }
  }

  async function rotateSecret(platformCode: string) {
    if (!session || !canWrite || rotatingPlatform) return;
    setRotatingPlatform(platformCode);
    try {
      const rotatedSecret = await apiClient.rotateWebhookSecret(session.accessToken, platformCode);
      setRotatedSecretOnce(rotatedSecret);
      notify("success", `${platformCode} 웹훅 HMAC 비밀키를 즉시 회전했습니다. 아래 1회성 평문 키를 안전하게 복사하세요.`);
      await loadAll();
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "웹훅 비밀키 회전에 실패했습니다.");
    } finally {
      setRotatingPlatform(null);
    }
  }

  async function triggerRetentionPurge() {
    if (!session || !canWrite || purging) return;
    setPurging(true);
    try {
      const purgeSummary = await apiClient.triggerRetentionPurge(session.accessToken);
      setLastPurge(purgeSummary);
      notify(
        "success",
        `보존 정리 완료 · 만료 토큰 ${purgeSummary.purgedExpiredRefreshTokens}건, 완료 아웃박스 ${purgeSummary.purgedPublishedOutboxEvents}건, UX 텔레메트리 ${purgeSummary.purgedUxTelemetryEvents}건 정리`
      );
      await loadAll();
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "보존 정리 실행에 실패했습니다.");
    } finally {
      setPurging(false);
    }
  }

  return {
    session,
    canWrite,
    notify,
    activeTab,
    setActiveTab,
    loading,
    stores,
    users,
    secrets,
    opsStatus,
    uiProfile,
    savingUiProfile,
    lastPurge,
    rotatedSecretOnce,
    rotatingPlatform,
    purging,
    loadAll,
    saveUiProfile,
    createStore,
    toggleStoreStatus,
    createUser,
    toggleUserEnabled,
    unlockUser,
    resetUserMfa,
    rotateSecret,
    dismissRotatedSecret: () => setRotatedSecretOnce(null),
    triggerRetentionPurge,
  };
}
