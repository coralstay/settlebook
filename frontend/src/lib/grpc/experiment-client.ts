// ---
// title: frontend/src/lib/grpc/experiment-client.ts
// description: 'Next.js 서버 런타임에서 contracts/proto/experiment_lab.proto를 로드해 백엔드 gRPC 서비스에 연결하는 클라이언트 모듈'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-27'
// ---
// [왜] 웹 브라우저는 네이티브 gRPC의 HTTP/2 트레일러를 직접 소비할 수 없으므로, Next.js 서버 Route Handler가
//   단일 Protocol Buffers 계약(experiment_lab.proto)으로 백엔드 gRPC 서버와 바이너리 통신하는 브리지 클라이언트가 필요하다.
// [동작] @grpc/proto-loader로 experiment_lab.proto를 동적 로드하고 INTERNAL_GRPC_TARGET(기본 127.0.0.1:9091)에
//   @grpc/grpc-js 클라이언트를 생성하며, Authorization 헤더를 gRPC Metadata로 전달하고 상태 코드를 HTTP 상태로 변환한다.
// [확인] src/lib/grpc/experiment-client.test.ts(Vitest 실제 로컬 gRPC 서버 연동) 및 Next.js 프로덕션 빌드로 검증한다.
// [한계] 내부 루프백/클러스터 통신 전용으로 createInsecure()를 사용하며 외부 공용망 직접 노출은 허용하지 않는다.

import { existsSync } from "node:fs";
import path from "node:path";
import * as grpc from "@grpc/grpc-js";
import * as protoLoader from "@grpc/proto-loader";

export interface GrpcStreamExperimentRequest {
  scenario: string;
  engine: "IN_PROCESS_JVM" | "LOCAL_CLI_COMMAND";
  cliCommandId: string;
}

export interface GrpcExperimentStreamEvent {
  runId: string;
  sequence: number;
  kind: string;
  scenarioId: string;
  message: string;
  timestampIso: string;
  passed: boolean;
  durationMs: number;
  measuredMetrics: Record<string, string>;
  assertions: string[];
  reproCommand: string;
}

export interface GrpcListExperimentRunsRequest {
  cursorSeq: number;
  limit: number;
  scenarioFilter: string;
  engineFilter: "EXECUTION_ENGINE_UNSPECIFIED" | "IN_PROCESS_JVM" | "LOCAL_CLI_COMMAND";
}

export interface GrpcExperimentRunRecord {
  seq: number;
  runId: string;
  scenario: string;
  engine: string;
  cliCommandId: string;
  allPassed: boolean;
  totalDurationMs: number;
  executedAtIso: string;
  summary: string;
  logLines: string[];
  measuredMetrics: Record<string, string>;
  reproCommand: string;
}

export interface GrpcListExperimentRunsResponse {
  items: GrpcExperimentRunRecord[];
  hasNext: boolean;
  nextCursorSeq: number;
  totalCount: number;
}

export interface ExperimentLabGrpcClient extends grpc.Client {
  StreamExperimentRun(
    request: GrpcStreamExperimentRequest,
    metadata: grpc.Metadata,
    options?: grpc.CallOptions
  ): grpc.ClientReadableStream<GrpcExperimentStreamEvent>;
  ListExperimentRuns(
    request: GrpcListExperimentRunsRequest,
    metadata: grpc.Metadata,
    options: grpc.CallOptions,
    callback: (error: grpc.ServiceError | null, response?: GrpcListExperimentRunsResponse) => void
  ): grpc.ClientUnaryCall;
}

interface ExperimentProtoPackage {
  settlebook: {
    experiment: {
      v1: {
        ExperimentLabGrpcService: new (
          address: string,
          credentials: grpc.ChannelCredentials,
          options?: grpc.ChannelOptions
        ) => ExperimentLabGrpcClient;
      };
    };
  };
}

let cachedServiceCtor: ExperimentProtoPackage["settlebook"]["experiment"]["v1"]["ExperimentLabGrpcService"] | null = null;
let cachedClient: ExperimentLabGrpcClient | null = null;
let cachedTarget: string | null = null;

export function resolveExperimentProtoPath(): string {
  const candidates = [
    path.resolve(process.cwd(), "contracts/proto/experiment_lab.proto"),
    path.resolve(process.cwd(), "proto/experiment_lab.proto"),
    path.resolve(process.cwd(), "../contracts/proto/experiment_lab.proto"),
    path.resolve(process.cwd(), "../../contracts/proto/experiment_lab.proto"),
  ];
  for (const candidate of candidates) {
    if (existsSync(/* turbopackIgnore: true */ candidate)) {
      return candidate;
    }
  }
  throw new Error(`experiment_lab.proto 파일을 찾을 수 없습니다: ${candidates.join(", ")}`);
}

function loadServiceConstructor(): ExperimentProtoPackage["settlebook"]["experiment"]["v1"]["ExperimentLabGrpcService"] {
  if (cachedServiceCtor) {
    return cachedServiceCtor;
  }
  const protoPath = resolveExperimentProtoPath();
  const packageDef = protoLoader.loadSync(protoPath, {
    keepCase: false,
    longs: Number,
    enums: String,
    defaults: true,
    oneofs: true,
  });
  const loaded = grpc.loadPackageDefinition(packageDef) as unknown as ExperimentProtoPackage;
  cachedServiceCtor = loaded.settlebook.experiment.v1.ExperimentLabGrpcService;
  return cachedServiceCtor;
}

export function getExperimentGrpcClient(overrideTarget?: string): ExperimentLabGrpcClient {
  const target = overrideTarget ?? process.env.INTERNAL_GRPC_TARGET ?? "127.0.0.1:9091";
  if (cachedClient && cachedTarget === target) {
    return cachedClient;
  }
  if (cachedClient) {
    cachedClient.close();
  }
  const Ctor = loadServiceConstructor();
  cachedClient = new Ctor(target, grpc.credentials.createInsecure());
  cachedTarget = target;
  return cachedClient;
}

const SAFE_GRPC_ASCII_HEADER_PATTERN = /^[ -~]*$/;

export class InvalidGrpcAuthHeaderError extends Error {
  constructor() {
    super("Authorization 헤더에 허용되지 않은 문자가 포함되어 있습니다.");
    this.name = "InvalidGrpcAuthHeaderError";
  }
}

export function buildGrpcAuthMetadata(authorizationHeader: string | null): grpc.Metadata {
  const metadata = new grpc.Metadata();
  if (authorizationHeader && authorizationHeader.trim() !== "") {
    const trimmedHeader = authorizationHeader.trim();
    if (!SAFE_GRPC_ASCII_HEADER_PATTERN.test(trimmedHeader)) {
      throw new InvalidGrpcAuthHeaderError();
    }
    metadata.set("authorization", trimmedHeader);
  }
  return metadata;
}

const GRPC_TO_HTTP_STATUS: Readonly<Record<number, number>> = {
  [grpc.status.INVALID_ARGUMENT]: 400,
  [grpc.status.UNAUTHENTICATED]: 401,
  [grpc.status.PERMISSION_DENIED]: 403,
  [grpc.status.NOT_FOUND]: 404,
  [grpc.status.ALREADY_EXISTS]: 409,
  [grpc.status.FAILED_PRECONDITION]: 409,
  [grpc.status.ABORTED]: 409,
  [grpc.status.DEADLINE_EXCEEDED]: 504,
  [grpc.status.UNAVAILABLE]: 503,
};

export function mapGrpcErrorToHttpStatus(code?: number): number {
  return code !== undefined ? (GRPC_TO_HTTP_STATUS[code] ?? 500) : 500;
}
