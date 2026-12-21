// ---
// title: frontend/src/components/console-shell.tsx
// description: '인증 가드, 반응형 좌측 내비게이션 사이드바, 역할 배지 헤더 및 토스트 알림을 렌더링하는 앱 셸'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] 7개 Next.js App Router 업무 페이지가 공통 인증 보호, 일관된 좌측 내비게이션,
//   현재 사용자 역할 표시, OpenAPI 문서 링크, 실시간 토스트 알림을 중복 없이 공유해야 한다.
// [동작] hydrating 중 스켈레톤을 표시하고 미인증이면 LoginScreen과 토스트 스택(로그아웃 알림 표시)을 렌더링하며, 인증 상태에서는
//   현재 pathname에 맞춘 활성 내비게이션과 본문 영역·토스트 스택을 출력한다.
// [확인] e2e/auth-and-navigation.spec.ts(Playwright: 메뉴 aria 스냅숏·모바일 서랍·로그아웃 알림) 및 Next.js 프로덕션 빌드 및 실운영 페이지 전환 검증으로 확인한다. Vitest 회귀 테스트 src/components/console-shell.test.tsx도 실행한다.
// [한계] 다중 테넌트 SUPER_ADMIN의 테넌트 전환 드롭다운은 아직 제공하지 않으며 현재 로그인 테넌트 기준으로 동작한다.

"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { ReactNode, useState } from "react";
import {
  Activity,
  BookCheck,
  BookOpen,
  CheckCircle2,
  ExternalLink,
  FileSpreadsheet,
  FlaskConical,
  Gauge,
  LayoutDashboard,
  LogOut,
  Menu,
  Receipt,
  Scale,
  Settings,
  ShieldCheck,
  Sliders,
  X,
  XCircle,
} from "lucide-react";
import type { SettlebookFeatureKey } from "@/api/types";
import { AccountSecurityModal } from "@/components/account-security-modal";
import { useAuth, type ToastItem } from "@/components/auth-provider";
import { isNonProductionEnvironment } from "@/components/feature-gate";
import { LoginScreen } from "@/components/login-screen";
import { ThemeToggle } from "@/components/theme-toggle";
import { cn } from "@/lib/format";

interface NavItem {
  href: string;
  label: string;
  sub: string;
  feature: SettlebookFeatureKey;
  icon: typeof LayoutDashboard;
}

const OVERVIEW_NAV: NavItem = {
  href: "/",
  label: "통합 대시보드",
  sub: "Overview",
  feature: "dashboard_overview",
  icon: LayoutDashboard,
};

const NAV_ITEMS: NavItem[] = [
  OVERVIEW_NAV,
  { href: "/ledgers", label: "일별 정산 · 복식부기 원장", sub: "Ledgers & T-Account", feature: "ledger_explorer", icon: BookOpen },
  { href: "/orders", label: "주문 검색 · 부분 환불", sub: "Orders & Refunds", feature: "ledger_explorer", icon: Receipt },
  { href: "/rules", label: "정산 규칙 · 시뮬레이터", sub: "Versioned Rules", feature: "rule_studio", icon: Sliders },
  { href: "/reconciliation", label: "3자 차액 대사", sub: "3-Way Audit", feature: "reconciliation_audit", icon: Scale },
  { href: "/concurrency-lab", label: "동시성 제어 4축 실험실", sub: "Concurrency Control Lab", feature: "reconciliation_audit", icon: Gauge },
  { href: "/vouchers", label: "회계 전표 · 회로 차단기", sub: "ERP Dispatch", feature: "voucher_dispatch", icon: FileSpreadsheet },
  { href: "/simulator", label: "외부 시뮬레이터 · 장애 주입", sub: "Chaos & Webhooks", feature: "chaos_simulator", icon: FlaskConical },
  { href: "/admin", label: "운영 관리 · 비밀키 회전", sub: "Admin & Secrets", feature: "dashboard_overview", icon: Settings },
];

export function ConsoleShell({ children }: { children: ReactNode }) {
  const { session, capabilities, hasFeature, experimentVariant, hydrating, logout, toasts, dismissToast } = useAuth();
  const pathname = usePathname();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [securityModalOpen, setSecurityModalOpen] = useState(false);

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

  const visibleNavItems = NAV_ITEMS.filter((item) => hasFeature(item.feature));
  const currentNav = visibleNavItems.find((n) => n.href === pathname) ?? NAV_ITEMS.find((n) => n.href === pathname) ?? OVERVIEW_NAV;
  const showPreviewBadge = isNonProductionEnvironment(capabilities?.environment);

  const SidebarContent = (
    <div className="flex h-full flex-col bg-slate-950 text-slate-200">
      <div className="flex items-center justify-between px-5 py-5 border-b border-white/10">
        <Link href="/" className="flex items-center gap-2.5">
          <div className="h-9 w-9 rounded-xl bg-indigo-500/20 border border-indigo-400/30 flex items-center justify-center">
            <BookCheck className="h-5 w-5 text-indigo-300" />
          </div>
          <div>
            <p className="text-sm font-bold text-white tracking-tight">Settlebook</p>
            <p className="text-[10px] text-slate-400 uppercase tracking-wider">Settlement Console</p>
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

      <nav className="flex-1 px-3 py-4 space-y-1 overflow-y-auto">
        {visibleNavItems.map((item) => {
          const active = pathname === item.href;
          return (
            <Link
              key={item.href}
              href={item.href}
              aria-current={active ? "page" : undefined}
              onClick={() => setMobileOpen(false)}
              className={cn(
                "group flex items-center gap-3 rounded-xl px-3.5 py-2.5 text-sm transition",
                active
                  ? "bg-indigo-600 text-white shadow-sm shadow-indigo-950/50"
                  : "text-slate-300 hover:bg-white/[0.06] hover:text-white"
              )}
            >
              <item.icon
                className={cn(
                  "h-4 w-4 shrink-0",
                  active ? "text-white" : "text-slate-400 group-hover:text-indigo-300"
                )}
              />
              <div className="min-w-0">
                <p className="text-xs font-semibold truncate">{item.label}</p>
                <p className={cn("text-[10px] truncate", active ? "text-indigo-100" : "text-slate-500")}>
                  {item.sub}
                </p>
              </div>
            </Link>
          );
        })}
      </nav>

      <div className="p-4 border-t border-white/10 space-y-3">
        <a
          href="/swagger-ui/index.html"
          target="_blank"
          rel="noopener noreferrer"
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
        <header className="sticky top-0 z-30 bg-white/90 backdrop-blur-md border-b border-slate-200/80 px-4 sm:px-8 h-16 flex items-center justify-between">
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
              <h1 className="text-base font-bold text-slate-900 truncate">{currentNav.label}</h1>
              <p className="text-[11px] text-slate-500 hidden sm:block">
                CHICKEN_KING 프랜차이즈 · 행 수준 보안 격리 세션 · PostgreSQL 18
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2.5">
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
