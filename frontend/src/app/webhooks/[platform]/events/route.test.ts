// ---
// title: frontend/src/app/webhooks/[platform]/events/route.test.ts
// description: '무상태 웹훅 Pub/Sub 버퍼 Route Handler의 202 적재·401 차단·503 Fail-Closed 응답 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-02'
// ---
// [왜] settlebook-api나 PostgreSQL 장애 중 외부 웹훅이 /webhooks/{platform}/events로 유입될 때
//   202 Accepted(BUFFERED), 401(누락 헤더), 503(Retry-After: 2, Pub/Sub 실패 시 Fail-Closed) 계약을 고정한다.
// [동작] publishRawWebhookEnvelope를 모의해 정상 적재, 헤더 누락 차단, 브로커 장애 503 반환을 검증한다.
// [확인] npm --prefix frontend run test -- src/app/webhooks/[platform]/events/route.test.ts로 검증한다.
// [한계] 실제 Pub/Sub 에뮬레이터 및 백엔드 소비 드레인은 scripts/verification/run_outage_resilience_drills.py에서 통합 검증한다.

import { NextRequest } from "next/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { resetEdgeWebhookRateLimiterForTests } from "@/lib/webhook-edge-rate-limit";
import { POST } from "./route";

const pubsubEdgeMocks = vi.hoisted(() => ({
  publishRawWebhookEnvelope: vi.fn(),
}));

vi.mock("@/lib/webhook-pubsub-edge", async () => {
  const actual = await vi.importActual<typeof import("@/lib/webhook-pubsub-edge")>("@/lib/webhook-pubsub-edge");
  return {
    ...actual,
    publishRawWebhookEnvelope: pubsubEdgeMocks.publishRawWebhookEnvelope,
  };
});

describe("POST /webhooks/[platform]/events stateless Pub/Sub buffer route", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    resetEdgeWebhookRateLimiterForTests();
    delete process.env.WEBHOOK_EDGE_RATE_LIMIT_PER_IP_RPM;
    delete process.env.WEBHOOK_EDGE_RATE_LIMIT_PER_TENANT_RPM;
  });

  afterEach(() => {
    delete process.env.WEBHOOK_EDGE_RATE_LIMIT_PER_IP_RPM;
    delete process.env.WEBHOOK_EDGE_RATE_LIMIT_PER_TENANT_RPM;
  });

  it("returns 202 BUFFERED with messageId when raw payload is durably published to Pub/Sub", async () => {
    pubsubEdgeMocks.publishRawWebhookEnvelope.mockResolvedValue("pubsub-msg-77");
    const nowSeconds = Math.floor(Date.now() / 1_000);
    const request = new NextRequest("http://localhost:3000/webhooks/baemin_sim/events", {
      method: "POST",
      headers: {
        "content-type": "application/json",
        "x-settlebook-tenant": "DEMO_TENANT",
        "x-settlebook-timestamp": String(nowSeconds),
        "x-settlebook-signature": "v1=" + "b".repeat(64),
      },
      body: '{"eventId":"evt-route-1"}',
    });

    const response = await POST(request, { params: Promise.resolve({ platform: "baemin_sim" }) });
    expect(response.status).toBe(202);
    expect(response.headers.get("cache-control")).toBe("no-store");
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.status).toBe("BUFFERED");
    expect(body.pubsubMessageId).toBe("pubsub-msg-77");
    expect(body.platformCode).toBe("BAEMIN_SIM");
  });

  it("returns 401 when webhook auth headers are missing without publishing to Pub/Sub", async () => {
    const request = new NextRequest("http://localhost:3000/webhooks/baemin_sim/events", {
      method: "POST",
      body: '{"eventId":"evt-route-unauth"}',
    });

    const response = await POST(request, { params: Promise.resolve({ platform: "baemin_sim" }) });
    expect(response.status).toBe(401);
    expect(pubsubEdgeMocks.publishRawWebhookEnvelope).not.toHaveBeenCalled();
  });

  it("returns 503 with Retry-After: 2 (Fail-Closed) when Pub/Sub publish fails", async () => {
    pubsubEdgeMocks.publishRawWebhookEnvelope.mockRejectedValue(new Error("Pub/Sub unreachable"));
    const nowSeconds = Math.floor(Date.now() / 1_000);
    const request = new NextRequest("http://localhost:3000/webhooks/coupang_eats_sim/events", {
      method: "POST",
      headers: {
        "x-settlebook-tenant": "DEMO_TENANT",
        "x-settlebook-timestamp": String(nowSeconds),
        "x-settlebook-signature": "v1=" + "c".repeat(64),
      },
      body: '{"event_id":"evt-route-503"}',
    });

    const response = await POST(request, { params: Promise.resolve({ platform: "coupang_eats_sim" }) });
    expect(response.status).toBe(503);
    expect(response.headers.get("retry-after")).toBe("2");
  });

  it("returns 413 immediately without buffering oversized payloads over 256 KiB", async () => {
    const nowSeconds = Math.floor(Date.now() / 1_000);
    const request = new NextRequest("http://localhost:3000/webhooks/baemin_sim/events", {
      method: "POST",
      headers: {
        "content-length": "300000",
        "x-settlebook-tenant": "DEMO_TENANT",
        "x-settlebook-timestamp": String(nowSeconds),
        "x-settlebook-signature": "v1=" + "d".repeat(64),
      },
      body: '{"eventId":"oversized-header"}',
    });

    const response = await POST(request, { params: Promise.resolve({ platform: "baemin_sim" }) });
    expect(response.status).toBe(413);
    expect(pubsubEdgeMocks.publishRawWebhookEnvelope).not.toHaveBeenCalled();
  });

  it("returns 429 with Retry-After when unauthenticated flood exceeds edge per-tenant rate limit (BREAK-01)", async () => {
    process.env.WEBHOOK_EDGE_RATE_LIMIT_PER_IP_RPM = "10";
    process.env.WEBHOOK_EDGE_RATE_LIMIT_PER_TENANT_RPM = "2";
    pubsubEdgeMocks.publishRawWebhookEnvelope.mockResolvedValue("pubsub-msg-ok");
    const nowSeconds = Math.floor(Date.now() / 1_000);
    const makeFloodRequest = (attemptIndex: number) =>
      new NextRequest("http://localhost:3000/webhooks/baemin_sim/events", {
        method: "POST",
        headers: {
          "x-forwarded-for": "198.51.100.77",
          "x-settlebook-tenant": "FAKE_FLOOD_TENANT",
          "x-settlebook-timestamp": String(nowSeconds),
          "x-settlebook-signature": "v1=" + "f".repeat(64),
        },
        body: `{"eventId":"flood-${String(attemptIndex)}"}`,
      });

    const first = await POST(makeFloodRequest(1), { params: Promise.resolve({ platform: "baemin_sim" }) });
    const second = await POST(makeFloodRequest(2), { params: Promise.resolve({ platform: "baemin_sim" }) });
    const third = await POST(makeFloodRequest(3), { params: Promise.resolve({ platform: "baemin_sim" }) });

    expect(first.status).toBe(202);
    expect(second.status).toBe(202);
    expect(third.status).toBe(429);
    expect(third.headers.get("retry-after")).toBe("5");
    expect(pubsubEdgeMocks.publishRawWebhookEnvelope).toHaveBeenCalledTimes(2);
  });
});
