// ---
// title: frontend/src/test/builders.ts
// description: 'Vitest·Playwright 공용 API 응답 생성기(테스트 러너 의존성 없음)'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-25'
// ---
// [왜] 컴포넌트 테스트(Vitest)와 브라우저 종단간 테스트(Playwright)가 같은 API 응답 모양을 써야 타입 변경 시 둘이 함께
//   깨지는데, 기존 fixtures.ts는 vitest를 가져와 Playwright에서 불러올 수 없었다.
// [동작] make*() 생성기가 api/types.ts 타입의 기본값(식별자는 uuid(), 계약 형식 준수)에 덮어쓸 필드만 합쳐 응답 객체를 돌려준다. 런너 모듈은 가져오지 않는다.
// [확인] src/test/builders.contract.test.ts가 모든 생성기 출력을 계약 스키마로 검사하고, src/**/*.test.tsx(Vitest)와 e2e/**/*.spec.ts(Playwright)가 이 파일을 함께 쓰며 둘 다 통과한다.
// [한계] 서버 응답의 실제 정렬은 백엔드 저장소 테스트가 보장하며, 여기서는 그 순서를 받은 화면 동작만 다룬다.

import type {
  AbStatisticalComparisonView,
  AbVariantMetricsView,
  AccountSecurityProfileView,
  AccountingPeriodEventView,
  AccountingPeriodStatusView,
  AcquisitionChannelRowView,
  AcquisitionFunnelSummaryView,
  ActiveSessionView,
  AdminStoreView,
  AdminUserView,
  AnalyticsTenantScopeView,
  AuthSession,
  CacheBenchmarkResultView,
  CachingTelemetryView,
  CapabilitiesView,
  CdnPurgeView,
  CircuitBreakerStatus,
  ConcurrencyLabHistoryPageView,
  ConcurrencyLabRunRecordView,
  ConcurrencyLabVariantResultView,
  ControlPlaneMetricsView,
  DailyBatchGenerationResult,
  DailySettlementView,
  DatabaseBufferStatsView,
  ExperimentExecutionView,
  ExperimentReportView,
  ExternalGroundTruthReport,
  ExternalReconciliationDiffView,
  IngestUxTelemetryResponse,
  InvalidationSignalView,
  KeysetLedgerPage,
  LedgerEntryView,
  LedgerLineView,
  LogoutAllSessionsResponse,
  ManualAdjustmentResultView,
  NamespaceStatsView,
  OpsStatusView,
  OnboardTenantResponse,
  OrderDetailView,
  OrderLedgerLineView,
  OrderLedgerView,
  OrderSummaryView,
  OrderVoucherView,
  PartialRefundResultView,
  ProvisionedWebhookSecretView,
  PublicTenantPortalView,
  ReconciliationRunView,
  RecordPublicAcquisitionResponse,
  RetentionPurgeSummary,
  RotateWebhookSecretResponse,
  RouteEngagementView,
  RuleSnapshot,
  ScenarioExecutionResultView,
  SecurityAuditAnomalyView,
  SecurityAuditLogView,
  SecurityAuditSummaryView,
  SettlementCalculationResult,
  SettlementRuleSpec,
  StatutoryRetentionPolicyView,
  StoreView,
  TenantAbExperimentView,
  TenantComplianceExportView,
  TenantExperimentReportEntryView,
  TenantExportCountsView,
  TenantExportRuleSummaryView,
  TenantOffboardingReceiptView,
  TenantUiProfileView,
  TenantUsageMeterView,
  TenantUxReportBundleView,
  TotpActivationView,
  TotpSetupView,
  ExperimentRolloutControlView,
  TrackedElementSummaryView,
  UxAbReportView,
  VoucherView,
  WebhookSecretSummaryView,
} from "@/api/types";

/** 계약의 format: uuid를 만족하는 결정적 식별자. 같은 번호는 항상 같은 값이다. */
export function uuid(n: number): string {
  return `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
}

export const TENANT_ID = uuid(1);

export function makeSession(overrides: Partial<AuthSession> = {}): AuthSession {
  return {
    accessToken: "access-token",
    tokenType: "Bearer",
    expiresAt: "2026-12-15T00:15:00Z",
    userId: uuid(901),
    tenantId: TENANT_ID,
    email: "admin@settlebook.dev",
    role: "TENANT_ADMIN",
    ...overrides,
  };
}

export function makeDaily(overrides: Partial<DailySettlementView> = {}): DailySettlementView {
  return {
    id: uuid(101),
    storeId: uuid(201),
    storeCode: "GN-001",
    storeName: "강남점",
    businessDate: "2026-12-14",
    platformCode: "BAEMIN_SIM",
    orderCount: 10,
    cancelledCount: 1,
    grossSalesKrw: 100_000,
    platformFeeKrw: 6_800,
    royaltyFeeKrw: 3_000,
    deliveryFeeKrw: 3_000,
    couponHqKrw: 1_000,
    couponStoreKrw: 500,
    vatAmountKrw: 9_091,
    netSettlementKrw: 80_000,
    ...overrides,
  };
}

export function makeLine(overrides: Partial<LedgerLineView> = {}): LedgerLineView {
  return {
    lineNo: 1,
    entrySide: "DEBIT",
    accountCode: "1081",
    accountName: "플랫폼 미수금",
    amountKrw: 10_000,
    memo: null,
    ...overrides,
  };
}

export function makeEntry(overrides: Partial<LedgerEntryView> = {}): LedgerEntryView {
  return {
    id: uuid(301),
    storeId: uuid(201),
    businessDate: "2026-12-14",
    ruleVersion: 3,
    entryType: "ORIGINAL",
    reversedEntryId: null,
    totalDebitKrw: 10_000,
    totalCreditKrw: 10_000,
    description: "주문 정산 분개",
    postedAt: "2026-12-14T03:00:00Z",
    lines: [
      makeLine({ lineNo: 1, entrySide: "DEBIT", accountCode: "1081" }),
      makeLine({ lineNo: 2, entrySide: "CREDIT", accountCode: "4010" }),
    ],
    ...overrides,
  };
}

export function makePage(items: LedgerEntryView[], overrides: Partial<KeysetLedgerPage> = {}): KeysetLedgerPage {
  return { items, hasNext: false, nextCursorDate: null, nextCursorId: null, ...overrides };
}

export function makeVoucher(overrides: Partial<VoucherView> = {}): VoucherView {
  return {
    id: uuid(401),
    businessDate: "2026-12-14",
    ledgerEntryId: uuid(301),
    idempotencyKey: "idem-1",
    erpProvider: "ERP_SIM",
    status: "SENT",
    externalVoucherNo: "ERP-0001",
    attemptCount: 1,
    lastError: null,
    sentAt: "2026-12-14T03:00:00Z",
    entryType: "ORIGINAL",
    totalAmountKrw: 10_000,
    ...overrides,
  };
}

export function makeRecon(overrides: Partial<ReconciliationRunView> = {}): ReconciliationRunView {
  return {
    id: uuid(501),
    businessDate: "2026-12-14",
    status: "MATCHED",
    platformTotalKrw: 100_000,
    ledgerTotalKrw: 100_000,
    erpVoucherTotalKrw: 100_000,
    discrepancyKrw: 0,
    details: { pendingVoucherCount: 0, failedVoucherCount: 0, deadLetterVoucherCount: 0 },
    executedAt: "2026-12-14T15:00:00Z",
    ...overrides,
  };
}

export function makeCircuitBreaker(overrides: Partial<CircuitBreakerStatus> = {}): CircuitBreakerStatus {
  return {
    name: "erp",
    state: "CLOSED",
    failureRate: 0,
    failedCalls: 0,
    successfulCalls: 5,
    notPermittedCalls: 0,
    ...overrides,
  };
}

export function makeRuleSpec(overrides: Partial<SettlementRuleSpec> = {}): SettlementRuleSpec {
  return {
    businessDayCutoffHour: 5,
    platformCommissionBps: { BAEMIN_SIM: 680, COUPANG_EATS_SIM: 980 },
    includeDeliveryFeeInCommissionBase: false,
    couponPolicy: { hqShareBps: 5000, storeShareBps: 5000, platformShareBps: 0, vatTreatment: "REDUCE_SUPPLY" },
    royaltyPolicy: {
      type: "FLAT_RATE",
      flatRateBps: 300,
      fixedFeePerOrderKrw: 0,
      excludeDeliveryFee: true,
      tiers: [],
      topTierRateBps: 0,
    },
    roundingMode: "HALF_UP",
    voucherGrouping: "PER_ORDER",
    accounts: {
      platformReceivable: "1081",
      taxableSales: "4010",
      exemptSales: "4020",
      vatPayable: "2550",
      deliveryFeePayable: "2510",
      platformCommissionExpense: "8310",
      royaltyExpense: "8320",
      royaltyPayable: "2520",
      hqCouponExpense: "8331",
      storeCouponExpense: "8332",
    },
    ...overrides,
  };
}

export function makeRule(overrides: Partial<RuleSnapshot> = {}): RuleSnapshot {
  return {
    id: uuid(601),
    tenantId: TENANT_ID,
    version: 1,
    effectiveFrom: "2026-12-01T00:00:00Z",
    ruleSpec: makeRuleSpec(),
    ...overrides,
  };
}

export function makeStore(overrides: Partial<StoreView> = {}): StoreView {
  return {
    id: uuid(201),
    storeCode: "CK-GANGNAM",
    name: "강남직영점",
    businessRegistrationNo: "111-11-11111",
    status: "ACTIVE",
    ...overrides,
  };
}

export function makeCapabilities(overrides: Partial<CapabilitiesView> = {}): CapabilitiesView {
  return {
    environment: "prod",
    tenantId: TENANT_ID,
    role: "TENANT_ADMIN",
    features: { dashboard_overview: true, ledger_explorer: true },
    releaseFlags: [],
    revision: "settlebook-api-00008-ab1",
    experiments: { dashboard_insight_layout: "control" },
    ...overrides,
  };
}

export function makePreview(overrides: Partial<SettlementCalculationResult> = {}): SettlementCalculationResult {
  return {
    businessDate: "2026-12-15",
    ruleVersion: 2,
    grossAmountKrw: 32_000,
    deliveryFeeKrw: 3_000,
    platformCouponKrw: 1_000,
    hqCouponKrw: 0,
    storeCouponKrw: 0,
    taxableSupplyKrw: 26_364,
    vatPayableKrw: 2_636,
    exemptSalesKrw: 0,
    platformFeeKrw: 2_176,
    royaltyFeeKrw: 960,
    platformReceivableKrw: 31_000,
    netStoreSettlementKrw: 27_864,
    ledgerDraft: {
      businessDate: "2026-12-15",
      entryType: "ORIGINAL",
      totalDebitKrw: 31_000,
      totalCreditKrw: 31_000,
      description: "미리보기",
      lines: [
        makeLine({ lineNo: 1, entrySide: "DEBIT", accountCode: "1081", accountName: "플랫폼 미수금", amountKrw: 31_000 }),
        makeLine({ lineNo: 2, entrySide: "CREDIT", accountCode: "4010", accountName: "과세 매출", amountKrw: 31_000 }),
      ],
    },
    ...overrides,
  };
}

export function makeExperimentReport(overrides: Partial<ExperimentReportView> = {}): ExperimentReportView {
  return {
    reportDate: "2026-12-17",
    scenarios: [
      {
        id: "C1",
        category: "CONCURRENCY",
        title: "웹훅 중복 폭주(12스레드) + 신규 주문(4스레드) 동시 경합",
        problemSummary: "중복 재전송과 신규 주문 동시 유입 시 행 잠금 경합을 측정합니다.",
        fixSummary: "중복 이벤트를 잠금 획득 전에 선차단하고 누진 요율만 잠금을 획득합니다.",
        expectedVerdict: "오류 0건, 로열티 4,400 KRW 정확 일치",
        reproCommand: "make experiment SCENARIO=C1",
        metrics: [
          { key: "tiered.freshP50Ms", label: "누진제 신규 주문 p50 지연 (ms)", baselineValue: "112", afterValue: "81", deltaText: "-31", improved: true },
        ],
      },
      {
        id: "C2",
        category: "CONCURRENCY",
        title: "단일 전표 8스레드 동시 전송 증폭 및 회로 차단기 오개방",
        problemSummary: "동일 전표 1건에 8스레드가 동시 전송하면 외부 POST가 8배 증폭됩니다.",
        fixSummary: "단일 비행 병합(Single-Flight)으로 8스레드를 1회 실행에 합류시켰습니다.",
        expectedVerdict: "외부 POST 1회, 회로 차단기 CLOSED 유지",
        reproCommand: "make experiment SCENARIO=C2",
        metrics: [
          { key: "erpPostCallsOnSuccess", label: "정상 응답 시 외부 POST 호출 수", baselineValue: "8", afterValue: "1", deltaText: "-7", improved: true },
          { key: "cbState", label: "실행 직후 회로 차단기 상태", baselineValue: "OPEN", afterValue: "CLOSED", deltaText: "OPEN -> CLOSED", improved: true },
        ],
      },
      {
        id: "C3",
        category: "CONCURRENCY",
        title: "활성 트래픽 중 실시간 3자 대사 및 진행 중 오탐 경보",
        problemSummary: "전송 진행 중(PENDING) 전표로 거짓 불일치 경보가 발생합니다.",
        fixSummary: "5분 유예 구간 내 전표를 PIPELINE_IN_FLIGHT(alertable=false)로 분류했습니다.",
        expectedVerdict: "찢어진 읽기 0건, 거짓 경보 0건",
        reproCommand: "make experiment SCENARIO=C3",
        metrics: [
          { key: "falsePositive", label: "진행 중 전표 거짓 경보 건수", baselineValue: "3", afterValue: "0", deltaText: "-3", improved: true },
        ],
      },
      {
        id: "R1",
        category: "RECONCILIATION",
        title: "배달 플랫폼 웹훅 침묵 유실 (정산서 5건 중 1건 미도달)",
        problemSummary: "미도달 웹훅은 1계층 내부 대사에서 MATCHED(0 KRW)로 오판됩니다.",
        fixSummary: "2계층 외부 원천 대사 키 차집합으로 누락 주문을 탐지합니다.",
        expectedVerdict: "누락 주문 1건(MISMATCHED) 탐지",
        reproCommand: "make experiment SCENARIO=R1",
        metrics: [
          { key: "tier2", label: "2계층 외부 원천 대사 탐지 여부", baselineValue: "-", afterValue: "true", deltaText: "- -> true", improved: true },
        ],
      },
      {
        id: "R2",
        category: "RECONCILIATION",
        title: "외부 회계 수동 삭제(1건) + 시점 복구 고아 전표(1건)",
        problemSummary: "외부 수동 삭제 및 고아 전표는 내부 SENT 테이블만으로 탐지되지 않습니다.",
        fixSummary: "외부 GET /erp/v1/vouchers 원천 조회로 양방향 차집합을 비교합니다.",
        expectedVerdict: "외부 누락 1건 + 고아 1건 동시 탐지",
        reproCommand: "make experiment SCENARIO=R2",
        metrics: [
          { key: "missingInErpCount", label: "외부 원장 누락 전표 건수", baselineValue: "-", afterValue: "1", deltaText: "- -> 1", improved: true },
        ],
      },
      {
        id: "R3",
        category: "RECONCILIATION",
        title: "합계 0원 상쇄 불일치 (+22,000 누락 / -22,000 초과)",
        problemSummary: "누락과 초과 금액이 같으면 합계 대사에서 0 KRW로 은폐됩니다.",
        fixSummary: "주문 키 집합 대조로 누락·초과 버킷을 분리 보고합니다.",
        expectedVerdict: "누락 1건 + 초과 1건 동시 탐지",
        reproCommand: "make experiment SCENARIO=R3",
        metrics: [
          { key: "extraOrdersCount", label: "초과 주문 건수", baselineValue: "-", afterValue: "1", deltaText: "- -> 1", improved: true },
        ],
      },
      {
        id: "R4",
        category: "RECONCILIATION",
        title: "외부 커밋 후 504 시간 초과 재시도 (재시도 전 선조회)",
        problemSummary: "외부 저장 후 시간 초과 시 블라인드 재전송이 중복 POST를 유발합니다.",
        fixSummary: "재시도 전 GET 선조회로 기커밋 전표를 중복 POST 없이 회수합니다.",
        expectedVerdict: "GET 선조회 1회, 총 POST 1회",
        reproCommand: "make experiment SCENARIO=R4",
        metrics: [
          { key: "totalErpPostCalls", label: "누적 외부 POST 전송 횟수", baselineValue: "2", afterValue: "1", deltaText: "-1", improved: true },
        ],
      },
    ],
    architecturalLimits: [
      {
        id: "L1",
        title: "단일 자바 가상 머신 프로세스 메모리 경계",
        scope: "Single-Flight",
        remainingLimit: "단일 인스턴스 내부 동시 스레드만 병합하며 수평 확장 인스턴스 간 호출은 메모리로 막지 못합니다.",
        mitigationPrinciple: "데이터베이스 행 잠금과 외부 멱등성 키에 위임합니다.",
      },
    ],
    reproducibleCommands: [
      {
        id: "CMD_ALL",
        label: "전체 7개 실험 재현 실행",
        command: "make experiment",
        description: "전체 7개 시나리오를 PostgreSQL 18에서 재현 실행합니다.",
      },
    ],
    ...overrides,
  };
}

export function makeScenarioExecutionResult(
  overrides: Partial<ScenarioExecutionResultView> = {}
): ScenarioExecutionResultView {
  return {
    id: "C2",
    category: "CONCURRENCY",
    title: "단일 전표 8스레드 동시 전송 증폭 및 회로 차단기 오개방",
    passed: true,
    durationMs: 145,
    summary: "단일 비행 병합이 8스레드 동시 호출을 1회로 병합해 회로 차단기 오개방을 차단했습니다.",
    reproCommand: "make experiment SCENARIO=C2",
    measuredMetrics: {
      concurrentCallers: 8,
      erpPostCallsOnSuccess: 1,
      erpPostCallsOn503: 1,
      circuitBreakerStateAfterSingleVoucher: "CLOSED",
    },
    assertions: ["정상 응답 8스레드 동시 전송 → 외부 POST 1회", "회로 차단기 최종 상태 CLOSED"],
    ...overrides,
  };
}

export function makeExperimentExecution(
  overrides: Partial<ExperimentExecutionView> = {}
): ExperimentExecutionView {
  return {
    scenario: "C2",
    executedAt: "2026-12-17T08:00:00Z",
    totalDurationMs: 145,
    allPassed: true,
    results: [makeScenarioExecutionResult()],
    ...overrides,
  };
}

export function makeConcurrencyLabVariantResult(
  overrides: Partial<ConcurrencyLabVariantResultView> = {}
): ConcurrencyLabVariantResultView {
  return {
    experimentId: "EXP1",
    variant: "C",
    variantTitle: "C안 · 중복 선차단 + stores FOR NO KEY UPDATE (현행)",
    controlStrategy: "ON CONFLICT 선제거 → 누진제만 FOR NO KEY UPDATE (외래 키 비충돌)",
    weightFocus: "일관성 + 처리량 · 지연 균형",
    durationMs: 165,
    axes: {
      consistencyPassed: true,
      consistencyViolations: 0,
      consistencySummary: "오류 0건 · 누진 로열티 3,400원 정확 일치",
      throughputOpsPerSec: 61,
      throughputSummary: "61건/초 · 외래 키 비차단 3/3",
      latencyP50Ms: 55,
      latencyP95Ms: 125,
      latencySummary: "외래 키 삽입 p95 6ms (비충돌) · 중복 p95 9ms",
      simplicityGrade: "LOW",
      simplicitySummary: "중복 선차단 + 규칙 분기 필요 · 누진 직렬화 잔존",
    },
    rawMetrics: {
      expectedRoyaltyKrw: "3400",
      actualRoyaltyKrw: "3400",
      fkPassedWhileLocked: "3/3",
    },
    observations: ["FOR NO KEY UPDATE는 정합성을 지키면서 외래 키 FOR KEY SHARE와 충돌하지 않습니다."],
    ...overrides,
  };
}

export function makeConcurrencyLabRunRecord(
  overrides: Partial<ConcurrencyLabRunRecordView> = {}
): ConcurrencyLabRunRecordView {
  return {
    seq: 3,
    runId: "concurrencylab-exp1-compare_all-3",
    experimentId: "EXP1",
    variant: "COMPARE_ALL",
    executedAt: "2026-12-17T09:00:00Z",
    totalDurationMs: 420,
    results: [
      makeConcurrencyLabVariantResult({
        variant: "A",
        variantTitle: "A안 · 무잠금 (READ COMMITTED)",
        controlStrategy: "명시적 행 잠금 없음",
        weightFocus: "단순성 · 처리량 우선",
        durationMs: 45,
        axes: {
          consistencyPassed: false,
          consistencyViolations: 1,
          consistencySummary: "쓰기 스큐 발생: 1,600원 vs 기대 3,400원 (오차 -1,800원)",
          throughputOpsPerSec: 155,
          throughputSummary: "155건/초 (무잠금 병렬)",
          latencyP50Ms: 18,
          latencyP95Ms: 35,
          latencySummary: "주문 p95 35ms · 외래 키 p95 8ms",
          simplicityGrade: "HIGH",
          simplicitySummary: "행 잠금 0개 · 정산 일관성 실격",
        },
        rawMetrics: { expectedRoyaltyKrw: "3400", actualRoyaltyKrw: "1600", writeSkewDiffKrw: "-1800" },
        observations: ["무잠금 시 동시 주문이 모두 2% 구간으로 계산되어 쓰기 스큐가 발생합니다."],
      }),
      makeConcurrencyLabVariantResult({
        variant: "B",
        variantTitle: "B안 · stores FOR UPDATE (중복 선차단 없음)",
        controlStrategy: "SELECT ... FROM stores FOR UPDATE",
        weightFocus: "일관성 · 단순성 우선",
        durationMs: 240,
        axes: {
          consistencyPassed: true,
          consistencyViolations: 0,
          consistencySummary: "오류 0건 · 누진 로열티 3,400원 정확 일치",
          throughputOpsPerSec: 42,
          throughputSummary: "42건/초 · 외래 키 비차단 0/3",
          latencyP50Ms: 120,
          latencyP95Ms: 210,
          latencySummary: "외래 키 삽입 p95 145ms (FOR KEY SHARE 충돌)",
          simplicityGrade: "MEDIUM",
          simplicitySummary: "단일 FOR UPDATE 경로 · 외래 키·중복 대기 대가",
        },
        rawMetrics: { expectedRoyaltyKrw: "3400", actualRoyaltyKrw: "3400", fkPassedWhileLocked: "0/3" },
        observations: ["FOR UPDATE는 정합성을 지키지만 자식 외래 키 FOR KEY SHARE까지 차단합니다."],
      }),
      makeConcurrencyLabVariantResult(),
    ],
    ...overrides,
  };
}

export function makeConcurrencyLabHistoryPage(
  overrides: Partial<ConcurrencyLabHistoryPageView> = {}
): ConcurrencyLabHistoryPageView {
  return {
    items: [makeConcurrencyLabRunRecord()],
    hasNext: false,
    nextCursorSeq: 0,
    totalCount: 1,
    ...overrides,
  };
}

export function makeAccountingPeriodEvent(
  overrides: Partial<AccountingPeriodEventView> = {}
): AccountingPeriodEventView {
  return {
    id: uuid(701),
    action: "CLOSED",
    closedThroughDate: "2026-12-14",
    previousClosedThroughDate: null,
    reason: "월말 마감 확정",
    actorEmail: "admin@settlebook.dev",
    approvalMode: "SOLO_SELF_APPROVED",
    createdAt: "2026-12-15T00:00:00Z",
    ...overrides,
  };
}

export function makeAccountingPeriodStatus(
  overrides: Partial<AccountingPeriodStatusView> = {}
): AccountingPeriodStatusView {
  return {
    closedThroughDate: "2026-12-14",
    soloApprovalMode: true,
    approvalMode: "SOLO_SELF_APPROVED",
    recentEvents: [makeAccountingPeriodEvent()],
    ...overrides,
  };
}

export function makeManualAdjustmentResult(
  overrides: Partial<ManualAdjustmentResultView> = {}
): ManualAdjustmentResultView {
  return {
    ledgerEntryId: uuid(711),
    voucherId: uuid(712),
    storeId: uuid(201),
    businessDate: "2026-12-15",
    amountKrw: 12_000,
    approvalMode: "SOLO_SELF_APPROVED",
    duplicateIgnored: false,
    description: "[ADJUSTMENT|SOLO_SELF_APPROVED|admin@settlebook.dev] 프로모션 차액 보정",
    postedAt: "2026-12-15T03:00:00Z",
    ...overrides,
  };
}

export function makeExternalGroundTruthReport(
  overrides: Partial<ExternalGroundTruthReport> = {}
): ExternalGroundTruthReport {
  return {
    businessDate: "2026-12-14",
    status: "MATCHED",
    alertable: false,
    reasonCodes: ["MATCHED"],
    internalRun: makeRecon(),
    externalPlatformOrderCount: 1,
    internalOrderCount: 1,
    externalErpVoucherCount: 1,
    internalSentVoucherCount: 1,
    missingInSettlebookOrders: [],
    extraInSettlebookOrders: [],
    platformAmountDriftOrders: [],
    missingInExternalErpVouchers: [],
    orphanInExternalErpVouchers: [],
    erpAmountDriftVouchers: [],
    ...overrides,
  };
}

export function makeExternalReconciliationDiff(
  overrides: Partial<ExternalReconciliationDiffView> = {}
): ExternalReconciliationDiffView {
  return {
    id: uuid(721),
    businessDate: "2026-12-14",
    status: "MATCHED",
    alertable: false,
    reasonCodes: ["MATCHED"],
    internalRunId: uuid(501),
    externalPlatformOrderCount: 1,
    internalOrderCount: 1,
    externalErpVoucherCount: 1,
    internalSentVoucherCount: 1,
    missingInSettlebookCount: 0,
    extraInSettlebookCount: 0,
    platformAmountDriftCount: 0,
    missingInErpCount: 0,
    orphanInErpCount: 0,
    erpAmountDriftCount: 0,
    details: { truncated: false },
    executedByEmail: "admin@settlebook.dev",
    executedAt: "2026-12-14T15:05:00Z",
    ...overrides,
  };
}

export function makeOrderSummary(overrides: Partial<OrderSummaryView> = {}): OrderSummaryView {
  return {
    id: uuid(801),
    storeId: uuid(201),
    storeCode: "CK-GANGNAM",
    storeName: "강남직영점",
    businessDate: "2026-12-14",
    platformCode: "BAEMIN_SIM",
    externalOrderId: "BM-ORD-1001",
    orderStatus: "COMPLETED",
    orderedAt: "2026-12-14T03:00:00Z",
    grossAmountKrw: 30_000,
    deliveryFeeKrw: 3_000,
    platformCouponKrw: 0,
    hqCouponKrw: 0,
    storeCouponKrw: 0,
    vatExemptKrw: 0,
    netPaymentKrw: 33_000,
    ...overrides,
  };
}

export function makeOrderLedgerLine(overrides: Partial<OrderLedgerLineView> = {}): OrderLedgerLineView {
  return {
    lineNo: 1,
    entrySide: "DEBIT",
    accountCode: "1080",
    accountName: "외상매출금(플랫폼)",
    amountKrw: 33_000,
    memo: null,
    ...overrides,
  };
}

export function makeOrderLedger(overrides: Partial<OrderLedgerView> = {}): OrderLedgerView {
  return {
    id: uuid(811),
    businessDate: "2026-12-14",
    ruleVersion: 2,
    entryType: "ORIGINAL",
    reversedEntryId: null,
    totalDebitKrw: 33_000,
    totalCreditKrw: 33_000,
    description: "배달 주문 정산 분개",
    postedAt: "2026-12-14T03:01:00Z",
    lines: [
      makeOrderLedgerLine({ lineNo: 1, entrySide: "DEBIT", accountCode: "1080" }),
      makeOrderLedgerLine({ lineNo: 2, entrySide: "CREDIT", accountCode: "4010", accountName: "과세매출" }),
    ],
    ...overrides,
  };
}

export function makeOrderVoucher(overrides: Partial<OrderVoucherView> = {}): OrderVoucherView {
  return {
    id: uuid(821),
    businessDate: "2026-12-14",
    ledgerEntryId: uuid(811),
    idempotencyKey: "VCH:ORIG:BAEMIN_SIM:BM-ORD-1001",
    erpProvider: "ERP_SIM",
    status: "SENT",
    externalVoucherNo: "ERP-0801",
    attemptCount: 1,
    lastError: null,
    sentAt: "2026-12-14T03:01:05Z",
    entryType: "ORIGINAL",
    totalAmountKrw: 33_000,
    ...overrides,
  };
}

export function makeOrderDetail(overrides: Partial<OrderDetailView> = {}): OrderDetailView {
  return {
    order: makeOrderSummary(),
    totalRefundedKrw: 0,
    remainingRefundableKrw: 33_000,
    ledgerEntries: [makeOrderLedger()],
    vouchers: [makeOrderVoucher()],
    ...overrides,
  };
}

export function makePartialRefundResult(overrides: Partial<PartialRefundResultView> = {}): PartialRefundResultView {
  return {
    orderId: uuid(801),
    ledgerEntryId: uuid(831),
    voucherId: uuid(832),
    businessDate: "2026-12-15",
    refundAmountKrw: 11_000,
    remainingRefundableKrw: 22_000,
    orderStatus: "PARTIALLY_CANCELLED",
    duplicateIgnored: false,
    description: "[PARTIAL_REFUND|BM-ORD-1001|admin@settlebook.dev] 사이드 품절 환불",
    postedAt: "2026-12-15T04:00:00Z",
    ...overrides,
  };
}

export function makeDailyBatchGenerationResult(
  overrides: Partial<DailyBatchGenerationResult> = {}
): DailyBatchGenerationResult {
  return {
    businessDate: "2026-12-14",
    batchesCreated: 1,
    entriesConsolidated: 2,
    createdVoucherIds: [uuid(901)],
    ...overrides,
  };
}

export function makeAdminStore(overrides: Partial<AdminStoreView> = {}): AdminStoreView {
  return {
    id: uuid(201),
    storeCode: "CK-GANGNAM",
    name: "강남직영점",
    businessRegistrationNo: "111-11-11111",
    status: "ACTIVE",
    createdAt: "2026-12-01T00:00:00Z",
    updatedAt: "2026-12-01T00:00:00Z",
    ...overrides,
  };
}

export function makeAdminUser(overrides: Partial<AdminUserView> = {}): AdminUserView {
  return {
    id: uuid(901),
    email: "admin@settlebook.dev",
    role: "TENANT_ADMIN",
    enabled: true,
    failedLoginAttempts: 0,
    locked: false,
    lockedUntil: null,
    totpEnabled: false,
    passwordChangedAt: "2026-12-01T00:00:00Z",
    createdAt: "2026-12-01T00:00:00Z",
    updatedAt: "2026-12-01T00:00:00Z",
    ...overrides,
  };
}

export function makeAccountSecurityProfile(
  overrides: Partial<AccountSecurityProfileView> = {}
): AccountSecurityProfileView {
  return {
    userId: uuid(901),
    tenantId: uuid(101),
    email: "admin@settlebook.dev",
    role: "TENANT_ADMIN",
    totpEnabled: false,
    totpVerifiedAt: null,
    passwordChangedAt: "2026-12-01T00:00:00Z",
    passwordAgeDays: 20,
    passwordRotationRecommended: false,
    activeSessionCount: 1,
    ...overrides,
  };
}

export function makeActiveSession(overrides: Partial<ActiveSessionView> = {}): ActiveSessionView {
  return {
    familyId: uuid(921),
    issuedAt: "2026-12-21T08:00:00Z",
    expiresAt: "2027-01-04T08:00:00Z",
    clientIp: "127.0.0.1",
    userAgentSummary: "Mozilla/5.0",
    currentSession: true,
    ...overrides,
  };
}

export function makeTotpSetup(overrides: Partial<TotpSetupView> = {}): TotpSetupView {
  return {
    secretBase32: "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP",
    otpauthUri: "otpauth://totp/Settlebook%3Aadmin%40settlebook.dev?secret=JBSWY3DPEHPK3PXP&issuer=Settlebook&algorithm=SHA1&digits=6&period=30",
    issuer: "Settlebook",
    accountEmail: "admin@settlebook.dev",
    ...overrides,
  };
}

export function makeTotpActivation(overrides: Partial<TotpActivationView> = {}): TotpActivationView {
  return {
    totpEnabled: true,
    verifiedAt: "2026-12-21T09:00:00Z",
    backupCodesOnce: ["ABCD-EFGH", "IJKL-MNOP"],
    ...overrides,
  };
}

export function makeLogoutAllSessionsResponse(
  overrides: Partial<LogoutAllSessionsResponse> = {}
): LogoutAllSessionsResponse {
  return {
    revokedSessionCount: 2,
    ...overrides,
  };
}

export function makeWebhookSecretSummary(
  overrides: Partial<WebhookSecretSummaryView> = {}
): WebhookSecretSummaryView {
  return {
    id: uuid(951),
    platformCode: "BAEMIN_SIM",
    maskedSecret: "dev-****cret",
    active: true,
    createdAt: "2026-12-01T00:00:00Z",
    rotatedAt: null,
    ...overrides,
  };
}

export function makeRotateWebhookSecretResponse(
  overrides: Partial<RotateWebhookSecretResponse> = {}
): RotateWebhookSecretResponse {
  return {
    id: uuid(959),
    platformCode: "BAEMIN_SIM",
    maskedSecret: "abcd****ef01",
    rawSecretOnce: "abcd00000000000000000000000000000000000000000000000000000000ef01",
    active: true,
    createdAt: "2026-12-20T09:00:00Z",
    ...overrides,
  };
}

export function makeOpsStatus(overrides: Partial<OpsStatusView> = {}): OpsStatusView {
  return {
    revision: "settlebook-api-00012-abc",
    activeStoreCount: 2,
    activeUserCount: 2,
    activeWebhookSecretCount: 3,
    pendingVoucherCount: 0,
    failedVoucherCount: 0,
    deadLetterVoucherCount: 0,
    pendingOutboxCount: 0,
    deadLetterOutboxCount: 0,
    accountingClosedThroughDate: "2026-12-14",
    checkedAt: "2026-12-20T09:00:00Z",
    ...overrides,
  };
}

export function makeRetentionPurgeSummary(
  overrides: Partial<RetentionPurgeSummary> = {}
): RetentionPurgeSummary {
  return {
    purgedExpiredRefreshTokens: 3,
    purgedPublishedOutboxEvents: 12,
    purgedUxTelemetryEvents: 18,
    missingUpcomingPartitions: [],
    stepErrors: [],
    executedAt: "2026-12-20T09:01:00Z",
    ...overrides,
  };
}

export function makeSecurityAuditLog(
  overrides: Partial<SecurityAuditLogView> = {}
): SecurityAuditLogView {
  return {
    id: uuid(961),
    actorUserId: uuid(901),
    actorEmailMasked: "a***@settlebook.dev",
    actorRole: "TENANT_ADMIN",
    eventCategory: "ACCESS_CONTROL",
    action: "USER_CREATED",
    targetType: "USER",
    targetId: uuid(902),
    outcome: "SUCCESS",
    clientIp: "127.0.0.1",
    detail: "role=FINANCE_VIEWER",
    createdAt: "2026-12-21T09:00:00Z",
    ...overrides,
  };
}

export function makeTenantExportCounts(
  overrides: Partial<TenantExportCountsView> = {}
): TenantExportCountsView {
  return {
    storeCount: 2,
    userCount: 2,
    settlementRuleCount: 1,
    normalizedOrderCount: 10,
    ledgerEntryCount: 10,
    accountingVoucherCount: 10,
    reconciliationRunCount: 1,
    accountingPeriodCount: 1,
    securityAuditLogCount: 5,
    ...overrides,
  };
}

export function makeStatutoryRetentionPolicy(
  overrides: Partial<StatutoryRetentionPolicyView> = {}
): StatutoryRetentionPolicyView {
  return {
    dataCategory: "COMMERCIAL_ACCOUNTING_BOOKS",
    legalBasis: "상법 제33조 (상업장부 및 영업 중요서류 10년 보존)",
    minimumRetentionYears: 10,
    enforcementMechanism: "PostgreSQL V5/V8 immutable trigger + REVOKE UPDATE/DELETE",
    ...overrides,
  };
}

export function makeTenantExportRuleSummary(
  overrides: Partial<TenantExportRuleSummaryView> = {}
): TenantExportRuleSummaryView {
  return {
    id: uuid(971),
    version: 1,
    effectiveFrom: "2026-01-01T00:00:00Z",
    createdBy: "admin@settlebook.dev",
    createdAt: "2026-01-01T00:00:00Z",
    ...overrides,
  };
}

export function makeTenantComplianceExport(
  overrides: Partial<TenantComplianceExportView> = {}
): TenantComplianceExportView {
  return {
    schemaVersion: "1.0",
    exportedAt: "2026-12-21T09:10:00Z",
    dataResidencyRegion: "asia-northeast3",
    tenantId: uuid(101),
    tenantCode: "CHICKEN_KING",
    tenantName: "치킨킹 프랜차이즈 본사",
    tenantStatus: "ACTIVE",
    recordCounts: makeTenantExportCounts(),
    statutoryRetentionPolicies: [makeStatutoryRetentionPolicy()],
    stores: [makeAdminStore()],
    users: [makeAdminUser()],
    settlementRules: [makeTenantExportRuleSummary()],
    recentAuditLogs: [makeSecurityAuditLog()],
    ...overrides,
  };
}

export function makeSecurityAuditAnomaly(
  overrides: Partial<SecurityAuditAnomalyView> = {}
): SecurityAuditAnomalyView {
  return {
    ruleCode: "ACCOUNT_LOCKOUT_TRIGGERED",
    severity: "HIGH",
    subject: "ALL",
    count: 1,
    description: "One or more accounts reached consecutive authentication failure lockout threshold.",
    ...overrides,
  };
}

export function makeSecurityAuditSummary(
  overrides: Partial<SecurityAuditSummaryView> = {}
): SecurityAuditSummaryView {
  return {
    from: "2026-11-21",
    to: "2026-12-21",
    totalEvents: 12,
    authFailureCount: 2,
    accountLockoutCount: 1,
    mfaFailureCount: 0,
    refreshReuseCount: 0,
    dataExportCount: 2,
    privilegeChangeCount: 3,
    offHoursEventCount: 0,
    lastMonthlyInspectionAt: "2026-12-21T09:00:00Z",
    anomalies: [makeSecurityAuditAnomaly()],
    ...overrides,
  };
}

export function makeTenantOffboardingReceipt(
  overrides: Partial<TenantOffboardingReceiptView> = {}
): TenantOffboardingReceiptView {
  return {
    tenantId: uuid(101),
    tenantCode: "CHICKEN_KING",
    newTenantStatus: "ARCHIVED",
    offboardedAt: "2026-12-21T09:30:00Z",
    disabledUserCount: 2,
    userPiiAnonymized: true,
    revokedSessionCount: 1,
    deactivatedWebhookSecretCount: 3,
    preservedStatutoryRecords: [makeStatutoryRetentionPolicy()],
    ...overrides,
  };
}

export function makeProvisionedWebhookSecret(
  overrides: Partial<ProvisionedWebhookSecretView> = {}
): ProvisionedWebhookSecretView {
  return {
    platformCode: "BAEMIN_SIM",
    maskedSecret: "abcd****ef01",
    rawSecretOnce: "abcd00000000000000000000000000000000000000000000000000000000ef01",
    ...overrides,
  };
}

export function makeOnboardTenantResponse(
  overrides: Partial<OnboardTenantResponse> = {}
): OnboardTenantResponse {
  return {
    tenantId: uuid(109),
    tenantCode: "NEW_BRAND",
    tenantName: "신규 브랜드 본사",
    tenantStatus: "ACTIVE",
    adminUserId: uuid(909),
    adminEmail: "owner@newbrand.co.kr",
    initialStoreId: uuid(209),
    initialRuleVersion: 1,
    dataResidencyRegion: "asia-northeast3",
    webhookSecretsOnce: [
      makeProvisionedWebhookSecret({ platformCode: "BAEMIN_SIM" }),
      makeProvisionedWebhookSecret({ platformCode: "COUPANG_EATS_SIM" }),
      makeProvisionedWebhookSecret({ platformCode: "YOGIYO_SIM" }),
    ],
    onboardedAt: "2026-12-22T01:00:00Z",
    ...overrides,
  };
}

export function makeTenantUsageMeter(
  overrides: Partial<TenantUsageMeterView> = {}
): TenantUsageMeterView {
  return {
    tenantId: uuid(101),
    tenantCode: "CHICKEN_KING",
    billingMonth: "2026-12",
    periodStart: "2026-12-01",
    periodEnd: "2026-12-31",
    dataResidencyRegion: "asia-northeast3",
    activeStoreCount: 2,
    activeUserCount: 2,
    monthlyOrderCount: 142,
    monthlyPartialRefundCount: 3,
    monthlyLedgerEntryCount: 145,
    monthlySentVoucherCount: 144,
    monthlyPendingOrFailedVoucherCount: 1,
    monthlyDeadLetterVoucherCount: 0,
    monthlyDailySettlementRowCount: 38,
    monthlySecurityAuditLogCount: 64,
    monthlyGrossSalesKrw: 4_560_000,
    measuredAt: "2026-12-22T01:00:00Z",
    ...overrides,
  };
}

export function makeIngestUxTelemetryResponse(
  overrides: Partial<IngestUxTelemetryResponse> = {}
): IngestUxTelemetryResponse {
  return {
    acceptedCount: 3,
    assignedExperimentKey: "dashboard_insight_layout",
    assignedVariant: "treatment",
    ...overrides,
  };
}

export function makeAbVariantMetrics(
  overrides: Partial<AbVariantMetricsView> = {}
): AbVariantMetricsView {
  return {
    variant: "control",
    uniqueSessions: 40,
    assignedExposures: 40,
    viewedExposures: 36,
    pageViews: 96,
    uiClicks: 62,
    ctaConversions: 8,
    convertedSessions: 8,
    conversionRatePct: 20.0,
    scrollDepth25RatePct: 92.5,
    scrollDepth50RatePct: 77.5,
    scrollDepth75RatePct: 55.0,
    scrollDepth100RatePct: 30.0,
    rageClicks: 1,
    rageClickRatePct: 1.59,
    p95LcpMs: 920,
    p95InpMs: 72,
    p95ClsMilli: 24,
    ...overrides,
  };
}

export function makeAbStatisticalComparison(
  overrides: Partial<AbStatisticalComparisonView> = {}
): AbStatisticalComparisonView {
  return {
    controlVariant: "control",
    treatmentVariant: "treatment",
    controlRatePct: 20.0,
    treatmentRatePct: 52.5,
    absoluteLiftPct: 32.5,
    relativeLiftPct: 162.5,
    zScore: 3.0218,
    pValue: 0.0025,
    confidenceInterval95LowPct: 12.71,
    confidenceInterval95HighPct: 52.29,
    statisticallySignificant: true,
    minSessionsPerVariant: 20,
    expectedTreatmentRolloutPct: 50,
    sampleRatioChiSquare: 0.0,
    sampleRatioPValue: 1.0,
    sampleRatioMismatchDetected: false,
    verdict: "TREATMENT_WINS",
    ...overrides,
  };
}

export function makeTrackedElementSummary(
  overrides: Partial<TrackedElementSummaryView> = {}
): TrackedElementSummaryView {
  return {
    trackId: "ab-treatment-recon-cta",
    trackSection: "ab-insight-banner",
    clicks: 28,
    rageClicks: 0,
    conversions: 21,
    ...overrides,
  };
}

export function makeRouteEngagement(
  overrides: Partial<RouteEngagementView> = {}
): RouteEngagementView {
  return {
    routePath: "/",
    pageViews: 184,
    uniqueSessions: 80,
    scroll75RatePct: 68.75,
    clicks: 142,
    rageClicks: 1,
    ...overrides,
  };
}

export function makeUxAbReport(overrides: Partial<UxAbReportView> = {}): UxAbReportView {
  return {
    experimentKey: "dashboard_insight_layout",
    windowDays: 14,
    totalEvents: 412,
    totalSessions: 80,
    generatedAt: "2026-12-22T03:00:00Z",
    variants: [
      makeAbVariantMetrics({ variant: "control" }),
      makeAbVariantMetrics({
        variant: "treatment",
        uniqueSessions: 40,
        pageViews: 108,
        uiClicks: 80,
        ctaConversions: 21,
        convertedSessions: 21,
        conversionRatePct: 52.5,
        scrollDepth75RatePct: 82.5,
        rageClicks: 0,
        rageClickRatePct: 0.0,
        p95LcpMs: 860,
        p95InpMs: 64,
        p95ClsMilli: 18,
      }),
    ],
    comparison: makeAbStatisticalComparison(),
    topElements: [makeTrackedElementSummary()],
    routeBreakdown: [makeRouteEngagement()],
    ...overrides,
  };
}

export function makeExperimentRolloutControl(
  overrides: Partial<ExperimentRolloutControlView> = {}
): ExperimentRolloutControlView {
  return {
    experimentKey: "dashboard_insight_layout",
    rolloutPercentage: 50,
    status: "RUNNING",
    source: "DEFAULT_CONFIG",
    reason: "기본 OpenFeature 설정 비율 적용 중",
    updatedBy: "system-config",
    updatedAt: "2026-12-22T03:00:00Z",
    version: 0,
    ...overrides,
  };
}

export function makeTenantAbExperiment(
  overrides: Partial<TenantAbExperimentView> = {}
): TenantAbExperimentView {
  return {
    id: uuid(981),
    tenantId: uuid(101),
    experimentKey: "dashboard_insight_layout",
    name: "대시보드 정산 인사이트 레이아웃 기본 실험",
    hypothesis: "대시보드 정산 인사이트 배너·빠른 작업 카드 노출에 따른 전환율 비교",
    targetRoute: "/",
    primaryConversionTrackId: "ab-treatment-recon-cta",
    controlVariant: "control",
    treatmentVariant: "treatment",
    rolloutPercentage: 50,
    status: "RUNNING",
    source: "BUILTIN_CATALOG",
    expiresAt: "2027-06-30",
    controlPayload: {},
    treatmentPayload: {},
    createdBy: "system-config",
    updatedBy: "system-config",
    createdAt: "2026-12-22T03:00:00Z",
    updatedAt: "2026-12-22T03:00:00Z",
    version: 0,
    ...overrides,
  };
}

export function makeAnalyticsTenantScope(
  overrides: Partial<AnalyticsTenantScopeView> = {}
): AnalyticsTenantScopeView {
  return {
    tenantId: uuid(101),
    tenantCode: "CHICKEN_KING",
    tenantName: "치킨킹 프랜차이즈 본사",
    status: "ACTIVE",
    ...overrides,
  };
}

export function makeTenantExperimentReportEntry(
  overrides: Partial<TenantExperimentReportEntryView> = {}
): TenantExperimentReportEntryView {
  return {
    experiment: makeTenantAbExperiment(),
    control: makeExperimentRolloutControl(),
    report: makeUxAbReport(),
    ...overrides,
  };
}

export function makeTenantUxReportBundle(
  overrides: Partial<TenantUxReportBundleView> = {}
): TenantUxReportBundleView {
  return {
    tenantId: uuid(101),
    tenantCode: "CHICKEN_KING",
    tenantName: "치킨킹 프랜차이즈 본사",
    windowDays: 14,
    generatedAt: "2026-12-22T03:00:00Z",
    experiments: [makeTenantExperimentReportEntry()],
    ...overrides,
  };
}

export function makePublicTenantPortal(
  overrides: Partial<PublicTenantPortalView> = {}
): PublicTenantPortalView {
  return {
    tenantCode: "CHICKEN_KING",
    tenantName: "치킨킹 프랜차이즈 본사",
    brandAccentToken: "indigo",
    landingHeadline: "치킨킹 프랜차이즈 본사 정산 · 운영 포털",
    landingSubheadline:
      "실시간 배달 정산, 복식부기 원장, 3자 대사 및 UX 실험 콘솔로 안전하게 진입합니다.",
    active: true,
    ...overrides,
  };
}

export function makeRecordPublicAcquisitionResponse(
  overrides: Partial<RecordPublicAcquisitionResponse> = {}
): RecordPublicAcquisitionResponse {
  return {
    accepted: true,
    anonymousVisitorId: "vis-sample-0001",
    normalizedSource: "blog",
    normalizedMedium: "organic",
    ...overrides,
  };
}

export function makeAcquisitionChannelRow(
  overrides: Partial<AcquisitionChannelRowView> = {}
): AcquisitionChannelRowView {
  return {
    utmSource: "blog",
    utmMedium: "organic",
    utmCampaign: "launch_2026",
    referrerHost: "velog.io",
    uniqueVisitors: 24,
    totalTouches: 31,
    convertedUsers: 9,
    loginConversionRatePct: 37.5,
    ...overrides,
  };
}

export function makeAcquisitionFunnelSummary(
  overrides: Partial<AcquisitionFunnelSummaryView> = {}
): AcquisitionFunnelSummaryView {
  return {
    windowDays: 14,
    totalTouches: 31,
    uniqueVisitors: 24,
    stitchedUsers: 9,
    overallLoginConversionRatePct: 37.5,
    generatedAt: "2026-12-22T06:00:00Z",
    channels: [makeAcquisitionChannelRow()],
    ...overrides,
  };
}

export function makeTenantUiProfile(
  overrides: Partial<TenantUiProfileView> = {}
): TenantUiProfileView {
  return {
    tenantId: uuid(101),
    tenantCode: "CHICKEN_KING",
    displayName: "치킨킹 프랜차이즈 본사",
    brandAccentToken: "indigo",
    landingHeadline: "치킨킹 프랜차이즈 본사 정산 · 운영 포털",
    landingSubheadline: "실시간 배달 정산, 복식부기 원장, 3자 대사 및 UX 실험 콘솔로 안전하게 진입합니다.",
    defaultHomeRoute: "/",
    featureEntitlements: {
      dashboard_overview: true,
      ledger_explorer: true,
      rule_studio: true,
      reconciliation_audit: true,
      voucher_dispatch: true,
      chaos_simulator: true,
      dev_beta_analytics: false,
    },
    source: "DEFAULT_PROFILE",
    updatedBy: "system-default",
    updatedAt: "2026-12-22T08:00:00Z",
    version: 0,
    ...overrides,
  };
}

export function makeNamespaceStats(
  overrides: Partial<NamespaceStatsView> = {}
): NamespaceStatsView {
  return {
    namespaceKey: "rule_version_snapshot",
    estimatedSize: 4,
    hitCount: 38,
    missCount: 4,
    hitRatePercent: 90.48,
    windowHitRatePercent: 90.48,
    windowRequestCount: 42,
    targetHitRatePercent: 90.0,
    evictionCount: 0,
    expiredRemovalCount: 0,
    sizeEvictionCount: 0,
    explicitInvalidationCount: 1,
    stampedeCoalescedCount: 19,
    baseTtlSeconds: 300,
    maxEntries: 2000,
    immutableSnapshot: true,
    healthStatus: "LOW_VOLUME",
    recommendedAction: "최근 5분 요청 42건(최소 50건 미만) — 오경보 억제",
    ...overrides,
  };
}

export function makeInvalidationSignal(
  overrides: Partial<InvalidationSignalView> = {}
): InvalidationSignalView {
  return {
    schemaVersion: "v1",
    namespaceKey: "rule_version_snapshot",
    cacheKey: `sb:v1:rule_version_snapshot:${TENANT_ID}:versions-top100`,
    versionEpoch: 3,
    sourceInstanceId: "api-local-1",
    channel: "after-commit",
    payloadBytes: 0,
    emittedAt: "2026-12-24T06:00:00Z",
    ...overrides,
  };
}

export function makeCdnPurge(
  overrides: Partial<CdnPurgeView> = {}
): CdnPurgeView {
  return {
    cacheTags: ["tenant-portal-chicken-king"],
    reason: "tenant_ui_profile_updated",
    adapterMode: "tier0-audit-recorder (Tier 1: Cloud CDN / Cloudflare Cache-Tag API)",
    payloadBytes: 0,
    emittedAt: "2026-12-24T06:00:00Z",
    ...overrides,
  };
}

export function makeDatabaseBufferStats(
  overrides: Partial<DatabaseBufferStatsView> = {}
): DatabaseBufferStatsView {
  return {
    blocksHit: 18420,
    blocksRead: 112,
    bufferHitRatioPercent: 99.4,
    activeBackends: 4,
    ...overrides,
  };
}

export function makeControlPlaneMetrics(
  overrides: Partial<ControlPlaneMetricsView> = {}
): ControlPlaneMetricsView {
  return {
    cacheMode: "SINGLE_TIER_LOCAL_CAFFEINE",
    cacheFallthroughRatioPercent: 9.52,
    cacheFallthroughWindowCount: 4,
    cacheableWindowRequestCount: 42,
    dbSaturationPercent: 16.0,
    dbMaxConnections: 25,
    shedRatePercent: 0.0,
    shedRequestCount: 0,
    followerWaitTimeoutMillis: 1200,
    localHeapWeightBytes: 65_536,
    localHeapMaxWeightBytes: 33_554_432,
    maxSingleEntryBytes: 524_288,
    ...overrides,
  };
}

export function makeCachingTelemetry(
  overrides: Partial<CachingTelemetryView> = {}
): CachingTelemetryView {
  return {
    instanceId: "api-local-1",
    l4bProvider: "none (Tier 0 L4a Caffeine + V21 8-byte epoch)",
    l4bEnabled: false,
    l4bHealthy: true,
    readStatementTimeoutMillis: 1000,
    bestCaseTargetSummary: "L1 0~5ms / L4a 0.1~2ms (E2E 15~50ms) / L6 Open Financial 2~20ms (E2E 30~120ms)",
    worstCaseWarmCeilingMillis: 2000,
    totalInvalidationSignals: 3,
    totalCdnTagPurges: 1,
    openFinancialCoalescedReads: 4,
    controlPlane: makeControlPlaneMetrics(),
    namespaces: [
      makeNamespaceStats({
        namespaceKey: "tenant_ui_profile",
        baseTtlSeconds: 300,
        targetHitRatePercent: 85.0,
        immutableSnapshot: false,
      }),
      makeNamespaceStats({
        namespaceKey: "ab_rollout_override",
        baseTtlSeconds: 30,
        targetHitRatePercent: 75.0,
        immutableSnapshot: false,
      }),
      makeNamespaceStats({
        namespaceKey: "rule_version_snapshot",
        baseTtlSeconds: 300,
        targetHitRatePercent: 90.0,
        immutableSnapshot: true,
      }),
      makeNamespaceStats({
        namespaceKey: "closed_month_summary",
        baseTtlSeconds: 900,
        maxEntries: 4000,
        targetHitRatePercent: 85.0,
        immutableSnapshot: true,
      }),
    ],
    recentInvalidations: [makeInvalidationSignal()],
    recentCdnPurges: [makeCdnPurge()],
    databaseBufferStats: makeDatabaseBufferStats(),
    capturedAt: "2026-12-24T06:05:00Z",
    ...overrides,
  };
}

export function makeCacheBenchmarkResult(
  overrides: Partial<CacheBenchmarkResultView> = {}
): CacheBenchmarkResultView {
  return {
    scenario: "STAMPEDE_SINGLE_FLIGHT",
    concurrency: 20,
    totalRequests: 20,
    databaseLoaderCalls: 1,
    l4aHitCount: 19,
    l4bHitCount: 0,
    l6DatabaseCount: 1,
    bypassOpenFinancialCount: 0,
    invalidationPayloadBytes: 0,
    bestLatencyMillis: 0.42,
    medianLatencyMillis: 2.18,
    p95LatencyMillis: 4.95,
    worstLatencyMillis: 6.12,
    withinTwoSecondCeiling: true,
    verdictSummary: "동시 미스 20건 -> 단일 비행(Single-Flight)으로 L6 DB 조회 1회만 실행",
    executedAt: "2026-12-24T06:06:00Z",
    ...overrides,
  };
}
