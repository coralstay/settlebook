// ---
// title: frontend/src/components/providers/theme-provider.tsx
// description: '라이트·다크 테마 상태를 localStorage와 html.dark 클래스로 동기화하는 React 컨텍스트 프로바이더'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 운영 콘솔 전역(로그인·대시보드·원장·규칙·대사·실험·전표·시뮬레이터)이 새로고침 후에도
//   선택한 다크/라이트 테마를 깜빡임 없이 일관되게 유지해야 한다.
// [동작] localStorage(settlebook-theme)와 시스템 선호(prefers-color-scheme)를 읽어 documentElement.classList의
//   dark 클래스와 colorScheme을 동기화하고, toggleTheme/setTheme 컨텍스트를 하위 컴포넌트에 제공한다.
// [확인] src/components/providers/theme-provider.test.tsx(Vitest) 및 Playwright 다크 모드 전환·새로고침 유지 테스트로 검증한다.
// [한계] 시스템 설정 실시간 변경(matchMedia change) 구독은 생략하고 초기 진입 시점 선호와 사용자 명시 토글을 우선한다.

"use client";

import { createContext, ReactNode, useCallback, useContext, useEffect, useState } from "react";

export type ThemeMode = "light" | "dark";
export const THEME_STORAGE_KEY = "settlebook-theme";

interface ThemeContextValue {
  theme: ThemeMode;
  setTheme: (next: ThemeMode) => void;
  toggleTheme: () => void;
}

const noop = (): void => undefined;

const DEFAULT_CONTEXT: ThemeContextValue = {
  theme: "light",
  setTheme: noop,
  toggleTheme: noop,
};

const ThemeContext = createContext<ThemeContextValue>(DEFAULT_CONTEXT);

function readStoredThemePreference(): ThemeMode | null {
  try {
    const stored = window.localStorage.getItem(THEME_STORAGE_KEY);
    return stored === "dark" || stored === "light" ? stored : null;
  } catch {
    return null;
  }
}

function prefersSystemDarkMode(): boolean {
  const hasDarkClass = typeof document !== "undefined" && document.documentElement.classList.contains("dark");
  const matchesMedia =
    typeof window.matchMedia === "function" && window.matchMedia("(prefers-color-scheme: dark)").matches;
  return hasDarkClass || matchesMedia;
}

function detectInitialTheme(): ThemeMode {
  if (typeof window === "undefined") {
    return "light";
  }
  return readStoredThemePreference() ?? (prefersSystemDarkMode() ? "dark" : "light");
}

function applyThemeToDocument(theme: ThemeMode): void {
  if (typeof document === "undefined") {
    return;
  }
  const root = document.documentElement;
  root.classList.toggle("dark", theme === "dark");
  root.style.colorScheme = theme;
}

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [theme, setThemeState] = useState<ThemeMode>("light");

  useEffect(() => {
    const initial = detectInitialTheme();
    applyThemeToDocument(initial);
    // Sync client-detected preference after SSR hydration without mismatching server HTML
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setThemeState(initial);
  }, []);

  const setTheme = useCallback((next: ThemeMode) => {
    setThemeState(next);
    applyThemeToDocument(next);
    try {
      window.localStorage.setItem(THEME_STORAGE_KEY, next);
    } catch {
      // Ignore storage persistence errors
    }
  }, []);

  const toggleTheme = useCallback(() => {
    setThemeState((previousTheme) => {
      const next: ThemeMode = previousTheme === "dark" ? "light" : "dark";
      applyThemeToDocument(next);
      try {
        window.localStorage.setItem(THEME_STORAGE_KEY, next);
      } catch {
        // Ignore storage persistence errors
      }
      return next;
    });
  }, []);

  return <ThemeContext.Provider value={{ theme, setTheme, toggleTheme }}>{children}</ThemeContext.Provider>;
}

export function useTheme(): ThemeContextValue {
  return useContext(ThemeContext);
}
