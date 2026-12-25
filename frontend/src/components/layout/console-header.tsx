// ---
// title: frontend/src/components/layout/console-header.tsx
// description: '작업공간 배지, 현재 메뉴 제목, 테넌트 전환기, 테마 토글, 리비전·권한 배지를 표시하는 상단 콘솔 헤더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] ConsoleShell(371줄)에서 상단 헤더와 환경·리비전·권한 배지 렌더링을 분리해 복잡도를 낮춘다.
// [동작] 현재 작업공간(정산 기능/실험실) 배지와 <h1> 제목, TenantSwitcher, ThemeToggle, DEV PREVIEW/리비전/권한 배지를 표시한다.
// [확인] src/app/_components/console-shell.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] 헤더 내 권한 표시는 읽기/쓰기 구분만 제공하며 실제 권한 검증은 백엔드 @PreAuthorize가 수행한다.

"use client";

import type { ReactNode } from "react";
import { Menu } from "lucide-react";
import { ThemeToggle } from "@/components/providers/theme-toggle";
import { cn } from "@/lib/format";

interface ConsoleHeaderProps {
  readonly isLabWorkspace: boolean;
  readonly currentLabel: string;
  readonly showPreviewBadge: boolean;
  readonly environmentLabel: string | undefined;
  readonly revisionLabel: string | null;
  readonly dashboardVariant: string;
  readonly isReadOnlyViewer: boolean;
  readonly tenantSwitcher?: ReactNode;
  readonly onOpenMobileMenu: () => void;
}

export function ConsoleHeader({
  isLabWorkspace,
  currentLabel,
  showPreviewBadge,
  environmentLabel,
  revisionLabel,
  dashboardVariant,
  isReadOnlyViewer,
  tenantSwitcher,
  onOpenMobileMenu,
}: ConsoleHeaderProps) {
  return (
    <header
      data-track-section="console-header"
      className="sticky top-0 z-30 bg-white/90 backdrop-blur-md border-b border-slate-200/80 px-4 sm:px-8 h-16 flex items-center justify-between"
    >
      <div className="flex items-center gap-3 min-w-0">
        <button
          type="button"
          onClick={onOpenMobileMenu}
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
            <h1 className="text-base font-bold text-slate-900 truncate">{currentLabel}</h1>
          </div>
          <p className="text-[11px] text-slate-500 hidden sm:block">
            멀티테넌트 정산 · 행 수준 보안 격리 세션 · PostgreSQL 18
          </p>
        </div>
      </div>

      <div className="flex items-center gap-2.5">
        {tenantSwitcher}
        <ThemeToggle />
        {showPreviewBadge && (
          <span
            data-testid="dev-preview-badge"
            className="inline-flex items-center rounded-full bg-amber-50 border border-amber-300 px-3 py-1 text-[11px] font-semibold text-amber-800"
          >
            DEV PREVIEW ({environmentLabel})
          </span>
        )}
        {revisionLabel !== null && (
          <span
            data-testid="runtime-revision-badge"
            title={`API Cloud Run K_REVISION: ${revisionLabel} · OpenFeature A/B: ${dashboardVariant}`}
            className="hidden xl:inline-flex items-center gap-1.5 rounded-full bg-slate-100 border border-slate-200 px-3 py-1 text-[11px] font-mono text-slate-600"
          >
            <span>{revisionLabel}</span>
            <span className="text-slate-400">·</span>
            <span className="font-semibold text-indigo-700">A/B:{dashboardVariant}</span>
          </span>
        )}
        <span className="hidden md:inline-flex items-center gap-1.5 rounded-full bg-emerald-50 border border-emerald-200 px-3 py-1 text-[11px] font-semibold text-emerald-700">
          <span className="h-1.5 w-1.5 rounded-full bg-emerald-500 animate-pulse" />
          GCP Seoul Live
        </span>
        <span
          className={cn(
            "inline-flex items-center rounded-full px-3 py-1 text-[11px] font-semibold border",
            isReadOnlyViewer
              ? "bg-slate-100 border-slate-200 text-slate-600"
              : "bg-indigo-50 border-indigo-200 text-indigo-700"
          )}
        >
          {isReadOnlyViewer ? "읽기 전용" : "운영 쓰기 권한"}
        </span>
      </div>
    </header>
  );
}
