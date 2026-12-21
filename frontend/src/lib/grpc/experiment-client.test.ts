// ---
// title: frontend/src/lib/grpc/experiment-client.test.ts
// description: 'experiment_lab.proto 기반 실제 로컬 @grpc/grpc-js 서버↔클라이언트 스트리밍·키셋 조회·상태 코드 변환 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-21'
// ---
// [왜] Next.js gRPC 브리지가 contracts/proto/experiment_lab.proto를 정상 해석해 Protocol Buffers 바이너리 직렬화,
//   Metadata 인증 전달, 서버 스트리밍 이벤트 수신, gRPC→HTTP 상태 매핑을 정확히 수행하는지 실제 HTTP/2 채널로 검증해야 한다.
// [동작] @grpc/grpc-js 임시 루프백 서버에 experiment_lab.proto 서비스를 바인딩하고 getExperimentGrpcClient()로
//   ListExperimentRuns와 StreamExperimentRun을 호출해 전달된 메타데이터·이벤트 순서·오류 매핑을 단언한다.
// [확인] cd frontend && npx vitest run src/lib/grpc/experiment-client.test.ts
// [한계] 실제 Java Netty gRPC 서버와의 교차 프로세스 검증은 풀스택 기동 검증에서 수행한다.
// @vitest-environment node

import { readFileSync } from "node:fs";
import path from "node:path";
import * as grpc from "@grpc/grpc-js";
import * as protoLoader from "@grpc/proto-loader";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import {
  buildGrpcAuthMetadata,
  getExperimentGrpcClient,
  type GrpcExperimentStreamEvent,
  type GrpcListExperimentRunsResponse,
  mapGrpcErrorToHttpStatus,
  resolveExperimentProtoPath,
} from "./experiment-client";

describe("experiment-client (gRPC + Protocol Buffers loopback wire test)", () => {
  let server: grpc.Server;
  let port: number;
  let capturedAuth = "";

  beforeAll(async () => {
    const protoPath = resolveExperimentProtoPath();
    const pkgDef = protoLoader.loadSync(protoPath, {
      keepCase: false,
      longs: Number,
      enums: String,
      defaults: true,
      oneofs: true,
    });
    const loaded = grpc.loadPackageDefinition(pkgDef) as unknown as {
      settlebook: {
        experiment: {
          v1: {
            ExperimentLabGrpcService: { service: grpc.ServiceDefinition };
          };
        };
      };
    };

    server = new grpc.Server();
    server.addService(loaded.settlebook.experiment.v1.ExperimentLabGrpcService.service, {
      ListExperimentRuns(
        call: grpc.ServerUnaryCall<{ cursorSeq: number; limit: number }, GrpcListExperimentRunsResponse>,
        callback: grpc.sendUnaryData<GrpcListExperimentRunsResponse>
      ) {
        capturedAuth = String(call.metadata.get("authorization")[0] ?? "");
        callback(null, {
          items: [
            {
              seq: 9,
              runId: "jvm-test-9",
              scenario: "C2",
              engine: "IN_PROCESS_JVM",
              cliCommandId: "",
              allPassed: true,
              totalDurationMs: 120,
              executedAtIso: "2026-12-17T08:00:00Z",
              summary: "PASS",
              logLines: ["POST 1회"],
              measuredMetrics: { erpPostCallsOnSuccess: "1" },
              reproCommand: "make experiment SCENARIO=C2",
            },
          ],
          hasNext: true,
          nextCursorSeq: 9,
          totalCount: 7,
        });
      },
      StreamExperimentRun(call: grpc.ServerWritableStream<{ scenario: string }, GrpcExperimentStreamEvent>) {
        capturedAuth = String(call.metadata.get("authorization")[0] ?? "");
        call.write({
          runId: "jvm-stream-1",
          sequence: 1,
          kind: "RUN_STARTED",
          scenarioId: call.request.scenario,
          message: "started",
          timestampIso: "2026-12-17T08:00:00Z",
          passed: false,
          durationMs: 0,
          measuredMetrics: {},
          assertions: [],
          reproCommand: "make experiment SCENARIO=C2",
        });
        call.write({
          runId: "jvm-stream-1",
          sequence: 2,
          kind: "RUN_COMPLETED",
          scenarioId: call.request.scenario,
          message: "completed",
          timestampIso: "2026-12-17T08:00:01Z",
          passed: true,
          durationMs: 95,
          measuredMetrics: { erpPostCallsOnSuccess: "1" },
          assertions: ["POST 1회"],
          reproCommand: "make experiment SCENARIO=C2",
        });
        call.end();
      },
    });

    port = await new Promise<number>((resolve, reject) => {
      server.bindAsync("127.0.0.1:0", grpc.ServerCredentials.createInsecure(), (err, boundPort) => {
        if (err) reject(err);
        else resolve(boundPort);
      });
    });
  });

  afterAll(async () => {
    await new Promise<void>((resolve) => {
      server.tryShutdown(() => resolve());
    });
  });

  it("streams Protocol Buffers events and fetches keyset runs with Bearer auth metadata", async () => {
    const client = getExperimentGrpcClient(`127.0.0.1:${port}`);
    const metadata = buildGrpcAuthMetadata("Bearer proto-jwt-token");

    const page = await new Promise<GrpcListExperimentRunsResponse>((resolve, reject) => {
      client.ListExperimentRuns(
        { cursorSeq: 0, limit: 3, scenarioFilter: "", engineFilter: "EXECUTION_ENGINE_UNSPECIFIED" },
        metadata,
        {},
        (err, res) => {
          if (err || !res) reject(err ?? new Error("empty gRPC response"));
          else resolve(res);
        }
      );
    });
    expect(capturedAuth).toBe("Bearer proto-jwt-token");
    expect(page.items).toHaveLength(1);
    expect(page.items[0]?.seq).toBe(9);
    expect(page.hasNext).toBe(true);

    const events = await new Promise<GrpcExperimentStreamEvent[]>((resolve, reject) => {
      const received: GrpcExperimentStreamEvent[] = [];
      const stream = client.StreamExperimentRun(
        { scenario: "C2", engine: "IN_PROCESS_JVM", cliCommandId: "" },
        metadata
      );
      stream.on("data", (ev: GrpcExperimentStreamEvent) => received.push(ev));
      stream.on("end", () => resolve(received));
      stream.on("error", reject);
    });
    expect(events.map((e) => e.kind)).toEqual(["RUN_STARTED", "RUN_COMPLETED"]);
    expect(events[1]?.passed).toBe(true);
    expect(events[1]?.measuredMetrics.erpPostCallsOnSuccess).toBe("1");
  });

  it("maps gRPC status codes accurately to HTTP status codes", () => {
    expect(mapGrpcErrorToHttpStatus(grpc.status.UNAUTHENTICATED)).toBe(401);
    expect(mapGrpcErrorToHttpStatus(grpc.status.PERMISSION_DENIED)).toBe(403);
    expect(mapGrpcErrorToHttpStatus(grpc.status.INVALID_ARGUMENT)).toBe(400);
    expect(mapGrpcErrorToHttpStatus(grpc.status.FAILED_PRECONDITION)).toBe(409);
    expect(mapGrpcErrorToHttpStatus(grpc.status.UNAVAILABLE)).toBe(503);
    expect(mapGrpcErrorToHttpStatus(grpc.status.DEADLINE_EXCEEDED)).toBe(504);
    expect(mapGrpcErrorToHttpStatus(grpc.status.UNKNOWN)).toBe(500);
  });

  it("keeps bundled frontend/proto/experiment_lab.proto byte-identical to contracts/proto/experiment_lab.proto", () => {
    const extractProtoBody = (filePath: string): string => {
      const content = readFileSync(filePath, "utf-8");
      const idx = content.indexOf('syntax = "proto3";');
      if (idx < 0) throw new Error(`Missing proto3 syntax header in ${filePath}`);
      return content.slice(idx).trim();
    };
    const rootProto = path.resolve(process.cwd(), "../contracts/proto/experiment_lab.proto");
    const bundledProto = path.resolve(process.cwd(), "proto/experiment_lab.proto");
    expect(extractProtoBody(bundledProto)).toBe(extractProtoBody(rootProto));
  });
});
