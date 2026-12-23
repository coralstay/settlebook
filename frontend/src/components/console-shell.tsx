// ---
// title: frontend/src/components/console-shell.tsx
// description: '인증 가드, 정산 서비스 기능·엔지니어링 실험실 분리 좌측 사이드바, UX 텔레메트리 프로바이더, 역할 배지 헤더 및 토스트 알림 앱 셸'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] 정산 업무 화면(7개)과 동시성·카오스·UX A/B 실험 화면(4개)을 명확히 분리된 두 메뉴 그룹으로 제공하고,
//   공통 인증 보호·퍼스트파티 UX 태깅·역할/버전 배지·토스트 알림을 중복 없이 공유해야 한다.
// [동작] hydrating 중 스켈레톤을, 미인증이면 LoginScreen을 표시하며, 인증 시 UxTelemetryProvider 아래에서
//   ConsoleSidebar·ConsoleHeader·ToastStack을 조합해 반응형 운영 콘솔을 렌더링한다.
// [확인] src/components/console-shell.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] 공개 유입 경로(/tenants/*)는 인증 가드와 사이드바를 건너뛰고 ToastStack만 공유한다.

"use client";

import { usePathname } from "next/navigation";
import { type ReactNode, useState } from "react";
import { BookCheck } from "lucide-react";
import { AccountSecurityModal } from "@/components/account-security-modal";
import { UxTelemetryProvider } from "@/components/analytics/ux-telemetry-provider";
import { useAuth } from "@/components/auth-provider";
import { isNonProductionEnvironment } from "@/components/feature-gate";
import { LoginScreen } from "@/components/login-screen";
import { ConsoleHeader } from "@/components/shell/console-header";
import { ConsoleSidebar } from "@/components/shell/console-sidebar";
import {
  CORE_PRODUCT_NAV_ITEMS,
  ENGINEERING_LAB_NAV_ITEMS,
  resolveCurrentNav,
} from "@/components/shell/nav-config";
import { ToastStack } from "@/components/shell/toast-stack";

function HydratingSessionSplash() {
  return (
    <div className="min-h-screen flex items-center justify-center bg-slate-50">
      <div className="flex flex-col items-center gap-3">
        <div className="h-10 w-10 rounded-xl bg-indigo-600/10 flex items-center justify-center animate-pulse">
          <BookCheck className="h-5 w-5 text-indigo-600" />
        </div>
        <p className="text-xs font-medium text-slate-500">세션을 확인하는 중...</p>
      </div>
    </div>
  );
}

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

export function ConsoleShell({ children }: { children: ReactNode }) {
  const { session, capabilities, hasFeature, experimentVariant, hydrating, logout, toasts, dismissToast } = useAuth();
  const pathname = usePathname();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [securityModalOpen, setSecurityModalOpen] = useState(false);

  if (pathname.startsWith("/tenants/")) {
    return (
      <>
        {children}
        <ToastStack toasts={toasts} onDismiss={dismissToast} />
      </>
    );
  }
  if (hydrating) {
    return <HydratingSessionSplash />;
  }
  if (!session) {
    return (
      <>
        <LoginScreen />
        <ToastStack toasts={toasts} onDismiss={dismissToast} />
      </>
    );
  }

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
            onOpenMobileMenu={() => setMobileOpen(true)}
          />
          <main className="flex-1 p-4 sm:p-8 max-w-[1440px] w-full mx-auto">{children}</main>
        </div>

        {securityModalOpen && <AccountSecurityModal onClose={() => setSecurityModalOpen(false)} />}
        <ToastStack toasts={toasts} onDismiss={dismissToast} />
      </div>
    </UxTelemetryProvider>
  );
}
