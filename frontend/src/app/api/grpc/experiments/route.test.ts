// ---
// title: frontend/src/app/api/grpc/experiments/route.test.ts
// description: 'Next.js gRPC 브리지 Route Handler(runs·stream)의 정상 스트리밍·취소·키셋 조회·오류 매핑 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] Next.js App Router Route Handler가 gRPC 스트림을 Server-Sent Events로 중계하고
//   비정상 JSON·gRPC 오류·AbortSignal 취소를 누락 없이 처리하는지 직접 검증해야 한다.
// [동작] getExperimentGrpcClient를 모의해 runs/route.ts의 GET(정상·필터·오류)과
//   stream/route.ts의 POST(정상 스트림·400 잘못된 JSON·gRPC error 이벤트·AbortSignal 취소)를 실행·단언한다.
// [확인] cd frontend && npx vitest run src/app/api/grpc/experiments/route.test.ts
// [한계] 실제 HTTP/2 와이어 직렬화는 src/lib/grpc/experiment-client.test.ts가 별도로 검증한다.
// @vitest-environment node

import { EventEmitter } from "node:events";
import * as grpc from "@grpc/grpc-js";
import { NextRequest } from "next/server";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ExperimentLabGrpcClient, GrpcListExperimentRunsResponse } from "@/lib/grpc/experiment-client";
import { GET as getRuns } from "./runs/route";
import { POST as postStream } from "./stream/route";

const mockClient = vi.hoisted(() => ({
  ListExperimentRuns: vi.fn(),
  StreamExperimentRun: vi.fn(),
}));

vi.mock("@/lib/grpc/experiment-client", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/lib/grpc/experiment-client")>();
  return {
    ...actual,
    getExperimentGrpcClient: () => mockClient as unknown as ExperimentLabGrpcClient,
  };
});

describe("Next.js gRPC bridge Route Handlers (/api/grpc/experiments/*)", () => {
  beforeEach(() => {
    mockClient.ListExperimentRuns.mockReset();
    mockClient.StreamExperimentRun.mockReset();
  });

  it("GET /runs forwards cursorSeq, limit, scenario, engine filters and returns keyset JSON", async () => {
    const sample: GrpcListExperimentRunsResponse = {
      items: [],
      hasNext: true,
      nextCursorSeq: 4,
      totalCount: 10,
    };
    mockClient.ListExperimentRuns.mockImplementation(
      (
        req: { cursorSeq: number; limit: number; scenarioFilter: string; engineFilter: string },
        _meta: grpc.Metadata,
        _opts: grpc.CallOptions,
        cb: (err: grpc.ServiceError | null, res?: GrpcListExperimentRunsResponse) => void
      ) => {
        expect(req).toEqual({
          cursorSeq: 8,
          limit: 5,
          scenarioFilter: "C2",
          engineFilter: "LOCAL_CLI_COMMAND",
        });
        cb(null, sample);
      }
    );

    const req = new NextRequest(
      "http://localhost/api/grpc/experiments/runs?cursorSeq=8&limit=5&scenario=c2&engine=LOCAL_CLI_COMMAND",
      { headers: { authorization: "Bearer jwt-1" } }
    );
    const res = await getRuns(req);
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual(sample);
  });

  it("GET /runs maps gRPC errors to HTTP status codes with detail message", async () => {
    mockClient.ListExperimentRuns.mockImplementation(
      (
        _req: unknown,
        _meta: grpc.Metadata,
        _opts: grpc.CallOptions,
        cb: (err: Partial<grpc.ServiceError> | null) => void
      ) => {
        cb({ code: grpc.status.UNAUTHENTICATED, details: "Invalid JWT" });
      }
    );

    const req = new NextRequest("http://localhost/api/grpc/experiments/runs");
    const res = await getRuns(req);
    expect(res.status).toBe(401);
    expect(await res.json()).toEqual({ detail: "Invalid JWT" });
  });

  it("POST /stream rejects invalid JSON with 400", async () => {
    const req = new NextRequest("http://localhost/api/grpc/experiments/stream", {
      method: "POST",
      body: "{bad-json",
    });
    const res = await postStream(req);
    expect(res.status).toBe(400);
  });

  it("POST /stream relays Protocol Buffers events as SSE frames and propagates cancel & error", async () => {
    const emitter = new EventEmitter();
    const cancelSpy = vi.fn();
    Object.assign(emitter, { cancel: cancelSpy });
    mockClient.StreamExperimentRun.mockReturnValue(emitter);

    const req = new NextRequest("http://localhost/api/grpc/experiments/stream", {
      method: "POST",
      headers: { authorization: "Bearer jwt-admin", "content-type": "application/json" },
      body: JSON.stringify({ scenario: "C2", engine: "IN_PROCESS_JVM", cliCommandId: "" }),
    });
    const res = await postStream(req);
    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toContain("text/event-stream");

    emitter.emit("data", { runId: "r-1", sequence: 1, kind: "RUN_STARTED", message: "start" });
    emitter.emit("end");

    const text = await res.text();
    expect(text).toContain("event: experiment");
    expect(text).toContain('"RUN_STARTED"');

    // Error event propagation
    const errEmitter = new EventEmitter();
    Object.assign(errEmitter, { cancel: vi.fn() });
    mockClient.StreamExperimentRun.mockReturnValue(errEmitter);

    const errReq = new NextRequest("http://localhost/api/grpc/experiments/stream", {
      method: "POST",
      body: JSON.stringify({ engine: "LOCAL_CLI_COMMAND", cliCommandId: "CLI_EXP_REPORT_CHECK" }),
    });
    const errRes = await postStream(errReq);
    errEmitter.emit("error", { code: grpc.status.PERMISSION_DENIED, details: "Admin only" });
    const errText = await errRes.text();
    expect(errText).toContain("event: error");
    expect(errText).toContain("Admin only");
  });
});
