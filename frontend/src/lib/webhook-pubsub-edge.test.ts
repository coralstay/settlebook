// ---
// title: frontend/src/lib/webhook-pubsub-edge.test.ts
// description: '무상태 배달 웹훅 엣지 검증(플랫폼·헤더·시각 오차·256 KiB 상한) 및 Google Cloud Pub/Sub REST 적재 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-01'
// ---
// [왜] DB·WAS 장애 시 무상태 웹훅 엣지가 잘못된 플랫폼·헤더 누락·만료 타임스탬프·256 KiB 초과를 차단하고,
//   유효 원문 바이트를 Pub/Sub 에뮬레이터 및 Cloud Run 메타데이터 OAuth2 경로로 정확히 적재하는지 검증한다.
// [동작] validateRawWebhookRequest 경계 케이스와 publishRawWebhookEnvelope(에뮬레이터/프로덕션 OAuth2/장애)를 Vitest로 단언한다.
// [확인] npm --prefix frontend run test -- src/lib/webhook-pubsub-edge.test.ts로 검증한다.
// [한계] 실제 Cloud Run 메타데이터 서버 및 GCP Pub/Sub 네트워크 호출은 모의 fetch로 대체하며 실스택 훈련 스크립트가 보완한다.

import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  clearGoogleAccessTokenCache,
  MAX_RAW_WEBHOOK_BODY_BYTES,
  publishRawWebhookEnvelope,
  resolvePubSubPublishConfig,
  validateRawWebhookRequest,
} from "./webhook-pubsub-edge";

describe("validateRawWebhookRequest", () => {
  const fixedNow = 1_798_420_000;
  const sampleBody = new TextEncoder().encode('{"eventId":"evt-1"}');

  it("builds a byte-exact Base64 RawWebhookEnvelope for valid platform, headers, and fresh timestamp", () => {
    const result = validateRawWebhookRequest({
      platformParam: "baemin_sim",
      tenantHeader: "BRAND_A",
      timestampHeader: String(fixedNow - 45),
      signatureHeader: "v1=" + "a".repeat(64),
      rawBodyBytes: sampleBody,
      receivedAtEpochSeconds: fixedNow,
      edgeReceiptId: "receipt-1",
    });
    expect(result.ok).toBe(true);
    if (result.ok) {
      expect(result.envelope).toEqual({
        schemaVersion: 1,
        edgeReceiptId: "receipt-1",
        platformCode: "BAEMIN_SIM",
        tenantCode: "BRAND_A",
        timestampSeconds: fixedNow - 45,
        receivedAtEpochSeconds: fixedNow,
        signatureHeader: "v1=" + "a".repeat(64),
        rawBodyBase64: Buffer.from(sampleBody).toString("base64"),
      });
    }
  });

  it("rejects unsupported platforms, missing headers, expired clock skew, empty body, and >256 KiB payloads", () => {
    const unsupported = validateRawWebhookRequest({
      platformParam: "unknown_app",
      tenantHeader: "BRAND_A",
      timestampHeader: String(fixedNow),
      signatureHeader: "v1=abc",
      rawBodyBytes: sampleBody,
      receivedAtEpochSeconds: fixedNow,
    });
    expect(unsupported.ok).toBe(false);
    if (!unsupported.ok) expect(unsupported.status).toBe(400);

    const missingHeader = validateRawWebhookRequest({
      platformParam: "COUPANG_EATS_SIM",
      tenantHeader: null,
      timestampHeader: String(fixedNow),
      signatureHeader: "v1=abc",
      rawBodyBytes: sampleBody,
      receivedAtEpochSeconds: fixedNow,
    });
    expect(missingHeader.ok).toBe(false);
    if (!missingHeader.ok) expect(missingHeader.status).toBe(401);

    const validSig = "v1=" + "a".repeat(64);
    const expiredSkew = validateRawWebhookRequest({
      platformParam: "YOGIYO_SIM",
      tenantHeader: "BRAND_A",
      timestampHeader: String(fixedNow - 301),
      signatureHeader: validSig,
      rawBodyBytes: sampleBody,
      receivedAtEpochSeconds: fixedNow,
    });
    expect(expiredSkew.ok).toBe(false);
    if (!expiredSkew.ok) expect(expiredSkew.status).toBe(401);

    const invalidSignatureFormat = validateRawWebhookRequest({
      platformParam: "BAEMIN_SIM",
      tenantHeader: "BRAND_A",
      timestampHeader: String(fixedNow),
      signatureHeader: "v1=not-a-64-hex-digest",
      rawBodyBytes: sampleBody,
      receivedAtEpochSeconds: fixedNow,
    });
    expect(invalidSignatureFormat.ok).toBe(false);
    if (!invalidSignatureFormat.ok) expect(invalidSignatureFormat.status).toBe(401);

    const emptyBody = validateRawWebhookRequest({
      platformParam: "BAEMIN_SIM",
      tenantHeader: "BRAND_A",
      timestampHeader: String(fixedNow),
      signatureHeader: validSig,
      rawBodyBytes: new Uint8Array(0),
      receivedAtEpochSeconds: fixedNow,
    });
    expect(emptyBody.ok).toBe(false);
    if (!emptyBody.ok) expect(emptyBody.status).toBe(400);

    const oversized = validateRawWebhookRequest({
      platformParam: "BAEMIN_SIM",
      tenantHeader: "BRAND_A",
      timestampHeader: String(fixedNow),
      signatureHeader: validSig,
      rawBodyBytes: new Uint8Array(MAX_RAW_WEBHOOK_BODY_BYTES + 1),
      receivedAtEpochSeconds: fixedNow,
    });
    expect(oversized.ok).toBe(false);
    if (!oversized.ok) expect(oversized.status).toBe(413);
  });
});

describe("publishRawWebhookEnvelope", () => {
  beforeEach(() => {
    clearGoogleAccessTokenCache();
  });

  it("publishes directly to PUBSUB_EMULATOR_HOST without calling metadata server", async () => {
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(
      new Response(JSON.stringify({ messageIds: ["emu-msg-101"] }), { status: 200 }),
    );
    const config = resolvePubSubPublishConfig({
      GCP_PROJECT_ID: "settlebook-local",
      WEBHOOK_PUBSUB_TOPIC: "settlebook.webhooks.raw",
      PUBSUB_EMULATOR_HOST: "127.0.0.1:8085",
    });
    const envelope = {
      schemaVersion: 1 as const,
      edgeReceiptId: "rcpt-emu-1",
      platformCode: "BAEMIN_SIM",
      tenantCode: "DEMO",
      timestampSeconds: 1_798_420_000,
      receivedAtEpochSeconds: 1_798_420_000,
      signatureHeader: "v1=sig",
      rawBodyBase64: "e30=",
    };

    const messageId = await publishRawWebhookEnvelope(envelope, config, fetchMock);
    expect(messageId).toBe("emu-msg-101");
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0]?.[0]).toBe(
      "http://127.0.0.1:8085/v1/projects/settlebook-local/topics/settlebook.webhooks.raw:publish",
    );
  });

  it("fetches and caches Cloud Run metadata OAuth2 token when publishing to production Pub/Sub API", async () => {
    const fetchMock = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ access_token: "ya29.test-token", expires_in: 3600 }), { status: 200 }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ messageIds: ["prod-msg-1"] }), { status: 200 }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ messageIds: ["prod-msg-2"] }), { status: 200 }),
      );
    const config = resolvePubSubPublishConfig({ GCP_PROJECT_ID: "settlebook-coralstay" });
    const envelope = {
      schemaVersion: 1 as const,
      edgeReceiptId: "rcpt-prod-1",
      platformCode: "YOGIYO_SIM",
      tenantCode: "DEMO",
      timestampSeconds: 1_798_420_000,
      receivedAtEpochSeconds: 1_798_420_000,
      signatureHeader: "v1=sig",
      rawBodyBase64: "e30=",
    };

    expect(await publishRawWebhookEnvelope(envelope, config, fetchMock)).toBe("prod-msg-1");
    expect(await publishRawWebhookEnvelope(envelope, config, fetchMock)).toBe("prod-msg-2");
    expect(fetchMock).toHaveBeenCalledTimes(3);
    const secondPublishInit = fetchMock.mock.calls[2]?.[1];
    const authHeaders = secondPublishInit?.headers as Record<string, string> | undefined;
    expect(authHeaders?.Authorization).toBe("Bearer ya29.test-token");
  });
});
