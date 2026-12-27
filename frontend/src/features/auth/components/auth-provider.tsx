// ---
// title: frontend/src/features/auth/components/auth-provider.tsx
// description: 'HttpOnly 리프레시 쿠키 자동 복구와 전역 알림 토스트를 제공하는 인증 컨텍스트 프로바이더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-27'
// ---
// [왜] localStorage에 제이슨 웹 토큰을 저장하지 않으면서도 새로고침 시 HttpOnly 리프레시 토큰 쿠키로
//   세션을 안전하게 복원하고, 모든 하위 페이지에 역할 기반 쓰기 권한(canWrite)과 토스트 알림을 공유해야 한다.
// [동작] useToastQueue, useTenantCapabilities, useAuthSessionSync 3개 하위 훅을 조합해 세션 복원,
//   다중 탭 동기화, 기능 플래그/A/B 변형 셀렉터, 로그인/로그아웃 액션을 AuthContext로 제공한다.
// [확인] src/features/auth/components/auth-provider.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] BroadcastChannel·Web Locks API를 지원하지 않는 구형 브라우저에서는 단일 탭 내 단일 실행(in-flight Promise)으로만 동작한다.

"use client";

import { usePathname } from "next/navigation";
import { createContext, ReactNode, useCallback, useContext, useMemo, useState } from "react";
import {
  apiClient,
  type AuthSession,
  broadcastAuthEvent,
  type CapabilitiesView,
  invalidateInFlightAuthOperations,
  syncKnownSession,
} from "@/api/client";
import type { SettlebookFeatureKey } from "@/api/types";
import { useAuthSessionSync } from "@/features/auth/hooks/use-auth-session-sync";
import { useTenantCapabilities } from "@/features/auth/hooks/use-tenant-capabilities";
import { type ToastItem, useToastQueue } from "@/features/auth/hooks/use-toast-queue";
import { canRoleWrite } from "@/features/auth/model/auth-policy";

export type { ToastItem };

interface AuthContextValue {
  session: AuthSession | null;
  capabilities: CapabilitiesView | null;
  activeTenantId: string | null;
  setActiveTenantId: (tenantId: string | null) => void;
  hydrating: boolean;
  canWrite: boolean;
  hasFeature: (feature: SettlebookFeatureKey) => boolean;
  experimentVariant: (experiment: string, fallback?: string) => string;
  login: (email: string, password: string, mfa?: { totpCode?: string; backupCode?: string }) => Promise<void>;
  refreshCapabilities: () => Promise<void>;
  updateSession: (next: AuthSession) => void;
  clearLocalSession: (notice?: { kind: ToastItem["kind"]; message: string }) => void;
  logout: () => Promise<void>;
  notify: (kind: ToastItem["kind"], message: string) => void;
}

export interface AuthToastContextValue {
  readonly toasts: readonly ToastItem[];
  readonly dismissToast: (id: number) => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);
const AuthToastContext = createContext<AuthToastContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  const [session, setSession] = useState<AuthSession | null>(null);
  const { toasts, notify, dismissToast } = useToastQueue();
  const {
    capabilities,
    activeTenantId,
    setActiveTenantId,
    hasFeature,
    experimentVariant,
    refreshCapabilities,
    resetTenantScope,
  } = useTenantCapabilities(session);

  const hydrating = useAuthSessionSync(session, setSession, resetTenantScope, pathname);

  const login = useCallback(
    async (email: string, password: string, mfa?: { totpCode?: string; backupCode?: string }) => {
      const auth = mfa ? await apiClient.login(email, password, mfa) : await apiClient.login(email, password);
      resetTenantScope();
      setSession(auth);
      notify("success", `${auth.email} (${auth.role}) 계정으로 로그인되었습니다.`);
    },
    [resetTenantScope, notify]
  );

  const updateSession = useCallback((next: AuthSession) => {
    syncKnownSession(next);
    setSession(next);
  }, []);

  const clearLocalSession = useCallback(
    (notice?: { kind: ToastItem["kind"]; message: string }) => {
      invalidateInFlightAuthOperations();
      broadcastAuthEvent({ type: "LOGGED_OUT" });
      setSession(null);
      resetTenantScope();
      if (notice) {
        notify(notice.kind, notice.message);
      }
    },
    [notify, resetTenantScope]
  );

  const logout = useCallback(async () => {
    try {
      await apiClient.logout();
      notify("info", "안전하게 로그아웃되었습니다.");
    } catch {
      notify("error", "서버 세션 종료를 확인하지 못했습니다. 이 브라우저의 세션은 비웠습니다.");
    } finally {
      setSession(null);
      resetTenantScope();
    }
  }, [notify, resetTenantScope]);

  const canWrite = canRoleWrite(session?.role);

  const authValue = useMemo<AuthContextValue>(
    () => ({
      session,
      capabilities,
      activeTenantId,
      setActiveTenantId,
      hydrating,
      canWrite,
      hasFeature,
      experimentVariant,
      login,
      refreshCapabilities,
      updateSession,
      clearLocalSession,
      logout,
      notify,
    }),
    [
      session,
      capabilities,
      activeTenantId,
      setActiveTenantId,
      hydrating,
      canWrite,
      hasFeature,
      experimentVariant,
      login,
      refreshCapabilities,
      updateSession,
      clearLocalSession,
      logout,
      notify,
    ]
  );

  const toastValue = useMemo<AuthToastContextValue>(
    () => ({ toasts, dismissToast }),
    [toasts, dismissToast]
  );

  return (
    <AuthContext.Provider value={authValue}>
      <AuthToastContext.Provider value={toastValue}>{children}</AuthToastContext.Provider>
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const authContext = useContext(AuthContext);
  if (!authContext) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return authContext;
}

export function useAuthToasts(): AuthToastContextValue {
  const toastContext = useContext(AuthToastContext);
  if (!toastContext) {
    throw new Error("useAuthToasts must be used inside AuthProvider");
  }
  return toastContext;
}
