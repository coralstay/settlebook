// ---
// title: frontend/src/components/auth-provider.tsx
// description: 'HttpOnly 리프레시 쿠키 자동 복구와 전역 알림 토스트를 제공하는 인증 컨텍스트 프로바이더'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] localStorage에 제이슨 웹 토큰을 저장하지 않으면서도 새로고침 시 HttpOnly 리프레시 토큰 쿠키로
//   세션을 안전하게 복원하고, 모든 하위 페이지에 역할 기반 쓰기 권한(canWrite)과 토스트 알림을 공유해야 한다.
// [동작] 마운트 시 단일 실행(single-flight)으로 /api/v1/auth/refresh를 호출해 세션을 복원하고, 만료 90초 전 자동 선제 갱신과
//   BroadcastChannel 기반 다중 탭 세션·로그아웃 동기화, 언마운트 시 토스트 타이머 정리를 수행한다. 서버 로그아웃이 실패해도 로컬 세션은 비우고 오류 알림을 띄운다.
// [확인] Next.js 프로덕션 빌드 및 실운영 브라우저·HTTP 세션 흐름 검증으로 확인한다. Vitest 회귀 테스트 src/components/auth-provider.test.tsx도 실행한다.
// [한계] BroadcastChannel·Web Locks API를 지원하지 않는 구형 브라우저에서는 단일 탭 내 단일 실행(in-flight Promise)으로만 동작한다.

"use client";

import { createContext, ReactNode, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { apiClient, AuthSession, CapabilitiesView, registerSessionSyncHandler, syncKnownSession } from "@/api/client";
import type { SettlebookFeatureKey } from "@/api/types";
import { DEFAULT_SETTLEBOOK_FEATURES } from "@/components/feature-gate";

export interface ToastItem {
  id: number;
  kind: "success" | "error" | "info";
  message: string;
}

interface AuthContextValue {
  session: AuthSession | null;
  capabilities: CapabilitiesView | null;
  activeTenantId: string | null;
  setActiveTenantId: (tenantId: string | null) => void;
  hydrating: boolean;
  canWrite: boolean;
  hasFeature: (feature: SettlebookFeatureKey) => boolean;
  experimentVariant: (experiment: string, fallback?: string) => string;
  toasts: ToastItem[];
  login: (email: string, password: string, mfa?: { totpCode?: string; backupCode?: string }) => Promise<void>;
  refreshCapabilities: () => Promise<void>;
  updateSession: (next: AuthSession) => void;
  logout: () => Promise<void>;
  notify: (kind: ToastItem["kind"], message: string) => void;
  dismissToast: (id: number) => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<AuthSession | null>(null);
  const [superAdminTenantId, setSuperAdminTenantId] = useState<string | null>(null);
  const [capabilitiesEntry, setCapabilitiesEntry] = useState<{
    token: string;
    tenantScope: string | null;
    view: CapabilitiesView;
  } | null>(null);
  const [hydrating, setHydrating] = useState(true);
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastSeqRef = useRef(0);
  const toastTimersRef = useRef<Map<number, ReturnType<typeof setTimeout>>>(new Map());

  const dismissToast = useCallback((id: number) => {
    const existing = toastTimersRef.current.get(id);
    if (existing !== undefined) {
      clearTimeout(existing);
      toastTimersRef.current.delete(id);
    }
    setToasts((prev) => prev.filter((item) => item.id !== id));
  }, []);

  const notify = useCallback(
    (kind: ToastItem["kind"], message: string) => {
      toastSeqRef.current += 1;
      const id = toastSeqRef.current;
      setToasts((prev) => [...prev.slice(-3), { id, kind, message }]);
      const timer = setTimeout(() => {
        toastTimersRef.current.delete(id);
        setToasts((prev) => prev.filter((item) => item.id !== id));
      }, 4500);
      toastTimersRef.current.set(id, timer);
    },
    []
  );

  useEffect(() => {
    registerSessionSyncHandler(setSession);
    let channel: BroadcastChannel | null = null;
    if (typeof window !== "undefined" && "BroadcastChannel" in window) {
      try {
        channel = new BroadcastChannel("settlebook-auth");
        channel.onmessage = (messageEvent: MessageEvent) => {
          const broadcastMessage = messageEvent.data as { type?: string; session?: AuthSession } | null;
          if (broadcastMessage?.type === "SESSION_UPDATED" && broadcastMessage.session) {
            syncKnownSession(broadcastMessage.session);
            setSession(broadcastMessage.session);
          } else if (broadcastMessage?.type === "LOGGED_OUT") {
            syncKnownSession(null);
            setSession(null);
            setCapabilitiesEntry(null);
          }
        };
      } catch {
        channel = null;
      }
    }

    let active = true;
    apiClient
      .refresh()
      .then((refreshed) => {
        if (active) setSession(refreshed);
      })
      .catch(() => {
        if (active) setSession(null);
      })
      .finally(() => {
        if (active) setHydrating(false);
      });

    const timers = toastTimersRef.current;
    return () => {
      active = false;
      registerSessionSyncHandler(null);
      channel?.close();
      timers.forEach((timerId) => clearTimeout(timerId));
      timers.clear();
    };
  }, []);

  // Proactively refresh the 15-minute access token 90 seconds before expiry so idle console tabs never fail with 401
  useEffect(() => {
    if (!session?.expiresAt) {
      return;
    }
    const expiresAtMs = Date.parse(session.expiresAt);
    if (Number.isNaN(expiresAtMs)) {
      return;
    }
    const delayMs = Math.max(5_000, expiresAtMs - Date.now() - 90_000);
    const timer = setTimeout(() => {
      apiClient.refresh().catch(() => {
        setSession(null);
      });
    }, delayMs);
    return () => clearTimeout(timer);
  }, [session?.expiresAt]);

  const activeTenantId = session?.role === "SUPER_ADMIN" ? superAdminTenantId : (session?.tenantId ?? null);
  const superAdminScopeParam = session?.role === "SUPER_ADMIN" ? superAdminTenantId : null;

  const setActiveTenantId = useCallback(
    (nextTenantId: string | null) => {
      if (session?.role === "SUPER_ADMIN") {
        setSuperAdminTenantId(nextTenantId);
      }
    },
    [session?.role]
  );

  // Load per-tenant / per-role capabilities from backend single source of truth whenever session token or SUPER_ADMIN tenant scope changes
  useEffect(() => {
    const token = session?.accessToken;
    if (!token) {
      return;
    }
    let active = true;
    const capabilitiesRequest = superAdminScopeParam
      ? apiClient.getCapabilities(token, undefined, superAdminScopeParam)
      : apiClient.getCapabilities(token);
    capabilitiesRequest
      .then((view) => {
        if (active) setCapabilitiesEntry({ token, tenantScope: superAdminScopeParam, view });
      })
      .catch(() => {
        if (active) setCapabilitiesEntry(null);
      });
    return () => {
      active = false;
    };
  }, [session?.accessToken, superAdminScopeParam]);

  const activeCapabilities =
    session &&
    capabilitiesEntry?.token === session.accessToken &&
    capabilitiesEntry.tenantScope === superAdminScopeParam
      ? capabilitiesEntry.view
      : null;

  const hasFeature = useCallback(
    (feature: SettlebookFeatureKey): boolean => {
      const map: Partial<Record<string, boolean>> = activeCapabilities?.features ?? DEFAULT_SETTLEBOOK_FEATURES;
      return map[feature] === true;
    },
    [activeCapabilities]
  );

  const experimentVariant = useCallback(
    (experiment: string, fallback = "control"): string => {
      // Defensive runtime guard for cross-tier skew if settlebook-api rolls back to a revision omitting experiments.
      const experimentsMap = (activeCapabilities as { experiments?: Partial<Record<string, string>> } | null)
        ?.experiments;
      const assigned = experimentsMap?.[experiment];
      return typeof assigned === "string" && assigned.trim().length > 0 ? assigned : fallback;
    },
    [activeCapabilities]
  );

  const login = useCallback(
    async (email: string, password: string, mfa?: { totpCode?: string; backupCode?: string }) => {
      const auth = mfa ? await apiClient.login(email, password, mfa) : await apiClient.login(email, password);
      setCapabilitiesEntry(null);
      setSession(auth);
      notify("success", `${auth.email} (${auth.role}) 계정으로 로그인되었습니다.`);
    },
    [notify]
  );

  const updateSession = useCallback((next: AuthSession) => {
    syncKnownSession(next);
    setSession(next);
  }, []);

  const refreshCapabilities = useCallback(async () => {
    const token = session?.accessToken;
    if (!token) {
      return;
    }
    try {
      const view = superAdminScopeParam
        ? await apiClient.getCapabilities(token, undefined, superAdminScopeParam)
        : await apiClient.getCapabilities(token);
      setCapabilitiesEntry({ token, tenantScope: superAdminScopeParam, view });
    } catch {
      // Keep prior capabilities snapshot on transient error
    }
  }, [session?.accessToken, superAdminScopeParam]);

  const logout = useCallback(async () => {
    try {
      await apiClient.logout();
      notify("info", "안전하게 로그아웃되었습니다.");
    } catch {
      notify("error", "서버 세션 종료를 확인하지 못했습니다. 이 브라우저의 세션은 비웠습니다.");
    } finally {
      setSession(null);
      setSuperAdminTenantId(null);
      setCapabilitiesEntry(null);
    }
  }, [notify]);

  const value = useMemo<AuthContextValue>(
    () => ({
      session,
      capabilities: activeCapabilities,
      activeTenantId,
      setActiveTenantId,
      hydrating,
      canWrite: session?.role === "TENANT_ADMIN" || session?.role === "SUPER_ADMIN",
      hasFeature,
      experimentVariant,
      toasts,
      login,
      refreshCapabilities,
      updateSession,
      logout,
      notify,
      dismissToast,
    }),
    [session, activeCapabilities, activeTenantId, setActiveTenantId, hydrating, hasFeature, experimentVariant, toasts, login, refreshCapabilities, updateSession, logout, notify, dismissToast]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const authContext = useContext(AuthContext);
  if (!authContext) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return authContext;
}
