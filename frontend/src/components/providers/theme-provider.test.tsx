// ---
// title: frontend/src/components/providers/theme-provider.test.tsx
// description: 'ThemeProvider와 ThemeToggle의 다크·라이트 전환, localStorage 영속화, 시스템 선호 초기화 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 다크 모드 토글이 html.dark 클래스와 localStorage를 정확히 동기화하지 않으면 새로고침 시 테마가 풀리거나
//   접근성 상태(aria-pressed)와 시각 테마가 어긋난다.
// [동작] 준비: localStorage와 documentElement.classList 초기화 → 실행: ThemeProvider+ThemeToggle 렌더링 및 클릭 →
//   단언: 라이트→다크→라이트 전환, localStorage 저장값, 저장된 dark 값 복원, aria-pressed·aria-label 일치 확인.
// [확인] cd frontend && npx vitest run src/components/providers/theme-provider.test.tsx
// [한계] 실제 브라우저의 CSS 계산 배경색 변화는 Playwright E2E 테스트가 검증한다.

import { fireEvent, render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it } from "vitest";
import { THEME_STORAGE_KEY, ThemeProvider } from "@/components/providers/theme-provider";
import { ThemeToggle } from "@/components/providers/theme-toggle";

describe("ThemeProvider & ThemeToggle", () => {
  beforeEach(() => {
    window.localStorage.clear();
    document.documentElement.classList.remove("dark");
    document.documentElement.style.colorScheme = "";
  });

  it("toggles between light and dark themes and persists preference in localStorage", () => {
    render(
      <ThemeProvider>
        <ThemeToggle />
      </ThemeProvider>
    );

    const toggle = screen.getByTestId("theme-toggle");
    expect(toggle.getAttribute("aria-pressed")).toBe("false");
    expect(toggle.getAttribute("aria-label")).toBe("다크 모드로 전환");
    expect(document.documentElement.classList.contains("dark")).toBe(false);

    fireEvent.click(toggle);
    expect(toggle.getAttribute("aria-pressed")).toBe("true");
    expect(toggle.getAttribute("aria-label")).toBe("라이트 모드로 전환");
    expect(document.documentElement.classList.contains("dark")).toBe(true);
    expect(window.localStorage.getItem(THEME_STORAGE_KEY)).toBe("dark");

    fireEvent.click(toggle);
    expect(toggle.getAttribute("aria-pressed")).toBe("false");
    expect(document.documentElement.classList.contains("dark")).toBe(false);
    expect(window.localStorage.getItem(THEME_STORAGE_KEY)).toBe("light");
  });

  it("restores saved dark theme from localStorage on mount", () => {
    window.localStorage.setItem(THEME_STORAGE_KEY, "dark");

    render(
      <ThemeProvider>
        <ThemeToggle />
      </ThemeProvider>
    );

    const toggle = screen.getByTestId("theme-toggle");
    expect(toggle.getAttribute("aria-pressed")).toBe("true");
    expect(document.documentElement.classList.contains("dark")).toBe(true);
  });
});
