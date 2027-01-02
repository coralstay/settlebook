// ---
// title: frontend/src/app/webhooks/[platform]/events/route.ts
// description: 'Database·WAS 장애 시에도 배달 웹훅 원문을 Google Cloud Pub/Sub에 즉시 영속화하고 HTTP 202를 반환하는 무상태 엣지 라우트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-02'
// ---
// [왜] settlebook-web이 WEBHOOK_PUBSUB_INGEST_ENABLED=true로 기동되면, PostgreSQL 또는 settlebook-api 장애 시에도
//   외부 배달 플랫폼 웹훅 원문을 Google Cloud Pub/Sub 토픽에 즉시 보존해 주문 유실 0건을 달성해야 한다.
// [동작] POST /webhooks/{platform}/events 원문 바이트를 읽어 validateRawWebhookRequest로 크기·시각·헤더를 검증한 뒤
//   publishRawWebhookEnvelope로 Pub/Sub에 적재하고 성공 시 HTTP 202(BUFFERED), 브로커 장애 시 HTTP 503(Retry-After: 2)을 반환한다.
// [확인] frontend/src/app/webhooks/[platform]/events/route.test.ts 및 scripts/verification/run_outage_resilience_drills.py로 검증한다.
// [한계] WEBHOOK_PUBSUB_INGEST_ENABLED=false 기본 모드에서는 proxy.ts가 요청을 settlebook-api로 직접 전달하며 본 라우트는 호출되지 않는다.

import { type NextRequest, NextResponse } from "next/server";
import { evaluateEdgeWebhookRateLimit, extractEdgeClientIp } from "@/lib/webhook-edge-rate-limit";
import {
  MAX_RAW_WEBHOOK_BODY_BYTES,
  publishRawWebhookEnvelope,
  readBoundedRequestBodyBytes,
  resolvePubSubPublishConfig,
  validateRawWebhookRequest,
} from "@/lib/webhook-pubsub-edge";

export const runtime = "nodejs";

function problemJsonResponse(
  status: number,
  typeSlug: string,
  title: string,
  detail: string,
  extraHeaders?: Record<string, string>,
): NextResponse {
  return NextResponse.json(
    { type: `https://settlebook.dev/problems/${typeSlug}`, title, status, detail },
    {
      status,
      headers: {
        "Content-Type": "application/problem+json",
        "Cache-Control": "no-store",
        ...extraHeaders,
      },
    },
  );
}

export async function POST(
  request: NextRequest,
  context: { readonly params: Promise<{ readonly platform: string }> },
): Promise<NextResponse> {
  const clientIp = extractEdgeClientIp(
    request.headers.get("x-forwarded-for"),
    request.headers.get("x-real-ip"),
  );
  const rateLimitDecision = evaluateEdgeWebhookRateLimit(
    clientIp,
    request.headers.get("x-settlebook-tenant"),
  );
  if (!rateLimitDecision.allowed) {
    return problemJsonResponse(
      429,
      "webhook-edge-rate-limited",
      "Too Many Requests",
      "Webhook edge rate limit exceeded; retry after backoff",
      { "Retry-After": String(rateLimitDecision.retryAfterSeconds) },
    );
  }
  const { platform } = await context.params;
  const boundedBody = await readBoundedRequestBodyBytes(request, MAX_RAW_WEBHOOK_BODY_BYTES);
  if (!boundedBody.ok) {
    return problemJsonResponse(boundedBody.status, boundedBody.typeSlug, boundedBody.title, boundedBody.detail);
  }
  const validation = validateRawWebhookRequest({
    platformParam: platform,
    tenantHeader: request.headers.get("x-settlebook-tenant"),
    timestampHeader: request.headers.get("x-settlebook-timestamp"),
    signatureHeader: request.headers.get("x-settlebook-signature"),
    rawBodyBytes: boundedBody.bytes,
  });
  if (!validation.ok) {
    return problemJsonResponse(validation.status, validation.typeSlug, validation.title, validation.detail);
  }
  try {
    const publishConfig = resolvePubSubPublishConfig({
      GCP_PROJECT_ID: process.env.GCP_PROJECT_ID,
      WEBHOOK_PUBSUB_TOPIC: process.env.WEBHOOK_PUBSUB_TOPIC,
      PUBSUB_EMULATOR_HOST: process.env.PUBSUB_EMULATOR_HOST,
    });
    const pubsubMessageId = await publishRawWebhookEnvelope(validation.envelope, publishConfig);
    return NextResponse.json(
      {
        status: "BUFFERED",
        edgeReceiptId: validation.envelope.edgeReceiptId,
        pubsubMessageId,
        platformCode: validation.envelope.platformCode,
        tenantCode: validation.envelope.tenantCode,
        receivedAtEpochSeconds: validation.envelope.receivedAtEpochSeconds,
      },
      {
        status: 202,
        headers: { "Cache-Control": "no-store" },
      },
    );
  } catch {
    return problemJsonResponse(
      503,
      "webhook-buffer-unavailable",
      "Service Temporarily Unavailable",
      "Durable raw webhook buffer temporarily unavailable; please retry shortly",
      { "Retry-After": "2" },
    );
  }
}
