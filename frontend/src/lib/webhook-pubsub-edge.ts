// ---
// title: frontend/src/lib/webhook-pubsub-edge.ts
// description: 'Database·WAS 장애와 무관하게 배달 웹훅 원문을 검증하고 Google Cloud Pub/Sub에 무손실 적재하는 무상태 엣지 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-01'
// ---
// [왜] PostgreSQL 또는 settlebook-api가 장애로 중단된 순간에도 배달 플랫폼 3사 웹훅을 유실하지 않으려면,
//   DB·테넌트 비밀키에 의존하지 않는 무상태 엣지(settlebook-web)가 크기·시각·필수 헤더만 검증해 원문 바이트를 Pub/Sub에 즉시 보존해야 한다.
// [동작] 입력: 플랫폼 코드·필수 웹훅 헤더·원문 바이트 배열 ->
//   처리: 허용 플랫폼·256 KiB 상한·±300초 시각 오차 검증 및 Base64 원문 봉투 조립, Cloud Run 메타데이터 OAuth2 토큰 또는
//   로컬 PUBSUB_EMULATOR_HOST REST publish 호출 -> 출력: pubsubMessageId 또는 RFC 9457 오류 세부 정보.
// [확인] frontend/src/lib/webhook-pubsub-edge.test.ts 및 frontend/src/app/webhooks/[platform]/events/route.test.ts(Vitest)로 검증한다.
// [한계] 테넌트별 HMAC-SHA256 비밀키 검증과 멱등 원장 반영은 장애 복구 후 settlebook-api 소비자가 원문 바이트로 최종 검증한다.

import { randomUUID } from "node:crypto";
import {
  MAX_RAW_WEBHOOK_BODY_BYTES,
  readBoundedRequestBodyBytes,
  validateRawWebhookBodyBounds,
} from "@/lib/webhook-body-reader";

export { MAX_RAW_WEBHOOK_BODY_BYTES, readBoundedRequestBodyBytes };
export const DEFAULT_MAX_CLOCK_SKEW_SECONDS = 300;
export const DEFAULT_RAW_WEBHOOK_TOPIC = "settlebook.webhooks.raw";

const ALLOWED_WEBHOOK_PLATFORMS = new Set(["BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM"]);
const VALID_TENANT_CODE_PATTERN = /^[A-Za-z0-9][A-Za-z0-9_-]{1,63}$/;
const VALID_HMAC_SIGNATURE_PATTERN = /^v1=[0-9a-f]{64}$/;
const METADATA_TOKEN_ENDPOINT =
  "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token";
const TOKEN_REFRESH_MARGIN_MS = 60_000;
const HTTP_TIMEOUT_MS = 5_000;

export interface RawWebhookEnvelope {
  readonly schemaVersion: 1;
  readonly edgeReceiptId: string;
  readonly platformCode: string;
  readonly tenantCode: string;
  readonly timestampSeconds: number;
  readonly receivedAtEpochSeconds: number;
  readonly signatureHeader: string;
  readonly rawBodyBase64: string;
}

export interface RawWebhookValidationInput {
  readonly platformParam: string;
  readonly tenantHeader: string | null;
  readonly timestampHeader: string | null;
  readonly signatureHeader: string | null;
  readonly rawBodyBytes: Uint8Array;
  readonly receivedAtEpochSeconds?: number | undefined;
  readonly maxClockSkewSeconds?: number | undefined;
  readonly edgeReceiptId?: string | undefined;
}

export interface RawWebhookProblem {
  readonly ok: false;
  readonly status: 400 | 401 | 413;
  readonly typeSlug: string;
  readonly title: string;
  readonly detail: string;
}

export interface RawWebhookValidated {
  readonly ok: true;
  readonly envelope: RawWebhookEnvelope;
}

export type RawWebhookValidationResult = RawWebhookValidated | RawWebhookProblem;

export interface PubSubEdgeEnv {
  readonly GCP_PROJECT_ID?: string | undefined;
  readonly WEBHOOK_PUBSUB_TOPIC?: string | undefined;
  readonly PUBSUB_EMULATOR_HOST?: string | undefined;
}

export interface PubSubPublishConfig {
  readonly projectId: string;
  readonly topicName: string;
  readonly emulatorOrigin: string | null;
}

interface CachedAccessToken {
  readonly accessToken: string;
  readonly expiresAtMs: number;
}

let cachedAccessToken: CachedAccessToken | null = null;
let inFlightTokenRequest: Promise<string> | null = null;

function createTimeoutSignal(): AbortSignal | null {
  return typeof AbortSignal !== "undefined" && typeof AbortSignal.timeout === "function"
    ? AbortSignal.timeout(HTTP_TIMEOUT_MS)
    : null;
}

function problem(status: 400 | 401 | 413, typeSlug: string, title: string, detail: string): RawWebhookProblem {
  return { ok: false, status, typeSlug, title, detail };
}

function parseTimestampSeconds(timestampHeader: string): number | null {
  const trimmed = timestampHeader.trim();
  if (!/^\d{1,12}$/.test(trimmed)) {
    return null;
  }
  const parsed = Number.parseInt(trimmed, 10);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : null;
}

function trimOrEmpty(value: string | null | undefined): string {
  return value?.trim() ?? "";
}

function nonBlankOrDefault(value: string | undefined, fallback: string): string {
  const trimmed = trimOrEmpty(value);
  return trimmed.length > 0 ? trimmed : fallback;
}

function hasValidAuthHeaders(tenantCode: string, timestampHeader: string, signatureHeader: string): boolean {
  return (
    tenantCode !== "" &&
    timestampHeader !== "" &&
    signatureHeader !== "" &&
    VALID_TENANT_CODE_PATTERN.test(tenantCode) &&
    VALID_HMAC_SIGNATURE_PATTERN.test(signatureHeader)
  );
}

function validatePlatformAndHeaders(
  input: RawWebhookValidationInput,
): { platformCode: string; tenantCode: string; timestampSeconds: number; signatureHeader: string } | RawWebhookProblem {
  const platformCode = input.platformParam.trim().toUpperCase();
  if (!ALLOWED_WEBHOOK_PLATFORMS.has(platformCode)) {
    return problem(400, "unsupported-platform", "Unsupported Delivery Platform", "Delivery platform is not registered");
  }
  const tenantCode = trimOrEmpty(input.tenantHeader);
  const timestampHeader = trimOrEmpty(input.timestampHeader);
  const signatureHeader = trimOrEmpty(input.signatureHeader);
  if (!hasValidAuthHeaders(tenantCode, timestampHeader, signatureHeader)) {
    return problem(401, "unauthorized-webhook", "Unauthorized Webhook", "Missing or invalid webhook authentication headers");
  }
  const timestampSeconds = parseTimestampSeconds(timestampHeader);
  if (timestampSeconds === null) {
    return problem(401, "unauthorized-webhook", "Unauthorized Webhook", "Invalid webhook timestamp header");
  }
  return { platformCode, tenantCode, timestampSeconds, signatureHeader };
}

export function validateRawWebhookRequest(input: RawWebhookValidationInput): RawWebhookValidationResult {
  const headerResult = validatePlatformAndHeaders(input);
  if ("ok" in headerResult) {
    return headerResult;
  }
  const receivedAtEpochSeconds = input.receivedAtEpochSeconds ?? Math.floor(Date.now() / 1_000);
  const maxClockSkewSeconds = input.maxClockSkewSeconds ?? DEFAULT_MAX_CLOCK_SKEW_SECONDS;
  if (Math.abs(receivedAtEpochSeconds - headerResult.timestampSeconds) > maxClockSkewSeconds) {
    return problem(401, "unauthorized-webhook", "Unauthorized Webhook", "Webhook timestamp outside allowed replay window");
  }
  const bodyProblem = validateRawWebhookBodyBounds(input.rawBodyBytes);
  if (bodyProblem !== null) {
    return bodyProblem;
  }
  return {
    ok: true,
    envelope: {
      schemaVersion: 1,
      edgeReceiptId: input.edgeReceiptId ?? randomUUID(),
      platformCode: headerResult.platformCode,
      tenantCode: headerResult.tenantCode,
      timestampSeconds: headerResult.timestampSeconds,
      receivedAtEpochSeconds,
      signatureHeader: headerResult.signatureHeader,
      rawBodyBase64: Buffer.from(input.rawBodyBytes).toString("base64"),
    },
  };
}

export function normalizePubSubEmulatorOrigin(rawHost: string | undefined): string | null {
  const trimmed = rawHost?.trim() ?? "";
  if (!trimmed) {
    return null;
  }
  const candidate = trimmed.includes("://") ? trimmed : `http://${trimmed}`;
  const parsed = new URL(candidate);
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    throw new Error(`Unsupported PUBSUB_EMULATOR_HOST protocol: ${parsed.protocol}`);
  }
  return parsed.origin;
}

export function resolvePubSubPublishConfig(env: PubSubEdgeEnv): PubSubPublishConfig {
  return {
    projectId: nonBlankOrDefault(env.GCP_PROJECT_ID, "settlebook-local"),
    topicName: nonBlankOrDefault(env.WEBHOOK_PUBSUB_TOPIC, DEFAULT_RAW_WEBHOOK_TOPIC),
    emulatorOrigin: normalizePubSubEmulatorOrigin(env.PUBSUB_EMULATOR_HOST),
  };
}

export function clearGoogleAccessTokenCache(): void {
  cachedAccessToken = null;
  inFlightTokenRequest = null;
}

export async function fetchGoogleMetadataAccessToken(
  fetchImpl: typeof fetch = fetch,
  nowMs: number = Date.now(),
): Promise<string> {
  if (cachedAccessToken !== null && cachedAccessToken.expiresAtMs - nowMs > TOKEN_REFRESH_MARGIN_MS) {
    return cachedAccessToken.accessToken;
  }
  if (inFlightTokenRequest !== null) {
    return inFlightTokenRequest;
  }
  inFlightTokenRequest = (async (): Promise<string> => {
    const response = await fetchImpl(METADATA_TOKEN_ENDPOINT, {
      method: "GET",
      headers: { "Metadata-Flavor": "Google" },
      cache: "no-store",
      signal: createTimeoutSignal(),
    });
    if (!response.ok) {
      throw new Error(`Google metadata OAuth2 token lookup failed with HTTP ${String(response.status)}`);
    }
    const payload = (await response.json()) as { access_token?: unknown; expires_in?: unknown };
    const token = typeof payload.access_token === "string" ? payload.access_token.trim() : "";
    if (!token) {
      throw new Error("Google metadata server returned an empty OAuth2 access token");
    }
    const expiresInSeconds =
      typeof payload.expires_in === "number" && Number.isFinite(payload.expires_in) && payload.expires_in > 0
        ? payload.expires_in
        : 300;
    cachedAccessToken = { accessToken: token, expiresAtMs: nowMs + expiresInSeconds * 1_000 };
    return token;
  })().finally(() => {
    inFlightTokenRequest = null;
  });
  return inFlightTokenRequest;
}

function extractFirstPubSubMessageId(payload: { messageIds?: unknown }): string {
  const ids = payload.messageIds;
  const firstId = Array.isArray(ids) && typeof ids[0] === "string" ? ids[0] : "";
  if (firstId === "") {
    throw new Error("Google Cloud Pub/Sub publish response missing messageIds[0]");
  }
  return firstId;
}

async function buildPubSubPublishHeaders(
  config: PubSubPublishConfig,
  fetchImpl: typeof fetch,
): Promise<Record<string, string>> {
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  if (config.emulatorOrigin === null) {
    headers.Authorization = `Bearer ${await fetchGoogleMetadataAccessToken(fetchImpl)}`;
  }
  return headers;
}

export async function publishRawWebhookEnvelope(
  envelope: RawWebhookEnvelope,
  config: PubSubPublishConfig,
  fetchImpl: typeof fetch = fetch,
): Promise<string> {
  const baseOrigin = config.emulatorOrigin ?? "https://pubsub.googleapis.com";
  const publishUrl =
    `${baseOrigin}/v1/projects/${encodeURIComponent(config.projectId)}` +
    `/topics/${encodeURIComponent(config.topicName)}:publish`;
  const headers = await buildPubSubPublishHeaders(config, fetchImpl);
  const envelopeBase64 = Buffer.from(JSON.stringify(envelope), "utf-8").toString("base64");
  const response = await fetchImpl(publishUrl, {
    method: "POST",
    headers,
    body: JSON.stringify({
      messages: [
        {
          data: envelopeBase64,
          attributes: {
            schemaVersion: String(envelope.schemaVersion),
            platformCode: envelope.platformCode,
            tenantCode: envelope.tenantCode,
            edgeReceiptId: envelope.edgeReceiptId,
          },
        },
      ],
    }),
    cache: "no-store",
    signal: createTimeoutSignal(),
  });
  if (!response.ok) {
    throw new Error(`Google Cloud Pub/Sub publish failed with HTTP ${String(response.status)}`);
  }
  return extractFirstPubSubMessageId((await response.json()) as { messageIds?: unknown });
}
