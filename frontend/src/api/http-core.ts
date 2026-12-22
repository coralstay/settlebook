// ---
// title: frontend/src/api/http-core.ts
// description: 'Settlebook API 클라이언트의 공통 HTTP/JSON/Text 전송, 401 단일 비행 토큰 갱신, Web Locks/BroadcastChannel 탭 동기화 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 1,000줄 이상의 단일 client.ts에서 HTTP 전송·타임아웃·401 단일 비행(single-flight) 토큰 회전·다중 탭 동기화
//   코어와 도메인별 엔드포인트 정의를 분리해 사람이 계층별로 읽고 수정하기 쉽게 만든다.
// [동작] requestJson()과 requestTextWithAuthRetry()가 AbortSignal.any 타임아웃, RFC 9457 오류 파싱(ApiError.code 보존),
//   429/503 Retry-After 안내, 401 시 navigator.locks 기반 단일 갱신 재시도를 제공한다.
// [확인] src/api/client.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 오프라인 큐잉이나 지수 백오프 자동 재전송은 제공하지 않으며 동일 출처(/api, /sim) 프록시를 전제로 한다.

import type { AuthSession } from "./types";

export class ApiError extends Error {
  readonly status: number;
  readonly code: string | undefined;

  constructor(message: string, status: number, code?: string) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
  }
}

export const API_BASE = process.env.NEXT_PUBLIC_API_BASE_URL ?? "";
export const SIM_BASE = process.env.NEXT_PUBLIC_SIM_BASE_URL ?? "";
export const DEFAULT_REQUEST_TIMEOUT_MS = 15_000;
export const EXPERIMENT_RUN_TIMEOUT_MS = 60_000;
export const SAFE_COHORT_ID_PATTERN = /^[A-Za-z0-9._-]{1,64}$/;

const AUTH_BROADCAST_CHANNEL = "settlebook-auth";
const STICKY_COHORT_STORAGE_KEY = "settlebook_exp_cohort";

export function getOrCreateStickyCohortId(): string | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    const existing = window.sessionStorage.getItem(STICKY_COHORT_STORAGE_KEY);
    if (existing && SAFE_COHORT_ID_PATTERN.test(existing)) {
      return existing;
    }
    const generated =
      typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
        ? `sb-${crypto.randomUUID()}`
        : `sb-${Date.now().toString(36)}`;
    window.sessionStorage.setItem(STICKY_COHORT_STORAGE_KEY, generated);
    return generated;
  } catch {
    return null;
  }
}

let inFlightRefresh: Promise<AuthSession> | null = null;
let lastKnownSession: AuthSession | null = null;
let sessionUpdatedHandler: ((session: AuthSession | null) => void) | null = null;

export function registerSessionSyncHandler(handler: ((session: AuthSession | null) => void) | null): void {
  sessionUpdatedHandler = handler;
}

export function syncKnownSession(session: AuthSession | null): void {
  lastKnownSession = session;
}

export function broadcastAuthEvent(
  event: { type: "SESSION_UPDATED"; session: AuthSession } | { type: "LOGGED_OUT" }
): void {
  if (event.type === "SESSION_UPDATED") {
    lastKnownSession = event.session;
  } else {
    lastKnownSession = null;
  }
  if (typeof window !== "undefined" && "BroadcastChannel" in window) {
    try {
      const ch = new BroadcastChannel(AUTH_BROADCAST_CHANNEL);
      ch.postMessage(event);
      ch.close();
    } catch {
      // Ignore cross-tab channel errors in restricted browsing contexts
    }
  }
}

function withDefaultTimeout(signal?: AbortSignal | null, timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS): AbortSignal | undefined {
  const timeoutSignal =
    typeof AbortSignal !== "undefined" && typeof AbortSignal.timeout === "function"
      ? AbortSignal.timeout(timeoutMs)
      : undefined;
  if (signal && timeoutSignal && typeof AbortSignal.any === "function") {
    return AbortSignal.any([signal, timeoutSignal]);
  }
  return signal ?? timeoutSignal;
}

function formatRetryAfterHint(resp: Response): string {
  if (resp.status !== 429 && resp.status !== 503) {
    return "";
  }
  const raw = resp.headers.get("Retry-After")?.trim();
  if (!raw || !/^\d+$/.test(raw)) {
    return "";
  }
  const seconds = Number(raw);
  return seconds > 0 ? ` (${seconds}초 후 다시 시도하세요.)` : "";
}

interface RawFetchResult {
  status: number;
  data?: unknown;
  errorMessage?: string;
  errorCode?: string | undefined;
}

async function rawFetchJson(
  url: string,
  options: RequestInit = {},
  accessToken?: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<RawFetchResult> {
  const headers = new Headers(options.headers);
  if (options.body && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  if (accessToken) {
    headers.set("Authorization", `Bearer ${accessToken}`);
  }
  const resp = await fetch(url, {
    ...options,
    headers,
    credentials: "include",
    signal: withDefaultTimeout(options.signal, timeoutMs) ?? null,
  });
  if (!resp.ok) {
    const text = await resp.text();
    const trimmed = text.trim();
    let detail = `HTTP ${resp.status}`;
    let errorCode: string | undefined;
    if (trimmed) {
      try {
        const parsed = JSON.parse(trimmed) as { detail?: string; title?: string; message?: string; code?: string };
        detail = parsed.detail ?? parsed.message ?? parsed.title ?? detail;
        errorCode = typeof parsed.code === "string" ? parsed.code : undefined;
      } catch {
        // Avoid dumping raw HTML proxy error pages (502/504) into UI toasts
        detail = trimmed.startsWith("<") ? `HTTP ${resp.status} 요청 처리 중 오류가 발생했습니다.` : trimmed.slice(0, 200);
      }
    }
    return { status: resp.status, errorMessage: `${detail}${formatRetryAfterHint(resp)}`, errorCode };
  }
  if (resp.status === 204) {
    return { status: 204 };
  }
  const bodyText = await resp.text();
  if (!bodyText.trim()) {
    return { status: resp.status };
  }
  try {
    return { status: resp.status, data: JSON.parse(bodyText) as unknown };
  } catch {
    return { status: resp.status, errorMessage: "서버 응답 형식이 올바르지 않습니다." };
  }
}

async function executeRefreshLocked(rejectedToken?: string): Promise<AuthSession> {
  const runRefresh = async (): Promise<AuthSession> => {
    const res = await rawFetchJson(`${API_BASE}/api/v1/auth/refresh`, {
      method: "POST",
      headers: { "X-Requested-With": "XMLHttpRequest" },
    });
    if (res.errorMessage !== undefined || !res.data) {
      lastKnownSession = null;
      sessionUpdatedHandler?.(null);
      throw new Error(res.errorMessage ?? "Session refresh failed");
    }
    const session = res.data as AuthSession;
    lastKnownSession = session;
    sessionUpdatedHandler?.(session);
    broadcastAuthEvent({ type: "SESSION_UPDATED", session });
    return session;
  };

  // Serialize cross-tab refresh calls so 2 tabs reloading simultaneously never submit the same 1-time refresh cookie.
  // Never short-circuit when the cached token is the exact token just rejected with HTTP 401 (e.g. early revocation).
  if (typeof navigator !== "undefined" && "locks" in navigator && typeof navigator.locks.request === "function") {
    return navigator.locks.request("settlebook-refresh-lock", async () => {
      if (lastKnownSession) {
        const remainingMs = Date.parse(lastKnownSession.expiresAt) - Date.now();
        const isRejectedToken = Boolean(rejectedToken && lastKnownSession.accessToken === rejectedToken);
        if (remainingMs > 120_000 && !isRejectedToken) {
          return lastKnownSession;
        }
      }
      return runRefresh();
    });
  }
  return runRefresh();
}

export function refreshSingleFlight(rejectedToken?: string): Promise<AuthSession> {
  inFlightRefresh ??= executeRefreshLocked(rejectedToken).finally(() => {
    inFlightRefresh = null;
  });
  return inFlightRefresh;
}

export async function requestJson<T>(
  url: string,
  options: RequestInit = {},
  accessToken?: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<T> {
  const first = await rawFetchJson(url, options, accessToken, timeoutMs);
  if (first.errorMessage === undefined) {
    return first.data as T;
  }
  // Auto-refresh once on expired or early-revoked access token (401) for authenticated non-auth API calls
  if (first.status === 401 && accessToken && !url.includes("/api/v1/auth/")) {
    let refreshed: AuthSession;
    try {
      refreshed = await refreshSingleFlight(accessToken);
    } catch {
      throw new Error(first.errorMessage);
    }
    // Preserve exact downstream 400/403/500 error from the retried request instead of overwriting with stale 401
    const retried = await rawFetchJson(url, options, refreshed.accessToken, timeoutMs);
    if (retried.errorMessage === undefined) {
      return retried.data as T;
    }
    throw new ApiError(retried.errorMessage, retried.status, retried.errorCode);
  }
  throw new ApiError(first.errorMessage, first.status, first.errorCode);
}

async function rawFetchText(
  url: string,
  accessToken: string,
  fallbackErrorPrefix: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<{ status: number; text?: string; errorMessage?: string }> {
  const headers: Record<string, string> = { Authorization: `Bearer ${accessToken}` };
  const resp = await fetch(url, {
    headers,
    credentials: "include",
    signal: withDefaultTimeout(undefined, timeoutMs) ?? null,
  });
  if (!resp.ok) {
    const bodyText = await resp.text().catch(() => "");
    let detail = `${fallbackErrorPrefix} (HTTP ${resp.status})`;
    const trimmed = bodyText.trim();
    if (trimmed) {
      try {
        const parsed = JSON.parse(trimmed) as { detail?: string; message?: string; title?: string };
        detail = parsed.detail ?? parsed.message ?? parsed.title ?? detail;
      } catch {
        detail = trimmed.startsWith("<") ? detail : trimmed.slice(0, 200);
      }
    }
    return { status: resp.status, errorMessage: `${detail}${formatRetryAfterHint(resp)}` };
  }
  return { status: resp.status, text: await resp.text() };
}

export async function requestTextWithAuthRetry(
  url: string,
  accessToken: string,
  fallbackErrorPrefix: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<string> {
  const first = await rawFetchText(url, accessToken, fallbackErrorPrefix, timeoutMs);
  if (first.errorMessage === undefined && first.text !== undefined) {
    return first.text;
  }
  if (first.status === 401 && accessToken) {
    let refreshed: AuthSession;
    try {
      refreshed = await refreshSingleFlight(accessToken);
    } catch {
      throw new Error(first.errorMessage ?? fallbackErrorPrefix);
    }
    const retried = await rawFetchText(url, refreshed.accessToken, fallbackErrorPrefix, timeoutMs);
    if (retried.errorMessage === undefined && retried.text !== undefined) {
      return retried.text;
    }
    throw new Error(retried.errorMessage ?? fallbackErrorPrefix);
  }
  throw new Error(first.errorMessage ?? fallbackErrorPrefix);
}
