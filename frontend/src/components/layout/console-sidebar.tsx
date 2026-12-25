// ---
// title: frontend/src/components/layout/console-sidebar.tsx
// description: '정산 운영·엔지니어링 실험실 워크스페이스 전환기와 활성 워크스페이스 전용 내비게이션 메뉴를 렌더링하는 좌측 사이드바'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 정산 업무 메뉴(7개)와 엔지니어링 실험실 메뉴(4개)를 한 목록에 혼재시키지 않고
//   상단 워크스페이스 전환기(정산 운영 | 엔지니어링 실험실)로 완전히 분리해 실제 운영 화면의 인지 부하를 줄인다.
// [동작] 현재 pathname의 워크스페이스(/labs* 여부)에 따라 정산 서비스 기능 또는 엔지니어링 실험실
//   메뉴만 <nav aria-label="주 내비게이션">에 렌더링하고, 상단 전환기로 워크스페이스를 오간다.
// [확인] src/app/_components/console-shell.test.tsx 및 e2e/auth-and-navigation.spec.ts ARIA 스냅샷으로 검증한다.
// [한계] 데스크톱 고정 사이드바와 모바일 드로어 모두 동일한 컴포넌트를 공유한다.

"use client";

import Link from "next/link";
import { Activity, BookCheck, ExternalLink, FlaskConical, LogOut, ShieldCheck, X } from "lucide-react";
import {
  type NavItem,
  type NavWorkspaceGroup,
  resolveWorkspaceGroup,
} from "@/components/layout/nav-config";
import { cn } from "@/lib/format";

function navLinkClassName(isActive: boolean, isLabGroup: boolean): string {
  if (!isActive) {
    return "text-slate-300 hover:bg-white/[0.06] hover:text-white";
  }
  return isLabGroup
    ? "bg-emerald-600 text-white shadow-sm shadow-emerald-950/50"
    : "bg-indigo-600 text-white shadow-sm shadow-indigo-950/50";
}

function navIconClassName(isActive: boolean, isLabGroup: boolean): string {
  if (isActive) {
    return "text-white";
  }
  return isLabGroup
    ? "text-emerald-400/80 group-hover:text-emerald-300"
    : "text-slate-400 group-hover:text-indigo-300";
}

function SidebarNavLink({
  item,
  pathname,
  onNavigate,
}: {
  readonly item: NavItem;
  readonly pathname: string;
  readonly onNavigate: () => void;
}) {
  const isActive = pathname === item.href;
  const isLabGroup = item.group === "labs";
  return (
    <Link
      href={item.href}
      aria-current={isActive ? "page" : undefined}
      data-track-id={item.trackId}
      onClick={onNavigate}
      className={cn(
        "group flex items-center gap-3 rounded-xl px-3.5 py-2.5 text-sm transition",
        navLinkClassName(isActive, isLabGroup)
      )}
    >
      <item.icon className={cn("h-4 w-4 shrink-0", navIconClassName(isActive, isLabGroup))} />
      <div className="min-w-0">
        <p className="text-xs font-semibold truncate">{item.label}</p>
        <p className={cn("text-[10px] truncate", isActive ? "text-white/85" : "text-slate-500")}>
          {item.sub}
        </p>
      </div>
    </Link>
  );
}

function WorkspaceSwitcher({
  activeWorkspace,
  hasLabs,
  onNavigate,
}: {
  readonly activeWorkspace: NavWorkspaceGroup;
  readonly hasLabs: boolean;
  readonly onNavigate: () => void;
}) {
  if (!hasLabs) {
    return null;
  }
  return (
    <div
      data-testid="workspace-switcher"
      role="group"
      aria-label="워크스페이스 전환"
      className="mx-3 mt-4 grid grid-cols-2 gap-1 rounded-xl bg-white/[0.05] p-1 border border-white/10"
    >
      <Link
        href="/"
        data-testid="workspace-switch-product"
        data-track-id="workspace-switch-product"
        aria-current={activeWorkspace === "product" ? "true" : undefined}
        onClick={onNavigate}
        className={cn(
          "rounded-lg px-2.5 py-1.5 text-center text-[11px] font-semibold transition",
          activeWorkspace === "product"
            ? "bg-indigo-600 text-white shadow-xs"
            : "text-slate-300 hover:bg-white/[0.06] hover:text-white"
        )}
      >
        정산 운영
      </Link>
      <Link
        href="/labs"
        data-testid="workspace-switch-labs"
        data-track-id="workspace-switch-labs"
        aria-current={activeWorkspace === "labs" ? "true" : undefined}
        onClick={onNavigate}
        className={cn(
          "inline-flex items-center justify-center gap-1 rounded-lg px-2 py-1.5 text-center text-[11px] font-semibold transition",
          activeWorkspace === "labs"
            ? "bg-emerald-600 text-white shadow-xs"
            : "text-slate-300 hover:bg-white/[0.06] hover:text-white"
        )}
      >
        <FlaskConical className="h-3 w-3 shrink-0" />
        실험실
      </Link>
    </div>
  );
}

function ActiveWorkspaceMenu({
  activeWorkspace,
  pathname,
  visibleProductItems,
  visibleLabItems,
  onNavigate,
}: {
  readonly activeWorkspace: NavWorkspaceGroup;
  readonly pathname: string;
  readonly visibleProductItems: readonly NavItem[];
  readonly visibleLabItems: readonly NavItem[];
  readonly onNavigate: () => void;
}) {
  if (activeWorkspace === "labs" && visibleLabItems.length > 0) {
    return (
      <div data-track-section="sidebar-labs" className="space-y-1">
        <p className="px-3.5 pb-1 flex items-center gap-1.5 text-[10px] font-bold uppercase tracking-wider text-emerald-400">
          <FlaskConical className="h-3 w-3" />
          엔지니어링 실험실
        </p>
        {visibleLabItems.map((item) => (
          <SidebarNavLink key={item.href} item={item} pathname={pathname} onNavigate={onNavigate} />
        ))}
      </div>
    );
  }
  return (
    <div data-track-section="sidebar-core" className="space-y-1">
      <p className="px-3.5 pb-1 text-[10px] font-bold uppercase tracking-wider text-slate-400">
        정산 서비스 기능
      </p>
      {visibleProductItems.map((item) => (
        <SidebarNavLink key={item.href} item={item} pathname={pathname} onNavigate={onNavigate} />
      ))}
    </div>
  );
}

interface ConsoleSidebarProps {
  readonly pathname: string;
  readonly visibleProductItems: readonly NavItem[];
  readonly visibleLabItems: readonly NavItem[];
  readonly userEmail: string;
  readonly userRole: string;
  readonly onCloseMobile: () => void;
  readonly onOpenSecurityModal: () => void;
  readonly onLogout: () => void;
}

export function ConsoleSidebar({
  pathname,
  visibleProductItems,
  visibleLabItems,
  userEmail,
  userRole,
  onCloseMobile,
  onOpenSecurityModal,
  onLogout,
}: ConsoleSidebarProps) {
  const isViewer = userRole === "FINANCE_VIEWER";
  const activeWorkspace = resolveWorkspaceGroup(pathname);

  return (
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
          onClick={onCloseMobile}
          className="lg:hidden p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-white/10"
          aria-label="메뉴 닫기"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      <WorkspaceSwitcher
        activeWorkspace={activeWorkspace}
        hasLabs={visibleLabItems.length > 0}
        onNavigate={onCloseMobile}
      />

      <nav className="flex-1 px-3 py-4 space-y-5 overflow-y-auto" aria-label="주 내비게이션">
        <ActiveWorkspaceMenu
          activeWorkspace={activeWorkspace}
          pathname={pathname}
          visibleProductItems={visibleProductItems}
          visibleLabItems={visibleLabItems}
          onNavigate={onCloseMobile}
        />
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
            <span className="text-[11px] font-semibold text-white truncate">{userEmail}</span>
          </div>
          <div className="mt-1.5 flex items-center justify-between gap-2">
            <span
              className={cn(
                "inline-flex items-center rounded-md px-2 py-0.5 text-[10px] font-semibold",
                isViewer
                  ? "bg-slate-700 text-slate-200"
                  : "bg-indigo-500/20 text-indigo-300 border border-indigo-400/30"
              )}
            >
              {userRole}
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                data-track-id="sidebar-account-security"
                onClick={onOpenSecurityModal}
                className="inline-flex items-center gap-1 text-[11px] text-slate-300 hover:text-indigo-300 transition cursor-pointer"
              >
                <ShieldCheck className="h-3 w-3" />
                계정 보안
              </button>
              <button
                type="button"
                data-track-id="sidebar-logout"
                onClick={onLogout}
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
}
