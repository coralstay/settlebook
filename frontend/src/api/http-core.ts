// ---
// title: frontend/src/api/http-core.ts
// description: 'Settlebook API 클라이언트의 공통 HTTP/JSON/Text 전송, 401 단일 비행 토큰 갱신, Web Locks/BroadcastChannel 탭 동기화 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 1,000줄 이상의 단일 client.ts에서 HTTP 전송·타임아웃·401 단일 비행(single-flight) 토큰 회전·다중 탭 동기화
//   코어와 도메인별 엔드포인트 정의를 분리해 사람이 계층별로 읽고 수정하기 쉽게 만든다.
// [동작] requestJson()과 requestTextWithAuthRetry()가 AbortSignal.any 타임아웃, RFC 9457 오류 파싱(ApiError.code 보존),
//   429/503 Retry-After 안내, 401 시 navigator.locks 기반 단일 갱신 재시도를 제공한다.
// [확인] src/api/client.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 오프라인 큐잉이나 지수 백오프 자동 재전송은 제공하지 않으며 동일 출처(/api, /sim) 프록시를 전제로 한다.

import {
  ApiError,
  buildJsonRequestHeaders,
  buildQueryString,
  canRetryJsonWithRefresh,
  formatRetryAfterHint,
  isDefinitiveAuthRejection,
  isTransientAvailabilityError,
  parseProblemErrorBody,
  withDefaultTimeout,
} from "./http-error";
import {
  advanceAuthGeneration,
  appendScopedTenantParam,
  bindActiveRefreshController,
  broadcastAuthEvent,
  canReuseCachedSession,
  ensureSharedAuthChannel,
  getAuthGeneration,
  getLastKnownSession,
  getOrCreateStickyCohortId,
  getScopedSuperAdminTenantId,
  notifySessionUpdated,
  registerSessionSyncHandler,
  SAFE_COHORT_ID_PATTERN,
  settleCrossTabBroadcastPropagation,
  subscribeAuthBroadcast,
  syncKnownSession,
  syncScopedSuperAdminTenantId,
  withScopedTenantBody,
} from "./session-sync";
import type { AuthSession } from "./types";

export {
  ApiError,
  appendScopedTenantParam,
  broadcastAuthEvent,
  buildQueryString,
  getOrCreateStickyCohortId,
  getScopedSuperAdminTenantId,
  isDefinitiveAuthRejection,
  registerSessionSyncHandler,
  SAFE_COHORT_ID_PATTERN,
  subscribeAuthBroadcast,
  syncKnownSession,
  syncScopedSuperAdminTenantId,
  withScopedTenantBody,
};

export const API_BASE = process.env.NEXT_PUBLIC_API_BASE_URL ?? "";
export const SIM_BASE = process.env.NEXT_PUBLIC_SIM_BASE_URL ?? "";
export const DEFAULT_REQUEST_TIMEOUT_MS = 15_000;
export const EXPERIMENT_RUN_TIMEOUT_MS = 60_000;

let inFlightRefresh: Promise<AuthSession> | null = null;

export function invalidateInFlightAuthOperations(): void {
  advanceAuthGeneration();
  inFlightRefresh = null;
}

interface RawFetchResult {
  readonly status: number;
  readonly data?: unknown;
  readonly errorMessage?: string;
  readonly errorCode?: string | undefined;
  readonly wwwAuthenticateHeader?: string;
}

function parseJsonSuccessBody(status: number, bodyText: string): RawFetchResult {
  if (!bodyText.trim()) {
    return { status };
  }
  try {
    return { status, data: JSON.parse(bodyText) as unknown };
  } catch {
    return { status, errorMessage: "서버 응답 형식이 올바르지 않습니다." };
  }
}

async function rawFetchJson(
  url: string,
  options: RequestInit = {},
  accessToken?: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<RawFetchResult> {
  const response = await fetch(url, {
    ...options,
    headers: buildJsonRequestHeaders(options, accessToken),
    credentials: "include",
    signal: withDefaultTimeout(options.signal, timeoutMs) ?? null,
  });
  if (!response.ok) {
    const parsedError = parseProblemErrorBody(
      await response.text(),
      `HTTP ${response.status}`,
      `HTTP ${response.status} 요청 처리 중 오류가 발생했습니다.`
    );
    return {
      status: response.status,
      errorMessage: `${parsedError.detail}${formatRetryAfterHint(response)}`,
      errorCode: parsedError.code,
      wwwAuthenticateHeader: response.headers.get("WWW-Authenticate") ?? "",
    };
  }
  if (response.status === 204) {
    return { status: 204 };
  }
  return parseJsonSuccessBody(response.status, await response.text());
}

function assertRefreshGenerationCurrent(startGeneration: number): void {
  if (startGeneration !== getAuthGeneration()) {
    throw new ApiError("Stale session refresh discarded", 409, "STALE_AUTH_REFRESH");
  }
}

function throwFailedRefreshResponse(response: RawFetchResult): never {
  const refreshError = new ApiError(
    response.errorMessage ?? "Session refresh failed",
    response.status,
    response.errorCode
  );
  if (isDefinitiveAuthRejection(refreshError)) {
    notifySessionUpdated(null);
    broadcastAuthEvent({ type: "LOGGED_OUT" });
  }
  throw refreshError;
}

async function performTokenRefreshRequest(): Promise<AuthSession> {
  const startGeneration = getAuthGeneration();
  const refreshController = new AbortController();
  bindActiveRefreshController(refreshController);
  try {
    const response = await rawFetchJson(`${API_BASE}/api/v1/auth/refresh`, {
      method: "POST",
      headers: { "X-Requested-With": "XMLHttpRequest" },
      signal: refreshController.signal,
    });
    assertRefreshGenerationCurrent(startGeneration);
    if (response.errorMessage !== undefined || !response.data) {
      throwFailedRefreshResponse(response);
    }
    const session = response.data as AuthSession;
    notifySessionUpdated(session);
    broadcastAuthEvent({ type: "SESSION_UPDATED", session });
    return session;
  } finally {
    bindActiveRefreshController(null);
  }
}

async function executeRefreshLocked(rejectedToken?: string): Promise<AuthSession> {
  ensureSharedAuthChannel();
  const hasWebLocks = typeof navigator !== "undefined" && "locks" in navigator && typeof navigator.locks.request === "function";
  if (!hasWebLocks) {
    return performTokenRefreshRequest();
  }
  return navigator.locks.request("settlebook-refresh-lock", async () => {
    const cachedSession = getLastKnownSession();
    if (canReuseCachedSession(rejectedToken) && cachedSession) {
      return cachedSession;
    }
    const refreshedSession = await performTokenRefreshRequest();
    await settleCrossTabBroadcastPropagation();
    return refreshedSession;
  });
}

export function refreshSingleFlight(rejectedToken?: string): Promise<AuthSession> {
  inFlightRefresh ??= executeRefreshLocked(rejectedToken).finally(() => {
    inFlightRefresh = null;
  });
  return inFlightRefresh;
}

async function tryRefreshAccessToken(rejectedToken: string, originalError: ApiError): Promise<string> {
  try {
    const refreshed = await refreshSingleFlight(rejectedToken);
    return refreshed.accessToken;
  } catch (refreshError: unknown) {
    if (isTransientAvailabilityError(refreshError)) {
      throw refreshError;
    }
    throw originalError;
  }
}

function unwrapJsonResult(result: RawFetchResult): unknown {
  if (result.errorMessage === undefined) {
    return result.data;
  }
  throw new ApiError(result.errorMessage, result.status, result.errorCode);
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
  if (!canRetryJsonWithRefresh(first.status, url, accessToken, first.wwwAuthenticateHeader)) {
    throw new ApiError(first.errorMessage, first.status, first.errorCode);
  }
  const freshToken = await tryRefreshAccessToken(
    accessToken,
    new ApiError(first.errorMessage, first.status, first.errorCode)
  );
  const retried = await rawFetchJson(url, options, freshToken, timeoutMs);
  return unwrapJsonResult(retried) as T;
}

interface RawTextFetchResult {
  readonly status: number;
  readonly text?: string;
  readonly errorMessage?: string;
  readonly errorCode?: string | undefined;
}

function isTextSuccess(result: RawTextFetchResult): result is { status: number; text: string } {
  return result.errorMessage === undefined && result.text !== undefined;
}

function unwrapTextResult(result: RawTextFetchResult, fallbackErrorPrefix: string): string {
  if (isTextSuccess(result)) {
    return result.text;
  }
  throw new ApiError(result.errorMessage ?? fallbackErrorPrefix, result.status, result.errorCode);
}

async function rawFetchText(
  url: string,
  accessToken: string,
  fallbackErrorPrefix: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<RawTextFetchResult> {
  const response = await fetch(url, {
    headers: { Authorization: `Bearer ${accessToken}` },
    credentials: "include",
    signal: withDefaultTimeout(undefined, timeoutMs) ?? null,
  });
  if (!response.ok) {
    const fallbackDetail = `${fallbackErrorPrefix} (HTTP ${response.status})`;
    const bodyText = await response.text().catch(() => "");
    const parsedError = parseProblemErrorBody(bodyText, fallbackDetail, fallbackDetail);
    return {
      status: response.status,
      errorMessage: `${parsedError.detail}${formatRetryAfterHint(response)}`,
      errorCode: parsedError.code,
    };
  }
  return { status: response.status, text: await response.text() };
}

export async function requestTextWithAuthRetry(
  url: string,
  accessToken: string,
  fallbackErrorPrefix: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<string> {
  const first = await rawFetchText(url, accessToken, fallbackErrorPrefix, timeoutMs);
  if (isTextSuccess(first)) {
    return first.text;
  }
  if (first.status !== 401 || !accessToken) {
    return unwrapTextResult(first, fallbackErrorPrefix);
  }
  const freshToken = await tryRefreshAccessToken(
    accessToken,
    new ApiError(first.errorMessage ?? fallbackErrorPrefix, first.status, first.errorCode)
  );
  const retried = await rawFetchText(url, freshToken, fallbackErrorPrefix, timeoutMs);
  return unwrapTextResult(retried, fallbackErrorPrefix);
}
