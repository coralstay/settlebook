// ---
// title: frontend/src/features/security/components/account-security-modal.test.tsx
// description: '계정 보안 대화상자의 자가 비밀번호 변경·TOTP 등록/검증/1회성 복구 코드·활성 세션 폐기 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-27'
// ---
// [왜] 개인정보 안전성 확보조치 기준 제5~6조의 비밀번호 자가 변경, TOTP 2차 인증 등록·복구 코드 노출,
//   다중 기기 세션 폐기 흐름이 회귀 없이 동작하는지 단위 테스트로 고정한다.
// [동작] apiClient와 useAuth를 모의한 뒤 AccountSecurityModal을 렌더링해 비밀번호 변경, TOTP 설정·확인,
//   세션 개별 폐기 호출 인자와 화면 출력을 검증한다.
// [확인] cd frontend && npx vitest run src/features/security/components/account-security-modal.test.tsx
// [한계] 실제 TOTP HMAC-SHA1 계산과 리프레시 쿠키 회전은 백엔드 ComplianceHardeningIntegrationTest가 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/features/auth";
import {
  authValue,
  makeAccountSecurityProfile,
  makeActiveSession,
  makeSession,
  makeTotpActivation,
  makeTotpSetup,
} from "@/test/fixtures";
import { AccountSecurityModal } from "@/features/security/components/account-security-modal";

const api = vi.hoisted(() => ({
  getSecurityProfile: vi.fn<typeof apiClient.getSecurityProfile>(),
  listActiveSessions: vi.fn<typeof apiClient.listActiveSessions>(),
  changePassword: vi.fn<typeof apiClient.changePassword>(),
  beginTotpSetup: vi.fn<typeof apiClient.beginTotpSetup>(),
  confirmTotpSetup: vi.fn<typeof apiClient.confirmTotpSetup>(),
  disableTotp: vi.fn<typeof apiClient.disableTotp>(),
  revokeSession: vi.fn<typeof apiClient.revokeSession>(),
  logoutAllSessions: vi.fn<typeof apiClient.logoutAllSessions>(),
}));

vi.mock("@/features/auth", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

describe("AccountSecurityModal", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    vi.clearAllMocks();
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    api.getSecurityProfile.mockResolvedValue(makeAccountSecurityProfile({ passwordRotationRecommended: true }));
    api.listActiveSessions.mockResolvedValue([makeActiveSession()]);
  });

  it("changes password, activates TOTP with one-time backup codes, and revokes an active session", async () => {
    const refreshedSession = makeSession({ accessToken: "rotated-access-token" });
    api.changePassword.mockResolvedValue(refreshedSession);
    api.beginTotpSetup.mockResolvedValue(makeTotpSetup());
    api.confirmTotpSetup.mockResolvedValue(makeTotpActivation());
    api.revokeSession.mockResolvedValue(undefined);

    render(<AccountSecurityModal onClose={vi.fn()} />);
    expect(await screen.findByText(/90일이 경과했습니다/)).toBeTruthy();

    fireEvent.change(screen.getByLabelText("현재 비밀번호"), { target: { value: "Settlebook!2026" } });
    fireEvent.change(screen.getByLabelText("새 비밀번호"), { target: { value: "NewSecure#2027" } });
    fireEvent.click(screen.getByRole("button", { name: "비밀번호 변경" }));
    await waitFor(() =>
      expect(api.changePassword).toHaveBeenCalledWith("access-token", {
        currentPassword: "Settlebook!2026",
        newPassword: "NewSecure#2027",
      })
    );
    expect(auth.updateSession).toHaveBeenCalledWith(refreshedSession);

    fireEvent.click(screen.getByRole("button", { name: "TOTP 2차 인증 등록 시작" }));
    expect(await screen.findByText("JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP")).toBeTruthy();
    const qrSvg = screen.getByTestId("totp-offline-qr-svg");
    expect(qrSvg.tagName.toLowerCase()).toBe("svg");
    expect(qrSvg.querySelector("path")?.getAttribute("d")).toContain("M");
    fireEvent.change(screen.getByLabelText("인증 앱 6자리 코드 확인"), { target: { value: "123456" } });
    fireEvent.click(screen.getByRole("button", { name: "2차 인증 활성화" }));
    expect(await screen.findByText("ABCD-EFGH")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "세션 폐기" }));
    await waitFor(() =>
      expect(api.revokeSession).toHaveBeenCalledWith("access-token", "00000000-0000-4000-8000-000000000921")
    );
  });

  it("disables enabled TOTP and triggers logout-all across devices", async () => {
    const onClose = vi.fn();
    api.getSecurityProfile.mockResolvedValue(
      makeAccountSecurityProfile({ totpEnabled: true, totpVerifiedAt: "2026-12-21T09:00:00Z" })
    );
    api.disableTotp.mockResolvedValue(undefined);
    api.logoutAllSessions.mockResolvedValue({ revokedSessionCount: 3 });

    render(<AccountSecurityModal onClose={onClose} />);
    const disablePwd = await screen.findByLabelText("현재 비밀번호 (해제 확인)");
    fireEvent.change(disablePwd, { target: { value: "Settlebook!2026" } });
    fireEvent.change(screen.getByLabelText("현재 6자리 TOTP 코드"), { target: { value: "654321" } });
    fireEvent.click(screen.getByRole("button", { name: "2차 인증 해제" }));
    await waitFor(() =>
      expect(api.disableTotp).toHaveBeenCalledWith("access-token", {
        currentPassword: "Settlebook!2026",
        totpCode: "654321",
      })
    );

    fireEvent.click(screen.getByRole("button", { name: "모든 기기 로그아웃" }));
    await waitFor(() => expect(api.logoutAllSessions).toHaveBeenCalledWith("access-token"));
    expect(onClose).toHaveBeenCalled();
    const logoutAllNotice = vi.mocked(auth.clearLocalSession).mock.calls[0]?.[0];
    expect(logoutAllNotice?.kind).toBe("info");
    expect(logoutAllNotice?.message).toContain("3건");
    expect(auth.logout).not.toHaveBeenCalled();
  });

  it("clears local session and closes modal when revoking the current session", async () => {
    const onClose = vi.fn();
    api.listActiveSessions.mockResolvedValue([makeActiveSession({ currentSession: true })]);
    api.revokeSession.mockResolvedValue(undefined);

    render(<AccountSecurityModal onClose={onClose} />);
    const revokeBtn = await screen.findByRole("button", { name: "세션 폐기" });
    fireEvent.click(revokeBtn);

    await waitFor(() => {
      expect(api.revokeSession).toHaveBeenCalledWith("access-token", "00000000-0000-4000-8000-000000000921");
      expect(onClose).toHaveBeenCalled();
    });
    const revokeNotice = vi.mocked(auth.clearLocalSession).mock.calls[0]?.[0];
    expect(revokeNotice?.kind).toBe("info");
  });
});
