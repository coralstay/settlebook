// ---
// title: frontend/src/api/types/experiment.ts
// description: '외부 시뮬레이터·장애 주입·동시성 4축 실험실 TypeScript DTO 계약'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 비운영 시뮬레이터와 동시성 4축 실험실 전용 타입을 핵심 정산·관리자 계약에서 분리해 경계를 단순화한다.
// [동작] ChaosSnapshot, DispatchResult, Experiment*, ConcurrencyLab* 인터페이스와 리터럴 유니온을 내보낸다.
// [확인] npm --prefix frontend run typecheck 및 src/test/builders.contract.test.ts로 검증한다.
// [한계] /sim/* 응답 타입은 외부 시뮬레이터 스키마를 따르며 백엔드 OpenAPI 계약과 별도 범위다.

export interface ChaosSnapshot {
  erpFailureMode: "NONE" | "HTTP_503" | "HTTP_429" | "TIMEOUT" | "COMMIT_THEN_TIMEOUT";
  remainingFailures: number;
  latencyMs: number;
}

export interface DispatchResult {
  platformCode: string;
  endpoint: string;
  dispatchedCount: number;
  statusCodes: number[];
  responses: string[];
}

export type ExperimentScenarioId = "ALL" | "C1" | "C2" | "C3" | "R1" | "R2" | "R3" | "R4";
export type SingleExperimentScenarioId = Exclude<ExperimentScenarioId, "ALL">;

export interface MetricComparisonView {
  key: string;
  label: string;
  baselineValue: string;
  afterValue: string;
  deltaText: string;
  improved: boolean;
}

export interface ExperimentScenarioReportView {
  id: SingleExperimentScenarioId;
  category: "CONCURRENCY" | "RECONCILIATION";
  title: string;
  problemSummary: string;
  fixSummary: string;
  expectedVerdict: string;
  reproCommand: string;
  metrics: MetricComparisonView[];
}

export interface ArchitecturalLimitView {
  id: string;
  title: string;
  scope: string;
  remainingLimit: string;
  mitigationPrinciple: string;
}

export interface ReproducibleCommandView {
  id: string;
  label: string;
  command: string;
  description: string;
}

export interface ExperimentReportView {
  reportDate: string;
  scenarios: ExperimentScenarioReportView[];
  architecturalLimits: ArchitecturalLimitView[];
  reproducibleCommands: ReproducibleCommandView[];
}

export interface ScenarioExecutionResultView {
  id: SingleExperimentScenarioId;
  category: "CONCURRENCY" | "RECONCILIATION";
  title: string;
  passed: boolean;
  durationMs: number;
  summary: string;
  reproCommand: string;
  measuredMetrics: Record<string, number | string | boolean>;
  assertions: string[];
}

export interface ExperimentExecutionView {
  scenario: ExperimentScenarioId;
  executedAt: string;
  totalDurationMs: number;
  allPassed: boolean;
  results: ScenarioExecutionResultView[];
}

export type ExperimentExecutionEngine = "IN_PROCESS_JVM" | "LOCAL_CLI_COMMAND";

export type ExperimentCliCommandId =
  | "CLI_EXP_REPORT_CHECK"
  | "CLI_EXP_COMPARE"
  | "CLI_EXP_UNIT_TESTS"
  | "CLI_EXP_GRADLE_C1"
  | "CLI_EXP_GRADLE_C2"
  | "CLI_EXP_GRADLE_C3"
  | "CLI_EXP_GRADLE_R1"
  | "CLI_EXP_GRADLE_R2"
  | "CLI_EXP_GRADLE_R3"
  | "CLI_EXP_GRADLE_R4"
  | "CLI_EXP_GRADLE_ALL";

export type ExperimentStreamEventKind =
  | "RUN_STARTED"
  | "SCENARIO_STARTED"
  | "LOG_LINE"
  | "SCENARIO_COMPLETED"
  | "RUN_COMPLETED"
  | "RUN_FAILED";

export interface ExperimentStreamEvent {
  runId: string;
  sequence: number;
  kind: ExperimentStreamEventKind;
  scenarioId: string;
  message: string;
  timestampIso: string;
  passed: boolean;
  durationMs: number;
  measuredMetrics: Record<string, string>;
  assertions: string[];
  reproCommand: string;
}

export interface ExperimentRunRecord {
  seq: number;
  runId: string;
  scenario: string;
  engine: ExperimentExecutionEngine;
  cliCommandId: string;
  allPassed: boolean;
  totalDurationMs: number;
  executedAtIso: string;
  summary: string;
  logLines: string[];
  measuredMetrics: Record<string, string>;
  reproCommand: string;
}

export interface ExperimentRunPage {
  items: ExperimentRunRecord[];
  hasNext: boolean;
  nextCursorSeq: number;
  totalCount: number;
}

export type ConcurrencyLabExperimentId = "EXP1" | "EXP2" | "EXP3" | "ALL";
export type SingleConcurrencyLabExperimentId = Exclude<ConcurrencyLabExperimentId, "ALL">;
export type ConcurrencyLabVariantId = "A" | "B" | "C" | "COMPARE_ALL";
export type SingleConcurrencyLabVariantId = Exclude<ConcurrencyLabVariantId, "COMPARE_ALL">;
export type SimplicityGrade = "HIGH" | "MEDIUM" | "LOW";

export interface FourAxisScoreView {
  consistencyPassed: boolean;
  consistencyViolations: number;
  consistencySummary: string;
  throughputOpsPerSec: number;
  throughputSummary: string;
  latencyP50Ms: number;
  latencyP95Ms: number;
  latencySummary: string;
  simplicityGrade: SimplicityGrade;
  simplicitySummary: string;
}

export interface ConcurrencyLabVariantResultView {
  experimentId: SingleConcurrencyLabExperimentId;
  variant: SingleConcurrencyLabVariantId;
  variantTitle: string;
  controlStrategy: string;
  weightFocus: string;
  durationMs: number;
  axes: FourAxisScoreView;
  rawMetrics: Record<string, string>;
  observations: string[];
}

export interface ConcurrencyLabRunRecordView {
  seq: number;
  runId: string;
  experimentId: ConcurrencyLabExperimentId;
  variant: ConcurrencyLabVariantId;
  executedAt: string;
  totalDurationMs: number;
  results: ConcurrencyLabVariantResultView[];
}

export interface ConcurrencyLabHistoryPageView {
  items: ConcurrencyLabRunRecordView[];
  hasNext: boolean;
  nextCursorSeq: number;
  totalCount: number;
}

export type CacheBenchmarkScenarioId =
  | "STAMPEDE_SINGLE_FLIGHT"
  | "KEY_ONLY_PULL_CYCLE"
  | "OPEN_FINANCIAL_BYPASS";

export type CacheHealthStatus =
  | "LOW_VOLUME"
  | "HEALTHY"
  | "DEGRADED_TTL_EXPIRY"
  | "DEGRADED_CAPACITY_THRASH"
  | "DEGRADED_INVALIDATION_CHURN"
  | "DEGRADED_COLD_OR_HIGH_CARDINALITY";

export interface NamespaceStatsView {
  namespaceKey: string;
  estimatedSize: number;
  hitCount: number;
  missCount: number;
  hitRatePercent: number;
  windowHitRatePercent: number;
  windowRequestCount: number;
  targetHitRatePercent: number;
  evictionCount: number;
  expiredRemovalCount: number;
  sizeEvictionCount: number;
  explicitInvalidationCount: number;
  stampedeCoalescedCount: number;
  baseTtlSeconds: number;
  maxEntries: number;
  immutableSnapshot: boolean;
  healthStatus: CacheHealthStatus;
  recommendedAction: string;
}

export interface InvalidationSignalView {
  schemaVersion: string;
  namespaceKey: string;
  cacheKey: string;
  versionEpoch: number;
  sourceInstanceId: string;
  channel: string;
  payloadBytes: number;
  emittedAt: string;
}

export interface CdnPurgeView {
  cacheTags: string[];
  reason: string;
  adapterMode: string;
  payloadBytes: number;
  emittedAt: string;
}

export interface DatabaseBufferStatsView {
  blocksHit: number;
  blocksRead: number;
  bufferHitRatioPercent: number;
  activeBackends: number;
}

export type CacheRuntimeMode =
  | "SINGLE_TIER_LOCAL_CAFFEINE"
  | "SINGLE_TIER_CENTRAL_VALKEY";

export interface ControlPlaneMetricsView {
  cacheMode: CacheRuntimeMode;
  cacheFallthroughRatioPercent: number;
  cacheFallthroughWindowCount: number;
  cacheableWindowRequestCount: number;
  dbSaturationPercent: number;
  dbMaxConnections: number;
  shedRatePercent: number;
  shedRequestCount: number;
  followerWaitTimeoutMillis: number;
  localHeapWeightBytes: number;
  localHeapMaxWeightBytes: number;
  maxSingleEntryBytes: number;
}

export interface CachingTelemetryView {
  instanceId: string;
  l4bProvider: string;
  l4bEnabled: boolean;
  l4bHealthy: boolean;
  readStatementTimeoutMillis: number;
  bestCaseTargetSummary: string;
  worstCaseWarmCeilingMillis: number;
  totalInvalidationSignals: number;
  totalCdnTagPurges: number;
  openFinancialCoalescedReads: number;
  controlPlane: ControlPlaneMetricsView;
  namespaces: NamespaceStatsView[];
  recentInvalidations: InvalidationSignalView[];
  recentCdnPurges: CdnPurgeView[];
  databaseBufferStats: DatabaseBufferStatsView;
  capturedAt: string;
}

export interface RunCacheBenchmarkRequest {
  scenario: CacheBenchmarkScenarioId;
  concurrency?: number | null;
  tenantId?: string | null;
}

export interface CacheBenchmarkResultView {
  scenario: string;
  concurrency: number;
  totalRequests: number;
  databaseLoaderCalls: number;
  l4aHitCount: number;
  l4bHitCount: number;
  l6DatabaseCount: number;
  bypassOpenFinancialCount: number;
  invalidationPayloadBytes: number;
  bestLatencyMillis: number;
  medianLatencyMillis: number;
  p95LatencyMillis: number;
  worstLatencyMillis: number;
  withinTwoSecondCeiling: boolean;
  verdictSummary: string;
  executedAt: string;
}
