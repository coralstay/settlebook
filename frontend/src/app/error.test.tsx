// ---
// title: frontend/src/app/error.test.tsx
// description: '전역 오류 경계(error.tsx)의 내부 오류 비노출·digest 경계값·다시 시도 reset 호출·대시보드 복귀 링크 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] error.tsx가 미검증 상태로 남으면 런타임 렌더링 예외 발생 시 내부 오류 메시지가 화면에 누출되거나 복구 버튼·참조 코드가
//   깨져도 회귀를 잡지 못한다. Khorikov AAA 단일 행위 원칙과 경계값(digest 없음·빈 문자열·유효 문자열)을 검증한다.
// [동작] 준비: digest 유무·빈 문자열 Error와 reset 스파이 → 실행: ConsoleErrorBoundary render 및 버튼 클릭 →
//   단언: 원시 오류 메시지·스택 미노출, digest 유효 시에만 참조 코드 표시, 다시 시도 클릭 시 reset 1회 호출, 대시보드 링크 href="/".
// [확인] cd frontend && npx vitest run src/app/error.test.tsx
// [한계] Next.js App Router 자체의 오류 경계 포착 메커니즘은 프레임워크 책임이다.

import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import ConsoleErrorBoundary from "./error";

describe("ConsoleErrorBoundary", () => {
  it("hides raw error messages and renders the digest reference code when present", () => {
    // Arrange
    const reset = vi.fn();
    const err = Object.assign(new Error("secret internal stack detail"), { digest: "DIGEST-901" });

    // Act
    render(<ConsoleErrorBoundary error={err} reset={reset} />);

    // Assert
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("화면을 표시하는 중 일시적인 오류가 발생했습니다");
    expect(screen.queryByText(/secret internal stack detail/)).toBeNull();
    expect(screen.getByText(/참조 코드: DIGEST-901/)).toBeTruthy();
    expect(screen.getByRole("link", { name: "대시보드로 이동" }).getAttribute("href")).toBe("/");
  });

  it("invokes reset exactly once when the user clicks retry", () => {
    // Arrange
    const reset = vi.fn();
    render(<ConsoleErrorBoundary error={new Error("transient")} reset={reset} />);

    // Act
    fireEvent.click(screen.getByRole("button", { name: "다시 시도" }));

    // Assert
    expect(reset).toHaveBeenCalledTimes(1);
  });

  it.each([
    { label: "undefined digest", error: new Error("boom") },
    { label: "empty-string digest boundary", error: Object.assign(new Error("boom"), { digest: "" }) },
  ])("omits the reference code suffix for $label", ({ error }) => {
    // Act
    render(<ConsoleErrorBoundary error={error} reset={vi.fn()} />);

    // Assert
    expect(screen.queryByText(/참조 코드:/)).toBeNull();
  });
});
