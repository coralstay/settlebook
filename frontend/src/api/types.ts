// ---
// title: frontend/src/api/types.ts
// description: 'Settlebook 백엔드 REST API와 외부 시뮬레이터 응답 계약을 정의하는 TypeScript DTO 타입 모음'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] HTTP 전송·인증 재시도 로직(client.ts)과 순수 계약 타입 정의를 분리해 파일 가독성과 유지보수성을 높인다.
// [동작] 인증 세션, 가맹점, 정산 규칙, 복식부기 원장, 3자 대사, 전표, 회로 차단기, 시뮬레이터 응답 인터페이스를 내보낸다.
// [확인] npm run build(Next.js 프로덕션 빌드 및 TypeScript 엄격 타입 검사)로 검증한다.
// [한계] 백엔드 OpenAPI 스키마에서 자동 생성된 타입이 아니므로 API 변경 시 수동 동기화가 필요하다.

export interface AuthSession {
  accessToken: string;
  tokenType: string;
  expiresAt: string;
  userId: string;
  tenantId: string | null;
  email: string;
  role: "SUPER_ADMIN" | "TENANT_ADMIN" | "FINANCE_VIEWER";
}

export type SettlebookFeatureKey =
  | "dashboard_overview"
  | "ledger_explorer"
  | "rule_studio"
  | "reconciliation_audit"
  | "voucher_dispatch"
  | "chaos_simulator"
  | "dev_beta_analytics";

export type SettlebookExperimentKey = "dashboard_insight_layout";

export interface CapabilitiesView {
  environment: string;
  tenantId: string | null;
  role: string;
  features: Record<string, boolean>;
  releaseFlags: string[];
  revision: string;
  experiments: Record<string, string>;
}

export interface StoreView {
  id: string;
  storeCode: string;
  name: string;
  businessRegistrationNo: string;
  status: string;
}

export interface AccountCodeMapping {
  platformReceivable: string;
  taxableSales: string;
  exemptSales: string;
  vatPayable: string;
  deliveryFeePayable: string;
  platformCommissionExpense: string;
  royaltyExpense: string;
  royaltyPayable: string;
  hqCouponExpense: string;
  storeCouponExpense: string;
}

export interface SettlementRuleSpec {
  businessDayCutoffHour: number;
  platformCommissionBps: Record<string, number>;
  includeDeliveryFeeInCommissionBase: boolean;
  couponPolicy: {
    hqShareBps: number;
    storeShareBps: number;
    platformShareBps: number;
    vatTreatment: "REDUCE_SUPPLY" | "PROMOTION_EXPENSE";
  };
  royaltyPolicy: {
    type: "FLAT_RATE" | "TIERED_PROGRESSIVE" | "FIXED_PER_ORDER";
    flatRateBps: number;
    fixedFeePerOrderKrw: number;
    excludeDeliveryFee: boolean;
    tiers: { upToMonthlySalesKrw: number; rateBps: number }[];
    topTierRateBps: number;
  };
  roundingMode: "HALF_UP" | "FLOOR_KRW" | "CEIL_KRW";
  voucherGrouping: "PER_ORDER" | "DAILY_STORE_BATCH";
  accounts: AccountCodeMapping;
}

export interface RuleSnapshot {
  id: string;
  tenantId: string;
  version: number;
  effectiveFrom: string;
  ruleSpec: SettlementRuleSpec;
}

export interface LedgerLineView {
  lineNo: number;
  entrySide: "DEBIT" | "CREDIT";
  accountCode: string;
  accountName: string;
  amountKrw: number;
  memo: string | null;
}

export interface SettlementCalculationResult {
  businessDate: string;
  ruleVersion: number;
  grossAmountKrw: number;
  deliveryFeeKrw: number;
  platformCouponKrw: number;
  hqCouponKrw: number;
  storeCouponKrw: number;
  taxableSupplyKrw: number;
  vatPayableKrw: number;
  exemptSalesKrw: number;
  platformFeeKrw: number;
  royaltyFeeKrw: number;
  platformReceivableKrw: number;
  netStoreSettlementKrw: number;
  ledgerDraft: {
    businessDate: string;
    entryType: string;
    totalDebitKrw: number;
    totalCreditKrw: number;
    description: string;
    lines: LedgerLineView[];
  };
}

export interface DailySettlementView {
  id: string;
  storeId: string;
  storeCode: string;
  storeName: string;
  businessDate: string;
  platformCode: string;
  orderCount: number;
  cancelledCount: number;
  grossSalesKrw: number;
  platformFeeKrw: number;
  royaltyFeeKrw: number;
  deliveryFeeKrw: number;
  couponHqKrw: number;
  couponStoreKrw: number;
  vatAmountKrw: number;
  netSettlementKrw: number;
}

export interface LedgerEntryView {
  id: string;
  storeId: string;
  businessDate: string;
  ruleVersion: number;
  entryType: string;
  reversedEntryId: string | null;
  totalDebitKrw: number;
  totalCreditKrw: number;
  description: string;
  postedAt: string;
  lines: LedgerLineView[];
}

export interface KeysetLedgerPage {
  items: LedgerEntryView[];
  hasNext: boolean;
  nextCursorDate: string | null;
  nextCursorId: string | null;
}

export interface ReconciliationDetails {
  ledgerPlatformNetTotalKrw?: number;
  platformVsLedgerDiscrepancyKrw?: number;
  ledgerVsErpDiscrepancyKrw?: number;
  ledgerOriginalKrw?: number;
  ledgerAdjustmentKrw?: number;
  ledgerReversalKrw?: number;
  erpSentOriginalKrw?: number;
  erpSentAdjustmentKrw?: number;
  erpSentReversalKrw?: number;
  pendingVoucherCount?: number;
  freshPendingVoucherCount?: number;
  stalePendingVoucherCount?: number;
  failedVoucherCount?: number;
  deadLetterVoucherCount?: number;
  reasonCode?: string;
  alertable?: boolean;
  [key: string]: number | string | boolean | undefined;
}

export interface ReconciliationRunView {
  id: string;
  businessDate: string;
  status: "MATCHED" | "MISMATCHED";
  platformTotalKrw: number;
  ledgerTotalKrw: number;
  erpVoucherTotalKrw: number;
  discrepancyKrw: number;
  details: ReconciliationDetails;
  executedAt: string;
}

export interface ExternalPlatformOrderItem {
  platformCode: string;
  externalOrderId: string;
  netPaymentKrw: number;
}

export interface ExternalGroundTruthReport {
  businessDate: string;
  status: "MATCHED" | "MISMATCHED";
  alertable: boolean;
  reasonCodes: string[];
  internalRun: ReconciliationRunView;
  externalPlatformOrderCount: number;
  internalOrderCount: number;
  externalErpVoucherCount: number;
  internalSentVoucherCount: number;
  missingInSettlebookOrders: string[];
  extraInSettlebookOrders: string[];
  platformAmountDriftOrders: string[];
  missingInExternalErpVouchers: string[];
  orphanInExternalErpVouchers: string[];
  erpAmountDriftVouchers: string[];
}

export interface ExternalReconciliationDiffView {
  id: string;
  businessDate: string;
  status: "MATCHED" | "MISMATCHED";
  alertable: boolean;
  reasonCodes: string[];
  internalRunId: string;
  externalPlatformOrderCount: number;
  internalOrderCount: number;
  externalErpVoucherCount: number;
  internalSentVoucherCount: number;
  missingInSettlebookCount: number;
  extraInSettlebookCount: number;
  platformAmountDriftCount: number;
  missingInErpCount: number;
  orphanInErpCount: number;
  erpAmountDriftCount: number;
  details: Record<string, unknown>;
  executedByEmail: string;
  executedAt: string;
}

export interface AccountingPeriodEventView {
  id: string;
  action: "CLOSED" | "REOPENED";
  closedThroughDate: string | null;
  previousClosedThroughDate: string | null;
  reason: string;
  actorEmail: string;
  approvalMode: "SOLO_SELF_APPROVED" | "DUAL_APPROVED";
  createdAt: string;
}

export interface AccountingPeriodStatusView {
  closedThroughDate: string | null;
  soloApprovalMode: boolean;
  approvalMode: "SOLO_SELF_APPROVED" | "DUAL_APPROVED";
  recentEvents: AccountingPeriodEventView[];
}

export interface ManualAdjustmentResultView {
  ledgerEntryId: string;
  voucherId: string | null;
  storeId: string;
  businessDate: string;
  amountKrw: number;
  approvalMode: "SOLO_SELF_APPROVED" | "DUAL_APPROVED";
  duplicateIgnored: boolean;
  description: string;
  postedAt: string;
}

export interface OrderSummaryView {
  id: string;
  storeId: string;
  storeCode: string;
  storeName: string;
  businessDate: string;
  platformCode: string;
  externalOrderId: string;
  orderStatus: "COMPLETED" | "PARTIALLY_CANCELLED" | "CANCELLED" | "ADJUSTED";
  orderedAt: string;
  grossAmountKrw: number;
  deliveryFeeKrw: number;
  platformCouponKrw: number;
  hqCouponKrw: number;
  storeCouponKrw: number;
  vatExemptKrw: number;
  netPaymentKrw: number;
}

export interface OrderLedgerLineView {
  lineNo: number;
  entrySide: "DEBIT" | "CREDIT";
  accountCode: string;
  accountName: string;
  amountKrw: number;
  memo: string | null;
}

export interface OrderLedgerView {
  id: string;
  businessDate: string;
  ruleVersion: number;
  entryType: "ORIGINAL" | "REVERSAL" | "ADJUSTMENT";
  reversedEntryId: string | null;
  totalDebitKrw: number;
  totalCreditKrw: number;
  description: string;
  postedAt: string;
  lines: OrderLedgerLineView[];
}

export interface OrderVoucherView {
  id: string;
  businessDate: string;
  ledgerEntryId: string;
  idempotencyKey: string;
  erpProvider: string;
  status: "PENDING" | "SENT" | "FAILED" | "DEAD_LETTER";
  externalVoucherNo: string | null;
  attemptCount: number;
  lastError: string | null;
  sentAt: string | null;
  entryType: "ORIGINAL" | "REVERSAL" | "ADJUSTMENT";
  totalAmountKrw: number;
}

export interface OrderDetailView {
  order: OrderSummaryView;
  totalRefundedKrw: number;
  remainingRefundableKrw: number;
  ledgerEntries: OrderLedgerView[];
  vouchers: OrderVoucherView[];
}

export interface PartialRefundResultView {
  orderId: string;
  ledgerEntryId: string;
  voucherId: string | null;
  businessDate: string;
  refundAmountKrw: number;
  remainingRefundableKrw: number;
  orderStatus: "COMPLETED" | "PARTIALLY_CANCELLED" | "CANCELLED" | "ADJUSTED";
  duplicateIgnored: boolean;
  description: string;
  postedAt: string;
}

export interface VoucherView {
  id: string;
  businessDate: string;
  ledgerEntryId: string;
  idempotencyKey: string;
  erpProvider: string;
  status: "PENDING" | "SENT" | "FAILED" | "DEAD_LETTER";
  externalVoucherNo: string | null;
  attemptCount: number;
  lastError: string | null;
  sentAt: string | null;
  entryType: string;
  totalAmountKrw: number;
}

export interface DailyBatchGenerationResult {
  businessDate: string;
  batchesCreated: number;
  entriesConsolidated: number;
  createdVoucherIds: string[];
}

export interface AdminStoreView {
  id: string;
  storeCode: string;
  name: string;
  businessRegistrationNo: string;
  status: "ACTIVE" | "INACTIVE" | "CLOSED";
  createdAt: string;
  updatedAt: string;
}

export interface AdminUserView {
  id: string;
  email: string;
  role: "TENANT_ADMIN" | "FINANCE_VIEWER";
  enabled: boolean;
  failedLoginAttempts: number;
  locked: boolean;
  lockedUntil: string | null;
  totpEnabled: boolean;
  passwordChangedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface AccountSecurityProfileView {
  userId: string;
  tenantId: string | null;
  email: string;
  role: "SUPER_ADMIN" | "TENANT_ADMIN" | "FINANCE_VIEWER";
  totpEnabled: boolean;
  totpVerifiedAt: string | null;
  passwordChangedAt: string | null;
  passwordAgeDays: number | null;
  passwordRotationRecommended: boolean;
  activeSessionCount: number;
}

export interface ActiveSessionView {
  familyId: string;
  issuedAt: string;
  expiresAt: string;
  clientIp: string;
  userAgentSummary: string;
  currentSession: boolean;
}

export interface TotpSetupView {
  secretBase32: string;
  otpauthUri: string;
  issuer: string;
  accountEmail: string;
}

export interface TotpActivationView {
  totpEnabled: boolean;
  verifiedAt: string;
  backupCodesOnce: string[];
}

export interface LogoutAllSessionsResponse {
  revokedSessionCount: number;
}

export interface WebhookSecretSummaryView {
  id: string;
  platformCode: string;
  maskedSecret: string;
  active: boolean;
  createdAt: string;
  rotatedAt: string | null;
}

export interface RotateWebhookSecretResponse {
  id: string;
  platformCode: string;
  maskedSecret: string;
  rawSecretOnce: string;
  active: boolean;
  createdAt: string;
}

export interface OpsStatusView {
  revision: string;
  activeStoreCount: number;
  activeUserCount: number;
  activeWebhookSecretCount: number;
  pendingVoucherCount: number;
  failedVoucherCount: number;
  deadLetterVoucherCount: number;
  pendingOutboxCount: number;
  deadLetterOutboxCount: number;
  accountingClosedThroughDate: string | null;
  checkedAt: string;
}

export interface RetentionPurgeSummary {
  purgedExpiredRefreshTokens: number;
  purgedPublishedOutboxEvents: number;
  missingUpcomingPartitions: string[];
  stepErrors: string[];
  executedAt: string;
}

export interface SecurityAuditLogView {
  id: string;
  actorUserId: string | null;
  actorEmailMasked: string;
  actorRole: string;
  eventCategory: "AUTH" | "ACCESS_CONTROL" | "SECRET_MANAGEMENT" | "DATA_EXPORT" | "ACCOUNTING_CONTROL";
  action: string;
  targetType: string | null;
  targetId: string | null;
  outcome: "SUCCESS" | "FAILURE" | "LOCKED" | "DENIED";
  clientIp: string;
  detail: string | null;
  createdAt: string;
}

export interface SecurityAuditAnomalyView {
  ruleCode: string;
  severity: "CRITICAL" | "HIGH" | "MEDIUM";
  subject: string;
  count: number;
  description: string;
}

export interface SecurityAuditSummaryView {
  from: string;
  to: string;
  totalEvents: number;
  authFailureCount: number;
  accountLockoutCount: number;
  mfaFailureCount: number;
  refreshReuseCount: number;
  dataExportCount: number;
  privilegeChangeCount: number;
  offHoursEventCount: number;
  lastMonthlyInspectionAt: string | null;
  anomalies: SecurityAuditAnomalyView[];
}

export interface TenantOffboardingReceiptView {
  tenantId: string;
  tenantCode: string;
  newTenantStatus: "ARCHIVED";
  offboardedAt: string;
  disabledUserCount: number;
  userPiiAnonymized: boolean;
  revokedSessionCount: number;
  deactivatedWebhookSecretCount: number;
  preservedStatutoryRecords: StatutoryRetentionPolicyView[];
}

export interface TenantExportCountsView {
  storeCount: number;
  userCount: number;
  settlementRuleCount: number;
  normalizedOrderCount: number;
  ledgerEntryCount: number;
  accountingVoucherCount: number;
  reconciliationRunCount: number;
  accountingPeriodCount: number;
  securityAuditLogCount: number;
}

export interface StatutoryRetentionPolicyView {
  dataCategory: string;
  legalBasis: string;
  minimumRetentionYears: number;
  enforcementMechanism: string;
}

export interface TenantExportRuleSummaryView {
  id: string;
  version: number;
  effectiveFrom: string;
  createdBy: string;
  createdAt: string;
}

export interface TenantComplianceExportView {
  schemaVersion: string;
  exportedAt: string;
  dataResidencyRegion: string;
  tenantId: string;
  tenantCode: string;
  tenantName: string;
  tenantStatus: "ACTIVE" | "SUSPENDED" | "ARCHIVED";
  recordCounts: TenantExportCountsView;
  statutoryRetentionPolicies: StatutoryRetentionPolicyView[];
  stores: AdminStoreView[];
  users: AdminUserView[];
  settlementRules: TenantExportRuleSummaryView[];
  recentAuditLogs: SecurityAuditLogView[];
}

export interface CircuitBreakerStatus {
  name: string;
  state: "CLOSED" | "OPEN" | "HALF_OPEN" | "DISABLED" | "FORCED_OPEN" | "METRICS_ONLY";
  failureRate: number;
  failedCalls: number;
  successfulCalls: number;
  notPermittedCalls: number;
}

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
