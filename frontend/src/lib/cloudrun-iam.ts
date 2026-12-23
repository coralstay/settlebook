// ---
// title: frontend/src/lib/cloudrun-iam.ts
// description: 'Google Cloud Run 내부 서비스 간 IAM 인증용 메타데이터 서버 OIDC ID 토큰 조회·단일비행·만료 캐시 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-23'
// ---
// [왜] Terraform restrict_internal_run_invoker=true로 settlebook-api·external-simulator의 allUsers를 회수하면
//   settlebook-web이 내부 요청에 Google OIDC ID 토큰을 X-Serverless-Authorization 헤더로 첨부해야
//   사용자 Authorization JWT를 보존하면서도 Cloud Run roles/run.invoker 검사를 통과할 수 있다.
// [동작] 대상 audience별 인메모리 캐시(만료 60초 전 갱신)와 동시 요청 단일 비행(in-flight) 맵으로
//   GCP 메타데이터 서버(metadata.google.internal)에서 ID 토큰을 3초 타임아웃으로 조회·캐싱한다.
// [확인] frontend/src/lib/cloudrun-iam.test.ts 및 frontend/src/proxy.test.ts(Vitest)로 검증한다.
// [한계] GCP 메타데이터 서버가 없는 로컬 환경에서는 INTERNAL_IAM_AUTH_ENABLED=false로 유지해야 하며,
//   실제 Cloud Run 서비스 계정 IAM 바인딩은 라이브 dev/prod 프리뷰 배포에서 검증한다.

const METADATA_IDENTITY_ENDPOINT =
  "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity";
const REFRESH_SAFETY_MARGIN_MS = 60_000;
const FALLBACK_TTL_MS = 300_000;
const METADATA_TIMEOUT_MS = 3_000;

interface CachedIdToken {
  readonly token: string;
  readonly expiresAtMs: number;
}

const tokenCache = new Map<string, CachedIdToken>();
const inFlightRequests = new Map<string, Promise<string>>();

export function buildCloudRunMetadataIdentityUrl(audience: string): string {
  const normalized = audience.trim();
  if (normalized === "") {
    throw new Error("Cloud Run IAM audience must not be blank");
  }
  return `${METADATA_IDENTITY_ENDPOINT}?audience=${encodeURIComponent(normalized)}&format=full`;
}

function decodeBase64UrlJson(segment: string): { exp?: unknown } {
  const padded = segment.replace(/-/g, "+").replace(/_/g, "/");
  const padLength = (4 - (padded.length % 4)) % 4;
  const decoded = Buffer.from(padded + "=".repeat(padLength), "base64").toString("utf-8");
  return JSON.parse(decoded) as { exp?: unknown };
}

export function parseJwtExpirationMs(token: string): number | null {
  const parts = token.split(".");
  const payloadSegment = parts[1];
  if (parts.length !== 3 || !payloadSegment) {
    return null;
  }
  try {
    const parsed = decodeBase64UrlJson(payloadSegment);
    return typeof parsed.exp === "number" && Number.isFinite(parsed.exp) && parsed.exp > 0
      ? parsed.exp * 1_000
      : null;
  } catch {
    return null;
  }
}

export function clearCloudRunIdTokenCache(): void {
  tokenCache.clear();
  inFlightRequests.clear();
}

export async function fetchCloudRunIdToken(audience: string, nowMs: number = Date.now()): Promise<string> {
  const normalizedAudience = audience.trim();
  const cached = tokenCache.get(normalizedAudience);
  if (cached !== undefined && cached.expiresAtMs - nowMs > REFRESH_SAFETY_MARGIN_MS) {
    return cached.token;
  }

  const existingFlight = inFlightRequests.get(normalizedAudience);
  if (existingFlight !== undefined) {
    return existingFlight;
  }

  const promise = (async (): Promise<string> => {
    const url = buildCloudRunMetadataIdentityUrl(normalizedAudience);
    const response = await fetch(url, {
      method: "GET",
      headers: {
        "Metadata-Flavor": "Google",
      },
      cache: "no-store",
      signal: typeof AbortSignal !== "undefined" && typeof AbortSignal.timeout === "function"
        ? AbortSignal.timeout(METADATA_TIMEOUT_MS)
        : null,
    });
    if (!response.ok) {
      throw new Error(`Cloud Run metadata server returned HTTP ${String(response.status)}`);
    }
    const token = (await response.text()).trim();
    if (token === "") {
      throw new Error("Cloud Run metadata server returned an empty ID token");
    }
    const expiresAtMs = parseJwtExpirationMs(token) ?? nowMs + FALLBACK_TTL_MS;
    tokenCache.set(normalizedAudience, { token, expiresAtMs });
    return token;
  })().finally(() => {
    inFlightRequests.delete(normalizedAudience);
  });

  inFlightRequests.set(normalizedAudience, promise);
  return promise;
}
