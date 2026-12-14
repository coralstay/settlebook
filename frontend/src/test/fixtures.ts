// ---
// title: frontend/src/test/fixtures.ts
// description: '화면 회귀 테스트용 API 응답 픽스처 생성기·useAuth 모의 값·표 읽기 도우미'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 화면별 회귀 테스트가 같은 API 응답 모양과 인증 컨텍스트를 반복 작성하면 타입 변경 시 테스트마다 어긋나므로,
//   api/types.ts 타입에 묶인 생성기 한 곳에서 만든다.
// [동작] make*() 생성기가 기본값에 덮어쓸 필드만 합쳐 응답 객체를 돌려주고, authValue()가 useAuth 반환값을,
//   headerTexts()·bodyRows()가 표의 머리글·본문 행 텍스트를 화면 순서대로 돌려준다.
// [확인] 이 파일을 쓰는 *.test.tsx 전체가 npx vitest run에서 통과하는 것으로 확인한다.
// [한계] 서버 응답의 실제 정렬은 백엔드 저장소 테스트가 보장하며, 여기서는 그 순서를 받은 화면 동작만 다룬다.

import { vi } from "vitest";
import type {
  AuthSession,
  CircuitBreakerStatus,
  DailySettlementView,
  KeysetLedgerPage,
  LedgerEntryView,
  LedgerLineView,
  ReconciliationRunView,
  RuleSnapshot,
  SettlementRuleSpec,
  VoucherView,
} from "@/api/types";
import type { useAuth } from "@/components/auth-provider";

type AuthValue = ReturnType<typeof useAuth>;

export function makeSession(overrides: Partial<AuthSession> = {}): AuthSession {
  return {
    accessToken: "access-token",
    tokenType: "Bearer",
    expiresAt: "2026-12-15T00:15:00Z",
    userId: "user-1",
    tenantId: "tenant-1",
    email: "admin@settlebook.dev",
    role: "TENANT_ADMIN",
    ...overrides,
  };
}

export function authValue(overrides: Partial<AuthValue> = {}): AuthValue {
  return {
    session: makeSession(),
    capabilities: null,
    hydrating: false,
    canWrite: true,
    hasFeature: () => true,
    toasts: [],
    login: vi.fn(() => Promise.resolve()),
    logout: vi.fn(() => Promise.resolve()),
    notify: vi.fn(),
    dismissToast: vi.fn(),
    ...overrides,
  };
}

export function makeDaily(overrides: Partial<DailySettlementView> = {}): DailySettlementView {
  return {
    id: "daily-1",
    storeId: "store-1",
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
    id: "entry-1",
    storeId: "store-1",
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
    id: "voucher-1",
    businessDate: "2026-12-14",
    ledgerEntryId: "entry-1",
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
    id: "recon-1",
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
    id: "rule-1",
    tenantId: "tenant-1",
    version: 1,
    effectiveFrom: "2026-12-01T00:00:00Z",
    ruleSpec: makeRuleSpec(),
    ...overrides,
  };
}

export function headerTexts(table: HTMLElement): string[] {
  return [...table.querySelectorAll("thead th")].map((th) => th.textContent.trim());
}

export function bodyRows(table: HTMLElement): HTMLTableRowElement[] {
  return [...table.querySelectorAll<HTMLTableRowElement>("tbody > tr")];
}

export function firstCellTexts(table: HTMLElement): string[] {
  return bodyRows(table).map((row) => row.cells[0]?.textContent.trim() ?? "");
}
