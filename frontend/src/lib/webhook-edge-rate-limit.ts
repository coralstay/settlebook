// ---
// title: frontend/src/lib/webhook-edge-rate-limit.ts
// description: '무상태 웹훅 Pub/Sub 엣지 라우트의 IP·테넌트별 메모리 상한 토큰 버킷 속도 제한기(BREAK-01 완화)'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] settlebook-web 무상태 엣지가 DB 비밀키 없이 Pub/Sub에 즉시 적재할 때,
//   위조 서명 대량 발송(BREAK-01)으로 Pub/Sub 게시 할당량과 다운스트림 DB 풀(pool=4)을 고갈시키지 않도록
//   엣지 진입 단계에서 IP·테넌트 단위 토큰 버킷 제한(HTTP 429)을 강제해야 한다.
// [동작] IP 단위(기본 300 req/min)와 IP+테넌트 단위(기본 120 req/min) 유한 토큰 버킷(최대 2,048개 키)을
//   평가해 한도 초과 시 Retry-After(초)와 함께 거절한다.
// [확인] frontend/src/app/webhooks/[platform]/events/route.test.ts(Vitest)로 검증한다.
// [한계] Cloud Run 인스턴스별 로컬 메모리 제한기이므로 광역 DDoS 차단은 Cloud Armor/엣지 WAF와 병행해야 한다.

const WINDOW_MILLIS = 60_000;
const MAX_TRACKED_BUCKETS = 2_048;
const DEFAULT_PER_IP_REQUESTS_PER_MINUTE = 300;
const DEFAULT_PER_TENANT_REQUESTS_PER_MINUTE = 120;
const DEFAULT_RETRY_AFTER_SECONDS = 5;

interface TokenBucketState {
  tokens: number;
  lastRefillMs: number;
}

export interface EdgeRateLimitDecision {
  readonly allowed: boolean;
  readonly retryAfterSeconds: number;
  readonly scope: "ok" | "ip" | "ip_tenant";
}

export interface EdgeRateLimitOptions {
  readonly perIpRequestsPerMinute?: number | undefined;
  readonly perTenantRequestsPerMinute?: number | undefined;
  readonly nowMs?: number | undefined;
}

const ipBuckets = new Map<string, TokenBucketState>();
const ipTenantBuckets = new Map<string, TokenBucketState>();

function parsePositiveIntEnv(rawValue: string | undefined, fallbackValue: number): number {
  if (!rawValue) {
    return fallbackValue;
  }
  const parsed = Number.parseInt(rawValue.trim(), 10);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : fallbackValue;
}

function evictStaleBucketsIfNeeded(buckets: Map<string, TokenBucketState>, nowMs: number): void {
  if (buckets.size < MAX_TRACKED_BUCKETS) {
    return;
  }
  for (const [bucketKey, bucketState] of buckets.entries()) {
    if (nowMs - bucketState.lastRefillMs >= WINDOW_MILLIS) {
      buckets.delete(bucketKey);
    }
  }
  if (buckets.size >= MAX_TRACKED_BUCKETS) {
    buckets.clear();
  }
}

function tryConsumeToken(
  buckets: Map<string, TokenBucketState>,
  bucketKey: string,
  capacityPerMinute: number,
  nowMs: number,
): boolean {
  evictStaleBucketsIfNeeded(buckets, nowMs);
  const existing = buckets.get(bucketKey);
  if (!existing) {
    buckets.set(bucketKey, { tokens: capacityPerMinute - 1, lastRefillMs: nowMs });
    return true;
  }
  const elapsedMillis = Math.max(0, nowMs - existing.lastRefillMs);
  const refilledTokens = Math.min(
    capacityPerMinute,
    existing.tokens + (elapsedMillis / WINDOW_MILLIS) * capacityPerMinute,
  );
  if (refilledTokens < 1) {
    existing.tokens = refilledTokens;
    existing.lastRefillMs = nowMs;
    return false;
  }
  existing.tokens = refilledTokens - 1;
  existing.lastRefillMs = nowMs;
  return true;
}

function normalizeBoundedHeader(rawValue: string | null): string {
  return (rawValue ?? "").trim().slice(0, 64);
}

export function extractEdgeClientIp(forwardedForHeader: string | null, realIpHeader: string | null): string {
  const firstForwarded = normalizeBoundedHeader((forwardedForHeader ?? "").split(",")[0] ?? null);
  if (firstForwarded.length > 0) {
    return firstForwarded;
  }
  const directRealIp = normalizeBoundedHeader(realIpHeader);
  return directRealIp.length > 0 ? directRealIp : "unknown";
}

function resolveRateLimits(options: EdgeRateLimitOptions): { perIpLimit: number; perTenantLimit: number } {
  const perIpLimit =
    options.perIpRequestsPerMinute ??
    parsePositiveIntEnv(process.env.WEBHOOK_EDGE_RATE_LIMIT_PER_IP_RPM, DEFAULT_PER_IP_REQUESTS_PER_MINUTE);
  const perTenantLimit =
    options.perTenantRequestsPerMinute ??
    parsePositiveIntEnv(
      process.env.WEBHOOK_EDGE_RATE_LIMIT_PER_TENANT_RPM,
      DEFAULT_PER_TENANT_REQUESTS_PER_MINUTE,
    );
  return { perIpLimit, perTenantLimit };
}

function normalizeTenantKey(tenantHeader: string | null): string {
  const cleaned = normalizeBoundedHeader(tenantHeader).toUpperCase();
  return cleaned.length > 0 ? cleaned : "ANONYMOUS";
}

export function evaluateEdgeWebhookRateLimit(
  clientIp: string,
  tenantHeader: string | null,
  options: EdgeRateLimitOptions = {},
): EdgeRateLimitDecision {
  const nowMs = options.nowMs ?? Date.now();
  const { perIpLimit, perTenantLimit } = resolveRateLimits(options);
  if (!tryConsumeToken(ipBuckets, clientIp, perIpLimit, nowMs)) {
    return { allowed: false, retryAfterSeconds: DEFAULT_RETRY_AFTER_SECONDS, scope: "ip" };
  }
  const tenantBucketKey = `${clientIp}|${normalizeTenantKey(tenantHeader)}`;
  if (!tryConsumeToken(ipTenantBuckets, tenantBucketKey, perTenantLimit, nowMs)) {
    return { allowed: false, retryAfterSeconds: DEFAULT_RETRY_AFTER_SECONDS, scope: "ip_tenant" };
  }
  return { allowed: true, retryAfterSeconds: 0, scope: "ok" };
}

export function resetEdgeWebhookRateLimiterForTests(): void {
  ipBuckets.clear();
  ipTenantBuckets.clear();
}
