// ---
// title: frontend/src/api/auth-api.ts
// description: '인증·자가 비밀번호 변경·TOTP 2차 인증·다중 기기 세션 제어 API 호출 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 인증과 계정 자가 보안 엔드포인트(/api/v1/auth/*)를 독립 모듈로 분리해 client.ts 가독성과 유지보수성을 높인다.
// [동작] http-core의 requestJson·refreshSingleFlight·broadcastAuthEvent를 조합해 로그인, MFA, 세션 제어 호출을 제공한다.
// [확인] src/api/client.test.ts 및 e2e/account-security.spec.ts로 검증한다.
// [한계] 세션 상태 보관과 리프레시 타이머는 components/auth-provider.tsx가 담당한다.

import { readStoredAnonymousVisitorId } from "@/lib/ux-telemetry/acquisition";
import {
  API_BASE,
  broadcastAuthEvent,
  invalidateInFlightAuthOperations,
  refreshSingleFlight,
  requestJson,
} from "./http-core";
import type {
  AccountSecurityProfileView,
  ActiveSessionView,
  AuthSession,
  LogoutAllSessionsResponse,
  TotpActivationView,
  TotpSetupView,
} from "./types";

export const authApi = {
  async login(
    email: string,
    password: string,
    mfa?: { totpCode?: string; backupCode?: string }
  ): Promise<AuthSession> {
    const payload: Record<string, string> = { email, password };
    if (mfa?.totpCode) payload.totpCode = mfa.totpCode;
    if (mfa?.backupCode) payload.backupCode = mfa.backupCode;
    const anonymousVisitorId = readStoredAnonymousVisitorId();
    const requestHeaders: Record<string, string> = {};
    if (anonymousVisitorId) {
      requestHeaders["X-Settlebook-Visitor"] = anonymousVisitorId;
    }
    invalidateInFlightAuthOperations();
    const session = await requestJson<AuthSession>(`${API_BASE}/api/v1/auth/login`, {
      method: "POST",
      headers: requestHeaders,
      body: JSON.stringify(payload),
    });
    invalidateInFlightAuthOperations();
    broadcastAuthEvent({ type: "SESSION_UPDATED", session });
    return session;
  },
  getSecurityProfile(token: string, signal?: AbortSignal): Promise<AccountSecurityProfileView> {
    return requestJson<AccountSecurityProfileView>(`${API_BASE}/api/v1/auth/me`, { signal: signal ?? null }, token);
  },
  async changePassword(
    token: string,
    payload: { currentPassword: string; newPassword: string }
  ): Promise<AuthSession> {
    const session = await requestJson<AuthSession>(
      `${API_BASE}/api/v1/auth/change-password`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
    invalidateInFlightAuthOperations();
    broadcastAuthEvent({ type: "SESSION_UPDATED", session });
    return session;
  },
  beginTotpSetup(token: string): Promise<TotpSetupView> {
    return requestJson<TotpSetupView>(`${API_BASE}/api/v1/auth/mfa/totp/setup`, { method: "POST" }, token);
  },
  confirmTotpSetup(token: string, totpCode: string): Promise<TotpActivationView> {
    return requestJson<TotpActivationView>(
      `${API_BASE}/api/v1/auth/mfa/totp/verify`,
      { method: "POST", body: JSON.stringify({ totpCode }) },
      token
    );
  },
  async disableTotp(
    token: string,
    payload: { currentPassword: string; totpCode?: string; backupCode?: string }
  ): Promise<void> {
    await requestJson<undefined>(
      `${API_BASE}/api/v1/auth/mfa/totp/disable`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  listActiveSessions(token: string, signal?: AbortSignal): Promise<ActiveSessionView[]> {
    return requestJson<ActiveSessionView[]>(`${API_BASE}/api/v1/auth/sessions`, { signal: signal ?? null }, token);
  },
  async revokeSession(token: string, familyId: string): Promise<void> {
    await requestJson<undefined>(
      `${API_BASE}/api/v1/auth/sessions/${encodeURIComponent(familyId)}`,
      { method: "DELETE" },
      token
    );
  },
  async logoutAllSessions(token: string): Promise<LogoutAllSessionsResponse> {
    invalidateInFlightAuthOperations();
    const logoutResponse = await requestJson<LogoutAllSessionsResponse>(
      `${API_BASE}/api/v1/auth/logout-all`,
      { method: "POST" },
      token
    );
    broadcastAuthEvent({ type: "LOGGED_OUT" });
    return logoutResponse;
  },
  refresh(): Promise<AuthSession> {
    return refreshSingleFlight();
  },
  async logout(): Promise<void> {
    invalidateInFlightAuthOperations();
    try {
      await requestJson<undefined>(`${API_BASE}/api/v1/auth/logout`, {
        method: "POST",
        headers: { "X-Requested-With": "XMLHttpRequest" },
      });
    } finally {
      invalidateInFlightAuthOperations();
      broadcastAuthEvent({ type: "LOGGED_OUT" });
    }
  },
};
