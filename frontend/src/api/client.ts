export interface AuthSession {
  accessToken: string;
  tokenType: string;
  expiresAt: string;
  userId: string;
  tenantId: string | null;
  email: string;
  role: "SUPER_ADMIN" | "TENANT_ADMIN" | "FINANCE_VIEWER";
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

const API_BASE = import.meta.env.VITE_API_BASE_URL ?? "";
const SIM_BASE = import.meta.env.VITE_SIM_BASE_URL ?? "";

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
      // keep raw text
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
    cursorId?: string | null
  ): Promise<KeysetLedgerPage> {
    const params = new URLSearchParams({ from, to, limit: "15" });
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
    failNextCount: number
  ): Promise<ChaosSnapshot> {
    return requestJson<ChaosSnapshot>(`${SIM_BASE}/sim/chaos`, {
      method: "PUT",
      body: JSON.stringify({ erpFailureMode, failNextCount, latencyMs: 0 }),
    });
  },
  dispatchSimulatedWebhook(payload: Record<string, unknown>): Promise<unknown> {
    return requestJson(`${SIM_BASE}/sim/delivery/dispatch`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },
};
