// ---
// title: frontend/src/components/auth-provider.tsx
// description: 'HttpOnly 리프레시 쿠키 자동 복구와 전역 알림 토스트를 제공하는 인증 컨텍스트 프로바이더'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] localStorage에 제이슨 웹 토큰을 저장하지 않으면서도 새로고침 시 HttpOnly 리프레시 토큰 쿠키로
//   세션을 안전하게 복원하고, 모든 하위 페이지에 역할 기반 쓰기 권한(canWrite)과 토스트 알림을 공유해야 한다.
// [동작] 마운트 시 /api/v1/auth/refresh를 1회 호출해 유효 세션을 복원하며, login·logout·notify 함수를
//   React Context로 제공하고 토스트 알림은 4.5초 뒤 자동 해제한다.
// [확인] Next.js 프로덕션 빌드 및 실운영 브라우저·HTTP 세션 흐름 검증으로 확인한다.
// [한계] 다중 브라우저 탭 간 로그아웃 상태 동기화(BroadcastChannel)는 구현하지 않았다.

"use client";

import { createContext, ReactNode, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { apiClient, AuthSession } from "@/api/client";

export interface ToastItem {
  id: number;
  kind: "success" | "error" | "info";
  message: string;
}

interface AuthContextValue {
  session: AuthSession | null;
  hydrating: boolean;
  canWrite: boolean;
  toasts: ToastItem[];
  login: (email: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
  notify: (kind: ToastItem["kind"], message: string) => void;
  dismissToast: (id: number) => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<AuthSession | null>(null);
  const [hydrating, setHydrating] = useState(true);
  const [toasts, setToasts] = useState<ToastItem[]>([]);

  const dismissToast = useCallback((id: number) => {
    setToasts((prev) => prev.filter((item) => item.id !== id));
  }, []);

  const notify = useCallback(
    (kind: ToastItem["kind"], message: string) => {
      const id = Date.now() + Math.floor(Math.random() * 1000);
      setToasts((prev) => [...prev.slice(-3), { id, kind, message }]);
      setTimeout(() => dismissToast(id), 4500);
    },
    [dismissToast]
  );

  useEffect(() => {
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
    return () => {
      active = false;
    };
  }, []);

  const login = useCallback(
    async (email: string, password: string) => {
      const auth = await apiClient.login(email, password);
      setSession(auth);
      notify("success", `${auth.email} (${auth.role}) 계정으로 로그인되었습니다.`);
    },
    [notify]
  );

  const logout = useCallback(async () => {
    try {
      await apiClient.logout();
    } finally {
      setSession(null);
      notify("info", "안전하게 로그아웃되었습니다.");
    }
  }, [notify]);

  const value = useMemo<AuthContextValue>(
    () => ({
      session,
      hydrating,
      canWrite: session?.role === "TENANT_ADMIN" || session?.role === "SUPER_ADMIN",
      toasts,
      login,
      logout,
      notify,
      dismissToast,
    }),
    [session, hydrating, toasts, login, logout, notify, dismissToast]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return ctx;
}
