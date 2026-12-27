// ---
// title: frontend/src/app/_components/authenticated-console-chrome.tsx
// description: '인증 완료 사용자에게만 동적 코드 분할로 로드되는 운영 콘솔 사이드바·헤더·UX 텔레메트리·보안 모달 크롬'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-27'
// ---
// [왜] 미인증 로그인(/login 및 미인증 가드) 단계에서 사이드바·UX 텔레메트리·테넌트 스위처·보안 모달 번들이
//   내려가지 않도록 인증 전용 콘솔 크롬을 별도 동적 청크로 격리한다(3안).
// [동작] ConsoleShell이 유효 세션을 확인한 뒤에만 next/dynamic으로 이 컴포넌트를 마운트하며,
//   AccountSecurityModal 또한 사용자가 계정 보안 버튼을 누를 때 지연 로드한다.
// [확인] src/app/_components/console-shell.test.tsx 및 e2e/login-split-and-cdn.spec.ts로 검증한다.
// [한계] 인증 세션(AuthSession)이 확정된 상태에서만 렌더링해야 한다.

"use client";

import dynamic from "next/dynamic";
import { type ReactNode, useState } from "react";
import type { AuthSession, CapabilitiesView, SettlebookFeatureKey } from "@/api/types";
import { ConsoleHeader } from "@/components/layout/console-header";
import { ConsoleSidebar } from "@/components/layout/console-sidebar";
import {
  CORE_PRODUCT_NAV_ITEMS,
  ENGINEERING_LAB_NAV_ITEMS,
  resolveCurrentNav,
} from "@/components/layout/nav-config";
import { UxTelemetryProvider } from "@/features/analytics";
import { TenantSwitcher } from "@/features/auth";
import { isNonProductionEnvironment } from "@/lib/feature-flags";

const AccountSecurityModal = dynamic(() =>
  import("@/features/security").then((securityModule) => securityModule.AccountSecurityModal)
);

function resolveEnvironmentDisplay(capabilities: { environment?: string; revision?: unknown } | null) {
  const environmentLabel = capabilities?.environment;
  const revisionLabel =
    typeof capabilities?.revision === "string" && capabilities.revision.trim().length > 0
      ? capabilities.revision
      : null;
  return {
    showPreviewBadge: isNonProductionEnvironment(environmentLabel),
    environmentLabel,
    revisionLabel,
  };
}

const GLOBAL_LAB_ROUTES = new Set(["/labs", "/labs/concurrency", "/labs/simulator"]);

function isWaitingForSuperAdminTenantScope(
  session: AuthSession,
  activeTenantId: string | null,
  pathname: string
): boolean {
  return session.role === "SUPER_ADMIN" && !activeTenantId && !GLOBAL_LAB_ROUTES.has(pathname);
}

export interface AuthenticatedConsoleChromeProps {
  readonly pathname: string;
  readonly session: AuthSession;
  readonly activeTenantId: string | null;
  readonly capabilities: CapabilitiesView | null;
  readonly hasFeature: (feature: SettlebookFeatureKey) => boolean;
  readonly experimentVariant: (experiment: string, fallback?: string) => string;
  readonly logout: () => Promise<void>;
  readonly children: ReactNode;
}

export function AuthenticatedConsoleChrome({
  pathname,
  session,
  activeTenantId,
  capabilities,
  hasFeature,
  experimentVariant,
  logout,
  children,
}: AuthenticatedConsoleChromeProps) {
  const [mobileOpen, setMobileOpen] = useState(false);
  const [securityModalOpen, setSecurityModalOpen] = useState(false);

  const visibleProductItems = CORE_PRODUCT_NAV_ITEMS.filter((item) => hasFeature(item.feature));
  const visibleLabItems = ENGINEERING_LAB_NAV_ITEMS.filter((item) => hasFeature(item.feature));
  const currentNav = resolveCurrentNav(pathname, [...visibleProductItems, ...visibleLabItems]);
  const environmentDisplay = resolveEnvironmentDisplay(capabilities);

  const handleOpenSecurityModal = () => {
    setMobileOpen(false);
    setSecurityModalOpen(true);
  };

  const sidebarProps = {
    pathname,
    visibleProductItems,
    visibleLabItems,
    userEmail: session.email,
    userRole: session.role,
    onCloseMobile: () => setMobileOpen(false),
    onOpenSecurityModal: handleOpenSecurityModal,
    onLogout: () => void logout(),
  };

  return (
    <UxTelemetryProvider>
      <div className="min-h-screen flex bg-slate-50">
        <aside className="hidden lg:block w-64 shrink-0 sticky top-0 h-screen">
          <ConsoleSidebar {...sidebarProps} />
        </aside>

        {mobileOpen && (
          <div className="fixed inset-0 z-50 lg:hidden flex">
            <div className="w-64 h-full shadow-2xl">
              <ConsoleSidebar {...sidebarProps} />
            </div>
            <div className="flex-1 bg-slate-950/50 backdrop-blur-xs" onClick={() => setMobileOpen(false)} />
          </div>
        )}

        <div className="flex-1 min-w-0 flex flex-col">
          <ConsoleHeader
            isLabWorkspace={currentNav.group === "labs"}
            currentLabel={currentNav.label}
            showPreviewBadge={environmentDisplay.showPreviewBadge}
            environmentLabel={environmentDisplay.environmentLabel}
            revisionLabel={environmentDisplay.revisionLabel}
            dashboardVariant={experimentVariant("dashboard_insight_layout")}
            isReadOnlyViewer={session.role === "FINANCE_VIEWER"}
            tenantSwitcher={<TenantSwitcher />}
            onOpenMobileMenu={() => setMobileOpen(true)}
          />
          <main key={`${session.userId}:${activeTenantId ?? session.tenantId ?? "none"}`} className="flex-1 p-4 sm:p-8 max-w-[1440px] w-full mx-auto">
            {isWaitingForSuperAdminTenantScope(session, activeTenantId, pathname) ? (
              <div className="rounded-2xl border border-slate-200 bg-white p-8 text-center text-xs text-slate-500">
                활성 테넌트 범위를 불러오는 중입니다...
              </div>
            ) : (
              children
            )}
          </main>
        </div>

        {securityModalOpen && <AccountSecurityModal onClose={() => setSecurityModalOpen(false)} />}
      </div>
    </UxTelemetryProvider>
  );
}
