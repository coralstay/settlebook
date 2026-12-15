// ---
// title: frontend/e2e/support/mock-backend.ts
// description: 'Playwright 네트워크 가로채기로 Settlebook 백엔드·외부 시뮬레이터 API를 상태 있게 흉내 내는 모의 서버'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 브라우저 종단간 테스트를 결정적으로 돌리려면 PostgreSQL·Pub/Sub·Spring 백엔드 없이도 화면이 부르는 모든 API에
//   일관된 응답을 줘야 하고, 화면이 보낸 요청(경로·쿼리·본문·토큰)을 그대로 검사할 수 있어야 한다.
// [동작] 입력: 브라우저의 /api/·/sim/ 요청 → 처리: page.route로 가로채 메서드+경로로 분기, 인증 API 외에는 Bearer 토큰을
//   검사하고, 규칙 생성·전표 재전송·대사 실행·카오스 변경은 내부 상태를 바꿔 다음 조회에 반영 → 출력: JSON 응답, requests 기록,
//   모르는 요청은 501 응답과 unhandled 기록(테스트 종료 시 0건이어야 함).
// [확인] e2e/**/*.spec.ts 전체가 이 모의 서버로 통과하고, 각 테스트 끝에서 unhandled가 비어 있는지 단언한다.
// [한계] 응답 모양은 src/api/types.ts 타입에 묶여 있을 뿐 실제 백엔드와 대조하지 않는다(OpenAPI 스냅샷 테스트가 담당).

import type { Page, Route } from "@playwright/test";
import type {
  AuthSession,
  CapabilitiesView,
  ChaosSnapshot,
  CircuitBreakerStatus,
  DailySettlementView,
  KeysetLedgerPage,
  ReconciliationRunView,
  RuleSnapshot,
  SettlementCalculationResult,
  SettlementRuleSpec,
  StoreView,
  VoucherView,
} from "../../src/api/types";
import {
  makeCircuitBreaker,
  makeDaily,
  makeEntry,
  makeLine,
  makePage,
  makeRecon,
  makeRule,
  makeRuleSpec,
  makeSession,
  makeVoucher,
} from "../../src/test/builders";

export interface RecordedRequest {
  method: string;
  path: string;
  query: Record<string, string>;
  body: unknown;
}

const ACCESS_TOKEN = "e2e-access-token";

export class MockBackend {
  readonly requests: RecordedRequest[] = [];
  readonly unhandled: string[] = [];

  session: AuthSession | null = makeSession({ accessToken: ACCESS_TOKEN, expiresAt: "2026-12-15T03:15:00Z" });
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
  stores: StoreView[] = [
    { id: "s1", storeCode: "CK-GANGNAM", name: "강남직영점", businessNumber: "111-11-11111", status: "ACTIVE" },
    { id: "s2", storeCode: "CK-HONGDAE", name: "홍대가맹점", businessNumber: "222-22-22222", status: "ACTIVE" },
  ];
  daily: DailySettlementView[] = [
    makeDaily({ id: "d1", businessDate: "2026-12-14", storeName: "강남직영점", platformCode: "COUPANG_EATS_SIM", grossSalesKrw: 30_000, netSettlementKrw: 24_000 }),
    makeDaily({ id: "d2", businessDate: "2026-12-14", storeName: "홍대가맹점", platformCode: "BAEMIN_SIM", grossSalesKrw: 90_000, netSettlementKrw: 72_000 }),
    makeDaily({ id: "d3", businessDate: "2026-12-03", storeName: "강남직영점", platformCode: "BAEMIN_SIM", grossSalesKrw: 50_000, netSettlementKrw: 40_000 }),
  ];
  /** 키: `${cursorDate}|${cursorId}` (첫 페이지는 "|"). */
  ledgerPages = new Map<string, KeysetLedgerPage>([
    [
      "|",
      makePage(
        [
          makeEntry({
            id: "e-14",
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
        { hasNext: true, nextCursorDate: "2026-12-10", nextCursorId: "e-10" }
      ),
    ],
    ["2026-12-10|e-10", makePage([makeEntry({ id: "e-09", businessDate: "2026-12-09", description: "둘째 페이지 분개" })])],
  ]);
  recons: ReconciliationRunView[] = [
    makeRecon({ id: "r-14", businessDate: "2026-12-14", status: "MISMATCHED", discrepancyKrw: 1_500, details: { pendingVoucherCount: 1, failedVoucherCount: 1, deadLetterVoucherCount: 0, ledgerOriginalKrw: 101_500, ledgerReversalKrw: 0 } }),
    makeRecon({ id: "r-13", businessDate: "2026-12-13" }),
  ];
  rules: RuleSnapshot[] = [
    makeRule({ id: "rule-2", version: 2, effectiveFrom: "2026-12-10T00:00:00Z", ruleSpec: makeRuleSpec({ businessDayCutoffHour: 5 }) }),
    makeRule({ id: "rule-1", version: 1, effectiveFrom: "2026-12-01T00:00:00Z" }),
  ];
  vouchers: VoucherView[] = [
    makeVoucher({ id: "v-failed", businessDate: "2026-12-14", status: "FAILED", externalVoucherNo: null, sentAt: null, lastError: "HTTP 503 from ERP", attemptCount: 3 }),
    makeVoucher({ id: "v-sent", businessDate: "2026-12-13", status: "SENT", externalVoucherNo: "ERP-0001" }),
  ];
  circuitBreaker: CircuitBreakerStatus = makeCircuitBreaker();
  chaos: ChaosSnapshot = { erpFailureMode: "NONE", remainingFailures: 0, latencyMs: 0 };

  async install(page: Page): Promise<void> {
    await page.route(/\/(api|sim)\//, (route) => this.handle(route));
  }

  requestsTo(method: string, path: string): RecordedRequest[] {
    return this.requests.filter((r) => r.method === method && r.path === path);
  }

  private roleFor(email: string): AuthSession["role"] {
    return email.startsWith("viewer@") ? "FINANCE_VIEWER" : "TENANT_ADMIN";
  }

  private async handle(route: Route): Promise<void> {
    const request = route.request();
    const url = new URL(request.url());
    const method = request.method();
    const body: unknown = request.postData() ? request.postDataJSON() : null;
    this.requests.push({ method, path: url.pathname, query: Object.fromEntries(url.searchParams), body });

    const json = (status: number, payload: unknown) =>
      route.fulfill({ status, contentType: "application/json", body: JSON.stringify(payload) });
    const isAuthApi = url.pathname.startsWith("/api/v1/auth/");
    const isApi = url.pathname.startsWith("/api/");
    if (isApi && !isAuthApi && request.headers().authorization !== `Bearer ${ACCESS_TOKEN}`) {
      return json(401, { detail: "missing or wrong bearer token" });
    }

    const key = `${method} ${url.pathname}`;
    switch (key) {
      case "POST /api/v1/auth/refresh":
        return this.session ? json(200, this.session) : json(401, { detail: "No refresh cookie" });
      case "POST /api/v1/auth/login": {
        const { email } = body as { email: string };
        this.session = makeSession({ accessToken: ACCESS_TOKEN, email, role: this.roleFor(email), expiresAt: "2026-12-15T03:15:00Z" });
        return json(200, this.session);
      }
      case "POST /api/v1/auth/logout":
        this.session = null;
        return route.fulfill({ status: 204 });
      case "GET /api/v1/capabilities": {
        const view: CapabilitiesView = {
          environment: this.environment,
          tenantId: "tenant-1",
          role: this.session?.role ?? "FINANCE_VIEWER",
          features: this.features,
          releaseFlags: [],
        };
        return json(200, view);
      }
      case "GET /api/v1/reports/stores":
        return json(200, this.stores);
      case "GET /api/v1/reports/daily-settlements":
        return json(200, this.daily);
      case "GET /api/v1/reports/ledgers": {
        const page = this.ledgerPages.get(`${url.searchParams.get("cursorDate") ?? ""}|${url.searchParams.get("cursorId") ?? ""}`);
        return page ? json(200, page) : json(400, { detail: "unknown cursor" });
      }
      case "GET /api/v1/reconciliations":
        return json(200, this.recons);
      case "POST /api/v1/reconciliations/run": {
        const { businessDate } = body as { businessDate: string };
        const run = makeRecon({ id: `r-run-${String(this.recons.length)}`, businessDate, status: "MATCHED" });
        this.recons = [run, ...this.recons];
        return json(200, run);
      }
      case "GET /api/v1/rules":
        return json(200, this.rules);
      case "POST /api/v1/rules": {
        const { effectiveFrom, ruleSpec } = body as { effectiveFrom: string; ruleSpec: SettlementRuleSpec };
        const version = (this.rules[0]?.version ?? 0) + 1;
        const created = makeRule({ id: `rule-${String(version)}`, version, effectiveFrom, ruleSpec });
        this.rules = [created, ...this.rules];
        return json(201, created);
      }
      case "POST /api/v1/rules/preview":
        return json(200, PREVIEW);
      case "GET /api/v1/vouchers": {
        const status = url.searchParams.get("status");
        return json(200, status ? this.vouchers.filter((v) => v.status === status) : this.vouchers);
      }
      case "POST /api/v1/vouchers/replay-failed": {
        const replayed = this.vouchers.filter((v) => v.status !== "SENT");
        this.vouchers = this.vouchers.map((v) => ({ ...v, status: "SENT", lastError: null }));
        return json(200, replayed.map((v) => ({ voucherId: v.id, status: "SENT" })));
      }
      case "GET /api/v1/vouchers/circuit-breaker":
        return json(200, this.circuitBreaker);
      case "GET /sim/chaos":
        return json(200, this.chaos);
      case "PUT /sim/chaos": {
        const { erpFailureMode, failNextCount, latencyMs } = body as { erpFailureMode: ChaosSnapshot["erpFailureMode"]; failNextCount: number; latencyMs: number };
        this.chaos = { erpFailureMode, remainingFailures: failNextCount, latencyMs };
        return json(200, this.chaos);
      }
      case "POST /sim/delivery/dispatch": {
        const { platformCode, duplicateCount } = body as { platformCode: string; duplicateCount: number };
        return json(200, {
          platformCode,
          endpoint: `/webhooks/${platformCode.toLowerCase()}`,
          dispatchedCount: duplicateCount,
          statusCodes: Array.from({ length: duplicateCount }, (_, i) => (i === 0 ? 202 : 200)),
          responses: Array.from({ length: duplicateCount }, (_, i) => (i === 0 ? '{"status":"ACCEPTED"}' : '{"status":"DUPLICATE_IGNORED"}')),
        });
      }
      default: {
        const replay = /^POST \/api\/v1\/vouchers\/([^/]+)\/replay$/.exec(key);
        if (replay) {
          const id = decodeURIComponent(replay[1] ?? "");
          this.vouchers = this.vouchers.map((v) => (v.id === id ? { ...v, status: "SENT", lastError: null, externalVoucherNo: "ERP-REPLAYED" } : v));
          return json(200, { voucherId: id, status: "SENT" });
        }
        this.unhandled.push(`${key}${url.search}`);
        return json(501, { detail: `unmocked ${key}` });
      }
    }
  }
}

const PREVIEW: SettlementCalculationResult = {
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
};
