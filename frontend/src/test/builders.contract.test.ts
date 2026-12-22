// ---
// title: frontend/src/test/builders.contract.test.ts
// description: '테스트 픽스처 생성기 출력과 api/types.ts 타입이 OpenAPI 계약 스키마와 필드 단위로 일치하는지 검사하는 계약 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-22'
// ---
// [왜] 생성기는 api/types.ts 타입으로 모든 필드를 채우므로, 그 출력이 계약의 "모든 필드 존재·선언 안 된 필드 없음·형식 일치"를
//   통과하면 프론트엔드 타입과 백엔드 계약이 필드 이름·타입·형식까지 같다는 뜻이 된다(StoreView.businessNumber처럼 이름이 어긋난
//   필드를 여기서 잡는다).
// [동작] 준비: make*() 기본 출력 → 실행: checkSchema(계약 스키마 이름, 값, response 모드) → 단언: 위반 0건. 계약에 있는데 이
//   표에 빠진 스키마는 요청 전용·시뮬레이터 등 이유를 적은 목록에만 둘 수 있다.
// [확인] cd frontend && npx vitest run src/test/builders.contract.test.ts
// [한계] 타입의 리터럴 유니온(예: VoucherView.status)이 계약의 문자열보다 좁은 것은 계약에 enum이 없어 검사하지 못한다.

import { describe, expect, it } from "vitest";
import {
  makeAbStatisticalComparison,
  makeAbVariantMetrics,
  makeAccountSecurityProfile,
  makeAccountingPeriodEvent,
  makeAccountingPeriodStatus,
  makeActiveSession,
  makeAdminStore,
  makeAdminUser,
  makeCapabilities,
  makeCircuitBreaker,
  makeConcurrencyLabHistoryPage,
  makeConcurrencyLabRunRecord,
  makeConcurrencyLabVariantResult,
  makeDaily,
  makeDailyBatchGenerationResult,
  makeEntry,
  makeExperimentExecution,
  makeExperimentReport,
  makeExternalGroundTruthReport,
  makeExternalReconciliationDiff,
  makeIngestUxTelemetryResponse,
  makeLine,
  makeLogoutAllSessionsResponse,
  makeManualAdjustmentResult,
  makeOpsStatus,
  makeOnboardTenantResponse,
  makeOrderDetail,
  makeOrderLedger,
  makeOrderLedgerLine,
  makeOrderSummary,
  makeOrderVoucher,
  makePage,
  makePartialRefundResult,
  makePreview,
  makeProvisionedWebhookSecret,
  makeRecon,
  makeRetentionPurgeSummary,
  makeRotateWebhookSecretResponse,
  makeRouteEngagement,
  makeRule,
  makeRuleSpec,
  makeScenarioExecutionResult,
  makeSecurityAuditAnomaly,
  makeSecurityAuditLog,
  makeSecurityAuditSummary,
  makeSession,
  makeStatutoryRetentionPolicy,
  makeStore,
  makeTenantComplianceExport,
  makeTenantExportCounts,
  makeTenantExportRuleSummary,
  makeTenantOffboardingReceipt,
  makeTenantUsageMeter,
  makeTotpActivation,
  makeTotpSetup,
  makeExperimentRolloutControl,
  makeTrackedElementSummary,
  makeUxAbReport,
  makeVoucher,
  makeWebhookSecretSummary,
} from "./builders";
import { checkSchema, contractSchemaNames } from "./contract";

const SAMPLES: Record<string, unknown> = {
  AuthResponse: makeSession(),
  AccountSecurityProfileView: makeAccountSecurityProfile(),
  ActiveSessionView: makeActiveSession(),
  TotpSetupView: makeTotpSetup(),
  TotpActivationView: makeTotpActivation(),
  LogoutAllSessionsResponse: makeLogoutAllSessionsResponse(),
  CapabilitiesView: makeCapabilities(),
  StoreView: makeStore(),
  DailySettlementView: makeDaily(),
  LedgerLineView: makeLine(),
  LedgerEntryView: makeEntry(),
  KeysetLedgerPage: makePage([makeEntry()], { hasNext: true, nextCursorDate: "2026-12-10", nextCursorId: makeEntry().id }),
  ReconciliationRunView: makeRecon(),
  ExternalGroundTruthReport: makeExternalGroundTruthReport(),
  ExternalReconciliationDiffView: makeExternalReconciliationDiff(),
  AccountingPeriodEventView: makeAccountingPeriodEvent(),
  AccountingPeriodStatusView: makeAccountingPeriodStatus(),
  ManualAdjustmentResultView: makeManualAdjustmentResult(),
  OrderSummaryView: makeOrderSummary(),
  OrderLedgerLineView: makeOrderLedgerLine(),
  OrderLedgerView: makeOrderLedger(),
  OrderVoucherView: makeOrderVoucher(),
  OrderDetailView: makeOrderDetail(),
  PartialRefundResultView: makePartialRefundResult(),
  DailyBatchGenerationResult: makeDailyBatchGenerationResult(),
  AdminStoreView: makeAdminStore(),
  AdminUserView: makeAdminUser(),
  WebhookSecretSummaryView: makeWebhookSecretSummary(),
  RotateWebhookSecretResponse: makeRotateWebhookSecretResponse(),
  OpsStatusView: makeOpsStatus(),
  OnboardTenantResponse: makeOnboardTenantResponse(),
  ProvisionedWebhookSecretView: makeProvisionedWebhookSecret(),
  RetentionPurgeSummary: makeRetentionPurgeSummary(),
  SecurityAuditAnomalyView: makeSecurityAuditAnomaly(),
  SecurityAuditLogView: makeSecurityAuditLog(),
  SecurityAuditSummaryView: makeSecurityAuditSummary(),
  StatutoryRetentionPolicyView: makeStatutoryRetentionPolicy(),
  TenantExportCountsView: makeTenantExportCounts(),
  TenantExportRuleSummaryView: makeTenantExportRuleSummary(),
  TenantComplianceExportView: makeTenantComplianceExport(),
  TenantOffboardingReceiptView: makeTenantOffboardingReceipt(),
  TenantUsageMeterView: makeTenantUsageMeter(),
  VoucherView: makeVoucher(),
  CircuitBreakerStatus: makeCircuitBreaker(),
  SettlementRuleSpec: makeRuleSpec(),
  RuleSnapshot: makeRule(),
  SettlementCalculationResult: makePreview(),
  ExperimentReportView: makeExperimentReport(),
  ExperimentExecutionView: makeExperimentExecution(),
  ScenarioExecutionResultView: makeScenarioExecutionResult(),
  ConcurrencyLabHistoryPageView: makeConcurrencyLabHistoryPage(),
  ConcurrencyLabRunRecordView: makeConcurrencyLabRunRecord(),
  ConcurrencyLabVariantResultView: makeConcurrencyLabVariantResult(),
  IngestUxTelemetryResponse: makeIngestUxTelemetryResponse(),
  AbVariantMetricsView: makeAbVariantMetrics(),
  AbStatisticalComparisonView: makeAbStatisticalComparison(),
  TrackedElementSummaryView: makeTrackedElementSummary(),
  RouteEngagementView: makeRouteEngagement(),
  UxAbReportView: makeUxAbReport(),
  ExperimentRolloutControlView: makeExperimentRolloutControl(),
};

/** 응답 픽스처가 없는 계약 스키마와 그 이유. */
const NOT_A_FRONTEND_RESPONSE: Record<string, string> = {
  AccountCodeMapping: "SettlementRuleSpec 안에서 검사",
  ArchitecturalLimitView: "ExperimentReportView 안에서 검사",
  CouponPolicy: "SettlementRuleSpec 안에서 검사",
  ExperimentScenarioReportView: "ExperimentReportView 안에서 검사",
  MetricComparisonView: "ExperimentReportView 안에서 검사",
  ReproducibleCommandView: "ExperimentReportView 안에서 검사",
  RoyaltyPolicy: "SettlementRuleSpec 안에서 검사",
  RoyaltyTier: "SettlementRuleSpec 안에서 검사",
  LedgerDraft: "SettlementCalculationResult 안에서 검사",
  LedgerLineDraft: "SettlementCalculationResult 안에서 검사",
  ChangePasswordRequest: "요청 전용(자가 비밀번호 변경 요청 본문)",
  CloseAccountingPeriodRequest: "요청 전용(회계 기간 마감 요청 본문)",
  CreateManualAdjustmentRequest: "요청 전용(수동 보정 전표 생성 요청 본문)",
  CreatePartialRefundRequest: "요청 전용(부분 환불 실행 요청 본문)",
  CreateRuleVersionRequest: "요청 전용(Playwright가 화면이 보낸 본문을 검사)",
  CreateStoreRequest: "요청 전용(매장 등록 요청 본문)",
  CreateUserRequest: "요청 전용(사용자 생성 요청 본문)",
  DisableTotpRequest: "요청 전용(TOTP 2차 인증 해제 요청 본문)",
  GenerateDailyBatchRequest: "요청 전용(일별 매장 합산 전표 생성 요청 본문)",
  IngestUxTelemetryRequest: "요청 전용(프론트엔드 UX 텔레메트리 이벤트 배치 전송 본문)",
  UxTelemetryEventInput: "요청 전용(IngestUxTelemetryRequest 안에서 검사)",
  LoginRequest: "요청 전용(Playwright가 화면이 보낸 본문을 검사)",
  OffboardTenantRequest: "요청 전용(테넌트 계약 종료 오프보딩 요청 본문)",
  OnboardTenantRequest: "요청 전용(SUPER_ADMIN 신규 B2B 고객사 온보딩 요청 본문)",
  PreviewSettlementRequest: "요청 전용(Playwright가 화면이 보낸 본문을 검사)",
  RecordAuditInspectionRequest: "요청 전용(접속기록 월간 점검 서명 요청 본문)",
  ReopenAccountingPeriodRequest: "요청 전용(회계 기간 마감 해제 요청 본문)",
  RotateWebhookSecretRequest: "요청 전용(웹훅 비밀키 회전 요청 본문)",
  RunExperimentRequest: "요청 전용(Playwright가 화면이 보낸 본문을 검사)",
  RunConcurrencyLabRequest: "요청 전용(Playwright가 화면이 보낸 본문을 검사)",
  FourAxisScoreView: "ConcurrencyLabVariantResultView 안에서 검사",
  RunReconciliationRequest: "요청 전용(Playwright가 화면이 보낸 본문을 검사)",
  UpdateExperimentRolloutRequest: "요청 전용(OpenFeature A/B 런타임 비율 제어 요청 본문)",
  UpdateStoreRequest: "요청 전용(매장 수정 요청 본문)",
  UpdateUserRequest: "요청 전용(사용자 수정 요청 본문)",
  VerifyExternalReconciliationRequest: "요청 전용(2계층 외부 정본 대사 실행 요청 본문)",
  VerifyTotpRequest: "요청 전용(TOTP 2차 인증 코드 검증 요청 본문)",
  ExternalPlatformOrderItem: "VerifyExternalReconciliationRequest 안에서 검사",
  SettlementOrderInput: "요청 전용(PreviewSettlementRequest 안에서 검사)",
  DispatchOutcome: "e2e 모의 백엔드 재전송 응답으로 검사",
  IngestionOutcome: "웹훅 응답(외부 플랫폼용), 화면은 쓰지 않음",
};

describe("test fixtures follow the OpenAPI contract field by field", () => {
  it.each(Object.entries(SAMPLES))("%s fixture matches the contract schema", (schema, sample) => {
    expect(checkSchema(schema, sample)).toEqual([]);
  });

  it("covers every contract schema or states why it is not a frontend response", () => {
    const uncovered = contractSchemaNames().filter((name) => !(name in SAMPLES) && !(name in NOT_A_FRONTEND_RESPONSE));
    expect(uncovered).toEqual([]);
    const stale = Object.keys(NOT_A_FRONTEND_RESPONSE).filter((name) => !contractSchemaNames().includes(name));
    expect(stale).toEqual([]);
  });
});
