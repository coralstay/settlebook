// ---
// title: frontend/e2e/support/mock-backend.ts
// description: 'Playwright 네트워크 가로채기로 Settlebook 백엔드·외부 시뮬레이터 API를 상태 있게 흉내 내고, 모든 /api 교환을 OpenAPI 계약으로 검사하는 모의 서버'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-25'
// ---
// [왜] 브라우저 종단간 테스트를 결정적으로 돌리려면 PostgreSQL·Pub/Sub·Spring 백엔드 없이도 화면이 부르는 모든 API에 응답해야
//   하는데, 손으로 만든 응답이 실제 백엔드와 어긋나면 테스트가 거짓 통과한다. 백엔드가 필드 단위로 고정하는 같은 계약 파일
//   (contracts/openapi/settlebook-v1.openapi.json)로 요청과 응답을 모두 검사해야 "계약만 공유하면 프론트엔드 단독 테스트"가 된다.
// [동작] 입력: 브라우저의 /api/·/sim/ 요청 → 처리: page.route로 가로채 메서드+경로로 분기, 인증 API 외에는 Bearer 토큰을 검사,
//   규칙 생성·전표 재전송·대사 실행·카오스 변경은 내부 상태에 반영한다. /api 요청은 checkRequest(경로·쿼리·본문), 돌려줄 응답은
//   checkResponse(상태 코드·본문 필드)로 검사해 위반을 exchanges[].violations에 남긴다 → 출력: JSON 응답, exchanges(요청·응답·위반
//   기록, 테스트 보고서에 첨부), 모르는 요청은 501과 unhandled 기록.
// [확인] e2e/**/*.spec.ts 전체가 이 모의 서버로 통과하고, support/test.ts가 테스트 끝에 계약 위반·unhandled 0건을 단언한다.
// [한계] /sim/*는 외부 시뮬레이터 API라 이 계약 범위 밖이며 모양만 api/types.ts에 묶여 있다.

import type { Page, Route } from "@playwright/test";
import type {
  AccountingPeriodEventView,
  AdminStoreView,
  AdminUserView,
  AuthSession,
  ChaosSnapshot,
  CircuitBreakerStatus,
  ConcurrencyLabExperimentId,
  ConcurrencyLabRunRecordView,
  ConcurrencyLabVariantId,
  DailySettlementView,
  ExperimentExecutionEngine,
  ExperimentReportView,
  ExperimentRolloutControlView,
  ExperimentRunRecord,
  ExperimentScenarioId,
  ExperimentStreamEvent,
  ExternalReconciliationDiffView,
  KeysetLedgerPage,
  OrderSummaryView,
  ReconciliationRunView,
  RuleSnapshot,
  SettlementRuleSpec,
  StoreView,
  TenantAbExperimentView,
  TenantUiProfileView,
  VoucherView,
  WebhookSecretSummaryView,
} from "../../src/api/types";
import {
  makeAccountSecurityProfile,
  makeAccountingPeriodEvent,
  makeAcquisitionFunnelSummary,
  makeActiveSession,
  makeAdminStore,
  makeAdminUser,
  makeAnalyticsTenantScope,
  makeCacheBenchmarkResult,
  makeCachingTelemetry,
  makeCapabilities,
  makeCircuitBreaker,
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
  makeOrderDetail,
  makeOrderSummary,
  makePage,
  makePartialRefundResult,
  makePreview,
  makePublicTenantPortal,
  makeRecon,
  makeRecordPublicAcquisitionResponse,
  makeRetentionPurgeSummary,
  makeRotateWebhookSecretResponse,
  makeRule,
  makeRuleSpec,
  makeScenarioExecutionResult,
  makeSecurityAuditLog,
  makeSecurityAuditSummary,
  makeSession,
  makeStore,
  makeTenantAbExperiment,
  makeTenantComplianceExport,
  makeTenantExperimentReportEntry,
  makeTenantOffboardingReceipt,
  makeTenantUiProfile,
  makeTenantUsageMeter,
  makeTenantUxReportBundle,
  makeOnboardTenantResponse,
  makeTotpActivation,
  makeTotpSetup,
  makeExperimentRolloutControl,
  makeUxAbReport,
  makeVoucher,
  makeWebhookSecretSummary,
  uuid,
} from "../../src/test/builders";
import { checkRequest, checkResponse } from "../../src/test/contract";

export interface Exchange {
  request: { method: string; path: string; query: Record<string, string>; body: unknown };
  response: { status: number; body: unknown };
  contract: "checked" | "out-of-scope";
  violations: string[];
}

export const ACCESS_TOKEN = "e2e-access-token";
export const IDS = {
  storeGangnam: uuid(201),
  storeHongdae: uuid(202),
  entryFirstPage: uuid(314),
  entryCursor: uuid(310),
  entrySecondPage: uuid(309),
  voucherFailed: uuid(401),
  voucherSent: uuid(402),
} as const;

const SESSION_EXPIRES_AT = "2026-12-15T03:15:00Z";

export class MockBackend {
  readonly exchanges: Exchange[] = [];
  readonly unhandled: string[] = [];

  session: AuthSession | null = makeSession({ accessToken: ACCESS_TOKEN, expiresAt: SESSION_EXPIRES_AT });
  lastLoginVisitorId: string | null = null;
  recordedAcquisitions: {
    tenantCode: string;
    anonymousVisitorId: string;
    utmSource?: string | null;
    utmMedium?: string | null;
    utmCampaign?: string | null;
  }[] = [];
  failNextLoginWith401 = false;
  requireMfaForNextLogin = false;
  totpEnabled = false;
  activeSessions = [
    makeActiveSession({ familyId: uuid(921), clientIp: "127.0.0.1", userAgentSummary: "Chromium/E2E", currentSession: true }),
    makeActiveSession({ familyId: uuid(922), clientIp: "10.0.0.5", userAgentSummary: "Safari/Mobile", currentSession: false }),
  ];
  expireTokenOnce = false;
  environment = "prod";
  features: Record<string, boolean> = {
    dashboard_overview: true,
    ledger_explorer: true,
    rule_studio: true,
    reconciliation_audit: true,
    voucher_dispatch: true,
    chaos_simulator: true,
    dev_beta_analytics: false,
  };
  experiments: Record<string, string> = {
    dashboard_insight_layout: "control",
  };
  tenantExperiments: TenantAbExperimentView[] = [makeTenantAbExperiment()];
  tenantUiProfile: TenantUiProfileView = makeTenantUiProfile();
  experimentControls: Record<string, ExperimentRolloutControlView> = {
    dashboard_insight_layout: makeExperimentRolloutControl(),
  };
  stores: StoreView[] = [
    makeStore({ id: IDS.storeGangnam, storeCode: "CK-GANGNAM", name: "강남직영점", businessRegistrationNo: "111-11-11111" }),
    makeStore({ id: IDS.storeHongdae, storeCode: "CK-HONGDAE", name: "홍대가맹점", businessRegistrationNo: "222-22-22222" }),
  ];
  adminStores: AdminStoreView[] = [
    makeAdminStore({ id: IDS.storeGangnam, storeCode: "CK-GANGNAM", name: "강남직영점", businessRegistrationNo: "111-11-11111" }),
    makeAdminStore({ id: IDS.storeHongdae, storeCode: "CK-HONGDAE", name: "홍대가맹점", businessRegistrationNo: "222-22-22222" }),
  ];
  adminUsers: AdminUserView[] = [
    makeAdminUser({ id: uuid(901), email: "admin@settlebook.dev", role: "TENANT_ADMIN", enabled: true }),
    makeAdminUser({ id: uuid(902), email: "viewer@settlebook.dev", role: "FINANCE_VIEWER", enabled: true }),
  ];
  webhookSecrets: WebhookSecretSummaryView[] = [
    makeWebhookSecretSummary({ id: uuid(951), platformCode: "BAEMIN_SIM", maskedSecret: "dev-****cret" }),
    makeWebhookSecretSummary({ id: uuid(952), platformCode: "COUPANG_EATS_SIM", maskedSecret: "dev-****cret" }),
    makeWebhookSecretSummary({ id: uuid(953), platformCode: "YOGIYO_SIM", maskedSecret: "dev-****cret" }),
  ];
  daily: DailySettlementView[] = [
    makeDaily({ id: uuid(101), storeId: IDS.storeGangnam, businessDate: "2026-12-14", storeName: "강남직영점", platformCode: "COUPANG_EATS_SIM", grossSalesKrw: 30_000, netSettlementKrw: 24_000 }),
    makeDaily({ id: uuid(102), storeId: IDS.storeHongdae, businessDate: "2026-12-14", storeName: "홍대가맹점", platformCode: "BAEMIN_SIM", grossSalesKrw: 90_000, netSettlementKrw: 72_000 }),
    makeDaily({ id: uuid(103), storeId: IDS.storeGangnam, businessDate: "2026-12-03", storeName: "강남직영점", platformCode: "BAEMIN_SIM", grossSalesKrw: 50_000, netSettlementKrw: 40_000 }),
  ];
  /** 키: `${cursorDate}|${cursorId}` (첫 페이지는 "|"). */
  ledgerPages = new Map<string, KeysetLedgerPage>([
    [
      "|",
      makePage(
        [
          makeEntry({
            id: IDS.entryFirstPage,
            businessDate: "2026-12-14",
            description: "첫 페이지 분개",
            totalDebitKrw: 30_000,
            totalCreditKrw: 30_000,
            lines: [
              makeLine({ lineNo: 1, entrySide: "DEBIT", accountCode: "1081", accountName: "플랫폼 미수금", amountKrw: 20_000 }),
              makeLine({ lineNo: 2, entrySide: "CREDIT", accountCode: "4010", accountName: "과세 매출", amountKrw: 25_000 }),
              makeLine({ lineNo: 3, entrySide: "DEBIT", accountCode: "8310", accountName: "중개수수료", amountKrw: 10_000 }),
              makeLine({ lineNo: 4, entrySide: "CREDIT", accountCode: "2550", accountName: "부가세 예수금", amountKrw: 5_000 }),
            ],
          }),
        ],
        { hasNext: true, nextCursorDate: "2026-12-10", nextCursorId: IDS.entryCursor }
      ),
    ],
    [`2026-12-10|${IDS.entryCursor}`, makePage([makeEntry({ id: IDS.entrySecondPage, businessDate: "2026-12-09", description: "둘째 페이지 분개" })])],
  ]);
  recons: ReconciliationRunView[] = [
    makeRecon({ id: uuid(514), businessDate: "2026-12-14", status: "MISMATCHED", discrepancyKrw: 1_500, details: { pendingVoucherCount: 1, failedVoucherCount: 1, deadLetterVoucherCount: 0, ledgerOriginalKrw: 101_500, ledgerReversalKrw: 0 } }),
    makeRecon({ id: uuid(513), businessDate: "2026-12-13" }),
  ];
  externalDiffs: ExternalReconciliationDiffView[] = [makeExternalReconciliationDiff()];
  accountingPeriodEvents: AccountingPeriodEventView[] = [makeAccountingPeriodEvent()];
  closedThroughDate: string | null = "2026-12-14";
  orders: OrderSummaryView[] = [makeOrderSummary()];
  rules: RuleSnapshot[] = [
    makeRule({ id: uuid(602), version: 2, effectiveFrom: "2026-12-10T00:00:00Z", ruleSpec: makeRuleSpec({ businessDayCutoffHour: 5 }) }),
    makeRule({ id: uuid(601), version: 1, effectiveFrom: "2026-12-01T00:00:00Z" }),
  ];
  vouchers: VoucherView[] = [
    makeVoucher({ id: IDS.voucherFailed, businessDate: "2026-12-14", status: "FAILED", externalVoucherNo: null, sentAt: null, lastError: "HTTP 503 from ERP", attemptCount: 3 }),
    makeVoucher({ id: IDS.voucherSent, businessDate: "2026-12-13", status: "SENT", externalVoucherNo: "ERP-0001" }),
  ];
  circuitBreaker: CircuitBreakerStatus = makeCircuitBreaker();
  chaos: ChaosSnapshot = { erpFailureMode: "NONE", remainingFailures: 0, latencyMs: 0 };
  experimentReport: ExperimentReportView = makeExperimentReport();
  concurrencyLabRuns: ConcurrencyLabRunRecordView[] = [
    makeConcurrencyLabRunRecord({ seq: 5, runId: "seed-exp3-5", experimentId: "EXP3", variant: "COMPARE_ALL", executedAt: "2026-12-17T09:00:40Z", results: [makeConcurrencyLabVariantResult({ experimentId: "EXP3", variant: "C" })] }),
    makeConcurrencyLabRunRecord({ seq: 4, runId: "seed-exp2-4", experimentId: "EXP2", variant: "COMPARE_ALL", executedAt: "2026-12-17T09:00:30Z", results: [makeConcurrencyLabVariantResult({ experimentId: "EXP2", variant: "C" })] }),
    makeConcurrencyLabRunRecord({ seq: 3, runId: "seed-exp1-3", experimentId: "EXP1", variant: "COMPARE_ALL", executedAt: "2026-12-17T09:00:20Z" }),
    makeConcurrencyLabRunRecord({ seq: 2, runId: "seed-exp2-2", experimentId: "EXP2", variant: "B", executedAt: "2026-12-17T09:00:10Z", results: [makeConcurrencyLabVariantResult({ experimentId: "EXP2", variant: "B" })] }),
    makeConcurrencyLabRunRecord({ seq: 1, runId: "seed-exp1-1", experimentId: "EXP1", variant: "A", executedAt: "2026-12-17T09:00:00Z", results: [makeConcurrencyLabVariantResult({ experimentId: "EXP1", variant: "A", axes: { consistencyPassed: false, consistencyViolations: 1, consistencySummary: "쓰기 스큐 발생", throughputOpsPerSec: 155, throughputSummary: "155건/초", latencyP50Ms: 18, latencyP95Ms: 35, latencySummary: "p95 35ms", simplicityGrade: "HIGH", simplicitySummary: "행 잠금 0개" } })] }),
  ];
  experimentRuns: ExperimentRunRecord[] = makeExperimentReport().scenarios.map((s, idx): ExperimentRunRecord => ({
    seq: idx + 1,
    runId: `seed-${s.id.toLowerCase()}-${idx + 1}`,
    scenario: s.id,
    engine: "IN_PROCESS_JVM",
    cliCommandId: "",
    allPassed: true,
    totalDurationMs: 120 + idx * 15,
    executedAtIso: `2026-12-17T08:00:0${idx + 1}Z`,
    summary: `[정본 실측] ${s.expectedVerdict}`,
    logLines: s.metrics.map((m) => `${m.label}: ${m.baselineValue} -> ${m.afterValue}`),
    measuredMetrics: Object.fromEntries(s.metrics.map((m) => [m.key, m.afterValue])),
    reproCommand: s.reproCommand,
  })).reverse();

  async install(page: Page): Promise<void> {
    await page.route(/\/(api|sim)\//, (route) => this.handle(route));
  }

  /** 계약 위반 전체(요청·응답). */
  get violations(): string[] {
    return this.exchanges.flatMap((e) => e.violations);
  }

  requestsTo(method: string, path: string): Exchange["request"][] {
    return this.exchanges.filter((e) => e.request.method === method && e.request.path === path).map((e) => e.request);
  }

  private roleFor(email: string): AuthSession["role"] {
    return email.startsWith("viewer@") ? "FINANCE_VIEWER" : "TENANT_ADMIN";
  }

  private async handle(route: Route): Promise<void> {
    const request = route.request();
    const url = new URL(request.url());
    const method = request.method();
    const body: unknown = request.postData() ? request.postDataJSON() : null;
    const query = Object.fromEntries(url.searchParams);
    const inContract = url.pathname.startsWith("/api/v1/");
    const exchange: Exchange = {
      request: { method, path: url.pathname, query, body },
      response: { status: 0, body: null },
      contract: inContract ? "checked" : "out-of-scope",
      violations: inContract ? checkRequest(method, url.pathname, query, body) : [],
    };
    this.exchanges.push(exchange);

    const respond = (status: number, payload: unknown = null) => {
      exchange.response = { status, body: payload };
      if (inContract) exchange.violations.push(...checkResponse(method, url.pathname, status, payload));
      return payload === null
        ? route.fulfill({ status })
        : route.fulfill({ status, contentType: "application/json", body: JSON.stringify(payload) });
    };

    const isPublicEndpoint =
      url.pathname === "/api/v1/auth/login" ||
      url.pathname === "/api/v1/auth/refresh" ||
      url.pathname === "/api/v1/auth/logout" ||
      url.pathname.startsWith("/api/v1/public/");
    if (inContract && !isPublicEndpoint) {
      if (this.expireTokenOnce) {
        this.expireTokenOnce = false;
        return respond(401, { detail: "Access token expired" });
      }
      if (request.headers().authorization !== `Bearer ${ACCESS_TOKEN}`) {
        return respond(401, { detail: "missing or wrong bearer token" });
      }
    }

    const key = `${method} ${url.pathname}`;
    switch (key) {
      case "POST /api/v1/auth/refresh":
        return this.session ? respond(200, this.session) : respond(401, { detail: "No refresh cookie" });
      case "POST /api/v1/auth/login": {
        if (this.failNextLoginWith401) {
          this.failNextLoginWith401 = false;
          return respond(401, { detail: "이메일 또는 비밀번호가 올바르지 않습니다." });
        }
        const { email, totpCode, backupCode } = body as { email: string; totpCode?: string; backupCode?: string };
        if (this.requireMfaForNextLogin && !totpCode && !backupCode) {
          return respond(401, {
            detail: "Two-factor authentication code is required",
            code: "MFA_REQUIRED",
          });
        }
        this.requireMfaForNextLogin = false;
        this.lastLoginVisitorId = request.headers()["x-settlebook-visitor"] ?? null;
        const role = this.roleFor(email);
        this.session = makeSession({
          accessToken: ACCESS_TOKEN,
          email,
          role,
          tenantId: role === "SUPER_ADMIN" ? null : uuid(1),
          expiresAt: SESSION_EXPIRES_AT,
        });
        return respond(200, this.session);
      }
      case "POST /api/v1/auth/logout":
        this.session = null;
        return respond(204);
      case "GET /api/v1/auth/me":
        return respond(
          200,
          makeAccountSecurityProfile({
            email: this.session?.email ?? "admin@settlebook.dev",
            role: this.session?.role ?? "TENANT_ADMIN",
            totpEnabled: this.totpEnabled,
            totpVerifiedAt: this.totpEnabled ? "2026-12-21T09:00:00Z" : null,
            activeSessionCount: this.activeSessions.length,
          })
        );
      case "POST /api/v1/auth/change-password":
        return respond(200, this.session ?? makeSession({ accessToken: ACCESS_TOKEN, expiresAt: SESSION_EXPIRES_AT }));
      case "POST /api/v1/auth/mfa/totp/setup":
        return respond(200, makeTotpSetup());
      case "POST /api/v1/auth/mfa/totp/verify":
        this.totpEnabled = true;
        return respond(200, makeTotpActivation());
      case "POST /api/v1/auth/mfa/totp/disable":
        this.totpEnabled = false;
        return respond(204);
      case "GET /api/v1/auth/sessions":
        return respond(200, this.activeSessions);
      case "POST /api/v1/auth/logout-all":
        this.activeSessions = [];
        this.session = null;
        return respond(200, makeLogoutAllSessionsResponse());
      case "GET /api/v1/capabilities":
        return respond(
          200,
          makeCapabilities({
            environment: this.environment,
            role: this.session?.role ?? "FINANCE_VIEWER",
            features: this.features,
            experiments: this.experiments,
          })
        );
      case "GET /api/v1/reports/stores":
        return respond(200, this.stores);
      case "GET /api/v1/reports/daily-settlements":
        return respond(200, this.daily);
      case "GET /api/v1/reports/daily-settlements/export.csv":
        return route.fulfill({
          status: 200,
          contentType: "text/csv;charset=UTF-8",
          body: "\uFEFFbusinessDate,storeCode,storeName\r\n2026-12-14,CK-GANGNAM,강남직영점\r\n",
        });
      case "GET /api/v1/reports/ledgers/export.csv":
        return route.fulfill({
          status: 200,
          contentType: "text/csv;charset=UTF-8",
          body: "\uFEFFbusinessDate,ledgerEntryId,entryType\r\n2026-12-14,00000000-0000-4000-8000-000000000314,ORIGINAL\r\n",
        });
      case "GET /api/v1/orders":
        return respond(200, this.orders);
      case "GET /api/v1/reports/ledgers": {
        const page = this.ledgerPages.get(`${query.cursorDate ?? ""}|${query.cursorId ?? ""}`);
        return page ? respond(200, page) : respond(400, { detail: "unknown cursor" });
      }
      case "GET /api/v1/reconciliations":
        return respond(200, this.recons);
      case "POST /api/v1/reconciliations/run": {
        const { businessDate } = body as { businessDate: string };
        const run = makeRecon({ id: uuid(590 + this.recons.length), businessDate, status: "MATCHED" });
        this.recons = [run, ...this.recons];
        return respond(200, run);
      }
      case "GET /api/v1/reconciliations/external-history":
        return respond(200, this.externalDiffs);
      case "POST /api/v1/reconciliations/verify-external": {
        const { businessDate, externalPlatformOrders } = body as {
          businessDate: string;
          externalPlatformOrders: { platformCode: string; externalOrderId: string; netPaymentKrw: number }[];
        };
        const report = makeExternalGroundTruthReport({
          businessDate,
          externalPlatformOrderCount: externalPlatformOrders.length,
        });
        const diff = makeExternalReconciliationDiff({
          id: uuid(720 + this.externalDiffs.length + 1),
          businessDate,
          externalPlatformOrderCount: externalPlatformOrders.length,
        });
        this.externalDiffs = [diff, ...this.externalDiffs];
        return respond(200, report);
      }
      case "GET /api/v1/accounting/periods":
        return respond(200, {
          closedThroughDate: this.closedThroughDate,
          soloApprovalMode: true,
          approvalMode: "SOLO_SELF_APPROVED",
          recentEvents: this.accountingPeriodEvents,
        });
      case "POST /api/v1/accounting/periods/close": {
        const { closedThroughDate, reason } = body as { closedThroughDate: string; reason: string };
        const ev = makeAccountingPeriodEvent({
          id: uuid(700 + this.accountingPeriodEvents.length + 1),
          action: "CLOSED",
          closedThroughDate,
          previousClosedThroughDate: this.closedThroughDate,
          reason,
        });
        this.closedThroughDate = closedThroughDate;
        this.accountingPeriodEvents = [ev, ...this.accountingPeriodEvents];
        return respond(200, ev);
      }
      case "POST /api/v1/accounting/periods/reopen": {
        const { newClosedThroughDate, reason } = body as { newClosedThroughDate: string | null; reason: string };
        const ev = makeAccountingPeriodEvent({
          id: uuid(700 + this.accountingPeriodEvents.length + 1),
          action: "REOPENED",
          closedThroughDate: newClosedThroughDate ?? null,
          previousClosedThroughDate: this.closedThroughDate,
          reason,
        });
        this.closedThroughDate = newClosedThroughDate ?? null;
        this.accountingPeriodEvents = [ev, ...this.accountingPeriodEvents];
        return respond(200, ev);
      }
      case "POST /api/v1/accounting/adjustments": {
        const req = body as { storeId: string; businessDate: string; amountKrw: number; reason: string };
        return respond(
          200,
          makeManualAdjustmentResult({
            storeId: req.storeId,
            businessDate: req.businessDate,
            amountKrw: req.amountKrw,
            description: `[ADJUSTMENT|SOLO_SELF_APPROVED|admin@settlebook.dev] ${req.reason}`,
          })
        );
      }
      case "GET /api/v1/labs/concurrency-lab/runs": {
        const cursorSeq = Number(query.cursorSeq ?? "0");
        const limit = Math.max(1, Math.min(50, Number(query.limit ?? "4")));
        const expFilter = query.experimentId;
        const filtered = this.concurrencyLabRuns.filter(
          (r) => !expFilter || expFilter === "ALL" || r.experimentId === expFilter || r.results.some((x) => x.experimentId === expFilter)
        );
        const afterCursor = cursorSeq > 0 ? filtered.filter((r) => r.seq < cursorSeq) : filtered;
        const items = afterCursor.slice(0, limit);
        const hasNext = afterCursor.length > limit;
        const nextCursorSeq = hasNext ? (items.at(-1)?.seq ?? 0) : 0;
        return respond(200, { items, hasNext, nextCursorSeq, totalCount: filtered.length });
      }
      case "POST /api/v1/labs/concurrency-lab/run": {
        const { experimentId, variant } = body as { experimentId: ConcurrencyLabExperimentId; variant: ConcurrencyLabVariantId };
        const nextSeq = (this.concurrencyLabRuns[0]?.seq ?? 0) + 1;
        const exps = experimentId === "ALL" ? (["EXP1", "EXP2", "EXP3"] as const) : ([experimentId] as const);
        const variants = variant === "COMPARE_ALL" ? (["A", "B", "C"] as const) : ([variant] as const);
        const results = exps.flatMap((exp) =>
          variants.map((v) =>
            makeConcurrencyLabVariantResult({
              experimentId: exp,
              variant: v,
              variantTitle: `${v}안 · ${exp} 실측`,
              axes: {
                consistencyPassed: v !== "A",
                consistencyViolations: v === "A" ? 1 : 0,
                consistencySummary: v === "A" ? `${exp} A안 일관성 위반 실측` : `${exp} ${v}안 정합성 통과`,
                throughputOpsPerSec: v === "A" ? 150 : v === "B" ? 45 : 65,
                throughputSummary: `${v === "A" ? 150 : v === "B" ? 45 : 65}건/초`,
                latencyP50Ms: v === "B" ? 110 : 40,
                latencyP95Ms: v === "B" ? 210 : 85,
                latencySummary: `p95 ${v === "B" ? 210 : 85}ms`,
                simplicityGrade: v === "A" ? "HIGH" : v === "B" ? "MEDIUM" : "LOW",
                simplicitySummary: `${v}안 복잡도 대가`,
              },
            })
          )
        );
        const record = makeConcurrencyLabRunRecord({
          seq: nextSeq,
          runId: `concurrencylab-${experimentId.toLowerCase()}-${variant.toLowerCase()}-${nextSeq}`,
          experimentId,
          variant,
          executedAt: "2026-12-17T09:10:00Z",
          totalDurationMs: 240,
          results,
        });
        this.concurrencyLabRuns = [record, ...this.concurrencyLabRuns];
        return respond(200, record);
      }
      case "GET /api/labs/grpc/runs": {
        const cursorSeq = Number(query.cursorSeq ?? "0");
        const limit = Math.max(1, Math.min(50, Number(query.limit ?? "3")));
        const engineFilter = query.engine;
        const filtered = this.experimentRuns.filter(
          (r) => !engineFilter || engineFilter === "ALL" || r.engine === engineFilter
        );
        const afterCursor = cursorSeq > 0 ? filtered.filter((r) => r.seq < cursorSeq) : filtered;
        const items = afterCursor.slice(0, limit);
        const hasNext = afterCursor.length > limit;
        const nextCursorSeq = hasNext ? (items.at(-1)?.seq ?? 0) : 0;
        return respond(200, { items, hasNext, nextCursorSeq, totalCount: filtered.length });
      }
      case "POST /api/labs/grpc/stream": {
        const req = body as {
          scenario?: ExperimentScenarioId;
          engine?: ExperimentExecutionEngine;
          cliCommandId?: string;
        };
        const engine: ExperimentExecutionEngine =
          req.engine === "LOCAL_CLI_COMMAND" ? "LOCAL_CLI_COMMAND" : "IN_PROCESS_JVM";
        const scenario = req.scenario ?? "ALL";
        const cliCommandId = req.cliCommandId ?? "";
        const nextSeq = (this.experimentRuns[0]?.seq ?? 0) + 1;
        const runId = `${engine === "LOCAL_CLI_COMMAND" ? "cli" : "jvm"}-${nextSeq}`;
        const events: ExperimentStreamEvent[] = [];
        let evSeq = 0;
        events.push({
          runId,
          sequence: ++evSeq,
          kind: "RUN_STARTED",
          scenarioId: scenario,
          message: `[gRPC · ${engine}] 실행 시작`,
          timestampIso: "2026-12-17T08:20:00Z",
          passed: false,
          durationMs: 0,
          measuredMetrics: {},
          assertions: [],
          reproCommand: "make experiment",
        });
        if (engine === "LOCAL_CLI_COMMAND") {
          events.push({
            runId,
            sequence: ++evSeq,
            kind: "LOG_LINE",
            scenarioId: "ALL",
            message: "[experiment-report-check] PASS: baseline/after JSON·백엔드 리소스·마크다운 리포트 1:1 일치",
            timestampIso: "2026-12-17T08:20:01Z",
            passed: true,
            durationMs: 0,
            measuredMetrics: {},
            assertions: [],
            reproCommand: "make experiment-report-check",
          });
        } else {
          const targets = scenario === "ALL"
            ? this.experimentReport.scenarios
            : this.experimentReport.scenarios.filter((s) => s.id === scenario);
          for (const t of targets) {
            events.push({
              runId,
              sequence: ++evSeq,
              kind: "SCENARIO_COMPLETED",
              scenarioId: t.id,
              message: `${t.id} 라이브 gRPC 실측 통과`,
              timestampIso: "2026-12-17T08:20:01Z",
              passed: true,
              durationMs: 120,
              measuredMetrics: Object.fromEntries(t.metrics.map((m) => [m.key, m.afterValue])),
              assertions: [t.expectedVerdict],
              reproCommand: t.reproCommand,
            });
          }
        }
        events.push({
          runId,
          sequence: ++evSeq,
          kind: "RUN_COMPLETED",
          scenarioId: scenario,
          message: `[gRPC · ${engine}] 실행 완료 (PASS)`,
          timestampIso: "2026-12-17T08:20:02Z",
          passed: true,
          durationMs: 140,
          measuredMetrics: { erpPostCallsOnSuccess: "1" },
          assertions: [],
          reproCommand: engine === "LOCAL_CLI_COMMAND" ? "make experiment-report-check" : "make experiment",
        });

        this.experimentRuns = [
          {
            seq: nextSeq,
            runId,
            scenario: engine === "LOCAL_CLI_COMMAND" ? "ALL" : scenario,
            engine,
            cliCommandId,
            allPassed: true,
            totalDurationMs: 140,
            executedAtIso: "2026-12-17T08:20:02Z",
            summary: `[gRPC · ${engine}] 실행 완료 (PASS)`,
            logLines: events.map((e) => e.message),
            measuredMetrics: { erpPostCallsOnSuccess: "1" },
            reproCommand: engine === "LOCAL_CLI_COMMAND" ? "make experiment-report-check" : "make experiment",
          },
          ...this.experimentRuns,
        ];

        const ssePayload = events.map((ev) => `event: experiment\ndata: ${JSON.stringify(ev)}\n\n`).join("");
        exchange.response = { status: 200, body: ssePayload };
        return route.fulfill({
          status: 200,
          contentType: "text/event-stream; charset=utf-8",
          body: ssePayload,
        });
      }
      case "GET /api/v1/labs/report":
        return respond(200, this.experimentReport);
      case "GET /api/v1/labs/caching/telemetry":
        return respond(200, makeCachingTelemetry());
      case "POST /api/v1/labs/caching/benchmark": {
        const benchmarkRequest = (body ?? {}) as { scenario?: string; concurrency?: number | null };
        const requestedScenario = benchmarkRequest.scenario ?? "STAMPEDE_SINGLE_FLIGHT";
        const requestedConcurrency = benchmarkRequest.concurrency ?? 20;
        if (requestedScenario === "OPEN_FINANCIAL_BYPASS") {
          return respond(
            200,
            makeCacheBenchmarkResult({
              scenario: "OPEN_FINANCIAL_BYPASS",
              concurrency: 1,
              totalRequests: requestedConcurrency,
              databaseLoaderCalls: requestedConcurrency,
              l4aHitCount: 0,
              l6DatabaseCount: 0,
              bypassOpenFinancialCount: requestedConcurrency,
              verdictSummary: `열린 금액 정산 ${requestedConcurrency}건 전부 L4 캐시 우회(BYPASS_OPEN_FINANCIAL) 확인`,
            })
          );
        }
        if (requestedScenario === "KEY_ONLY_PULL_CYCLE") {
          return respond(
            200,
            makeCacheBenchmarkResult({
              scenario: "KEY_ONLY_PULL_CYCLE",
              concurrency: 1,
              totalRequests: 4,
              databaseLoaderCalls: 2,
              l4aHitCount: 2,
              l6DatabaseCount: 2,
              bypassOpenFinancialCount: 0,
              verdictSummary:
                "Miss->L4a Hit->Key-Only 무효화(0B)->Lazy Pull->L4a Hit 4단계 실측 완료 (DB 풀링 2회)",
            })
          );
        }
        return respond(
          200,
          makeCacheBenchmarkResult({
            scenario: requestedScenario,
            concurrency: requestedConcurrency,
            totalRequests: requestedConcurrency,
            databaseLoaderCalls: 1,
            l4aHitCount: requestedConcurrency - 1,
          })
        );
      }
      case "POST /api/v1/labs/run": {
        const { scenario } = body as { scenario: ExperimentScenarioId };
        const targets = scenario === "ALL"
          ? this.experimentReport.scenarios
          : this.experimentReport.scenarios.filter((s) => s.id === scenario);
        const results = targets.map((s) =>
          makeScenarioExecutionResult({
            id: s.id,
            category: s.category,
            title: s.title,
            reproCommand: s.reproCommand,
          })
        );
        return respond(
          200,
          makeExperimentExecution({
            scenario,
            totalDurationMs: results.length * 120,
            allPassed: true,
            results,
          })
        );
      }
      case "GET /api/v1/rules":
        return respond(200, this.rules);
      case "POST /api/v1/rules": {
        const { effectiveFrom, ruleSpec } = body as { effectiveFrom: string; ruleSpec: SettlementRuleSpec };
        const version = (this.rules[0]?.version ?? 0) + 1;
        const created = makeRule({ id: uuid(600 + version), version, effectiveFrom, ruleSpec });
        this.rules = [created, ...this.rules];
        return respond(201, created);
      }
      case "POST /api/v1/rules/preview":
        return respond(200, makePreview());
      case "GET /api/v1/vouchers":
        return respond(200, query.status ? this.vouchers.filter((v) => v.status === query.status) : this.vouchers);
      case "POST /api/v1/vouchers/replay-failed": {
        const replayed = this.vouchers.filter((v) => v.status !== "SENT");
        this.vouchers = this.vouchers.map((v) => ({ ...v, status: "SENT", lastError: null }));
        return respond(200, replayed.map((v) => ({ voucherId: v.id, status: "SENT", externalVoucherNo: "ERP-REPLAYED", error: null })));
      }
      case "POST /api/v1/vouchers/generate-daily-batch": {
        const { businessDate } = body as { businessDate: string };
        return respond(
          200,
          makeDailyBatchGenerationResult({
            businessDate,
            batchesCreated: 1,
            entriesConsolidated: 2,
            createdVoucherIds: [uuid(901)],
          })
        );
      }
      case "GET /api/v1/vouchers/circuit-breaker":
        return respond(200, this.circuitBreaker);
      case "GET /api/v1/admin/stores":
        return respond(200, this.adminStores);
      case "POST /api/v1/admin/stores": {
        const req = body as { storeCode: string; name: string; businessRegistrationNo: string };
        const created = makeAdminStore({
          id: uuid(250 + this.adminStores.length),
          storeCode: req.storeCode,
          name: req.name,
          businessRegistrationNo: req.businessRegistrationNo,
        });
        this.adminStores = [...this.adminStores, created];
        return respond(201, created);
      }
      case "GET /api/v1/admin/users":
        return respond(200, this.adminUsers);
      case "POST /api/v1/admin/users": {
        const req = body as { email: string; role: "TENANT_ADMIN" | "FINANCE_VIEWER" };
        const created = makeAdminUser({
          id: uuid(910 + this.adminUsers.length),
          email: req.email,
          role: req.role,
          enabled: true,
        });
        this.adminUsers = [...this.adminUsers, created];
        return respond(201, created);
      }
      case "GET /api/v1/admin/webhook-secrets":
        return respond(200, this.webhookSecrets);
      case "POST /api/v1/admin/webhook-secrets/rotate": {
        const { platformCode } = body as { platformCode: string };
        const rotated = makeRotateWebhookSecretResponse({
          id: uuid(960 + this.webhookSecrets.length),
          platformCode,
        });
        this.webhookSecrets = [
          makeWebhookSecretSummary({ id: rotated.id, platformCode, maskedSecret: rotated.maskedSecret, active: true }),
          ...this.webhookSecrets.map((s) => (s.platformCode === platformCode ? { ...s, active: false, rotatedAt: "2026-12-20T09:00:00Z" } : s)),
        ];
        return respond(200, rotated);
      }
      case "GET /api/v1/admin/ops/status":
        return respond(200, makeOpsStatus({ activeStoreCount: this.adminStores.length, activeUserCount: this.adminUsers.length }));
      case "POST /api/v1/admin/maintenance/retention":
        return respond(200, makeRetentionPurgeSummary());
      case "GET /api/v1/admin/audit-logs":
        return respond(200, [makeSecurityAuditLog()]);
      case "GET /api/v1/admin/audit-logs/summary":
        return respond(200, makeSecurityAuditSummary());
      case "POST /api/v1/admin/audit-logs/inspections":
        return respond(201, makeSecurityAuditLog({ action: "AUDIT_LOG_MONTHLY_INSPECTION_RECORDED" }));
      case "GET /api/v1/admin/audit-logs/export.csv":
        return route.fulfill({
          status: 200,
          contentType: "text/csv;charset=UTF-8",
          body: "\uFEFFid,createdAt,eventCategory,action,outcome\r\n1,2026-12-21T09:00:00Z,ACCESS_CONTROL,USER_CREATED,SUCCESS\r\n",
        });
      case "GET /api/v1/admin/compliance/tenant-export":
        return respond(200, makeTenantComplianceExport());
      case "GET /api/v1/admin/compliance/usage-meter":
        return respond(200, makeTenantUsageMeter());
      case "POST /api/v1/admin/tenants/onboard":
        return respond(201, makeOnboardTenantResponse());
      case "POST /api/v1/admin/compliance/offboard":
        return respond(200, makeTenantOffboardingReceipt());
      case "GET /api/v1/admin/ui-profile":
        return respond(200, this.tenantUiProfile);
      case "PUT /api/v1/admin/ui-profile": {
        const updateRequest = (body ?? {}) as {
          displayName?: string;
          brandAccentToken?: TenantUiProfileView["brandAccentToken"];
          landingHeadline?: string;
          landingSubheadline?: string;
          defaultHomeRoute?: TenantUiProfileView["defaultHomeRoute"];
          featureEntitlements?: Record<string, boolean>;
        };
        const nextEntitlements = {
          ...this.tenantUiProfile.featureEntitlements,
          ...(updateRequest.featureEntitlements ?? {}),
        };
        this.tenantUiProfile = {
          ...this.tenantUiProfile,
          displayName: updateRequest.displayName ?? this.tenantUiProfile.displayName,
          brandAccentToken: updateRequest.brandAccentToken ?? this.tenantUiProfile.brandAccentToken,
          landingHeadline: updateRequest.landingHeadline ?? this.tenantUiProfile.landingHeadline,
          landingSubheadline: updateRequest.landingSubheadline ?? this.tenantUiProfile.landingSubheadline,
          defaultHomeRoute: updateRequest.defaultHomeRoute ?? this.tenantUiProfile.defaultHomeRoute,
          featureEntitlements: nextEntitlements,
          source: "TENANT_DB_PROFILE",
          updatedBy: this.session?.email ?? "admin@settlebook.dev",
          updatedAt: "2026-12-22T08:15:00Z",
          version: this.tenantUiProfile.version + 1,
        };
        for (const [featureKey, enabled] of Object.entries(nextEntitlements)) {
          if (!enabled) {
            this.features = { ...this.features, [featureKey]: false };
          }
        }
        return respond(200, this.tenantUiProfile);
      }
      case "POST /api/v1/public/analytics/acquisition": {
        const acquisitionRequest = (body ?? {}) as {
          tenantCode?: string;
          anonymousVisitorId?: string;
          utmSource?: string | null;
          utmMedium?: string | null;
          utmCampaign?: string | null;
        };
        const tenantCode = (acquisitionRequest.tenantCode ?? "CHICKEN_KING").toUpperCase();
        const anonymousVisitorId = acquisitionRequest.anonymousVisitorId ?? "vis-e2e-default";
        const normalizedSource = (acquisitionRequest.utmSource ?? "direct").toLowerCase();
        const normalizedMedium = (acquisitionRequest.utmMedium ?? "none").toLowerCase();
        this.recordedAcquisitions.push({
          tenantCode,
          anonymousVisitorId,
          utmSource: normalizedSource,
          utmMedium: normalizedMedium,
          utmCampaign: acquisitionRequest.utmCampaign ?? null,
        });
        return respond(
          200,
          makeRecordPublicAcquisitionResponse({
            accepted: true,
            anonymousVisitorId,
            normalizedSource,
            normalizedMedium,
          })
        );
      }
      case "GET /api/v1/analytics/reports/acquisition-summary": {
        const requestedWindowDays = Number(query.days ?? "14");
        return respond(200, makeAcquisitionFunnelSummary({ windowDays: requestedWindowDays }));
      }
      case "POST /api/v1/analytics/events": {
        const req = body as { events?: { experimentKey?: string | null }[] } | null;
        const count = Array.isArray(req?.events) ? req.events.length : 0;
        const firstKey = req?.events?.[0]?.experimentKey ?? "dashboard_insight_layout";
        const assignedVariant = this.experiments[firstKey] ?? "control";
        return respond(
          200,
          makeIngestUxTelemetryResponse({
            acceptedCount: count,
            assignedExperimentKey: firstKey,
            assignedVariant,
          })
        );
      }
      case "GET /api/v1/analytics/tenants":
        return respond(200, [makeAnalyticsTenantScope()]);
      case "GET /api/v1/analytics/reports/tenant-bundle":
        return respond(
          200,
          makeTenantUxReportBundle({
            windowDays: Number(query.days ?? "14"),
            experiments: this.tenantExperiments.map((exp) =>
              makeTenantExperimentReportEntry({
                experiment: exp,
                control:
                  this.experimentControls[exp.experimentKey] ??
                  makeExperimentRolloutControl({
                    experimentKey: exp.experimentKey,
                    rolloutPercentage: exp.rolloutPercentage,
                  }),
                report: makeUxAbReport({ experimentKey: exp.experimentKey }),
              })
            ),
          })
        );
      case "GET /api/v1/analytics/experiments":
        return respond(200, this.tenantExperiments);
      case "POST /api/v1/analytics/experiments": {
        const req = (body ?? {}) as {
          experimentKey: string;
          name: string;
          hypothesis: string;
          targetRoute?: string | null;
          primaryConversionTrackId?: string | null;
          controlVariant?: string | null;
          treatmentVariant?: string | null;
          rolloutPercentage?: number | null;
          expiresAt?: string | null;
        };
        const rolloutPct = req.rolloutPercentage ?? 50;
        const status =
          rolloutPct === 100 ? "PROMOTED_TREATMENT" : rolloutPct === 0 ? "PAUSED" : "RUNNING";
        const created = makeTenantAbExperiment({
          id: uuid(982 + this.tenantExperiments.length),
          experimentKey: req.experimentKey,
          name: req.name,
          hypothesis: req.hypothesis,
          targetRoute: req.targetRoute && req.targetRoute.trim() !== "" ? req.targetRoute : "/",
          primaryConversionTrackId: req.primaryConversionTrackId ?? null,
          controlVariant: req.controlVariant && req.controlVariant.trim() !== "" ? req.controlVariant : "control",
          treatmentVariant:
            req.treatmentVariant && req.treatmentVariant.trim() !== "" ? req.treatmentVariant : "treatment",
          rolloutPercentage: rolloutPct,
          status,
          source: "TENANT_CUSTOM",
          expiresAt: req.expiresAt ?? null,
          createdBy: this.session?.email ?? "admin@settlebook.dev",
          updatedBy: this.session?.email ?? "admin@settlebook.dev",
        });
        this.tenantExperiments = [...this.tenantExperiments, created];
        this.experimentControls[created.experimentKey] = makeExperimentRolloutControl({
          experimentKey: created.experimentKey,
          rolloutPercentage: created.rolloutPercentage,
          status: created.status === "DRAFT" || created.status === "ARCHIVED" ? "PAUSED" : created.status,
          source: "TENANT_DB_OVERRIDE",
          reason: created.hypothesis,
          updatedBy: created.updatedBy,
        });
        this.experiments = {
          ...this.experiments,
          [created.experimentKey]: rolloutPct >= 50 ? created.treatmentVariant : created.controlVariant,
        };
        return respond(201, created);
      }
      case "GET /api/v1/analytics/reports/ab-summary": {
        const expKey = query.experimentKey ?? "dashboard_insight_layout";
        const exp = this.tenantExperiments.find((item) => item.experimentKey === expKey);
        const ctrl = exp?.controlVariant ?? "control";
        const trt = exp?.treatmentVariant ?? "treatment";
        const base = makeUxAbReport({ experimentKey: expKey });
        const [firstVariant, secondVariant] = base.variants;
        return respond(200, {
          ...base,
          variants: [
            ...(firstVariant ? [{ ...firstVariant, variant: ctrl }] : []),
            ...(secondVariant ? [{ ...secondVariant, variant: trt }] : []),
          ],
          comparison: {
            ...base.comparison,
            controlVariant: ctrl,
            treatmentVariant: trt,
          },
        });
      }
      case "GET /api/v1/analytics/reports/ab-summary.csv": {
        const expKey = query.experimentKey ?? "dashboard_insight_layout";
        return route.fulfill({
          status: 200,
          contentType: "text/csv;charset=UTF-8",
          body: `\uFEFFsection,key,variant_or_group,sessions\r\nVARIANT,${expKey},control,40\r\nVARIANT,${expKey},treatment,40\r\n`,
        });
      }
      case "GET /sim/chaos":
        return respond(200, this.chaos);
      case "PUT /sim/chaos": {
        const { erpFailureMode, failNextCount, latencyMs } = body as { erpFailureMode: ChaosSnapshot["erpFailureMode"]; failNextCount: number; latencyMs: number };
        this.chaos = { erpFailureMode, remainingFailures: failNextCount, latencyMs };
        return respond(200, this.chaos);
      }
      case "POST /sim/delivery/dispatch": {
        const { platformCode, duplicateCount } = body as { platformCode: string; duplicateCount: number };
        return respond(200, {
          platformCode,
          endpoint: `/webhooks/${platformCode.toLowerCase()}`,
          dispatchedCount: duplicateCount,
          statusCodes: Array.from({ length: duplicateCount }, (_, i) => (i === 0 ? 202 : 200)),
          responses: Array.from({ length: duplicateCount }, (_, i) => (i === 0 ? '{"status":"ACCEPTED"}' : '{"status":"DUPLICATE_IGNORED"}')),
        });
      }
      default: {
        const getPublicTenantPortalMatch = /^GET \/api\/v1\/public\/tenants\/([^/]+)$/.exec(key);
        if (getPublicTenantPortalMatch) {
          const rawCode = decodeURIComponent(getPublicTenantPortalMatch[1] ?? "");
          const normalizedCode = rawCode.trim().toUpperCase().replace(/-/g, "_");
          if (normalizedCode === "NONEXISTENT_BRAND_XYZ") {
            return respond(404, { detail: "Active tenant not found" });
          }
          return respond(200, makePublicTenantPortal({ tenantCode: normalizedCode }));
        }
        const patchExperimentMatch = /^PATCH \/api\/v1\/analytics\/experiments\/([^/]+)$/.exec(key);
        if (patchExperimentMatch) {
          const targetExperimentKey = decodeURIComponent(patchExperimentMatch[1] ?? "");
          const updatePayload = (body ?? {}) as {
            name?: string;
            hypothesis?: string;
            targetRoute?: string | null;
            primaryConversionTrackId?: string | null;
            expiresAt?: string | null;
            controlPayload?: Record<string, string> | null;
            treatmentPayload?: Record<string, string> | null;
          };
          const existingExperiment = this.tenantExperiments.find(
            (item) => item.experimentKey === targetExperimentKey
          );
          if (!existingExperiment) {
            return respond(400, { detail: "Unknown experimentKey" });
          }
          const updatedExperiment: TenantAbExperimentView = {
            ...existingExperiment,
            name: updatePayload.name ?? existingExperiment.name,
            hypothesis: updatePayload.hypothesis ?? existingExperiment.hypothesis,
            targetRoute:
              updatePayload.targetRoute && updatePayload.targetRoute.trim() !== ""
                ? updatePayload.targetRoute
                : existingExperiment.targetRoute,
            primaryConversionTrackId:
              updatePayload.primaryConversionTrackId === undefined
                ? existingExperiment.primaryConversionTrackId
                : updatePayload.primaryConversionTrackId,
            expiresAt:
              updatePayload.expiresAt === undefined
                ? existingExperiment.expiresAt
                : updatePayload.expiresAt,
            controlPayload: updatePayload.controlPayload ?? existingExperiment.controlPayload,
            treatmentPayload: updatePayload.treatmentPayload ?? existingExperiment.treatmentPayload,
            updatedBy: this.session?.email ?? "admin@settlebook.dev",
            updatedAt: "2026-12-22T06:30:00Z",
            version: existingExperiment.version + 1,
          };
          this.tenantExperiments = this.tenantExperiments.map((item) =>
            item.experimentKey === targetExperimentKey ? updatedExperiment : item
          );
          return respond(200, updatedExperiment);
        }
        const archiveExperimentMatch = /^POST \/api\/v1\/analytics\/experiments\/([^/]+)\/archive$/.exec(key);
        if (archiveExperimentMatch) {
          const targetExperimentKey = decodeURIComponent(archiveExperimentMatch[1] ?? "");
          const existingExperiment = this.tenantExperiments.find(
            (item) => item.experimentKey === targetExperimentKey
          );
          if (!existingExperiment) {
            return respond(400, { detail: "Unknown experimentKey" });
          }
          const archivedExperiment: TenantAbExperimentView = {
            ...existingExperiment,
            rolloutPercentage: 0,
            status: "ARCHIVED",
            updatedBy: this.session?.email ?? "admin@settlebook.dev",
            updatedAt: "2026-12-22T06:35:00Z",
            version: existingExperiment.version + 1,
          };
          this.tenantExperiments = this.tenantExperiments.map((item) =>
            item.experimentKey === targetExperimentKey ? archivedExperiment : item
          );
          this.experiments = Object.fromEntries(
            Object.entries(this.experiments).filter(([entryKey]) => entryKey !== targetExperimentKey)
          );
          return respond(200, archivedExperiment);
        }
        const restoreExperimentMatch = /^POST \/api\/v1\/analytics\/experiments\/([^/]+)\/restore$/.exec(key);
        if (restoreExperimentMatch) {
          const targetExperimentKey = decodeURIComponent(restoreExperimentMatch[1] ?? "");
          const lifecycleRequest = (body ?? {}) as { rolloutPercentage?: number | null };
          const restoredRollout = lifecycleRequest.rolloutPercentage ?? 50;
          const existingExperiment = this.tenantExperiments.find(
            (item) => item.experimentKey === targetExperimentKey
          );
          if (!existingExperiment) {
            return respond(400, { detail: "Unknown experimentKey" });
          }
          const restoredStatus =
            restoredRollout === 100
              ? "PROMOTED_TREATMENT"
              : restoredRollout === 0
                ? "PAUSED"
                : "RUNNING";
          const restoredExperiment: TenantAbExperimentView = {
            ...existingExperiment,
            rolloutPercentage: restoredRollout,
            status: restoredStatus,
            updatedBy: this.session?.email ?? "admin@settlebook.dev",
            updatedAt: "2026-12-22T06:40:00Z",
            version: existingExperiment.version + 1,
          };
          this.tenantExperiments = this.tenantExperiments.map((item) =>
            item.experimentKey === targetExperimentKey ? restoredExperiment : item
          );
          this.experiments = {
            ...this.experiments,
            [targetExperimentKey]:
              restoredRollout >= 50
                ? existingExperiment.treatmentVariant
                : existingExperiment.controlVariant,
          };
          return respond(200, restoredExperiment);
        }
        const getExpControl = /^GET \/api\/v1\/analytics\/experiments\/([^/]+)\/control$/.exec(key);
        if (getExpControl) {
          const expKey = decodeURIComponent(getExpControl[1] ?? "");
          const control =
            this.experimentControls[expKey] ?? makeExperimentRolloutControl({ experimentKey: expKey });
          return respond(200, control);
        }
        const putExpControl = /^PUT \/api\/v1\/analytics\/experiments\/([^/]+)\/control$/.exec(key);
        if (putExpControl) {
          const expKey = decodeURIComponent(putExpControl[1] ?? "");
          const req = (body ?? {}) as { action?: string; rolloutPercentage?: number | null; reason?: string | null };
          const action = req.action ?? "SET_ROLLOUT";
          const pct =
            action === "PROMOTE_TREATMENT"
              ? 100
              : action === "ROLLBACK_CONTROL" || action === "PAUSE"
                ? 0
                : Math.max(0, Math.min(100, req.rolloutPercentage ?? 50));
          const status =
            action === "PROMOTE_TREATMENT"
              ? "PROMOTED_TREATMENT"
              : action === "ROLLBACK_CONTROL"
                ? "ROLLED_BACK_CONTROL"
                : action === "PAUSE"
                  ? "PAUSED"
                  : "RUNNING";
          const prev =
            this.experimentControls[expKey] ?? makeExperimentRolloutControl({ experimentKey: expKey });
          const next: ExperimentRolloutControlView = {
            ...prev,
            experimentKey: expKey,
            rolloutPercentage: pct,
            status,
            source: "TENANT_DB_OVERRIDE",
            reason: req.reason ?? null,
            updatedBy: this.session?.email ?? "admin@settlebook.dev",
            updatedAt: "2026-12-22T04:20:00Z",
            version: prev.version + 1,
          };
          this.experimentControls[expKey] = next;
          this.tenantExperiments = this.tenantExperiments.map((item) =>
            item.experimentKey === expKey
              ? { ...item, rolloutPercentage: pct, status, version: next.version }
              : item
          );
          const expMeta = this.tenantExperiments.find((item) => item.experimentKey === expKey);
          const ctrlVariant = expMeta?.controlVariant ?? "control";
          const trtVariant = expMeta?.treatmentVariant ?? "treatment";
          if (pct === 100) {
            this.experiments = { ...this.experiments, [expKey]: trtVariant };
          } else if (pct === 0) {
            this.experiments = { ...this.experiments, [expKey]: ctrlVariant };
          }
          return respond(200, next);
        }
        const orderDetail = /^GET \/api\/v1\/orders\/([^/]+)$/.exec(key);
        if (orderDetail) {
          const orderId = decodeURIComponent(orderDetail[1] ?? "");
          const found = this.orders.find((o) => o.id === orderId) ?? this.orders[0];
          return respond(200, makeOrderDetail({ order: found ?? makeOrderSummary({ id: orderId }) }));
        }
        const partialRefund = /^POST \/api\/v1\/orders\/([^/]+)\/partial-refund$/.exec(key);
        if (partialRefund) {
          const orderId = decodeURIComponent(partialRefund[1] ?? "");
          const req = body as { businessDate: string; refundAmountKrw: number; reason: string };
          return respond(
            200,
            makePartialRefundResult({
              orderId,
              businessDate: req.businessDate,
              refundAmountKrw: req.refundAmountKrw,
            })
          );
        }
        const replay = /^POST \/api\/v1\/vouchers\/([^/]+)\/replay$/.exec(key);
        if (replay) {
          const id = decodeURIComponent(replay[1] ?? "");
          this.vouchers = this.vouchers.map((v) => (v.id === id ? { ...v, status: "SENT", lastError: null, externalVoucherNo: "ERP-REPLAYED" } : v));
          return respond(200, { voucherId: id, status: "SENT", externalVoucherNo: "ERP-REPLAYED", error: null });
        }
        const patchStore = /^PATCH \/api\/v1\/admin\/stores\/([^/]+)$/.exec(key);
        if (patchStore) {
          const id = decodeURIComponent(patchStore[1] ?? "");
          const req = body as { name: string; businessRegistrationNo: string; status: "ACTIVE" | "INACTIVE" | "CLOSED" };
          const updated = makeAdminStore({ id, name: req.name, businessRegistrationNo: req.businessRegistrationNo, status: req.status });
          this.adminStores = this.adminStores.map((s) => (s.id === id ? updated : s));
          return respond(200, updated);
        }
        const revokeSession = /^DELETE \/api\/v1\/auth\/sessions\/([^/]+)$/.exec(key);
        if (revokeSession) {
          const familyId = decodeURIComponent(revokeSession[1] ?? "");
          this.activeSessions = this.activeSessions.filter((s) => s.familyId !== familyId);
          return respond(204);
        }
        const unlockUser = /^POST \/api\/v1\/admin\/users\/([^/]+)\/unlock$/.exec(key);
        if (unlockUser) {
          const id = decodeURIComponent(unlockUser[1] ?? "");
          const existing = this.adminUsers.find((u) => u.id === id) ?? makeAdminUser({ id });
          const updated = { ...existing, failedLoginAttempts: 0, locked: false, lockedUntil: null };
          this.adminUsers = this.adminUsers.map((u) => (u.id === id ? updated : u));
          return respond(200, updated);
        }
        const resetUserMfa = /^POST \/api\/v1\/admin\/users\/([^/]+)\/reset-mfa$/.exec(key);
        if (resetUserMfa) {
          const id = decodeURIComponent(resetUserMfa[1] ?? "");
          const existing = this.adminUsers.find((u) => u.id === id) ?? makeAdminUser({ id });
          const updated = { ...existing, totpEnabled: false };
          this.adminUsers = this.adminUsers.map((u) => (u.id === id ? updated : u));
          return respond(200, updated);
        }
        const patchUser = /^PATCH \/api\/v1\/admin\/users\/([^/]+)$/.exec(key);
        if (patchUser) {
          const id = decodeURIComponent(patchUser[1] ?? "");
          const req = body as { role: "TENANT_ADMIN" | "FINANCE_VIEWER"; enabled: boolean };
          const existing = this.adminUsers.find((u) => u.id === id) ?? makeAdminUser({ id });
          const updated = { ...existing, role: req.role, enabled: req.enabled };
          this.adminUsers = this.adminUsers.map((u) => (u.id === id ? updated : u));
          return respond(200, updated);
        }
        this.unhandled.push(`${key}${url.search}`);
        return respond(501, { detail: `unmocked ${key}` });
      }
    }
  }
}
