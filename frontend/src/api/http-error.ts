// ---
// title: frontend/src/api/http-error.ts
// description: 'Settlebook API 클라이언트의 ApiError 모델 및 RFC 9457 문제 응답·Retry-After 오류 파서'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] http-core.ts에서 ApiError 클래스와 RFC 9457 Problem Details 파싱·Retry-After 안내 포맷 로직을
//   분리해 HTTP 전송 코어를 300줄 이하로 유지한다.
// [동작] 비정상 HTTP 응답 본문(JSON·HTML·일반 텍스트)을 일관된 오류 메시지와 코드로 파싱한다.
// [확인] src/api/client.test.ts 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] Retry-After 헤더는 초 단위 정수 형식만 해석한다.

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

export interface ParsedHttpError {
  readonly detail: string;
  readonly code: string | undefined;
}

export function isDefinitiveAuthRejection(error: unknown): boolean {
  return error instanceof ApiError && (error.status === 401 || error.status === 403);
}

export function isTransientAvailabilityError(error: unknown): boolean {
  return error instanceof ApiError && (error.status === 429 || error.status >= 500);
}

export function formatRetryAfterHint(response: Response): string {
  if (response.status !== 429 && response.status !== 503) {
    return "";
  }
  const rawRetryAfter = response.headers.get("Retry-After")?.trim();
  if (!rawRetryAfter || !/^\d+$/.test(rawRetryAfter)) {
    return "";
  }
  const seconds = Number(rawRetryAfter);
  return seconds > 0 ? ` (${seconds}초 후 다시 시도하세요.)` : "";
}

function isPlainJsonObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function pickFirstNonBlankString(candidates: readonly unknown[]): string | null {
  for (const candidate of candidates) {
    if (typeof candidate === "string" && candidate.trim() !== "") {
      return candidate.trim();
    }
  }
  return null;
}

function parseJsonProblemPayload(trimmedBody: string, fallbackDetail: string): ParsedHttpError {
  const parsed: unknown = JSON.parse(trimmedBody);
  if (!isPlainJsonObject(parsed)) {
    return { detail: fallbackDetail, code: undefined };
  }
  const detail = pickFirstNonBlankString([parsed.detail, parsed.message, parsed.title]) ?? fallbackDetail;
  const code = pickFirstNonBlankString([parsed.code]) ?? undefined;
  return { detail, code };
}

const NON_RETRYABLE_AUTH_SUFFIXES = ["/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout"] as const;
const CREDENTIAL_VERIFYING_AUTH_SUFFIXES = [
  "/api/v1/auth/change-password",
  "/api/v1/auth/mfa/totp/verify",
  "/api/v1/auth/mfa/totp/disable",
] as const;

export function buildQueryString(entries: Record<string, string | number | null | undefined>): string {
  const searchParams = new URLSearchParams();
  for (const [key, value] of Object.entries(entries)) {
    if (value !== undefined && value !== null && value !== "") {
      searchParams.set(key, String(value));
    }
  }
  const serialized = searchParams.toString();
  return serialized ? `?${serialized}` : "";
}

function createTimeoutSignal(timeoutMs: number): AbortSignal | undefined {
  if (typeof AbortSignal !== "undefined" && typeof AbortSignal.timeout === "function") {
    return AbortSignal.timeout(timeoutMs);
  }
  return undefined;
}

export function withDefaultTimeout(signal?: AbortSignal | null, timeoutMs = 15_000): AbortSignal | undefined {
  const timeoutSignal = createTimeoutSignal(timeoutMs);
  if (signal && timeoutSignal && typeof AbortSignal.any === "function") {
    return AbortSignal.any([signal, timeoutSignal]);
  }
  return signal ?? timeoutSignal;
}

function stripQueryAndFragment(url: string): string {
  return url.split(/[?#]/, 1)[0] ?? url;
}

function matchesAnyPathSuffix(url: string, suffixes: readonly string[]): boolean {
  const path = stripQueryAndFragment(url);
  return suffixes.some((suffix) => path.endsWith(suffix));
}

export function canRetryJsonWithRefresh(
  status: number,
  url: string,
  accessToken?: string,
  wwwAuthenticateHeader = ""
): accessToken is string {
  if (status !== 401 || !accessToken || matchesAnyPathSuffix(url, NON_RETRYABLE_AUTH_SUFFIXES)) {
    return false;
  }
  if (matchesAnyPathSuffix(url, CREDENTIAL_VERIFYING_AUTH_SUFFIXES)) {
    return wwwAuthenticateHeader.toLowerCase().includes("bearer");
  }
  return true;
}

export function buildJsonRequestHeaders(options: RequestInit, accessToken?: string): Headers {
  const headers = new Headers(options.headers);
  if (options.body && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  if (accessToken) {
    headers.set("Authorization", `Bearer ${accessToken}`);
  }
  return headers;
}

export function parseProblemErrorBody(
  rawBody: string,
  fallbackDetail: string,
  htmlFallback: string
): ParsedHttpError {
  const trimmed = rawBody.trim();
  if (!trimmed) {
    return { detail: fallbackDetail, code: undefined };
  }
  try {
    return parseJsonProblemPayload(trimmed, fallbackDetail);
  } catch {
    const detail = trimmed.startsWith("<") ? htmlFallback : trimmed.slice(0, 200);
    return { detail, code: undefined };
  }
}
