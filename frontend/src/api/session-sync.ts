// ---
// title: frontend/src/api/session-sync.ts
// description: '다중 탭 BroadcastChannel 인증 세션 동기화·최신 세션 캐시·세션 고정 A/B 코호트 ID 관리 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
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
const BROADCAST_PROPAGATION_SETTLE_MS = 25;

export type AuthBroadcastEvent =
  | { type: "SESSION_UPDATED"; session: AuthSession }
  | { type: "LOGGED_OUT" };

let lastKnownSession: AuthSession | null = null;
let sessionUpdatedHandler: ((session: AuthSession | null) => void) | null = null;
let sharedAuthChannel: BroadcastChannel | null = null;
let sharedChannelCtor: typeof BroadcastChannel | null = null;
let authGeneration = 0;
let activeRefreshController: AbortController | null = null;
let scopedSuperAdminTenantId: string | null = null;
const broadcastListeners = new Set<(event: AuthBroadcastEvent) => void>();

export function getAuthGeneration(): number {
  return authGeneration;
}

export function advanceAuthGeneration(): number {
  authGeneration += 1;
  activeRefreshController?.abort();
  activeRefreshController = null;
  return authGeneration;
}

export function bindActiveRefreshController(controller: AbortController | null): void {
  activeRefreshController = controller;
}

export function syncScopedSuperAdminTenantId(tenantId: string | null): void {
  scopedSuperAdminTenantId = tenantId && tenantId.trim() !== "" ? tenantId.trim() : null;
}

export function getScopedSuperAdminTenantId(): string | null {
  return scopedSuperAdminTenantId;
}

export function appendScopedTenantParam(url: string, explicitTenantId?: string | null): string {
  const tenantId = explicitTenantId ?? scopedSuperAdminTenantId;
  if (!tenantId || tenantId.trim() === "") {
    return url;
  }
  const separator = url.includes("?") ? "&" : "?";
  return `${url}${separator}tenantId=${encodeURIComponent(tenantId.trim())}`;
}

export function withScopedTenantBody<Payload extends object>(
  payload: Payload,
  explicitTenantId?: string | null
): Payload & { tenantId?: string } {
  const tenantId = explicitTenantId ?? scopedSuperAdminTenantId;
  if (!tenantId || tenantId.trim() === "") {
    return payload;
  }
  return { ...payload, tenantId: tenantId.trim() };
}

function parseBroadcastEvent(payload: unknown): AuthBroadcastEvent | null {
  if (!payload || typeof payload !== "object") {
    return null;
  }
  const message = payload as { type?: string; session?: AuthSession };
  if (message.type === "SESSION_UPDATED" && message.session) {
    return { type: "SESSION_UPDATED", session: message.session };
  }
  return message.type === "LOGGED_OUT" ? { type: "LOGGED_OUT" } : null;
}

function handleIncomingBroadcastPayload(payload: unknown): void {
  const event = parseBroadcastEvent(payload);
  if (!event) {
    return;
  }
  if (event.type === "LOGGED_OUT") {
    advanceAuthGeneration();
    scopedSuperAdminTenantId = null;
    notifySessionUpdated(null);
  } else {
    notifySessionUpdated(event.session);
  }
  broadcastListeners.forEach((listener) => listener(event));
}

function closeChannelSafely(channel: BroadcastChannel | null): void {
  if (!channel) {
    return;
  }
  try {
    channel.close();
  } catch {
    // Ignore cleanup errors on stale channel instances
  }
}

export function ensureSharedAuthChannel(): BroadcastChannel | null {
  if (typeof window === "undefined" || !("BroadcastChannel" in window)) {
    return null;
  }
  if (sharedAuthChannel && sharedChannelCtor === window.BroadcastChannel) {
    return sharedAuthChannel;
  }
  closeChannelSafely(sharedAuthChannel);
  try {
    const channel = new window.BroadcastChannel(AUTH_BROADCAST_CHANNEL);
    channel.onmessage = (event: MessageEvent) => handleIncomingBroadcastPayload(event.data);
    sharedAuthChannel = channel;
    sharedChannelCtor = window.BroadcastChannel;
    return channel;
  } catch {
    sharedAuthChannel = null;
    sharedChannelCtor = null;
    return null;
  }
}

export function subscribeAuthBroadcast(listener: (event: AuthBroadcastEvent) => void): () => void {
  ensureSharedAuthChannel();
  broadcastListeners.add(listener);
  return () => {
    broadcastListeners.delete(listener);
    if (broadcastListeners.size === 0) {
      closeChannelSafely(sharedAuthChannel);
      sharedAuthChannel = null;
      sharedChannelCtor = null;
    }
  };
}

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

export function broadcastAuthEvent(event: AuthBroadcastEvent): void {
  lastKnownSession = event.type === "SESSION_UPDATED" ? event.session : null;
  if (event.type === "LOGGED_OUT") {
    scopedSuperAdminTenantId = null;
  }
  const channel = ensureSharedAuthChannel();
  if (!channel) {
    return;
  }
  try {
    channel.postMessage(event);
  } catch {
    // Ignore cross-tab channel errors in restricted browsing contexts
  }
}

export async function settleCrossTabBroadcastPropagation(): Promise<void> {
  if (typeof window === "undefined" || !("BroadcastChannel" in window)) {
    return;
  }
  await new Promise<void>((resolve) => {
    setTimeout(resolve, BROADCAST_PROPAGATION_SETTLE_MS);
  });
}

export function canReuseCachedSession(rejectedToken?: string): boolean {
  if (!lastKnownSession) {
    return false;
  }
  const remainingMs = Date.parse(lastKnownSession.expiresAt) - Date.now();
  const isRejectedToken = Boolean(rejectedToken && lastKnownSession.accessToken === rejectedToken);
  return remainingMs > 120_000 && !isRejectedToken;
}
