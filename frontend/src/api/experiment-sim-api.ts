// ---
// title: frontend/src/api/experiment-sim-api.ts
// description: '동시성 4축 실험실·gRPC SSE 스트리밍·외부 시뮬레이터 카오스/웹훅 발송 API 호출 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 실험실·gRPC SSE 스트리밍·외부 시뮬레이터 호출을 운영 정산 API와 분리해
//   상용 전환 시 비핵심 실험·모의 경로의 경계를 명확히 유지한다.
// [동작] REST 실험 실행, gRPC SSE 파싱, 동시성 4축 실험실 이력/실행, /sim/chaos 및 /sim/delivery/dispatch를 호출한다.
// [확인] src/api/client.test.ts 및 e2e/operations.spec.ts로 검증한다.
// [한계] /sim/* 경로는 OpenAPI 3.1 계약 범위 밖의 시뮬레이터 전용 프로토콜이다.

import { API_BASE, buildQueryString, EXPERIMENT_RUN_TIMEOUT_MS, requestJson, SIM_BASE } from "./http-core";
import type {
  CacheBenchmarkResultView,
  CachingTelemetryView,
  ChaosSnapshot,
  ConcurrencyLabExperimentId,
  ConcurrencyLabHistoryPageView,
  ConcurrencyLabRunRecordView,
  ConcurrencyLabVariantId,
  DispatchResult,
  ExperimentCliCommandId,
  ExperimentExecutionEngine,
  ExperimentExecutionView,
  ExperimentReportView,
  ExperimentRunPage,
  ExperimentScenarioId,
  ExperimentStreamEvent,
  RunCacheBenchmarkRequest,
} from "./types";

async function extractStreamErrorDetail(response: Response): Promise<string> {
  const bodyText = await response.text();
  try {
    const parsed = JSON.parse(bodyText) as { detail?: string };
    if (parsed.detail) {
      return parsed.detail;
    }
  } catch {
    if (bodyText.trim()) {
      return bodyText.trim().slice(0, 200);
    }
  }
  return `HTTP ${response.status}`;
}

function dispatchSseBlock(rawBlock: string, onEvent: (event: ExperimentStreamEvent) => void): void {
  let eventType = "experiment";
  const dataLines: string[] = [];
  for (const line of rawBlock.split(/\r?\n/)) {
    if (line.startsWith("event:")) {
      eventType = line.slice(6).trim();
    } else if (line.startsWith("data:")) {
      dataLines.push(line.slice(5).trim());
    }
  }
  const payloadText = dataLines.join("\n");
  if (!payloadText) {
    return;
  }
  if (eventType === "error") {
    const errorPayload = JSON.parse(payloadText) as { detail?: string };
    throw new Error(errorPayload.detail ?? "gRPC 스트림 오류가 발생했습니다.");
  }
  onEvent(JSON.parse(payloadText) as ExperimentStreamEvent);
}

function drainCompleteSseBlocks(buffer: string, onEvent: (event: ExperimentStreamEvent) => void): string {
  let remaining = buffer;
  let separatorIndex = remaining.indexOf("\n\n");
  while (separatorIndex !== -1) {
    dispatchSseBlock(remaining.slice(0, separatorIndex), onEvent);
    remaining = remaining.slice(separatorIndex + 2);
    separatorIndex = remaining.indexOf("\n\n");
  }
  return remaining;
}

async function consumeSseStream(
  body: ReadableStream<Uint8Array>,
  onEvent: (event: ExperimentStreamEvent) => void
): Promise<void> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  for (let chunk = await reader.read(); !chunk.done; chunk = await reader.read()) {
    buffer += decoder.decode(chunk.value, { stream: true });
    buffer = drainCompleteSseBlocks(buffer, onEvent);
  }
}

function optionalPositive(value: number | undefined): number | undefined {
  return value && value > 0 ? value : undefined;
}

function optionalNonAll(value: string | undefined): string | undefined {
  return value && value !== "ALL" ? value : undefined;
}

export const experimentSimApi = {
  getExperimentReport(token: string, signal?: AbortSignal): Promise<ExperimentReportView> {
    return requestJson<ExperimentReportView>(
      `${API_BASE}/api/v1/labs/report`,
      { signal: signal ?? null },
      token
    );
  },
  runExperiment(token: string, scenario: ExperimentScenarioId): Promise<ExperimentExecutionView> {
    return requestJson<ExperimentExecutionView>(
      `${API_BASE}/api/v1/labs/run`,
      { method: "POST", body: JSON.stringify({ scenario }) },
      token,
      EXPERIMENT_RUN_TIMEOUT_MS
    );
  },
  listExperimentRuns(
    token: string,
    params: {
      cursorSeq?: number;
      limit?: number;
      scenario?: string;
      engine?: ExperimentExecutionEngine | "ALL";
    } = {},
    signal?: AbortSignal
  ): Promise<ExperimentRunPage> {
    const suffix = buildQueryString({
      cursorSeq: optionalPositive(params.cursorSeq),
      limit: optionalPositive(params.limit),
      scenario: optionalNonAll(params.scenario),
      engine: optionalNonAll(params.engine),
    });
    return requestJson<ExperimentRunPage>(`/api/labs/grpc/runs${suffix}`, { signal: signal ?? null }, token);
  },
  async streamExperimentRun(
    token: string,
    request: {
      scenario?: ExperimentScenarioId;
      engine: ExperimentExecutionEngine;
      cliCommandId?: ExperimentCliCommandId;
    },
    onEvent: (event: ExperimentStreamEvent) => void,
    signal?: AbortSignal
  ): Promise<void> {
    const response = await fetch("/api/labs/grpc/stream", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${token}`,
      },
      credentials: "include",
      body: JSON.stringify({
        scenario: request.scenario ?? "ALL",
        engine: request.engine,
        cliCommandId: request.cliCommandId ?? "",
      }),
      signal: signal ?? null,
    });
    if (!response.ok) {
      throw new Error(await extractStreamErrorDetail(response));
    }
    if (!response.body) {
      throw new Error("스트리밍 응답 본문이 비어 있습니다.");
    }
    await consumeSseStream(response.body, onEvent);
  },
  listConcurrencyLabRuns(
    token: string,
    params: {
      cursorSeq?: number;
      limit?: number;
      experimentId?: ConcurrencyLabExperimentId;
    } = {},
    signal?: AbortSignal
  ): Promise<ConcurrencyLabHistoryPageView> {
    const suffix = buildQueryString({
      cursorSeq: optionalPositive(params.cursorSeq),
      limit: optionalPositive(params.limit),
      experimentId: optionalNonAll(params.experimentId),
    });
    return requestJson<ConcurrencyLabHistoryPageView>(
      `${API_BASE}/api/v1/labs/concurrency-lab/runs${suffix}`,
      { signal: signal ?? null },
      token
    );
  },
  runConcurrencyLab(
    token: string,
    experimentId: ConcurrencyLabExperimentId,
    variant: ConcurrencyLabVariantId
  ): Promise<ConcurrencyLabRunRecordView> {
    return requestJson<ConcurrencyLabRunRecordView>(
      `${API_BASE}/api/v1/labs/concurrency-lab/run`,
      { method: "POST", body: JSON.stringify({ experimentId, variant }) },
      token,
      EXPERIMENT_RUN_TIMEOUT_MS
    );
  },
  getCachingTelemetry(token: string, signal?: AbortSignal): Promise<CachingTelemetryView> {
    return requestJson<CachingTelemetryView>(
      `${API_BASE}/api/v1/labs/caching/telemetry`,
      { signal: signal ?? null },
      token
    );
  },
  runCachingBenchmark(
    token: string,
    benchmarkRequest: RunCacheBenchmarkRequest
  ): Promise<CacheBenchmarkResultView> {
    return requestJson<CacheBenchmarkResultView>(
      `${API_BASE}/api/v1/labs/caching/benchmark`,
      { method: "POST", body: JSON.stringify(benchmarkRequest) },
      token,
      EXPERIMENT_RUN_TIMEOUT_MS
    );
  },
  getChaosState(): Promise<ChaosSnapshot> {
    return requestJson<ChaosSnapshot>(`${SIM_BASE}/sim/chaos`);
  },
  setChaosState(
    erpFailureMode: ChaosSnapshot["erpFailureMode"],
    failNextCount: number,
    latencyMs = 0,
    token?: string
  ): Promise<ChaosSnapshot> {
    return requestJson<ChaosSnapshot>(
      `${SIM_BASE}/sim/chaos`,
      { method: "PUT", body: JSON.stringify({ erpFailureMode, failNextCount, latencyMs }) },
      token
    );
  },
  dispatchSimulatedWebhook(payload: Record<string, unknown>, token?: string): Promise<DispatchResult> {
    return requestJson<DispatchResult>(
      `${SIM_BASE}/sim/delivery/dispatch`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
};
