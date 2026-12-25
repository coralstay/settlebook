// ---
// title: frontend/src/app/api/labs/grpc/stream/route.ts
// description: '백엔드 gRPC StreamExperimentRun 서버 스트리밍을 브라우저 SSE(text/event-stream)로 중계하는 Next.js Route Handler'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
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
  mapGrpcErrorToHttpStatus,
} from "@/lib/grpc/experiment-client";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

interface StreamRequestBody {
  scenario?: string;
  engine?: string;
  cliCommandId?: string;
}

export async function POST(request: NextRequest): Promise<Response> {
  let parsed: StreamRequestBody;
  try {
    parsed = (await request.json()) as StreamRequestBody;
  } catch {
    return NextResponse.json({ detail: "유효한 JSON 요청 본문이 필요합니다." }, { status: 400 });
  }

  const engine = parsed.engine === "LOCAL_CLI_COMMAND" ? "LOCAL_CLI_COMMAND" : "IN_PROCESS_JVM";
  const scenario = (parsed.scenario ?? "ALL").trim().toUpperCase();
  const cliCommandId = (parsed.cliCommandId ?? "").trim().toUpperCase();

  const client = getExperimentGrpcClient();
  const metadata = buildGrpcAuthMetadata(request.headers.get("authorization"));
  const deadline = new Date(Date.now() + 180_000);
  const grpcStream = client.StreamExperimentRun({ scenario, engine, cliCommandId }, metadata, { deadline });

  const encoder = new TextEncoder();
  const onAbort = () => {
    grpcStream.cancel();
  };
  request.signal.addEventListener("abort", onAbort, { once: true });

  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      let closed = false;
      const closeSafely = () => {
        if (!closed) {
          closed = true;
          request.signal.removeEventListener("abort", onAbort);
          controller.close();
        }
      };

      grpcStream.on("data", (event: GrpcExperimentStreamEvent) => {
        if (closed) return;
        const payload = `event: experiment\ndata: ${JSON.stringify(event)}\n\n`;
        controller.enqueue(encoder.encode(payload));
      });

      grpcStream.on("end", () => {
        closeSafely();
      });

      grpcStream.on("error", (streamError: { code?: number; details?: string; message?: string }) => {
        if (closed) return;
        const status = mapGrpcErrorToHttpStatus(streamError.code);
        const detail = [streamError.details, streamError.message].find((candidate): candidate is string => typeof candidate === "string" && candidate.trim() !== "")
          ?? "gRPC 스트림 실행 중 오류가 발생했습니다.";
        const payload = `event: error\ndata: ${JSON.stringify({ status, detail })}\n\n`;
        controller.enqueue(encoder.encode(payload));
        closeSafely();
      });
    },
    cancel() {
      grpcStream.cancel();
      request.signal.removeEventListener("abort", onAbort);
    },
  });

  return new Response(body, {
    status: 200,
    headers: {
      "Content-Type": "text/event-stream; charset=utf-8",
      "Cache-Control": "no-cache, no-transform",
      Connection: "keep-alive",
      "X-Accel-Buffering": "no",
    },
  });
}
