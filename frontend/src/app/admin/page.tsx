// ---
// title: frontend/src/app/admin/page.tsx
// description: '가맹점·사용자(잠금해제/MFA 초기화)·웹훅 비밀키 회전·운영 보존 점검·보안 감사/규제 준수 5탭 관리자 콘솔 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-22'
// ---
// [왜] 프랜차이즈 운영자가 매장·사용자·잠금 해제·MFA 초기화·웹훅 HMAC 비밀키 회전·운영 보존 정리·보안 감사 월간
//   점검·데이터 이식성 반환·오프보딩을 단일 콘솔에서 수행하되, 각 탭을 독립 컴포넌트로 분리해 가독성을 확보해야 한다.
// [동작] 관리자 권한(canWrite)일 때만 /api/v1/admin/* 데이터를 병렬 로드해 5개 탭 컴포넌트(StoresTab·UsersTab·
//   SecretsTab·OpsTab·ComplianceAuditTab)에 위임하고, 읽기 전용 계정(FINANCE_VIEWER)에게는 안내만 표시한다.
// [확인] src/app/admin/page.test.tsx(Vitest), e2e/admin-console.spec.ts(Playwright OpenAPI 3.1 계약 검증)로 확인한다.
// [한계] 신규 테넌트 자체 온보딩은 지원하지 않으며 로그인된 현재 테넌트 소속 자원만 관리한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Activity, Building2, KeyRound, Lock, Palette, RefreshCw, ShieldCheck, Users } from "lucide-react";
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
import { ComplianceAuditTab } from "@/components/admin/compliance-audit-tab";
import { OpsTab } from "@/components/admin/ops-tab";
import { SecretsTab } from "@/components/admin/secrets-tab";
import { StoresTab } from "@/components/admin/stores-tab";
import { UiProfileTab } from "@/components/admin/ui-profile-tab";
import { UsersTab } from "@/components/admin/users-tab";
import { useAuth } from "@/components/auth-provider";
import { PageContextGuide } from "@/components/page-context-guide";
import { ADMIN_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { cn } from "@/lib/format";
import { useStableAccessToken } from "@/lib/use-stable-access-token";

type AdminTab = "stores" | "users" | "secrets" | "ops" | "compliance" | "ui-profile";

const ADMIN_TABS = [
  { id: "stores" as const, label: "매장 관리", icon: Building2 },
  { id: "users" as const, label: "사용자 · 권한", icon: Users },
  { id: "secrets" as const, label: "웹훅 HMAC 비밀키", icon: KeyRound },
  { id: "ops" as const, label: "운영 · 보존 점검", icon: Activity },
  { id: "compliance" as const, label: "보안 감사 · 규제 준수", icon: ShieldCheck },
  { id: "ui-profile" as const, label: "브랜드 · 메뉴 설정", icon: Palette },
];

export default function AdminPage() {
  const { session, canWrite, refreshCapabilities, notify } = useAuth();
  const [activeTab, setActiveTab] = useState<AdminTab>("stores");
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
  const abortRef = useRef<AbortController | null>(null);
  const userId = session?.userId ?? null;

  const loadAll = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token || !canWrite) return;
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    setLoading(true);
    try {
      const [storeList, userList, secretList, status] = await Promise.all([
        apiClient.listAdminStores(token, controller.signal),
        apiClient.listAdminUsers(token, controller.signal),
        apiClient.listWebhookSecrets(token, controller.signal),
        apiClient.getAdminOpsStatus(token, controller.signal),
      ]);
      if (controller.signal.aborted) return;
      setStores(storeList);
      setUsers(userList);
      setSecrets(secretList);
      setOpsStatus(status);
    } catch (err) {
      if (controller.signal.aborted) return;
      notify("error", err instanceof Error ? err.message : "운영 관리 데이터 조회에 실패했습니다.");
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
      abortRef.current?.abort();
    };
  }, [userId, canWrite, loadAll]);

  useEffect(() => {
    if (activeTab !== "ui-profile" || !canWrite || !userId) return;
    const token = accessTokenRef.current;
    if (!token) return;
    const controller = new AbortController();
    apiClient
      .getTenantUiProfile(token, undefined, controller.signal)
      .then((loadedProfile) => setUiProfile(loadedProfile))
      .catch((error: unknown) => {
        if (!controller.signal.aborted) {
          notify("error", error instanceof Error ? error.message : "테넌트 UI 프로필 조회에 실패했습니다.");
        }
      });
    return () => controller.abort();
  }, [activeTab, canWrite, userId, accessTokenRef, notify]);

  async function handleSaveUiProfile(updateRequest: UpdateTenantUiProfileRequest) {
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

  async function handleCreateStore(payload: { storeCode: string; name: string; businessRegistrationNo: string }) {
    if (!session || !canWrite) return;
    try {
      const created = await apiClient.createAdminStore(session.accessToken, payload);
      setStores((prev) => [...prev, created]);
      notify("success", `매장 ${created.name} (${created.storeCode}) 등록을 완료했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "매장 등록에 실패했습니다.");
    }
  }

  async function handleToggleStoreStatus(store: AdminStoreView, nextStatus: "ACTIVE" | "INACTIVE" | "CLOSED") {
    if (!session || !canWrite) return;
    try {
      const updated = await apiClient.updateAdminStore(session.accessToken, store.id, {
        name: store.name,
        businessRegistrationNo: store.businessRegistrationNo,
        status: nextStatus,
      });
      setStores((prev) => prev.map((s) => (s.id === updated.id ? updated : s)));
      notify("success", `매장 ${updated.storeCode} 상태를 ${updated.status}(으)로 변경했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "매장 상태 변경에 실패했습니다.");
    }
  }

  async function handleCreateUser(payload: {
    email: string;
    password: string;
    role: "TENANT_ADMIN" | "FINANCE_VIEWER";
  }) {
    if (!session || !canWrite) return;
    try {
      const created = await apiClient.createAdminUser(session.accessToken, payload);
      setUsers((prev) => [...prev, created]);
      notify("success", `사용자 ${created.email} (${created.role}) 계정을 생성했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "사용자 생성에 실패했습니다.");
    }
  }

  async function handleToggleUserEnabled(user: AdminUserView) {
    if (!session || !canWrite) return;
    try {
      const updated = await apiClient.updateAdminUser(session.accessToken, user.id, {
        role: user.role,
        enabled: !user.enabled,
      });
      setUsers((prev) => prev.map((u) => (u.id === updated.id ? updated : u)));
      notify("success", `사용자 ${updated.email} 계정을 ${updated.enabled ? "활성화" : "비활성화"}했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "사용자 상태 변경에 실패했습니다.");
    }
  }

  async function handleUnlockUser(user: AdminUserView) {
    if (!session || !canWrite) return;
    try {
      const updated = await apiClient.unlockAdminUser(session.accessToken, user.id);
      setUsers((prev) => prev.map((u) => (u.id === updated.id ? updated : u)));
      notify("success", `사용자 ${updated.email}의 로그인 잠금을 해제했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "계정 잠금 해제에 실패했습니다.");
    }
  }

  async function handleResetUserMfa(user: AdminUserView) {
    if (!session || !canWrite) return;
    try {
      const updated = await apiClient.resetAdminUserMfa(session.accessToken, user.id);
      setUsers((prev) => prev.map((u) => (u.id === updated.id ? updated : u)));
      notify("success", `사용자 ${updated.email}의 2차 인증(TOTP)을 초기화하고 기존 세션을 폐기했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "2차 인증 초기화에 실패했습니다.");
    }
  }

  async function handleRotateSecret(platformCode: string) {
    if (!session || !canWrite || rotatingPlatform) return;
    setRotatingPlatform(platformCode);
    try {
      const rotated = await apiClient.rotateWebhookSecret(session.accessToken, platformCode);
      setRotatedSecretOnce(rotated);
      notify("success", `${platformCode} 웹훅 HMAC 비밀키를 즉시 회전했습니다. 아래 1회성 평문 키를 안전하게 복사하세요.`);
      await loadAll();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "웹훅 비밀키 회전에 실패했습니다.");
    } finally {
      setRotatingPlatform(null);
    }
  }

  async function handleRetentionPurge() {
    if (!session || !canWrite || purging) return;
    setPurging(true);
    try {
      const summary = await apiClient.triggerRetentionPurge(session.accessToken);
      setLastPurge(summary);
      notify(
        "success",
        `보존 정리 완료 · 만료 토큰 ${summary.purgedExpiredRefreshTokens}건, 완료 아웃박스 ${summary.purgedPublishedOutboxEvents}건, UX 텔레메트리 ${summary.purgedUxTelemetryEvents}건 정리`
      );
      await loadAll();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "보존 정리 실행에 실패했습니다.");
    } finally {
      setPurging(false);
    }
  }

  if (!canWrite) {
    return (
      <div className="space-y-6">
        <PageContextGuide guide={ADMIN_CONTEXT_GUIDE} />
        <section className="rounded-2xl border border-amber-200 bg-amber-50 p-6 shadow-xs flex items-start gap-3">
          <Lock className="h-5 w-5 text-amber-700 shrink-0 mt-0.5" />
          <div className="space-y-1">
            <h2 className="text-sm font-bold text-amber-950">관리자 전용(TENANT_ADMIN) 권한이 필요합니다</h2>
            <p className="text-xs text-amber-800">
              매장 마스터 변경, 사용자·역할 관리, 웹훅 HMAC 비밀키 로테이션, 보안 감사 점검 및 운영 보존 정리는 테넌트 관리자만 접근할 수 있습니다.
            </p>
          </div>
        </section>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <PageContextGuide guide={ADMIN_CONTEXT_GUIDE} />

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div role="tablist" aria-label="운영 관리 탭" className="inline-flex flex-wrap gap-1.5 rounded-2xl bg-slate-100 p-1.5">
          {ADMIN_TABS.map((tab) => (
            <button
              key={tab.id}
              role="tab"
              type="button"
              aria-selected={activeTab === tab.id}
              onClick={() => setActiveTab(tab.id)}
              className={cn(
                "inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold transition cursor-pointer",
                activeTab === tab.id ? "bg-indigo-600 text-white shadow-xs" : "text-slate-600 hover:bg-white/80"
              )}
            >
              <tab.icon className="h-3.5 w-3.5" />
              {tab.label}
            </button>
          ))}
        </div>
        <button
          type="button"
          onClick={() => void loadAll()}
          disabled={loading}
          className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
        >
          <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
          새로고침
        </button>
      </div>

      {activeTab === "stores" && (
        <StoresTab
          stores={stores}
          onCreateStore={handleCreateStore}
          onToggleStoreStatus={handleToggleStoreStatus}
        />
      )}

      {activeTab === "users" && (
        <UsersTab
          users={users}
          onCreateUser={handleCreateUser}
          onToggleUserEnabled={handleToggleUserEnabled}
          onUnlockUser={handleUnlockUser}
          onResetUserMfa={handleResetUserMfa}
        />
      )}

      {activeTab === "secrets" && (
        <SecretsTab
          secrets={secrets}
          rotatedSecretOnce={rotatedSecretOnce}
          rotatingPlatform={rotatingPlatform}
          onRotateSecret={handleRotateSecret}
          onDismissRotatedSecret={() => setRotatedSecretOnce(null)}
        />
      )}

      {activeTab === "ops" && (
        <OpsTab
          opsStatus={opsStatus}
          lastPurge={lastPurge}
          purging={purging}
          onTriggerRetentionPurge={handleRetentionPurge}
        />
      )}

      {activeTab === "compliance" && session && (
        <ComplianceAuditTab accessToken={session.accessToken} onNotify={notify} />
      )}

      {activeTab === "ui-profile" && (
        <UiProfileTab
          key={uiProfile ? `${uiProfile.tenantId}:${uiProfile.version}` : "loading"}
          profile={uiProfile}
          saving={savingUiProfile}
          onSave={handleSaveUiProfile}
        />
      )}
    </div>
  );
}
