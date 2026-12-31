// ---
// title: frontend/src/lib/webhook-body-reader.ts
// description: '배달 웹훅 원문 본문을 Content-Length 선검사와 스트리밍 누적 바이트 상한(256 KiB)으로 안전하게 읽는 유계 리더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] 공격자가 Transfer-Encoding: chunked로 256 KiB를 초과하는 웹훅 본문을 보낼 때 request.arrayBuffer()를 호출하면
//   메모리 전량 적재로 OOM이 발생할 수 있으므로, 스트리밍 단계에서 즉시 스트림을 중단하고 HTTP 413으로 차단해야 한다.
// [동작] Content-Length 헤더 사전 상한 검사 후 ReadableStreamDefaultReader로 청크를 누적하며 maxBytes 초과 시 즉시 cancel()한다.
// [확인] frontend/src/lib/webhook-pubsub-edge.test.ts 및 frontend/src/app/webhooks/[platform]/events/route.test.ts로 검증한다.
// [한계] Node.js/Fetch Web Streams Request.body 기반이며 스트림을 1회 소비한다.

export const MAX_RAW_WEBHOOK_BODY_BYTES = 262_144;

export interface BoundedBodyProblem {
  readonly ok: false;
  readonly status: 400 | 413;
  readonly typeSlug: string;
  readonly title: string;
  readonly detail: string;
}

export function validateRawWebhookBodyBounds(rawBodyBytes: Uint8Array): BoundedBodyProblem | null {
  if (rawBodyBytes.byteLength === 0) {
    return {
      ok: false,
      status: 400,
      typeSlug: "empty-payload",
      title: "Invalid Request Payload",
      detail: "Webhook request body must not be empty",
    };
  }
  if (rawBodyBytes.byteLength > MAX_RAW_WEBHOOK_BODY_BYTES) {
    return payloadTooLargeProblem();
  }
  return null;
}

export interface BoundedBodySuccess {
  readonly ok: true;
  readonly bytes: Uint8Array;
}

export type BoundedBodyReadResult = BoundedBodySuccess | BoundedBodyProblem;

function payloadTooLargeProblem(): BoundedBodyProblem {
  return {
    ok: false,
    status: 413,
    typeSlug: "payload-too-large",
    title: "Payload Too Large",
    detail: "Webhook request body exceeds 256 KiB limit",
  };
}

function exceedsContentLengthHeader(request: Request, maxBytes: number): boolean {
  const contentLengthRaw = request.headers.get("content-length");
  return contentLengthRaw !== null && Number(contentLengthRaw) > maxBytes;
}

function mergeByteChunks(chunks: readonly Uint8Array[], totalBytes: number): Uint8Array {
  const merged = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return merged;
}

export async function readBoundedRequestBodyBytes(
  request: Request,
  maxBytes: number = MAX_RAW_WEBHOOK_BODY_BYTES,
): Promise<BoundedBodyReadResult> {
  if (exceedsContentLengthHeader(request, maxBytes)) {
    return payloadTooLargeProblem();
  }
  if (!request.body) {
    return { ok: true, bytes: new Uint8Array(0) };
  }
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) {
      return { ok: true, bytes: mergeByteChunks(chunks, totalBytes) };
    }
    totalBytes += value.byteLength;
    if (totalBytes > maxBytes) {
      await reader.cancel();
      return payloadTooLargeProblem();
    }
    chunks.push(value);
  }
}
