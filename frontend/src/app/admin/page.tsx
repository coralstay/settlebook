// ---
// title: frontend/src/app/admin/page.tsx
// description: '가맹점·사용자(잠금해제/MFA 초기화)·웹훅 비밀키 회전·운영 보존 점검·보안 감사·브랜드/메뉴 설정 6탭 관리자 콘솔 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 프랜차이즈 운영자가 6개 관리 탭을 단일 콘솔에서 운영하되 페이지 본문과 활성 탭 분기를
//   명확히 나누어 각 컴포넌트의 순환 복잡도를 8 이하로 유지한다.
// [동작] useAdminConsole 훅에서 조회 상태와 액션 핸들러를 받아 선택된 탭 패널을 렌더링하고,
//   읽기 전용 계정(FINANCE_VIEWER)에게는 관리자 권한 안내 카드만 표시한다.
// [확인] src/app/admin/page.test.tsx(Vitest), e2e/admin-console.spec.ts(Playwright OpenAPI 3.1 계약 검증)로 확인한다.
// [한계] 신규 테넌트 자체 온보딩은 지원하지 않으며 로그인된 현재 테넌트 소속 자원만 관리한다.

"use client";

import { Activity, Building2, KeyRound, Lock, Palette, RefreshCw, ShieldCheck, Users } from "lucide-react";
import { ComplianceAuditTab } from "@/components/admin/compliance-audit-tab";
import { OpsTab } from "@/components/admin/ops-tab";
import { SecretsTab } from "@/components/admin/secrets-tab";
import { StoresTab } from "@/components/admin/stores-tab";
import { UiProfileTab } from "@/components/admin/ui-profile-tab";
import { useAdminConsole, type AdminTabId } from "@/components/admin/use-admin-console";
import { UsersTab } from "@/components/admin/users-tab";
import { PageContextGuide } from "@/components/page-context-guide";
import { ADMIN_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { cn } from "@/lib/format";

const ADMIN_TABS: readonly { id: AdminTabId; label: string; icon: typeof Building2 }[] = [
  { id: "stores", label: "매장 관리", icon: Building2 },
  { id: "users", label: "사용자 · 권한", icon: Users },
  { id: "secrets", label: "웹훅 HMAC 비밀키", icon: KeyRound },
  { id: "ops", label: "운영 · 보존 점검", icon: Activity },
  { id: "compliance", label: "보안 감사 · 규제 준수", icon: ShieldCheck },
  { id: "ui-profile", label: "브랜드 · 메뉴 설정", icon: Palette },
];

function renderUiProfileTab(adminConsole: ReturnType<typeof useAdminConsole>) {
  const profileKey = adminConsole.uiProfile
    ? `${adminConsole.uiProfile.tenantId}:${adminConsole.uiProfile.version}`
    : "loading";
  return (
    <UiProfileTab
      key={profileKey}
      profile={adminConsole.uiProfile}
      saving={adminConsole.savingUiProfile}
      onSave={adminConsole.saveUiProfile}
    />
  );
}

function renderComplianceTab(adminConsole: ReturnType<typeof useAdminConsole>) {
  if (!adminConsole.session) {
    return null;
  }
  return (
    <ComplianceAuditTab
      accessToken={adminConsole.session.accessToken}
      onNotify={adminConsole.notify}
    />
  );
}

function AdminActiveTabContent({
  adminConsole,
}: {
  readonly adminConsole: ReturnType<typeof useAdminConsole>;
}) {
  switch (adminConsole.activeTab) {
    case "stores":
      return (
        <StoresTab
          stores={adminConsole.stores}
          onCreateStore={adminConsole.createStore}
          onToggleStoreStatus={adminConsole.toggleStoreStatus}
        />
      );
    case "users":
      return (
        <UsersTab
          users={adminConsole.users}
          onCreateUser={adminConsole.createUser}
          onToggleUserEnabled={adminConsole.toggleUserEnabled}
          onUnlockUser={adminConsole.unlockUser}
          onResetUserMfa={adminConsole.resetUserMfa}
        />
      );
    case "secrets":
      return (
        <SecretsTab
          secrets={adminConsole.secrets}
          rotatedSecretOnce={adminConsole.rotatedSecretOnce}
          rotatingPlatform={adminConsole.rotatingPlatform}
          onRotateSecret={adminConsole.rotateSecret}
          onDismissRotatedSecret={adminConsole.dismissRotatedSecret}
        />
      );
    case "ops":
      return (
        <OpsTab
          opsStatus={adminConsole.opsStatus}
          lastPurge={adminConsole.lastPurge}
          purging={adminConsole.purging}
          onTriggerRetentionPurge={adminConsole.triggerRetentionPurge}
        />
      );
    case "compliance":
      return renderComplianceTab(adminConsole);
    case "ui-profile":
      return renderUiProfileTab(adminConsole);
  }
}

export default function AdminPage() {
  const adminConsole = useAdminConsole();

  if (!adminConsole.canWrite) {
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
        <div
          role="tablist"
          aria-label="운영 관리 탭"
          className="inline-flex flex-wrap gap-1.5 rounded-2xl bg-slate-100 p-1.5"
        >
          {ADMIN_TABS.map((tab) => (
            <button
              key={tab.id}
              role="tab"
              type="button"
              aria-selected={adminConsole.activeTab === tab.id}
              onClick={() => adminConsole.setActiveTab(tab.id)}
              className={cn(
                "inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold transition cursor-pointer",
                adminConsole.activeTab === tab.id
                  ? "bg-indigo-600 text-white shadow-xs"
                  : "text-slate-600 hover:bg-white/80"
              )}
            >
              <tab.icon className="h-3.5 w-3.5" />
              {tab.label}
            </button>
          ))}
        </div>
        <button
          type="button"
          onClick={() => void adminConsole.loadAll()}
          disabled={adminConsole.loading}
          className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
        >
          <RefreshCw className={cn("h-3.5 w-3.5", adminConsole.loading && "animate-spin")} />
          새로고침
        </button>
      </div>

      <AdminActiveTabContent adminConsole={adminConsole} />
    </div>
  );
}
