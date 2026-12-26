// ---
// title: frontend/src/features/auth/hooks/use-auth-session-sync.ts
// description: 'HttpOnly 리프레시 쿠키 초기 세션 복원, BroadcastChannel 다중 탭 동기화 및 만료 90초 전 선제 갱신 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] AuthProvider에서 초기 세션 하이드레이션·BroadcastChannel 구독·선제 토큰 갱신 타이머를 분리해
//   인증 프로바이더의 순환 복잡도와 책임을 낮춘다.
// [동작] 마운트 시 /api/v1/auth/refresh로 세션을 복원하고 타 탭 SESSION_UPDATED·LOGGED_OUT 이벤트를 동기화하며,
//   액세스 토큰 만료 90초 전에 자동으로 리프레시를 예약한다.
// [확인] src/features/auth/components/auth-provider.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] BroadcastChannel 미지원 브라우저에서는 단일 탭 내부 동기화만 수행한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import {
  apiClient,
  type AuthSession,
  isDefinitiveAuthRejection,
  registerSessionSyncHandler,
  subscribeAuthBroadcast,
  syncKnownSession,
} from "@/api/client";

const PROACTIVE_REFRESH_BASE_LEAD_MS = 90_000;
const PROACTIVE_REFRESH_MAX_JITTER_MS = 30_000;
const MIN_PROACTIVE_REFRESH_DELAY_MS = 5_000;
const MAX_PROACTIVE_REFRESH_DELAY_MS = 2_147_483_647;
const TRANSIENT_REFRESH_RETRY_DELAY_MS = 30_000;

function sampleSecureJitterMs(maxJitterMs = PROACTIVE_REFRESH_MAX_JITTER_MS): number {
  if (typeof crypto !== "undefined" && typeof crypto.getRandomValues === "function") {
    const buffer = new Uint32Array(1);
    crypto.getRandomValues(buffer);
    return (buffer[0] ?? 0) % (maxJitterMs + 1);
  }
  return 0;
}

export function computeProactiveRefreshDelayMs(
  expiresAtIso: string,
  nowMs = Date.now(),
  jitterMs = sampleSecureJitterMs()
): number | null {
  const expiresAtMs = Date.parse(expiresAtIso);
  if (Number.isNaN(expiresAtMs)) {
    return null;
  }
  const boundedJitterMs = Math.max(0, Math.min(PROACTIVE_REFRESH_MAX_JITTER_MS, jitterMs));
  const leadWindowMs = PROACTIVE_REFRESH_BASE_LEAD_MS + boundedJitterMs;
  const rawDelayMs = Math.max(MIN_PROACTIVE_REFRESH_DELAY_MS, expiresAtMs - nowMs - leadWindowMs);
  return Math.min(MAX_PROACTIVE_REFRESH_DELAY_MS, rawDelayMs);
}

function isPublicTenantPortalPath(pathname: string | null): boolean {
  return typeof pathname === "string" && pathname.startsWith("/tenants/");
}

function buildPrincipalIdentityKey(session: AuthSession): string {
  return `${session.userId}:${session.role}:${session.tenantId ?? "global"}`;
}

export function useAuthSessionSync(
  session: AuthSession | null,
  setSession: (next: AuthSession | null) => void,
  onResetTenantScope: () => void,
  pathname: string | null = null
): boolean {
  const isPublicPortal = isPublicTenantPortalPath(pathname);
  const [hydrationSettled, setHydrationSettled] = useState(false);
  const currentSessionRef = useRef<AuthSession | null>(session);
  const lastPrincipalKeyRef = useRef<string | null>(session ? buildPrincipalIdentityKey(session) : null);

  useEffect(() => {
    currentSessionRef.current = session;
    if (session) {
      lastPrincipalKeyRef.current = buildPrincipalIdentityKey(session);
    }
  }, [session]);

  const applySyncedSession = useCallback(
    (nextSession: AuthSession | null) => {
      if (nextSession === null) {
        syncKnownSession(null);
        setSession(null);
        onResetTenantScope();
        return;
      }
      const nextPrincipalKey = buildPrincipalIdentityKey(nextSession);
      if (lastPrincipalKeyRef.current !== null && lastPrincipalKeyRef.current !== nextPrincipalKey) {
        onResetTenantScope();
      }
      lastPrincipalKeyRef.current = nextPrincipalKey;
      syncKnownSession(nextSession);
      setSession(nextSession);
    },
    [onResetTenantScope, setSession]
  );

  useEffect(() => {
    registerSessionSyncHandler(applySyncedSession);
    const unsubscribeBroadcast = subscribeAuthBroadcast(() => undefined);
    return () => {
      registerSessionSyncHandler(null);
      unsubscribeBroadcast();
    };
  }, [applySyncedSession]);

  useEffect(() => {
    if (isPublicPortal || hydrationSettled) {
      return;
    }
    let active = true;
    apiClient
      .refresh()
      .then((refreshed) => {
        if (active) applySyncedSession(refreshed);
      })
      .catch(() => {
        if (active && currentSessionRef.current === null) {
          setSession(null);
        }
      })
      .finally(() => {
        if (active) setHydrationSettled(true);
      });
    return () => {
      active = false;
    };
  }, [isPublicPortal, hydrationSettled, applySyncedSession, setSession]);

  // Proactively refresh the 15-minute access token 90-120s before expiry (jittered) to prevent multi-tab herds.
  // Transient 503/429/network errors preserve the active session and retry once; only definitive 401/403 clears it.
  useEffect(() => {
    if (!session?.expiresAt) {
      return;
    }
    const delayMs = computeProactiveRefreshDelayMs(session.expiresAt);
    if (delayMs === null) {
      return;
    }
    let active = true;
    let retryTimer: ReturnType<typeof setTimeout> | null = null;
    const executeProactiveRefresh = () => {
      apiClient.refresh().catch((refreshError: unknown) => {
        if (!active) return;
        if (isDefinitiveAuthRejection(refreshError)) {
          applySyncedSession(null);
          return;
        }
        const remainingMs = Date.parse(session.expiresAt) - Date.now();
        if (remainingMs > MIN_PROACTIVE_REFRESH_DELAY_MS) {
          retryTimer = setTimeout(
            executeProactiveRefresh,
            Math.min(TRANSIENT_REFRESH_RETRY_DELAY_MS, remainingMs - 1_000)
          );
        }
      });
    };
    const timer = setTimeout(executeProactiveRefresh, delayMs);
    return () => {
      active = false;
      clearTimeout(timer);
      if (retryTimer !== null) {
        clearTimeout(retryTimer);
      }
    };
  }, [session?.expiresAt, applySyncedSession]);

  return !isPublicPortal && !hydrationSettled && session === null;
}
