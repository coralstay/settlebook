// ---
// title: frontend/src/api/session-sync.ts
// description: '다중 탭 BroadcastChannel 인증 세션 동기화·최신 세션 캐시·세션 고정 A/B 코호트 ID 관리 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] http-core.ts에서 브라우저 다중 탭 세션 동기화와 코호트 ID 저장 책임을 분리해
//   HTTP 전송 코어가 300줄 상한과 단일 책임 경계를 유지하도록 만든다.
// [동작] sessionStorage 기반 고정 코호트 ID를 발급·조회하고, BroadcastChannel과 메모리 핸들러로
//   인증 세션 갱신·로그아웃 이벤트를 전파한다.
// [확인] src/api/client.test.ts 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 서버 사이드 렌더링(SSR) 환경에서는 window가 없으므로 코호트 ID 조회가 null을 반환한다.

import type { AuthSession } from "./types";

export const SAFE_COHORT_ID_PATTERN = /^[A-Za-z0-9._-]{1,64}$/;

const AUTH_BROADCAST_CHANNEL = "settlebook-auth";
const STICKY_COHORT_STORAGE_KEY = "settlebook_exp_cohort";

let lastKnownSession: AuthSession | null = null;
let sessionUpdatedHandler: ((session: AuthSession | null) => void) | null = null;

function generateCohortId(): string {
  const hasCryptoUuid = typeof crypto !== "undefined" && typeof crypto.randomUUID === "function";
  return hasCryptoUuid ? `sb-${crypto.randomUUID()}` : `sb-${Date.now().toString(36)}`;
}

export function getOrCreateStickyCohortId(): string | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    const existing = window.sessionStorage.getItem(STICKY_COHORT_STORAGE_KEY);
    if (existing && SAFE_COHORT_ID_PATTERN.test(existing)) {
      return existing;
    }
    const generated = generateCohortId();
    window.sessionStorage.setItem(STICKY_COHORT_STORAGE_KEY, generated);
    return generated;
  } catch {
    return null;
  }
}

export function registerSessionSyncHandler(handler: ((session: AuthSession | null) => void) | null): void {
  sessionUpdatedHandler = handler;
}

export function syncKnownSession(session: AuthSession | null): void {
  lastKnownSession = session;
}

export function getLastKnownSession(): AuthSession | null {
  return lastKnownSession;
}

export function notifySessionUpdated(session: AuthSession | null): void {
  lastKnownSession = session;
  sessionUpdatedHandler?.(session);
}

export function broadcastAuthEvent(
  event: { type: "SESSION_UPDATED"; session: AuthSession } | { type: "LOGGED_OUT" }
): void {
  lastKnownSession = event.type === "SESSION_UPDATED" ? event.session : null;
  if (typeof window === "undefined" || !("BroadcastChannel" in window)) {
    return;
  }
  try {
    const channel = new BroadcastChannel(AUTH_BROADCAST_CHANNEL);
    channel.postMessage(event);
    channel.close();
  } catch {
    // Ignore cross-tab channel errors in restricted browsing contexts
  }
}

export function canReuseCachedSession(rejectedToken?: string): boolean {
  if (!lastKnownSession) {
    return false;
  }
  const remainingMs = Date.parse(lastKnownSession.expiresAt) - Date.now();
  const isRejectedToken = Boolean(rejectedToken && lastKnownSession.accessToken === rejectedToken);
  return remainingMs > 120_000 && !isRejectedToken;
}
