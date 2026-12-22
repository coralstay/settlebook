// ---
// title: frontend/src/components/console-shell.tsx
// description: '인증 가드, 정산 서비스 기능·엔지니어링 실험실 분리 좌측 사이드바, UX 텔레메트리 프로바이더, 역할 배지 헤더 및 토스트 알림 앱 셸'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-22'
// ---
// [왜] 정산 업무 화면(7개)과 동시성·카오스·UX A/B 실험 화면(4개)을 명확히 분리된 두 메뉴 그룹으로 제공하고,
//   공통 인증 보호·퍼스트파티 UX 태깅·역할/버전 배지·토스트 알림을 중복 없이 공유해야 한다.
// [동작] hydrating 중 스켈레톤을, 미인증이면 LoginScreen을 표시하며, 인증 시 UxTelemetryProvider 아래에서
//   CORE_PRODUCT_NAV_ITEMS(정산 서비스 기능)와 ENGINEERING_LAB_NAV_ITEMS(엔지니어링 실험실)를 분리 렌더링한다.
// [확인] src/components/console-shell.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] 다중 테넌트 SUPER_ADMIN의 테넌트 전환 드롭다운은 아직 제공하지 않으며 현재 로그인 테넌트 기준으로 동작한다.

"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { type ReactNode, useState } from "react";
import {
  Activity,
  BookCheck,
  CheckCircle2,
  ExternalLink,
  FlaskConical,
  LogOut,
  Menu,
  ShieldCheck,
  X,
  XCircle,
} from "lucide-react";
import { AccountSecurityModal } from "@/components/account-security-modal";
import { UxTelemetryProvider } from "@/components/analytics/ux-telemetry-provider";
import { type ToastItem, useAuth } from "@/components/auth-provider";
import { isNonProductionEnvironment } from "@/components/feature-gate";
import { LoginScreen } from "@/components/login-screen";
import {
  CORE_PRODUCT_NAV_ITEMS,
  ENGINEERING_LAB_NAV_ITEMS,
  type NavItem,
  resolveCurrentNav,
} from "@/components/shell/nav-config";
import { TenantSwitcher } from "@/components/shell/tenant-switcher";
import { ThemeToggle } from "@/components/theme-toggle";
import { cn } from "@/lib/format";

export function ConsoleShell({ children }: { children: ReactNode }) {
  const { session, capabilities, hasFeature, experimentVariant, hydrating, logout, toasts, dismissToast } = useAuth();
  const pathname = usePathname();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [securityModalOpen, setSecurityModalOpen] = useState(false);

  const isPublicTenantPortalRoute = pathname.startsWith("/tenants/");
  if (isPublicTenantPortalRoute) {
    return (
      <>
        {children}
        <ToastStack toasts={toasts} onDismiss={dismissToast} />
      </>
    );
  }

  if (hydrating) {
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
  const visibleNavItems = [...visibleProductItems, ...visibleLabItems];
  const currentNav = resolveCurrentNav(pathname, visibleNavItems);
  const isLabWorkspace = currentNav.group === "labs";
  const showPreviewBadge = isNonProductionEnvironment(capabilities?.environment);

  const renderNavLink = (item: NavItem) => {
    const active = pathname === item.href;
    const labTone = item.group === "labs";
    return (
      <Link
        key={item.href}
        href={item.href}
        aria-current={active ? "page" : undefined}
        data-track-id={item.trackId}
        onClick={() => setMobileOpen(false)}
        className={cn(
          "group flex items-center gap-3 rounded-xl px-3.5 py-2.5 text-sm transition",
          active
            ? labTone
              ? "bg-emerald-600 text-white shadow-sm shadow-emerald-950/50"
              : "bg-indigo-600 text-white shadow-sm shadow-indigo-950/50"
            : "text-slate-300 hover:bg-white/[0.06] hover:text-white"
        )}
      >
        <item.icon
          className={cn(
            "h-4 w-4 shrink-0",
            active
              ? "text-white"
              : labTone
                ? "text-emerald-400/80 group-hover:text-emerald-300"
                : "text-slate-400 group-hover:text-indigo-300"
          )}
        />
        <div className="min-w-0">
          <p className="text-xs font-semibold truncate">{item.label}</p>
          <p className={cn("text-[10px] truncate", active ? "text-white/85" : "text-slate-500")}>
            {item.sub}
          </p>
        </div>
      </Link>
    );
  };

  const SidebarContent = (
    <div className="flex h-full flex-col bg-slate-950 text-slate-200">
      <div className="flex items-center justify-between px-5 py-5 border-b border-white/10">
        <Link href="/" data-track-id="brand-logo" className="flex items-center gap-2.5">
          <div className="h-9 w-9 rounded-xl bg-indigo-500/20 border border-indigo-400/30 flex items-center justify-center">
            <BookCheck className="h-5 w-5 text-indigo-300" />
          </div>
          <div>
            <p className="text-sm font-bold text-white tracking-tight">Settlebook</p>
            <p className="text-[10px] text-slate-400 uppercase tracking-wider">Settlement &amp; Labs</p>
          </div>
        </Link>
        <button
          type="button"
          onClick={() => setMobileOpen(false)}
          className="lg:hidden p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-white/10"
          aria-label="메뉴 닫기"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      <nav className="flex-1 px-3 py-4 space-y-5 overflow-y-auto" aria-label="주 내비게이션">
        <div data-track-section="sidebar-core" className="space-y-1">
          <p className="px-3.5 pb-1 text-[10px] font-bold uppercase tracking-wider text-slate-400">
            정산 서비스 기능
          </p>
          {visibleProductItems.map(renderNavLink)}
        </div>

        {visibleLabItems.length > 0 && (
          <div data-track-section="sidebar-labs" className="space-y-1 pt-4 border-t border-white/10">
            <p className="px-3.5 pb-1 flex items-center gap-1.5 text-[10px] font-bold uppercase tracking-wider text-emerald-400">
              <FlaskConical className="h-3 w-3" />
              엔지니어링 실험실
            </p>
            {visibleLabItems.map(renderNavLink)}
          </div>
        )}
      </nav>

      <div className="p-4 border-t border-white/10 space-y-3" data-track-section="sidebar-footer">
        <a
          href="/swagger-ui/index.html"
          target="_blank"
          rel="noopener noreferrer"
          data-track-id="sidebar-openapi-docs"
          className="flex items-center justify-between rounded-xl bg-white/[0.04] hover:bg-white/[0.08] border border-white/10 px-3 py-2 text-xs text-slate-300 transition"
        >
          <span className="inline-flex items-center gap-2">
            <Activity className="h-3.5 w-3.5 text-emerald-400" />
            OpenAPI 3 문서
          </span>
          <ExternalLink className="h-3.5 w-3.5 text-slate-400" />
        </a>

        <div className="rounded-xl bg-white/[0.04] px-3 py-2.5">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-semibold text-white truncate">{session.email}</span>
          </div>
          <div className="mt-1.5 flex items-center justify-between gap-2">
            <span
              className={cn(
                "inline-flex items-center rounded-md px-2 py-0.5 text-[10px] font-semibold",
                session.role === "FINANCE_VIEWER"
                  ? "bg-slate-700 text-slate-200"
                  : "bg-indigo-500/20 text-indigo-300 border border-indigo-400/30"
              )}
            >
              {session.role}
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                data-track-id="sidebar-account-security"
                onClick={() => {
                  setMobileOpen(false);
                  setSecurityModalOpen(true);
                }}
                className="inline-flex items-center gap-1 text-[11px] text-slate-300 hover:text-indigo-300 transition cursor-pointer"
              >
                <ShieldCheck className="h-3 w-3" />
                계정 보안
              </button>
              <button
                type="button"
                data-track-id="sidebar-logout"
                onClick={() => void logout()}
                className="inline-flex items-center gap-1 text-[11px] text-slate-400 hover:text-rose-300 transition cursor-pointer"
              >
                <LogOut className="h-3 w-3" />
                로그아웃
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );

  return (
    <UxTelemetryProvider>
      <div className="min-h-screen flex bg-slate-50">
        {/* Desktop Sidebar */}
        <aside className="hidden lg:block w-64 shrink-0 sticky top-0 h-screen">{SidebarContent}</aside>

        {/* Mobile Drawer */}
        {mobileOpen && (
          <div className="fixed inset-0 z-50 lg:hidden flex">
            <div className="w-64 h-full shadow-2xl">{SidebarContent}</div>
            <div className="flex-1 bg-slate-950/50 backdrop-blur-xs" onClick={() => setMobileOpen(false)} />
          </div>
        )}

        {/* Main Content */}
        <div className="flex-1 min-w-0 flex flex-col">
          <header
            data-track-section="console-header"
            className="sticky top-0 z-30 bg-white/90 backdrop-blur-md border-b border-slate-200/80 px-4 sm:px-8 h-16 flex items-center justify-between"
          >
            <div className="flex items-center gap-3 min-w-0">
              <button
                type="button"
                onClick={() => setMobileOpen(true)}
                className="lg:hidden p-2 rounded-lg text-slate-600 hover:bg-slate-100"
                aria-label="메뉴 열기"
              >
                <Menu className="h-5 w-5" />
              </button>
              <div className="min-w-0">
                <div className="flex items-center gap-2">
                  <span
                    data-testid="workspace-group-badge"
                    className={cn(
                      "hidden sm:inline-flex items-center rounded-md px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider",
                      isLabWorkspace
                        ? "bg-emerald-100 text-emerald-800 border border-emerald-200"
                        : "bg-indigo-50 text-indigo-700 border border-indigo-200"
                    )}
                  >
                    {isLabWorkspace ? "실험실" : "정산 기능"}
                  </span>
                  <h1 className="text-base font-bold text-slate-900 truncate">{currentNav.label}</h1>
                </div>
                <p className="text-[11px] text-slate-500 hidden sm:block">
                  멀티테넌트 정산 · 행 수준 보안 격리 세션 · PostgreSQL 18
                </p>
              </div>
            </div>

            <div className="flex items-center gap-2.5">
              <TenantSwitcher />
              <ThemeToggle />
              {showPreviewBadge && (
                <span
                  data-testid="dev-preview-badge"
                  className="inline-flex items-center rounded-full bg-amber-50 border border-amber-300 px-3 py-1 text-[11px] font-semibold text-amber-800"
                >
                  DEV PREVIEW ({capabilities?.environment})
                </span>
              )}
              {typeof capabilities?.revision === "string" && capabilities.revision.trim().length > 0 && (
                <span
                  data-testid="runtime-revision-badge"
                  title={`API Cloud Run K_REVISION: ${capabilities.revision} · OpenFeature A/B: ${experimentVariant("dashboard_insight_layout")}`}
                  className="hidden xl:inline-flex items-center gap-1.5 rounded-full bg-slate-100 border border-slate-200 px-3 py-1 text-[11px] font-mono text-slate-600"
                >
                  <span>{capabilities.revision}</span>
                  <span className="text-slate-400">·</span>
                  <span className="font-semibold text-indigo-700">
                    A/B:{experimentVariant("dashboard_insight_layout")}
                  </span>
                </span>
              )}
              <span className="hidden md:inline-flex items-center gap-1.5 rounded-full bg-emerald-50 border border-emerald-200 px-3 py-1 text-[11px] font-semibold text-emerald-700">
                <span className="h-1.5 w-1.5 rounded-full bg-emerald-500 animate-pulse" />
                GCP Seoul Live
              </span>
              <span
                className={cn(
                  "inline-flex items-center rounded-full px-3 py-1 text-[11px] font-semibold border",
                  session.role === "FINANCE_VIEWER"
                    ? "bg-slate-100 border-slate-200 text-slate-600"
                    : "bg-indigo-50 border-indigo-200 text-indigo-700"
                )}
              >
                {session.role === "FINANCE_VIEWER" ? "읽기 전용" : "운영 쓰기 권한"}
              </span>
            </div>
          </header>

          <main className="flex-1 p-4 sm:p-8 max-w-[1440px] w-full mx-auto">{children}</main>
        </div>

        {securityModalOpen && <AccountSecurityModal onClose={() => setSecurityModalOpen(false)} />}
        <ToastStack toasts={toasts} onDismiss={dismissToast} />
      </div>
    </UxTelemetryProvider>
  );
}

function ToastStack({ toasts, onDismiss }: { toasts: ToastItem[]; onDismiss: (id: number) => void }) {
  return (
    <div
      role="status"
      aria-live="polite"
      className="fixed bottom-5 right-5 z-50 flex flex-col gap-2 max-w-sm w-full pointer-events-none"
    >
      {toasts.map((toast) => (
        <div
          key={toast.id}
          className={cn(
            "pointer-events-auto flex items-start gap-2.5 rounded-xl border px-4 py-3 shadow-lg text-xs font-medium bg-white",
            toast.kind === "success" && "border-emerald-200 text-emerald-900",
            toast.kind === "error" && "border-rose-200 text-rose-900",
            toast.kind === "info" && "border-indigo-200 text-indigo-900"
          )}
        >
          {toast.kind === "error" ? (
            <XCircle className="h-4 w-4 text-rose-500 shrink-0 mt-0.5" />
          ) : (
            <CheckCircle2
              className={cn("h-4 w-4 shrink-0 mt-0.5", toast.kind === "success" ? "text-emerald-500" : "text-indigo-500")}
            />
          )}
          <p className="flex-1 leading-relaxed">{toast.message}</p>
          <button
            type="button"
            aria-label="알림 닫기"
            onClick={() => onDismiss(toast.id)}
            className="text-slate-400 hover:text-slate-600 cursor-pointer"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
      ))}
    </div>
  );
}
