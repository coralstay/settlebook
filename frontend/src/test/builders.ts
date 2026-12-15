// ---
// title: frontend/src/test/builders.ts
// description: 'Vitest·Playwright 공용 API 응답 생성기(테스트 러너 의존성 없음)'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 컴포넌트 테스트(Vitest)와 브라우저 종단간 테스트(Playwright)가 같은 API 응답 모양을 써야 타입 변경 시 둘이 함께
//   깨지는데, 기존 fixtures.ts는 vitest를 가져와 Playwright에서 불러올 수 없었다.
// [동작] make*() 생성기가 api/types.ts 타입의 기본값(식별자는 uuid(), 계약 형식 준수)에 덮어쓸 필드만 합쳐 응답 객체를 돌려준다. 런너 모듈은 가져오지 않는다.
// [확인] src/test/builders.contract.test.ts가 모든 생성기 출력을 계약 스키마로 검사하고, src/**/*.test.tsx(Vitest)와 e2e/**/*.spec.ts(Playwright)가 이 파일을 함께 쓰며 둘 다 통과한다.
// [한계] 서버 응답의 실제 정렬은 백엔드 저장소 테스트가 보장하며, 여기서는 그 순서를 받은 화면 동작만 다룬다.

import type {
  AuthSession,
  CapabilitiesView,
  CircuitBreakerStatus,
  DailySettlementView,
  KeysetLedgerPage,
  LedgerEntryView,
  LedgerLineView,
  ReconciliationRunView,
  RuleSnapshot,
  SettlementCalculationResult,
  SettlementRuleSpec,
  StoreView,
  VoucherView,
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
