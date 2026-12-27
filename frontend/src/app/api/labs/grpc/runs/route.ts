// ---
// title: frontend/src/app/api/labs/grpc/runs/route.ts
// description: '브라우저 무한 스크롤 요청을 백엔드 gRPC ListExperimentRuns 키셋 커서 RPC로 중계하는 Next.js 서버 Route Handler'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-27'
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
  InvalidGrpcAuthHeaderError,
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

function parseBoundedPositiveInt(rawValue: string | null, fallbackValue: number, maxValue: number): number {
  const parsed = Number(rawValue ?? String(fallbackValue));
  if (!Number.isFinite(parsed) || parsed < 1) {
    return fallbackValue;
  }
  return Math.min(maxValue, Math.floor(parsed));
}

function parseListRunsQuery(searchParams: URLSearchParams): GrpcListExperimentRunsRequest {
  const rawCursor = Number(searchParams.get("cursorSeq") ?? "0");
  const cursorSeq = Number.isFinite(rawCursor) && rawCursor > 0 ? Math.floor(rawCursor) : 0;
  return {
    cursorSeq,
    limit: parseBoundedPositiveInt(searchParams.get("limit"), 4, 50),
    scenarioFilter: (searchParams.get("scenario") ?? "").trim().toUpperCase(),
    engineFilter: parseEngineFilter(searchParams.get("engine")),
  };
}

function invokeListExperimentRuns(
  query: GrpcListExperimentRunsRequest,
  authorizationHeader: string | null
): Promise<GrpcListExperimentRunsResponse> {
  const client = getExperimentGrpcClient();
  const metadata = buildGrpcAuthMetadata(authorizationHeader);
  const deadline = new Date(Date.now() + 10_000);
  return new Promise<GrpcListExperimentRunsResponse>((resolve, reject) => {
    client.ListExperimentRuns(query, metadata, { deadline }, (error, response) => {
      if (error) {
        reject(error);
        return;
      }
      resolve(response ?? { items: [], hasNext: false, nextCursorSeq: 0, totalCount: 0 });
    });
  });
}

function buildGrpcErrorResponse(error: unknown): NextResponse {
  if (error instanceof InvalidGrpcAuthHeaderError) {
    return NextResponse.json({ detail: error.message }, { status: 400 });
  }
  const grpcError = error as { code?: unknown; details?: unknown };
  const grpcCode = typeof grpcError.code === "number" ? grpcError.code : undefined;
  const status = mapGrpcErrorToHttpStatus(grpcCode);
  const detail =
    grpcCode !== undefined && typeof grpcError.details === "string" && grpcError.details.trim() !== ""
      ? grpcError.details.trim()
      : "gRPC 실험 이력 조회에 실패했습니다.";
  return NextResponse.json({ detail }, { status });
}

export async function GET(request: NextRequest): Promise<NextResponse> {
  try {
    const query = parseListRunsQuery(request.nextUrl.searchParams);
    const response = await invokeListExperimentRuns(query, request.headers.get("authorization"));
    return NextResponse.json(response, { status: 200 });
  } catch (error: unknown) {
    return buildGrpcErrorResponse(error);
  }
}
