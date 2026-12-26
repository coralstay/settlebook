// ---
// title: frontend/src/app/api/labs/grpc/stream/route.test.ts
// description: 'gRPC→SSE 스트림 중계 라우트 핸들러의 클라이언트 중단·취소 후 지연 이벤트 안전 무시 회귀 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-27'
// ---
// [왜] 브라우저가 SSE 연결을 도중에 닫아 ReadableStream.cancel()이 호출된 뒤에도 gRPC 서버가
//   지연 data/error/end 이벤트를 보낼 때 controller.enqueue/close에서 ERR_INVALID_STATE가 던져지지 않아야 한다.
// [동작] 모의 EventEmitter 기반 gRPC 스트림으로 POST 응답을 열고 reader.cancel() 직후 data·error·end를
//   방출해도 예외 없이 무시되고 grpcStream.cancel()이 호출됨을 단언한다.
// [확인] npm --prefix frontend run test -- src/app/api/labs/grpc/stream/route.test.ts
// [한계] 실제 HTTP/2 gRPC 전송 취소는 백엔드 통합 테스트와 Playwright E2E가 검증한다.

import { EventEmitter } from "node:events";
import { NextRequest } from "next/server";
import { describe, expect, it, vi } from "vitest";

const fakeStreamRef = vi.hoisted(() => ({
  stream: null as (EventEmitter & { cancel: ReturnType<typeof vi.fn> }) | null,
}));

vi.mock("@/lib/grpc/experiment-client", async () => {
  const actual = await vi.importActual<typeof import("@/lib/grpc/experiment-client")>(
    "@/lib/grpc/experiment-client"
  );
  return {
    ...actual,
    getExperimentGrpcClient: vi.fn(() => ({
      StreamExperimentRun: vi.fn(() => {
        const emitter = new EventEmitter() as EventEmitter & { cancel: ReturnType<typeof vi.fn> };
        emitter.cancel = vi.fn();
        fakeStreamRef.stream = emitter;
        return emitter;
      }),
    })),
    mapGrpcErrorToHttpStatus: vi.fn(() => 502),
  };
});

import { POST } from "./route";

describe("POST /api/labs/grpc/stream", () => {
  it("ignores late gRPC data, error, and end events safely after client cancels ReadableStream", async () => {
    const request = new NextRequest("https://settlebook.dev/api/labs/grpc/stream", {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer tok-1" },
      body: JSON.stringify({ scenario: "C2", engine: "IN_PROCESS_JVM" }),
    });

    const response = await POST(request);
    expect(response.status).toBe(200);
    const reader = response.body?.getReader();
    expect(reader).toBeDefined();
    const stream = fakeStreamRef.stream;
    expect(stream).not.toBeNull();

    // Emit one live event before cancelling
    stream?.emit("data", { sequence: 1, kind: "LOG", message: "started" });
    const firstChunk = await reader?.read();
    expect(new TextDecoder().decode(firstChunk?.value)).toContain("event: experiment");

    // Client disconnects mid-stream
    await reader?.cancel();
    expect(stream?.cancel).toHaveBeenCalledTimes(1);

    // Late gRPC emissions must NOT throw ERR_INVALID_STATE
    expect(() => {
      stream?.emit("data", { sequence: 2, kind: "LOG", message: "late" });
      stream?.emit("error", { code: 1, details: "CANCELLED" });
      stream?.emit("end");
    }).not.toThrow();
  });

  it("returns 400 for malformed JSON, non-object/non-string payloads, and non-ASCII Authorization headers", async () => {
    const malformed = await POST(
      new NextRequest("https://settlebook.dev/api/labs/grpc/stream", { method: "POST", body: "{not-json" })
    );
    expect(malformed.status).toBe(400);

    const nullBody = await POST(
      new NextRequest("https://settlebook.dev/api/labs/grpc/stream", { method: "POST", body: "null" })
    );
    expect(nullBody.status).toBe(400);

    const nonStringField = await POST(
      new NextRequest("https://settlebook.dev/api/labs/grpc/stream", {
        method: "POST",
        body: JSON.stringify({ scenario: 123 }),
      })
    );
    expect(nonStringField.status).toBe(400);

    const invalidAuthHeader = await POST(
      new NextRequest("https://settlebook.dev/api/labs/grpc/stream", {
        method: "POST",
        headers: { Authorization: "Bearer secret-\u00ff-token" },
        body: JSON.stringify({ scenario: "C2" }),
      })
    );
    expect(invalidAuthHeader.status).toBe(400);
    const errorPayload = (await invalidAuthHeader.json()) as { detail: string };
    expect(errorPayload.detail).not.toContain("secret-");
  });
});
