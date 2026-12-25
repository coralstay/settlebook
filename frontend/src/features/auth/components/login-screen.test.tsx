// ---
// title: frontend/src/features/auth/components/login-screen.test.tsx
// description: '로그인 화면의 입력값 제출·제출 중 잠금·실패 문구 표시·데모 계정 채우기 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-25'
// ---
// [왜] 로그인 실패 문구가 사라지거나 제출 중 버튼이 잠기지 않으면 중복 로그인 요청과 원인 불명 실패가 생기며,
//   2차 인증(TOTP)이 활성화된 계정은 MFA_REQUIRED 응답 시 코드 입력 단계로 전환되어야 한다.
// [동작] 준비: useAuth 모의(login 제어 가능 Promise) → 실행: 이메일·비밀번호 입력 후 제출 → 단언: login 인자,
//   제출 중 "인증 중..." 비활성화, 실패 시 서버 문구 표시와 버튼 복구, MFA_REQUIRED 수신 시 TOTP 입력 단계와 3인자 재제출.
// [확인] cd frontend && npx vitest run src/features/auth/components/login-screen.test.tsx
// [한계] 화면 왼쪽 아키텍처 소개 영역의 문구는 검증하지 않는다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/api/client";
import { useAuth } from "@/features/auth/components/auth-provider";
import { authValue } from "@/test/fixtures";
import { LoginScreen } from "@/features/auth/components/login-screen";

vi.mock("@/features/auth/components/auth-provider", () => ({ useAuth: vi.fn() }));

describe("LoginScreen", () => {
  const login = vi.fn<
    (email: string, password: string, mfa?: { totpCode?: string; backupCode?: string }) => Promise<void>
  >();

  beforeEach(() => {
    login.mockReset();
    vi.mocked(useAuth).mockReturnValue(authValue({ login }));
  });

  it("submits the typed credentials and locks the button while authenticating", async () => {
    let resolveLogin: () => void = () => undefined;
    login.mockImplementation(() => new Promise<void>((resolve) => (resolveLogin = resolve)));
    render(<LoginScreen />);
    fireEvent.change(screen.getByLabelText("이메일"), { target: { value: "viewer@settlebook.dev" } });
    fireEvent.change(screen.getByLabelText("비밀번호"), { target: { value: "pw-1234" } });
    fireEvent.click(screen.getByRole("button", { name: "콘솔 입장" }));

    expect(login).toHaveBeenCalledWith("viewer@settlebook.dev", "pw-1234");
    const pending = await screen.findByRole("button", { name: "인증 중..." });
    expect((pending as HTMLButtonElement).disabled).toBe(true);
    resolveLogin();
    await screen.findByRole("button", { name: "콘솔 입장" });
  });

  it("shows the server error and clears it on the next attempt", async () => {
    login.mockRejectedValueOnce(new Error("이메일 또는 비밀번호가 올바르지 않습니다.")).mockResolvedValueOnce(undefined);
    render(<LoginScreen />);
    fireEvent.click(screen.getByRole("button", { name: "콘솔 입장" }));
    expect(await screen.findByText("이메일 또는 비밀번호가 올바르지 않습니다.")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "콘솔 입장" }));
    await waitFor(() => expect(screen.queryByText("이메일 또는 비밀번호가 올바르지 않습니다.")).toBeNull());
    expect(login).toHaveBeenCalledTimes(2);
    await screen.findByRole("button", { name: "콘솔 입장" });
  });

  it("reveals the TOTP 2FA input when the server returns MFA_REQUIRED and resubmits with totpCode", async () => {
    login
      .mockRejectedValueOnce(new ApiError("TOTP required", 401, "MFA_REQUIRED"))
      .mockResolvedValueOnce(undefined);
    render(<LoginScreen />);
    fireEvent.click(screen.getByRole("button", { name: "콘솔 입장" }));

    const totpInput = await screen.findByLabelText("TOTP 6자리 인증 코드");
    fireEvent.change(totpInput, { target: { value: "654321" } });
    fireEvent.click(screen.getByRole("button", { name: "2차 인증 확인 후 입장" }));

    await waitFor(() =>
      expect(login).toHaveBeenLastCalledWith("admin@settlebook.dev", "Settlebook!2026", {
        totpCode: "654321",
      })
    );
  });

  it("switches between TOTP and one-time backup code mode and resets challenge when picking a demo preset", async () => {
    login
      .mockRejectedValueOnce(new ApiError("TOTP required", 401, "MFA_REQUIRED"))
      .mockResolvedValueOnce(undefined);
    render(<LoginScreen />);
    fireEvent.click(screen.getByRole("button", { name: "콘솔 입장" }));
    await screen.findByLabelText("TOTP 6자리 인증 코드");

    fireEvent.click(screen.getByRole("button", { name: "복구 코드로 인증" }));
    fireEvent.change(screen.getByLabelText("일회용 복구 코드"), { target: { value: "ABCD-EFGH" } });
    fireEvent.click(screen.getByRole("button", { name: "2차 인증 확인 후 입장" }));

    await waitFor(() =>
      expect(login).toHaveBeenLastCalledWith("admin@settlebook.dev", "Settlebook!2026", {
        backupCode: "ABCD-EFGH",
      })
    );

    fireEvent.click(screen.getByRole("button", { name: /재무 감사자/ }));
    expect(screen.queryByLabelText("일회용 복구 코드")).toBeNull();
  });
});
