// ---
// title: frontend/src/api/client.ts
// description: 'Settlebook 백엔드 및 외부 시뮬레이터의 타입 안전 HTTP API 클라이언트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] Next.js 운영 콘솔의 6개 업무 화면이 백엔드 16개 엔드포인트와 외부 시뮬레이터를 일관된
//   TypeScript 타입 계약, HttpOnly 쿠키 리프레시, RFC 9457 오류 파싱 규칙으로 호출하기 위해 단일 클라이언트로 분리한다.
// [동작] requestJson()이 credentials: "include"와 Bearer 토큰을 부착해 fetch를 수행하고,
//   오류 응답의 detail/message/title 필드를 추출해 예외로 변환한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실제 GKE 배포 공인 주소 종단 간 호출로 검증한다.
// [한계] 클라이언트 측 요청 취소(AbortController)와 오프라인 큐잉은 제공하지 않으며,
//   동일 출처(/api, /sim) 프록시 또는 NEXT_PUBLIC_* 환경 변수 설정을 전제로 동작한다.

export interface AuthSession {
  accessToken: string;
  tokenType: string;
  expiresAt: string;
  userId: string;
  tenantId: string | null;
  email: string;
  role: "SUPER_ADMIN" | "TENANT_ADMIN" | "FINANCE_VIEWER";
}

export interface StoreView {
  id: string;
  storeCode: string;
  name: string;
  businessNumber: string;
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
    tiers: Array<{ upToMonthlySalesKrw: number; rateBps: number }>;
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

export interface ReconciliationRunView {
  id: string;
  businessDate: string;
  status: "MATCHED" | "MISMATCHED";
  platformTotalKrw: number;
  ledgerTotalKrw: number;
  erpVoucherTotalKrw: number;
  discrepancyKrw: number;
  details: Record<string, number>;
  executedAt: string;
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

export interface CircuitBreakerStatus {
  name: string;
  state: "CLOSED" | "OPEN" | "HALF_OPEN" | string;
  failureRate: number;
  failedCalls: number;
  successfulCalls: number;
  notPermittedCalls: number;
}

export interface ChaosSnapshot {
  erpFailureMode: "NONE" | "HTTP_503" | "HTTP_429" | "TIMEOUT";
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

const API_BASE = process.env.NEXT_PUBLIC_API_BASE_URL ?? "";
const SIM_BASE = process.env.NEXT_PUBLIC_SIM_BASE_URL ?? "";

async function requestJson<T>(
  url: string,
  options: RequestInit = {},
  accessToken?: string
): Promise<T> {
  const headers = new Headers(options.headers);
  if (options.body && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  if (accessToken) {
    headers.set("Authorization", `Bearer ${accessToken}`);
  }
  const resp = await fetch(url, {
    ...options,
    headers,
    credentials: "include",
  });
  if (!resp.ok) {
    const text = await resp.text();
    let detail = text || `HTTP ${resp.status}`;
    try {
      const parsed = JSON.parse(text) as { detail?: string; title?: string; message?: string };
      detail = parsed.detail ?? parsed.message ?? parsed.title ?? detail;
    } catch {
      // keep raw body text
    }
    throw new Error(detail);
  }
  if (resp.status === 204) {
    return undefined as T;
  }
  return (await resp.json()) as T;
}

export const apiClient = {
  login(email: string, password: string): Promise<AuthSession> {
    return requestJson<AuthSession>(`${API_BASE}/api/v1/auth/login`, {
      method: "POST",
      body: JSON.stringify({ email, password }),
    });
  },
  refresh(): Promise<AuthSession> {
    return requestJson<AuthSession>(`${API_BASE}/api/v1/auth/refresh`, {
      method: "POST",
    });
  },
  logout(): Promise<void> {
    return requestJson<void>(`${API_BASE}/api/v1/auth/logout`, {
      method: "POST",
    });
  },
  listStores(token: string): Promise<StoreView[]> {
    return requestJson<StoreView[]>(`${API_BASE}/api/v1/reports/stores`, {}, token);
  },
  listRules(token: string): Promise<RuleSnapshot[]> {
    return requestJson<RuleSnapshot[]>(`${API_BASE}/api/v1/rules`, {}, token);
  },
  createRuleVersion(
    token: string,
    effectiveFrom: string,
    ruleSpec: SettlementRuleSpec
  ): Promise<RuleSnapshot> {
    return requestJson<RuleSnapshot>(
      `${API_BASE}/api/v1/rules`,
      {
        method: "POST",
        body: JSON.stringify({ effectiveFrom, ruleSpec }),
      },
      token
    );
  },
  previewSettlement(
    token: string,
    sampleOrder: Record<string, unknown>,
    overrideRuleSpec?: SettlementRuleSpec
  ): Promise<SettlementCalculationResult> {
    return requestJson<SettlementCalculationResult>(
      `${API_BASE}/api/v1/rules/preview`,
      {
        method: "POST",
        body: JSON.stringify({ sampleOrder, overrideRuleSpec }),
      },
      token
    );
  },
  listDailySettlements(token: string, from: string, to: string): Promise<DailySettlementView[]> {
    const params = new URLSearchParams({ from, to });
    return requestJson<DailySettlementView[]>(
      `${API_BASE}/api/v1/reports/daily-settlements?${params}`,
      {},
      token
    );
  },
  listLedgersKeyset(
    token: string,
    from: string,
    to: string,
    cursorDate?: string | null,
    cursorId?: string | null,
    limit = 15
  ): Promise<KeysetLedgerPage> {
    const params = new URLSearchParams({ from, to, limit: String(limit) });
    if (cursorDate && cursorId) {
      params.set("cursorDate", cursorDate);
      params.set("cursorId", cursorId);
    }
    return requestJson<KeysetLedgerPage>(`${API_BASE}/api/v1/reports/ledgers?${params}`, {}, token);
  },
  runReconciliation(token: string, businessDate: string): Promise<ReconciliationRunView> {
    return requestJson<ReconciliationRunView>(
      `${API_BASE}/api/v1/reconciliations/run`,
      {
        method: "POST",
        body: JSON.stringify({ businessDate }),
      },
      token
    );
  },
  listReconciliations(token: string): Promise<ReconciliationRunView[]> {
    return requestJson<ReconciliationRunView[]>(`${API_BASE}/api/v1/reconciliations`, {}, token);
  },
  listVouchers(token: string, status?: string): Promise<VoucherView[]> {
    const qs = status ? `?status=${encodeURIComponent(status)}` : "";
    return requestJson<VoucherView[]>(`${API_BASE}/api/v1/vouchers${qs}`, {}, token);
  },
  replayVoucher(token: string, voucherId: string): Promise<unknown> {
    return requestJson(`${API_BASE}/api/v1/vouchers/${voucherId}/replay`, { method: "POST" }, token);
  },
  replayFailedVouchers(token: string): Promise<unknown[]> {
    return requestJson<unknown[]>(`${API_BASE}/api/v1/vouchers/replay-failed`, { method: "POST" }, token);
  },
  circuitBreakerStatus(token: string): Promise<CircuitBreakerStatus> {
    return requestJson<CircuitBreakerStatus>(`${API_BASE}/api/v1/vouchers/circuit-breaker`, {}, token);
  },
  getChaosState(): Promise<ChaosSnapshot> {
    return requestJson<ChaosSnapshot>(`${SIM_BASE}/sim/chaos`);
  },
  setChaosState(
    erpFailureMode: ChaosSnapshot["erpFailureMode"],
    failNextCount: number,
    latencyMs = 0
  ): Promise<ChaosSnapshot> {
    return requestJson<ChaosSnapshot>(`${SIM_BASE}/sim/chaos`, {
      method: "PUT",
      body: JSON.stringify({ erpFailureMode, failNextCount, latencyMs }),
    });
  },
  dispatchSimulatedWebhook(payload: Record<string, unknown>): Promise<DispatchResult> {
    return requestJson<DispatchResult>(`${SIM_BASE}/sim/delivery/dispatch`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },
};
