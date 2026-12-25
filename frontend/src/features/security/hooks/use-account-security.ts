// ---
// title: frontend/src/features/security/hooks/use-account-security.ts
// description: '계정 보안 모달의 프로필·세션 조회와 비밀번호 변경·TOTP 등록/해제·세션 폐기 상태를 캡슐화하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 계정 보안 모달에서 데이터 로딩·취소·중복 제출 방지 로직을 분리해 프레젠테이션 컴포넌트를 순수하고
//   읽기 쉽게 유지하며, 조회/변경을 하위 훅으로 나누어 순환 복잡도를 7 이하로 관리한다.
// [동작] useAsyncResource로 보안 프로필과 활성 세션 목록을 병렬 조회하고, useAccountSecurityActions로
//   비밀번호 변경·TOTP 등록/활성화/해제·세션 개별/전체 폐기 명령을 조율한다.
// [확인] src/features/security/components/account-security-modal.test.tsx 및 e2e/account-security.spec.ts로 검증한다.
// [한계] 인증 컨텍스트(useAuth) 내부에서만 사용할 수 있다.

"use client";

import { useState } from "react";
import { apiClient } from "@/api/client";
import type {
  AccountSecurityProfileView,
  ActiveSessionView,
  TotpActivationView,
  TotpSetupView,
} from "@/api/types";
import { useAuth } from "@/features/auth";
import { useAsyncAction } from "@/hooks/use-async-action";
import { type AsyncResourceHandle, useAsyncResource } from "@/hooks/use-async-resource";

interface AccountSecuritySnapshot {
  readonly profile: AccountSecurityProfileView;
  readonly sessions: ActiveSessionView[];
}

function useTotpMutations(
  accessToken: string | null,
  reloadResource: () => void,
  notify: (kind: "success" | "error" | "info", message: string) => void
) {
  const [totpSetup, setTotpSetup] = useState<TotpSetupView | null>(null);
  const [activationOnce, setActivationOnce] = useState<TotpActivationView | null>(null);
  const onError = (message: string) => notify("error", message);

  const beginTotpAction = useAsyncAction(
    async () => {
      if (!accessToken) return;
      setTotpSetup(await apiClient.beginTotpSetup(accessToken));
      setActivationOnce(null);
    },
    { fallbackError: "TOTP 등록 시작에 실패했습니다.", onError }
  );

  const confirmTotpAction = useAsyncAction(
    async (code: string) => {
      if (!accessToken) return false;
      const activated = await apiClient.confirmTotpSetup(accessToken, code.trim());
      setActivationOnce(activated);
      setTotpSetup(null);
      notify("success", "2차 인증(TOTP)을 활성화했습니다. 아래 일회용 복구 코드를 안전하게 보관하세요.");
      reloadResource();
      return true;
    },
    { fallbackError: "TOTP 코드 검증에 실패했습니다.", onError }
  );

  const disableTotpAction = useAsyncAction(
    async (currentPassword: string, totpCode: string) => {
      if (!accessToken) return false;
      await apiClient.disableTotp(accessToken, { currentPassword, totpCode: totpCode.trim() });
      setActivationOnce(null);
      notify("info", "2차 인증(TOTP)을 해제했습니다.");
      reloadResource();
      return true;
    },
    { fallbackError: "2차 인증 해제에 실패했습니다.", onError }
  );

  return {
    totpSetup,
    activationOnce,
    mfaBusy: beginTotpAction.isRunning || confirmTotpAction.isRunning || disableTotpAction.isRunning,
    beginTotpSetup: beginTotpAction.run,
    confirmTotpSetup: confirmTotpAction.run,
    disableTotp: disableTotpAction.run,
  };
}

function useSessionMutations(
  accessToken: string | null,
  resource: AsyncResourceHandle<AccountSecuritySnapshot>,
  onClose: () => void
) {
  const { logout, notify } = useAuth();
  const [revokingSessionId, setRevokingSessionId] = useState<string | null>(null);
  const onError = (message: string) => notify("error", message);

  const revokeSessionAction = useAsyncAction(
    async (familyId: string) => {
      if (!accessToken) return;
      setRevokingSessionId(familyId);
      try {
        await apiClient.revokeSession(accessToken, familyId);
        resource.mutate((current) => {
          if (!current) return null;
          const nextSessions = current.sessions.filter((item) => item.familyId !== familyId);
          return { profile: { ...current.profile, activeSessionCount: nextSessions.length }, sessions: nextSessions };
        });
        notify("success", "선택한 세션을 즉시 폐기했습니다.");
      } finally {
        setRevokingSessionId(null);
      }
    },
    { fallbackError: "세션 폐기에 실패했습니다.", onError }
  );

  const logoutAllAction = useAsyncAction(
    async () => {
      if (!accessToken) return;
      setRevokingSessionId("ALL");
      try {
        const result = await apiClient.logoutAllSessions(accessToken);
        notify("info", `모든 기기의 활성 세션 ${result.revokedSessionCount}건을 폐기했습니다.`);
        onClose();
        await logout();
      } finally {
        setRevokingSessionId(null);
      }
    },
    { fallbackError: "전체 로그아웃에 실패했습니다.", onError }
  );

  return {
    revokingSessionId,
    revokeSession: revokeSessionAction.run,
    logoutAll: logoutAllAction.run,
  };
}

async function loadAccountSecuritySnapshot(
  accessToken: string | null,
  signal: AbortSignal
): Promise<AccountSecuritySnapshot> {
  if (!accessToken) {
    throw new Error("인증 세션이 없습니다.");
  }
  const [profile, sessions] = await Promise.all([
    apiClient.getSecurityProfile(accessToken, signal),
    apiClient.listActiveSessions(accessToken, signal),
  ]);
  return { profile, sessions };
}

function resolveAccountSecurityDisplay(
  snapshot: AccountSecuritySnapshot | null,
  fallbackEmail: string | undefined
) {
  if (snapshot === null) {
    return { email: fallbackEmail ?? "-", profile: null, sessions: [] as ActiveSessionView[] };
  }
  const email = snapshot.profile.email.length > 0 ? snapshot.profile.email : (fallbackEmail ?? "-");
  return {
    email,
    profile: snapshot.profile,
    sessions: snapshot.sessions,
  };
}

export function useAccountSecurity(onClose: () => void) {
  const { session, updateSession, notify } = useAuth();
  const accessToken = session?.accessToken ?? null;
  const onError = (message: string) => notify("error", message);

  const resource = useAsyncResource<AccountSecuritySnapshot>({
    enabled: accessToken !== null,
    queryKey: accessToken ?? "anonymous",
    load: (signal) => loadAccountSecuritySnapshot(accessToken, signal),
    fallbackError: "계정 보안 정보를 불러오지 못했습니다.",
    onError,
  });

  const changePasswordAction = useAsyncAction(
    async (currentPassword: string, newPassword: string) => {
      if (!accessToken) return false;
      const nextSession = await apiClient.changePassword(accessToken, { currentPassword, newPassword });
      updateSession(nextSession);
      notify("success", "비밀번호를 변경하고 기존 기기의 세션을 모두 폐기했습니다.");
      resource.reload();
      return true;
    },
    { fallbackError: "비밀번호 변경에 실패했습니다.", onError }
  );

  const totp = useTotpMutations(accessToken, resource.reload, notify);
  const sessionMutations = useSessionMutations(accessToken, resource, onClose);
  const display = resolveAccountSecurityDisplay(resource.data, session?.email);

  return {
    ...display,
    isLoading: resource.isLoading,
    changingPassword: changePasswordAction.isRunning,
    changePassword: changePasswordAction.run,
    ...totp,
    ...sessionMutations,
  };
}
