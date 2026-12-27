// ---
// title: frontend/src/app/api/labs/grpc/stream/route.ts
// description: '백엔드 gRPC StreamExperimentRun 서버 스트리밍을 브라우저 SSE(text/event-stream)로 중계하는 Next.js Route Handler'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-27'
// ---
// [왜] 인프로세스 JVM 또는 화이트리스트 CLI 실험의 실시간 진행 로그와 측정값을 브라우저까지 지연 없이 스트리밍하고,
//   사용자가 브라우저에서 실행 중단을 누르면 백엔드 gRPC 스트림과 하위 프로세스까지 즉시 취소해야 한다.
// [동작] POST JSON 본문({scenario, engine, cliCommandId})을 검증한 뒤 gRPC StreamExperimentRun 스트림을 열고,
//   수신되는 각 Protocol Buffers 이벤트를 Server-Sent Events 프레임으로 즉시 푸시하며 AbortSignal 시 grpcStream.cancel()을 호출한다.
// [확인] src/lib/grpc/experiment-client.test.ts 및 Playwright 실시간 스트림·중단 테스트로 검증한다.
// [한계] Node.js 서버 런타임 전용이며 최대 스트림 대기 시간은 180초로 제한된다.

import { NextRequest, NextResponse } from "next/server";
import {
  buildGrpcAuthMetadata,
  getExperimentGrpcClient,
  type GrpcExperimentStreamEvent,
  InvalidGrpcAuthHeaderError,
  mapGrpcErrorToHttpStatus,
} from "@/lib/grpc/experiment-client";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

interface ValidatedStreamParams {
  readonly scenario: string;
  readonly engine: "IN_PROCESS_JVM" | "LOCAL_CLI_COMMAND";
  readonly cliCommandId: string;
}

const SSE_RESPONSE_HEADERS = {
  "Content-Type": "text/event-stream; charset=utf-8",
  "Cache-Control": "no-cache, no-transform",
  Connection: "keep-alive",
  "X-Accel-Buffering": "no",
} as const;

function isPlainObjectRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function parseOptionalStringField(value: unknown): string | null {
  if (value === undefined) {
    return "";
  }
  return typeof value === "string" ? value.trim() : null;
}

function parseStreamRequestBody(rawBody: unknown): ValidatedStreamParams | null {
  if (!isPlainObjectRecord(rawBody)) {
    return null;
  }
  const fields = [rawBody.scenario, rawBody.engine, rawBody.cliCommandId].map(parseOptionalStringField);
  if (fields.some((field) => field === null)) {
    return null;
  }
  const [scenarioText, engineText, cliCommandIdText] = fields as [string, string, string];
  return {
    engine: engineText === "LOCAL_CLI_COMMAND" ? "LOCAL_CLI_COMMAND" : "IN_PROCESS_JVM",
    scenario: (scenarioText || "ALL").toUpperCase(),
    cliCommandId: cliCommandIdText.toUpperCase(),
  };
}

function resolveStreamErrorDetail(streamError: { details?: string; message?: string }): string {
  const candidate = [streamError.details, streamError.message].find(
    (item): item is string => typeof item === "string" && item.trim() !== ""
  );
  return candidate ?? "gRPC 스트림 실행 중 오류가 발생했습니다.";
}

export async function POST(request: NextRequest): Promise<Response> {
  let rawBody: unknown;
  try {
    rawBody = await request.json();
  } catch {
    return NextResponse.json({ detail: "유효한 JSON 요청 본문이 필요합니다." }, { status: 400 });
  }
  const streamParams = parseStreamRequestBody(rawBody);
  if (streamParams === null) {
    return NextResponse.json({ detail: "유효한 JSON 요청 본문이 필요합니다." }, { status: 400 });
  }

  let metadata;
  try {
    metadata = buildGrpcAuthMetadata(request.headers.get("authorization"));
  } catch (authError: unknown) {
    if (authError instanceof InvalidGrpcAuthHeaderError) {
      return NextResponse.json({ detail: authError.message }, { status: 400 });
    }
    throw authError;
  }

  if (request.signal.aborted) {
    return new Response(null, { status: 204, headers: SSE_RESPONSE_HEADERS });
  }

  const client = getExperimentGrpcClient();
  const deadline = new Date(Date.now() + 180_000);
  const grpcStream = client.StreamExperimentRun(streamParams, metadata, { deadline });

  const encoder = new TextEncoder();
  let streamClosed = false;
  let activeController: ReadableStreamDefaultController<Uint8Array> | null = null;

  const onAbort = () => {
    teardown(true);
  };

  function teardown(cancelGrpc: boolean): void {
    if (streamClosed) {
      return;
    }
    streamClosed = true;
    request.signal.removeEventListener("abort", onAbort);
    if (cancelGrpc) {
      grpcStream.cancel();
    }
    const controller = activeController;
    activeController = null;
    if (controller) {
      try {
        controller.close();
      } catch {
        // Ignore close errors if the underlying stream was already cancelled by the client
      }
    }
  }

  request.signal.addEventListener("abort", onAbort, { once: true });

  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      activeController = controller;
      const enqueueSafely = (payload: string) => {
        if (streamClosed) return;
        try {
          controller.enqueue(encoder.encode(payload));
        } catch {
          teardown(true);
        }
      };

      grpcStream.on("data", (event: GrpcExperimentStreamEvent) => {
        enqueueSafely(`event: experiment\ndata: ${JSON.stringify(event)}\n\n`);
      });

      grpcStream.on("end", () => {
        teardown(false);
      });

      grpcStream.on("error", (streamError: { code?: number; details?: string; message?: string }) => {
        if (streamClosed) return;
        const status = mapGrpcErrorToHttpStatus(streamError.code);
        enqueueSafely(
          `event: error\ndata: ${JSON.stringify({ status, detail: resolveStreamErrorDetail(streamError) })}\n\n`
        );
        teardown(false);
      });
    },
    cancel() {
      teardown(true);
    },
  });

  return new Response(body, { status: 200, headers: SSE_RESPONSE_HEADERS });
}
