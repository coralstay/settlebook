// ---
// title: frontend/src/api/experiment-sim-api.ts
// description: '동시성 4축 실험실·gRPC SSE 스트리밍·외부 시뮬레이터 카오스/웹훅 발송 API 호출 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 실험실·gRPC SSE 스트리밍·외부 시뮬레이터 호출을 운영 정산 API와 분리해
//   상용 전환 시 비핵심 실험·모의 경로의 경계를 명확히 유지한다.
// [동작] REST 실험 실행, gRPC SSE 파싱, 동시성 4축 실험실 이력/실행, /sim/chaos 및 /sim/delivery/dispatch를 호출한다.
// [확인] src/api/client.test.ts 및 e2e/operations.spec.ts로 검증한다.
// [한계] /sim/* 경로는 OpenAPI 3.1 계약 범위 밖의 시뮬레이터 전용 프로토콜이다.

import { API_BASE, EXPERIMENT_RUN_TIMEOUT_MS, requestJson, SIM_BASE } from "./http-core";
import type {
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
} from "./types";

export const experimentSimApi = {
  getExperimentReport(token: string, signal?: AbortSignal): Promise<ExperimentReportView> {
    return requestJson<ExperimentReportView>(
      `${API_BASE}/api/v1/experiments/report`,
      { signal: signal ?? null },
      token
    );
  },
  runExperiment(token: string, scenario: ExperimentScenarioId): Promise<ExperimentExecutionView> {
    return requestJson<ExperimentExecutionView>(
      `${API_BASE}/api/v1/experiments/run`,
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
    const qs = new URLSearchParams();
    if (params.cursorSeq && params.cursorSeq > 0) qs.set("cursorSeq", String(params.cursorSeq));
    if (params.limit && params.limit > 0) qs.set("limit", String(params.limit));
    if (params.scenario && params.scenario !== "ALL") qs.set("scenario", params.scenario);
    if (params.engine && params.engine !== "ALL") qs.set("engine", params.engine);
    const suffix = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<ExperimentRunPage>(`/api/grpc/experiments/runs${suffix}`, { signal: signal ?? null }, token);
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
    const resp = await fetch("/api/grpc/experiments/stream", {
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
    if (!resp.ok) {
      const text = await resp.text();
      let detail = `HTTP ${resp.status}`;
      try {
        const parsed = JSON.parse(text) as { detail?: string };
        if (parsed.detail) detail = parsed.detail;
      } catch {
        if (text.trim()) detail = text.trim().slice(0, 200);
      }
      throw new Error(detail);
    }
    if (!resp.body) {
      throw new Error("스트리밍 응답 본문이 비어 있습니다.");
    }

    const reader = resp.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";

    for (let chunk = await reader.read(); !chunk.done; chunk = await reader.read()) {
      const { value } = chunk;
      buffer += decoder.decode(value, { stream: true });
      let separatorIdx = buffer.indexOf("\n\n");
      while (separatorIdx !== -1) {
        const rawBlock = buffer.slice(0, separatorIdx);
        buffer = buffer.slice(separatorIdx + 2);
        separatorIdx = buffer.indexOf("\n\n");

        let eventType = "experiment";
        const dataLines: string[] = [];
        for (const line of rawBlock.split(/\r?\n/)) {
          if (line.startsWith("event:")) {
            eventType = line.slice(6).trim();
          } else if (line.startsWith("data:")) {
            dataLines.push(line.slice(5).trim());
          }
        }
        const joined = dataLines.join("\n");
        if (!joined) continue;
        if (eventType === "error") {
          const errObj = JSON.parse(joined) as { detail?: string };
          throw new Error(errObj.detail ?? "gRPC 스트림 오류가 발생했습니다.");
        }
        onEvent(JSON.parse(joined) as ExperimentStreamEvent);
      }
    }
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
    const qs = new URLSearchParams();
    if (params.cursorSeq && params.cursorSeq > 0) qs.set("cursorSeq", String(params.cursorSeq));
    if (params.limit && params.limit > 0) qs.set("limit", String(params.limit));
    if (params.experimentId && params.experimentId !== "ALL") qs.set("experimentId", params.experimentId);
    const suffix = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<ConcurrencyLabHistoryPageView>(
      `${API_BASE}/api/v1/experiments/concurrency-lab/runs${suffix}`,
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
      `${API_BASE}/api/v1/experiments/concurrency-lab/run`,
      { method: "POST", body: JSON.stringify({ experimentId, variant }) },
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
