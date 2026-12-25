// ---
// title: frontend/src/features/auth/hooks/use-auth-session-sync.ts
// description: 'HttpOnly 리프레시 쿠키 초기 세션 복원, BroadcastChannel 다중 탭 동기화 및 만료 90초 전 선제 갱신 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] AuthProvider에서 초기 세션 하이드레이션·BroadcastChannel 구독·선제 토큰 갱신 타이머를 분리해
//   인증 프로바이더의 순환 복잡도와 책임을 낮춘다.
// [동작] 마운트 시 /api/v1/auth/refresh로 세션을 복원하고 타 탭 SESSION_UPDATED·LOGGED_OUT 이벤트를 동기화하며,
//   액세스 토큰 만료 90초 전에 자동으로 리프레시를 예약한다.
// [확인] src/features/auth/components/auth-provider.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] BroadcastChannel 미지원 브라우저에서는 단일 탭 내부 동기화만 수행한다.

"use client";

import { useEffect, useState } from "react";
import { apiClient, type AuthSession, registerSessionSyncHandler, syncKnownSession } from "@/api/client";

function openAuthBroadcastChannel(
  onSessionUpdate: (session: AuthSession) => void,
  onLoggedOut: () => void
): BroadcastChannel | null {
  if (typeof window === "undefined" || !("BroadcastChannel" in window)) {
    return null;
  }
  try {
    const channel = new BroadcastChannel("settlebook-auth");
    channel.onmessage = (messageEvent: MessageEvent) => {
      const payload = messageEvent.data as { type?: string; session?: AuthSession } | null;
      if (payload?.type === "SESSION_UPDATED" && payload.session) {
        onSessionUpdate(payload.session);
      } else if (payload?.type === "LOGGED_OUT") {
        onLoggedOut();
      }
    };
    return channel;
  } catch {
    return null;
  }
}

export function useAuthSessionSync(
  session: AuthSession | null,
  setSession: (next: AuthSession | null) => void,
  onClearCapabilities: () => void
): boolean {
  const [hydrating, setHydrating] = useState(true);

  useEffect(() => {
    registerSessionSyncHandler(setSession);
    const channel = openAuthBroadcastChannel(
      (nextSession) => {
        syncKnownSession(nextSession);
        setSession(nextSession);
      },
      () => {
        syncKnownSession(null);
        setSession(null);
        onClearCapabilities();
      }
    );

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
      registerSessionSyncHandler(null);
      channel?.close();
    };
  }, [setSession, onClearCapabilities]);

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
  }, [session?.expiresAt, setSession]);

  return hydrating;
}
