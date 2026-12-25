// ---
// title: frontend/src/components/providers/theme-toggle.tsx
// description: '운영 콘솔 헤더와 로그인 화면에서 다크·라이트 테마를 즉시 전환하는 접근성 토글 버튼'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 사용자가 화면 어디서든 원클릭으로 다크 모드와 라이트 모드를 전환하고 스크린 리더에도 현재 테마 상태를 알려야 한다.
// [동작] useTheme()의 현재 theme과 toggleTheme()을 연결해 aria-pressed, aria-label, 해/달 아이콘과 한글 라벨을 렌더링한다.
// [확인] src/components/providers/theme-provider.test.tsx 및 Playwright E2E 다크 모드 전환 테스트로 검증한다.
// [한계] 고대비(high-contrast) 별도 테마는 제공하지 않으며 라이트/다크 2단계 전환만 지원한다.

"use client";

import { Moon, Sun } from "lucide-react";
import { useTheme } from "@/components/providers/theme-provider";
import { cn } from "@/lib/format";

export function ThemeToggle({ className }: { className?: string }) {
  const { theme, toggleTheme } = useTheme();
  const isDark = theme === "dark";

  return (
    <button
      type="button"
      data-testid="theme-toggle"
      aria-pressed={isDark}
      aria-label={isDark ? "라이트 모드로 전환" : "다크 모드로 전환"}
      onClick={toggleTheme}
      className={cn(
        "inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-[11px] font-semibold transition cursor-pointer",
        isDark
          ? "border-slate-700 bg-slate-800 text-amber-300 hover:bg-slate-700"
          : "border-slate-200 bg-white text-slate-700 hover:bg-slate-100",
        className
      )}
    >
      {isDark ? <Sun className="h-3.5 w-3.5" /> : <Moon className="h-3.5 w-3.5 text-indigo-600" />}
      <span>{isDark ? "라이트" : "다크"}</span>
    </button>
  );
}
