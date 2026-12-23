// ---
// title: frontend/src/api/http-error.ts
// description: 'Settlebook API 클라이언트의 ApiError 모델 및 RFC 9457 문제 응답·Retry-After 오류 파서'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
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

function parseJsonProblemPayload(trimmedBody: string, fallbackDetail: string): ParsedHttpError {
  const parsed = JSON.parse(trimmedBody) as {
    detail?: string;
    title?: string;
    message?: string;
    code?: string;
  };
  const detail = parsed.detail ?? parsed.message ?? parsed.title ?? fallbackDetail;
  const code = typeof parsed.code === "string" ? parsed.code : undefined;
  return { detail, code };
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
