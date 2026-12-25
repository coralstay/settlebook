// ---
// title: frontend/src/app/login/page.test.tsx
// description: '전용 로그인 라우트(/login)의 미인증 렌더링·로그인 후 안전 리다이렉트·오픈 리다이렉트 차단 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] /login 라우트가 미인증 시 경량 로그인 화면을 렌더링하고, 인증 완료 시 ?next= 경로를 안전하게 검증해
//   외부 도메인 오픈 리다이렉트를 차단하는지 단위 테스트로 고정한다.
// [동작] useAuth·useRouter·useSearchParams를 목킹해 미인증, 정상 내부 ?next=, 악성 외부 ?next= 분기를 단언한다.
// [확인] npm --prefix frontend run test -- src/app/login/page.test.tsx
// [한계] 실제 브라우저 청크 격리 검증은 Playwright e2e/login-split-and-cdn.spec.ts가 수행한다.

import { render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { useAuth } from "@/features/auth";
import { authValue, makeSession } from "@/test/fixtures";
import LoginPage from "./page";

const replaceMock = vi.fn();
const searchParamsState = vi.hoisted(() => ({ query: "" }));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: replaceMock }),
  useSearchParams: () => new URLSearchParams(searchParamsState.query),
}));
vi.mock("@/features/auth/components/auth-provider", () => ({
  useAuth: vi.fn(),
}));

describe("LoginPage", () => {
  beforeEach(() => {
    replaceMock.mockReset();
    searchParamsState.query = "";
    vi.mocked(useAuth).mockReturnValue(authValue({ session: null, hydrating: false }));
  });

  it("renders LoginScreen without redirecting when unauthenticated", () => {
    render(<LoginPage />);
    expect(screen.getByRole("button", { name: "콘솔 입장" })).toBeTruthy();
    expect(replaceMock).not.toHaveBeenCalled();
  });

  it("redirects authenticated users to a validated internal next route", async () => {
    searchParamsState.query = "next=/orders";
    vi.mocked(useAuth).mockReturnValue(authValue({ session: makeSession(), hydrating: false }));

    render(<LoginPage />);

    await waitFor(() => {
      expect(replaceMock).toHaveBeenCalledWith("/orders");
    });
  });

  it("falls back to root when next parameter attempts an open redirect", async () => {
    searchParamsState.query = "next=https://evil.example.com/steal";
    vi.mocked(useAuth).mockReturnValue(authValue({ session: makeSession(), hydrating: false }));

    render(<LoginPage />);

    await waitFor(() => {
      expect(replaceMock).toHaveBeenCalledWith("/");
    });
  });
});
