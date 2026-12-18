// ---
// title: frontend/src/app/api/grpc/experiments/runs/route.ts
// description: '브라우저 무한 스크롤 요청을 백엔드 gRPC ListExperimentRuns 키셋 커서 RPC로 중계하는 Next.js 서버 Route Handler'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 프론트엔드의 IntersectionObserver 무한 스크롤이 백엔드 Protocol Buffers 키셋 커서 이력을
//   브라우저 친화적 JSON으로 조회하면서 gRPC 인증·오류 상태를 보존해야 한다.
// [동작] GET 쿼리 파라미터(cursorSeq·limit·scenario·engine)와 Authorization 헤더를 gRPC ListExperimentRuns RPC로
//   전달하고, 응답 페이지(items·hasNext·nextCursorSeq·totalCount)를 JSON으로 반환한다.
// [확인] src/lib/grpc/experiment-client.test.ts 및 Playwright 무한 스크롤 종단 간 테스트로 검증한다.
// [한계] Node.js 서버 런타임 전용이며 Edge 런타임에서는 @grpc/grpc-js가 동작하지 않는다.

import { NextRequest, NextResponse } from "next/server";
import {
  buildGrpcAuthMetadata,
  getExperimentGrpcClient,
  type GrpcListExperimentRunsRequest,
  type GrpcListExperimentRunsResponse,
  mapGrpcErrorToHttpStatus,
} from "@/lib/grpc/experiment-client";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

function parseEngineFilter(raw: string | null): GrpcListExperimentRunsRequest["engineFilter"] {
  if (raw === "IN_PROCESS_JVM" || raw === "LOCAL_CLI_COMMAND") {
    return raw;
  }
  return "EXECUTION_ENGINE_UNSPECIFIED";
}

export async function GET(request: NextRequest): Promise<NextResponse> {
  const { searchParams } = request.nextUrl;
  const rawCursor = Number(searchParams.get("cursorSeq") ?? "0");
  const rawLimit = Number(searchParams.get("limit") ?? "4");
  const cursorSeq = Number.isFinite(rawCursor) && rawCursor > 0 ? Math.floor(rawCursor) : 0;
  const limit = Number.isFinite(rawLimit) && rawLimit >= 1 ? Math.min(50, Math.floor(rawLimit)) : 4;
  const scenarioFilter = (searchParams.get("scenario") ?? "").trim().toUpperCase();
  const engineFilter = parseEngineFilter(searchParams.get("engine"));

  const client = getExperimentGrpcClient();
  const metadata = buildGrpcAuthMetadata(request.headers.get("authorization"));
  const deadline = new Date(Date.now() + 10_000);

  try {
    const response = await new Promise<GrpcListExperimentRunsResponse>((resolve, reject) => {
      client.ListExperimentRuns(
        { cursorSeq, limit, scenarioFilter, engineFilter },
        metadata,
        { deadline },
        (err, res) => {
          if (err) {
            reject(err);
            return;
          }
          resolve(res ?? { items: [], hasNext: false, nextCursorSeq: 0, totalCount: 0 });
        }
      );
    });
    return NextResponse.json(response, { status: 200 });
  } catch (err: unknown) {
    const grpcErr = err as { code?: number; details?: string; message?: string };
    const status = mapGrpcErrorToHttpStatus(grpcErr.code);
    const detail = [grpcErr.details, grpcErr.message].find((v): v is string => typeof v === "string" && v.trim() !== "")
      ?? "gRPC 실험 이력 조회에 실패했습니다.";
    return NextResponse.json({ detail }, { status });
  }
}
