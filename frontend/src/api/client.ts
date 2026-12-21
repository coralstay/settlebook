// ---
// title: frontend/src/api/client.ts
// description: 'Settlebook 백엔드 및 외부 시뮬레이터의 타입 안전 HTTP API 클라이언트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] Next.js 운영 콘솔의 6개 업무 화면이 백엔드 16개 엔드포인트와 외부 시뮬레이터를 일관된
//   TypeScript 타입 계약, HttpOnly 쿠키 리프레시, RFC 9457 오류 파싱 규칙으로 호출하기 위해 단일 클라이언트로 분리한다.
// [동작] requestJson()이 호출자 AbortSignal과 기본 15초 타임아웃(AbortSignal.any)을 합성해 fetch를 수행하고,
//   429/503 Retry-After 안내·비정상 200 비-JSON 차단·401 단일 실행(single-flight) 및 navigator.locks 토큰 갱신을 제공한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실제 GKE 배포 공인 주소 종단 간 호출로 검증한다.
// [한계] 오프라인 요청 큐잉이나 네트워크 단절 시 지수 백오프 자동 재전송은 제공하지 않으며,
//   동일 출처(/api, /sim) 프록시 또는 NEXT_PUBLIC_* 환경 변수 설정을 전제로 동작한다.

import type {
  AccountSecurityProfileView,
  AccountingPeriodEventView,
  AccountingPeriodStatusView,
  ActiveSessionView,
  AdminStoreView,
  AdminUserView,
  AuthSession,
  CapabilitiesView,
  ChaosSnapshot,
  CircuitBreakerStatus,
  ConcurrencyLabExperimentId,
  ConcurrencyLabHistoryPageView,
  ConcurrencyLabRunRecordView,
  ConcurrencyLabVariantId,
  DailyBatchGenerationResult,
  DailySettlementView,
  DispatchResult,
  ExperimentCliCommandId,
  ExperimentExecutionEngine,
  ExperimentExecutionView,
  ExperimentReportView,
  ExperimentRunPage,
  ExperimentScenarioId,
  ExperimentStreamEvent,
  ExternalGroundTruthReport,
  ExternalPlatformOrderItem,
  ExternalReconciliationDiffView,
  KeysetLedgerPage,
  LogoutAllSessionsResponse,
  ManualAdjustmentResultView,
  OpsStatusView,
  OrderDetailView,
  OrderSummaryView,
  PartialRefundResultView,
  ReconciliationRunView,
  RetentionPurgeSummary,
  RotateWebhookSecretResponse,
  RuleSnapshot,
  SecurityAuditLogView,
  SecurityAuditSummaryView,
  SettlementCalculationResult,
  SettlementRuleSpec,
  StoreView,
  TenantComplianceExportView,
  TenantOffboardingReceiptView,
  TotpActivationView,
  TotpSetupView,
  VoucherView,
  WebhookSecretSummaryView,
} from "./types";

export type * from "./types";

export class ApiError extends Error {
  readonly status: number;
  readonly code: string | undefined;

  constructor(message: string, status: number, code?: string) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
  }
}

const API_BASE = process.env.NEXT_PUBLIC_API_BASE_URL ?? "";
const SIM_BASE = process.env.NEXT_PUBLIC_SIM_BASE_URL ?? "";
const DEFAULT_REQUEST_TIMEOUT_MS = 15_000;
const EXPERIMENT_RUN_TIMEOUT_MS = 60_000;
const AUTH_BROADCAST_CHANNEL = "settlebook-auth";
const STICKY_COHORT_STORAGE_KEY = "settlebook_exp_cohort";
const SAFE_COHORT_ID_PATTERN = /^[A-Za-z0-9._-]{1,64}$/;

export function getOrCreateStickyCohortId(): string | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    const existing = window.sessionStorage.getItem(STICKY_COHORT_STORAGE_KEY);
    if (existing && SAFE_COHORT_ID_PATTERN.test(existing)) {
      return existing;
    }
    const generated =
      typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
        ? `sb-${crypto.randomUUID()}`
        : `sb-${Date.now().toString(36)}`;
    window.sessionStorage.setItem(STICKY_COHORT_STORAGE_KEY, generated);
    return generated;
  } catch {
    return null;
  }
}

let inFlightRefresh: Promise<AuthSession> | null = null;
let lastKnownSession: AuthSession | null = null;
let sessionUpdatedHandler: ((session: AuthSession | null) => void) | null = null;

export function registerSessionSyncHandler(handler: ((session: AuthSession | null) => void) | null): void {
  sessionUpdatedHandler = handler;
}

export function syncKnownSession(session: AuthSession | null): void {
  lastKnownSession = session;
}

export function broadcastAuthEvent(event: { type: "SESSION_UPDATED"; session: AuthSession } | { type: "LOGGED_OUT" }): void {
  if (event.type === "SESSION_UPDATED") {
    lastKnownSession = event.session;
  } else {
    lastKnownSession = null;
  }
  if (typeof window !== "undefined" && "BroadcastChannel" in window) {
    try {
      const ch = new BroadcastChannel(AUTH_BROADCAST_CHANNEL);
      ch.postMessage(event);
      ch.close();
    } catch {
      // Ignore cross-tab channel errors in restricted browsing contexts
    }
  }
}

function withDefaultTimeout(signal?: AbortSignal | null, timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS): AbortSignal | undefined {
  const timeoutSignal =
    typeof AbortSignal !== "undefined" && typeof AbortSignal.timeout === "function"
      ? AbortSignal.timeout(timeoutMs)
      : undefined;
  if (signal && timeoutSignal && typeof AbortSignal.any === "function") {
    return AbortSignal.any([signal, timeoutSignal]);
  }
  return signal ?? timeoutSignal;
}

function formatRetryAfterHint(resp: Response): string {
  if (resp.status !== 429 && resp.status !== 503) {
    return "";
  }
  const raw = resp.headers.get("Retry-After")?.trim();
  if (!raw || !/^\d+$/.test(raw)) {
    return "";
  }
  const seconds = Number(raw);
  return seconds > 0 ? ` (${seconds}초 후 다시 시도하세요.)` : "";
}

interface RawFetchResult {
  status: number;
  data?: unknown;
  errorMessage?: string;
  errorCode?: string | undefined;
}

async function rawFetchJson(
  url: string,
  options: RequestInit = {},
  accessToken?: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<RawFetchResult> {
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
    signal: withDefaultTimeout(options.signal, timeoutMs) ?? null,
  });
  if (!resp.ok) {
    const text = await resp.text();
    const trimmed = text.trim();
    let detail = `HTTP ${resp.status}`;
    let errorCode: string | undefined;
    if (trimmed) {
      try {
        const parsed = JSON.parse(trimmed) as { detail?: string; title?: string; message?: string; code?: string };
        detail = parsed.detail ?? parsed.message ?? parsed.title ?? detail;
        errorCode = typeof parsed.code === "string" ? parsed.code : undefined;
      } catch {
        // Avoid dumping raw HTML proxy error pages (502/504) into UI toasts
        detail = trimmed.startsWith("<") ? `HTTP ${resp.status} 요청 처리 중 오류가 발생했습니다.` : trimmed.slice(0, 200);
      }
    }
    return { status: resp.status, errorMessage: `${detail}${formatRetryAfterHint(resp)}`, errorCode };
  }
  if (resp.status === 204) {
    return { status: 204 };
  }
  const bodyText = await resp.text();
  if (!bodyText.trim()) {
    return { status: resp.status };
  }
  try {
    return { status: resp.status, data: JSON.parse(bodyText) as unknown };
  } catch {
    return { status: resp.status, errorMessage: "서버 응답 형식이 올바르지 않습니다." };
  }
}

async function executeRefreshLocked(rejectedToken?: string): Promise<AuthSession> {
  const runRefresh = async (): Promise<AuthSession> => {
    const res = await rawFetchJson(`${API_BASE}/api/v1/auth/refresh`, {
      method: "POST",
      headers: { "X-Requested-With": "XMLHttpRequest" },
    });
    if (res.errorMessage !== undefined || !res.data) {
      lastKnownSession = null;
      sessionUpdatedHandler?.(null);
      throw new Error(res.errorMessage ?? "Session refresh failed");
    }
    const session = res.data as AuthSession;
    lastKnownSession = session;
    sessionUpdatedHandler?.(session);
    broadcastAuthEvent({ type: "SESSION_UPDATED", session });
    return session;
  };

  // Serialize cross-tab refresh calls so 2 tabs reloading simultaneously never submit the same 1-time refresh cookie.
  // Never short-circuit when the cached token is the exact token just rejected with HTTP 401 (e.g. early revocation).
  if (typeof navigator !== "undefined" && "locks" in navigator && typeof navigator.locks.request === "function") {
    return navigator.locks.request("settlebook-refresh-lock", async () => {
      if (lastKnownSession) {
        const remainingMs = Date.parse(lastKnownSession.expiresAt) - Date.now();
        const isRejectedToken = Boolean(rejectedToken && lastKnownSession.accessToken === rejectedToken);
        if (remainingMs > 120_000 && !isRejectedToken) {
          return lastKnownSession;
        }
      }
      return runRefresh();
    });
  }
  return runRefresh();
}

function refreshSingleFlight(rejectedToken?: string): Promise<AuthSession> {
  inFlightRefresh ??= executeRefreshLocked(rejectedToken).finally(() => {
    inFlightRefresh = null;
  });
  return inFlightRefresh;
}

async function requestJson<T>(
  url: string,
  options: RequestInit = {},
  accessToken?: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<T> {
  const first = await rawFetchJson(url, options, accessToken, timeoutMs);
  if (first.errorMessage === undefined) {
    return first.data as T;
  }
  // Auto-refresh once on expired or early-revoked access token (401) for authenticated non-auth API calls
  if (first.status === 401 && accessToken && !url.includes("/api/v1/auth/")) {
    let refreshed: AuthSession;
    try {
      refreshed = await refreshSingleFlight(accessToken);
    } catch {
      throw new Error(first.errorMessage);
    }
    // Preserve exact downstream 400/403/500 error from the retried request instead of overwriting with stale 401
    const retried = await rawFetchJson(url, options, refreshed.accessToken, timeoutMs);
    if (retried.errorMessage === undefined) {
      return retried.data as T;
    }
    throw new ApiError(retried.errorMessage, retried.status, retried.errorCode);
  }
  throw new ApiError(first.errorMessage, first.status, first.errorCode);
}

async function rawFetchText(
  url: string,
  accessToken: string,
  fallbackErrorPrefix: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<{ status: number; text?: string; errorMessage?: string }> {
  const headers: Record<string, string> = { Authorization: `Bearer ${accessToken}` };
  const resp = await fetch(url, {
    headers,
    credentials: "include",
    signal: withDefaultTimeout(undefined, timeoutMs) ?? null,
  });
  if (!resp.ok) {
    const bodyText = await resp.text().catch(() => "");
    let detail = `${fallbackErrorPrefix} (HTTP ${resp.status})`;
    const trimmed = bodyText.trim();
    if (trimmed) {
      try {
        const parsed = JSON.parse(trimmed) as { detail?: string; message?: string; title?: string };
        detail = parsed.detail ?? parsed.message ?? parsed.title ?? detail;
      } catch {
        detail = trimmed.startsWith("<") ? detail : trimmed.slice(0, 200);
      }
    }
    return { status: resp.status, errorMessage: `${detail}${formatRetryAfterHint(resp)}` };
  }
  return { status: resp.status, text: await resp.text() };
}

async function requestTextWithAuthRetry(
  url: string,
  accessToken: string,
  fallbackErrorPrefix: string,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
): Promise<string> {
  const first = await rawFetchText(url, accessToken, fallbackErrorPrefix, timeoutMs);
  if (first.errorMessage === undefined && first.text !== undefined) {
    return first.text;
  }
  if (first.status === 401 && accessToken) {
    let refreshed: AuthSession;
    try {
      refreshed = await refreshSingleFlight(accessToken);
    } catch {
      throw new Error(first.errorMessage ?? fallbackErrorPrefix);
    }
    const retried = await rawFetchText(url, refreshed.accessToken, fallbackErrorPrefix, timeoutMs);
    if (retried.errorMessage === undefined && retried.text !== undefined) {
      return retried.text;
    }
    throw new Error(retried.errorMessage ?? fallbackErrorPrefix);
  }
  throw new Error(first.errorMessage ?? fallbackErrorPrefix);
}

export const apiClient = {
  async login(
    email: string,
    password: string,
    mfa?: { totpCode?: string; backupCode?: string }
  ): Promise<AuthSession> {
    const payload: Record<string, string> = { email, password };
    if (mfa?.totpCode) payload.totpCode = mfa.totpCode;
    if (mfa?.backupCode) payload.backupCode = mfa.backupCode;
    const session = await requestJson<AuthSession>(`${API_BASE}/api/v1/auth/login`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
    broadcastAuthEvent({ type: "SESSION_UPDATED", session });
    return session;
  },
  getSecurityProfile(token: string, signal?: AbortSignal): Promise<AccountSecurityProfileView> {
    return requestJson<AccountSecurityProfileView>(`${API_BASE}/api/v1/auth/me`, { signal: signal ?? null }, token);
  },
  async changePassword(
    token: string,
    payload: { currentPassword: string; newPassword: string }
  ): Promise<AuthSession> {
    const session = await requestJson<AuthSession>(
      `${API_BASE}/api/v1/auth/change-password`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
    broadcastAuthEvent({ type: "SESSION_UPDATED", session });
    return session;
  },
  beginTotpSetup(token: string): Promise<TotpSetupView> {
    return requestJson<TotpSetupView>(`${API_BASE}/api/v1/auth/mfa/totp/setup`, { method: "POST" }, token);
  },
  confirmTotpSetup(token: string, totpCode: string): Promise<TotpActivationView> {
    return requestJson<TotpActivationView>(
      `${API_BASE}/api/v1/auth/mfa/totp/verify`,
      { method: "POST", body: JSON.stringify({ totpCode }) },
      token
    );
  },
  async disableTotp(
    token: string,
    payload: { currentPassword: string; totpCode?: string; backupCode?: string }
  ): Promise<void> {
    await requestJson<undefined>(
      `${API_BASE}/api/v1/auth/mfa/totp/disable`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  listActiveSessions(token: string, signal?: AbortSignal): Promise<ActiveSessionView[]> {
    return requestJson<ActiveSessionView[]>(`${API_BASE}/api/v1/auth/sessions`, { signal: signal ?? null }, token);
  },
  async revokeSession(token: string, familyId: string): Promise<void> {
    await requestJson<undefined>(
      `${API_BASE}/api/v1/auth/sessions/${encodeURIComponent(familyId)}`,
      { method: "DELETE" },
      token
    );
  },
  async logoutAllSessions(token: string): Promise<LogoutAllSessionsResponse> {
    const res = await requestJson<LogoutAllSessionsResponse>(
      `${API_BASE}/api/v1/auth/logout-all`,
      { method: "POST" },
      token
    );
    broadcastAuthEvent({ type: "LOGGED_OUT" });
    return res;
  },
  refresh(): Promise<AuthSession> {
    return refreshSingleFlight();
  },
  async logout(): Promise<void> {
    try {
      await requestJson<undefined>(`${API_BASE}/api/v1/auth/logout`, {
        method: "POST",
        headers: { "X-Requested-With": "XMLHttpRequest" },
      });
    } finally {
      broadcastAuthEvent({ type: "LOGGED_OUT" });
    }
  },
  listStores(token: string): Promise<StoreView[]> {
    return requestJson<StoreView[]>(`${API_BASE}/api/v1/reports/stores`, {}, token);
  },
  getCapabilities(token: string, cohortId?: string | null): Promise<CapabilitiesView> {
    const resolvedCohort = cohortId === undefined ? getOrCreateStickyCohortId() : cohortId;
    const headers: Record<string, string> = {};
    if (resolvedCohort && SAFE_COHORT_ID_PATTERN.test(resolvedCohort)) {
      headers["X-Settlebook-Cohort"] = resolvedCohort;
    }
    return requestJson<CapabilitiesView>(`${API_BASE}/api/v1/capabilities`, { headers }, token);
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
  listDailySettlements(token: string, from: string, to: string, signal?: AbortSignal): Promise<DailySettlementView[]> {
    const params = new URLSearchParams({ from, to });
    return requestJson<DailySettlementView[]>(
      `${API_BASE}/api/v1/reports/daily-settlements?${params}`,
      { signal: signal ?? null },
      token
    );
  },
  listLedgersKeyset(
    token: string,
    from: string,
    to: string,
    cursorDate?: string | null,
    cursorId?: string | null,
    limit = 15,
    signal?: AbortSignal
  ): Promise<KeysetLedgerPage> {
    const params = new URLSearchParams({ from, to, limit: String(limit) });
    if (cursorDate && cursorId) {
      params.set("cursorDate", cursorDate);
      params.set("cursorId", cursorId);
    }
    return requestJson<KeysetLedgerPage>(`${API_BASE}/api/v1/reports/ledgers?${params}`, { signal: signal ?? null }, token);
  },
  async downloadDailySettlementsCsv(token: string, from: string, to: string): Promise<string> {
    const params = new URLSearchParams();
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    return requestTextWithAuthRetry(
      `${API_BASE}/api/v1/reports/daily-settlements/export.csv?${params}`,
      token,
      "일별 정산 CSV 다운로드 실패"
    );
  },
  async downloadLedgersCsv(token: string, from: string, to: string, limit = 500): Promise<string> {
    const params = new URLSearchParams({ limit: String(limit) });
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    return requestTextWithAuthRetry(
      `${API_BASE}/api/v1/reports/ledgers/export.csv?${params}`,
      token,
      "복식부기 원장 CSV 다운로드 실패"
    );
  },
  listOrders(
    token: string,
    filters: {
      from?: string;
      to?: string;
      storeId?: string;
      platformCode?: string;
      status?: string;
      query?: string;
      limit?: number;
    } = {},
    signal?: AbortSignal
  ): Promise<OrderSummaryView[]> {
    const params = new URLSearchParams();
    if (filters.from) params.set("from", filters.from);
    if (filters.to) params.set("to", filters.to);
    if (filters.storeId) params.set("storeId", filters.storeId);
    if (filters.platformCode) params.set("platformCode", filters.platformCode);
    if (filters.status) params.set("status", filters.status);
    if (filters.query) params.set("query", filters.query);
    if (filters.limit) params.set("limit", String(filters.limit));
    const suffix = params.toString() ? `?${params.toString()}` : "";
    return requestJson<OrderSummaryView[]>(`${API_BASE}/api/v1/orders${suffix}`, { signal: signal ?? null }, token);
  },
  getOrderDetail(token: string, orderId: string, signal?: AbortSignal): Promise<OrderDetailView> {
    return requestJson<OrderDetailView>(
      `${API_BASE}/api/v1/orders/${encodeURIComponent(orderId)}`,
      { signal: signal ?? null },
      token
    );
  },
  createPartialRefund(
    token: string,
    orderId: string,
    payload: {
      businessDate: string;
      refundAmountKrw: number;
      reason: string;
      idempotencyKey: string;
    }
  ): Promise<PartialRefundResultView> {
    return requestJson<PartialRefundResultView>(
      `${API_BASE}/api/v1/orders/${encodeURIComponent(orderId)}/partial-refund`,
      {
        method: "POST",
        body: JSON.stringify(payload),
      },
      token
    );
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
  verifyExternalReconciliation(
    token: string,
    businessDate: string,
    externalPlatformOrders: ExternalPlatformOrderItem[]
  ): Promise<ExternalGroundTruthReport> {
    return requestJson<ExternalGroundTruthReport>(
      `${API_BASE}/api/v1/reconciliations/verify-external`,
      {
        method: "POST",
        body: JSON.stringify({ businessDate, externalPlatformOrders }),
      },
      token
    );
  },
  listExternalReconciliations(
    token: string,
    from?: string,
    to?: string
  ): Promise<ExternalReconciliationDiffView[]> {
    const qs = new URLSearchParams();
    if (from) qs.set("from", from);
    if (to) qs.set("to", to);
    const suffix = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<ExternalReconciliationDiffView[]>(
      `${API_BASE}/api/v1/reconciliations/external-history${suffix}`,
      {},
      token
    );
  },
  getAccountingPeriods(token: string): Promise<AccountingPeriodStatusView> {
    return requestJson<AccountingPeriodStatusView>(`${API_BASE}/api/v1/accounting/periods`, {}, token);
  },
  closeAccountingPeriod(
    token: string,
    closedThroughDate: string,
    reason: string
  ): Promise<AccountingPeriodEventView> {
    return requestJson<AccountingPeriodEventView>(
      `${API_BASE}/api/v1/accounting/periods/close`,
      {
        method: "POST",
        body: JSON.stringify({ closedThroughDate, reason }),
      },
      token
    );
  },
  reopenAccountingPeriod(
    token: string,
    newClosedThroughDate: string | null,
    reason: string
  ): Promise<AccountingPeriodEventView> {
    return requestJson<AccountingPeriodEventView>(
      `${API_BASE}/api/v1/accounting/periods/reopen`,
      {
        method: "POST",
        body: JSON.stringify({ newClosedThroughDate, reason }),
      },
      token
    );
  },
  createManualAdjustment(
    token: string,
    payload: {
      storeId: string;
      businessDate: string;
      debitAccountCode: string;
      debitAccountName: string;
      creditAccountCode: string;
      creditAccountName: string;
      amountKrw: number;
      reason: string;
      idempotencyKey: string;
    }
  ): Promise<ManualAdjustmentResultView> {
    return requestJson<ManualAdjustmentResultView>(
      `${API_BASE}/api/v1/accounting/adjustments`,
      {
        method: "POST",
        body: JSON.stringify(payload),
      },
      token
    );
  },
  getExperimentReport(token: string, signal?: AbortSignal): Promise<ExperimentReportView> {
    return requestJson<ExperimentReportView>(
      `${API_BASE}/api/v1/experiments/report`,
      { signal: signal ?? null },
      token
    );
  },
  runExperiment(token: string, scenario: ExperimentScenarioId): Promise<ExperimentExecutionView> {
    return requestJson<ExperimentExecutionView>(
      `${API_BASE}/api/v1/experiments/run`,
      {
        method: "POST",
        body: JSON.stringify({ scenario }),
      },
      token,
      EXPERIMENT_RUN_TIMEOUT_MS
    );
  },
  listExperimentRuns(
    token: string,
    params: {
      cursorSeq?: number;
      limit?: number;
      scenario?: string;
      engine?: ExperimentExecutionEngine | "ALL";
    } = {},
    signal?: AbortSignal
  ): Promise<ExperimentRunPage> {
    const qs = new URLSearchParams();
    if (params.cursorSeq && params.cursorSeq > 0) {
      qs.set("cursorSeq", String(params.cursorSeq));
    }
    if (params.limit && params.limit > 0) {
      qs.set("limit", String(params.limit));
    }
    if (params.scenario && params.scenario !== "ALL") {
      qs.set("scenario", params.scenario);
    }
    if (params.engine && params.engine !== "ALL") {
      qs.set("engine", params.engine);
    }
    const suffix = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<ExperimentRunPage>(
      `/api/grpc/experiments/runs${suffix}`,
      { signal: signal ?? null },
      token
    );
  },
  async streamExperimentRun(
    token: string,
    request: {
      scenario?: ExperimentScenarioId;
      engine: ExperimentExecutionEngine;
      cliCommandId?: ExperimentCliCommandId;
    },
    onEvent: (event: ExperimentStreamEvent) => void,
    signal?: AbortSignal
  ): Promise<void> {
    const resp = await fetch("/api/grpc/experiments/stream", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${token}`,
      },
      credentials: "include",
      body: JSON.stringify({
        scenario: request.scenario ?? "ALL",
        engine: request.engine,
        cliCommandId: request.cliCommandId ?? "",
      }),
      signal: signal ?? null,
    });
    if (!resp.ok) {
      const text = await resp.text();
      let detail = `HTTP ${resp.status}`;
      try {
        const parsed = JSON.parse(text) as { detail?: string };
        if (parsed.detail) detail = parsed.detail;
      } catch {
        if (text.trim()) detail = text.trim().slice(0, 200);
      }
      throw new Error(detail);
    }
    if (!resp.body) {
      throw new Error("스트리밍 응답 본문이 비어 있습니다.");
    }

    const reader = resp.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";

    for (let chunk = await reader.read(); !chunk.done; chunk = await reader.read()) {
      const { value } = chunk;
      buffer += decoder.decode(value, { stream: true });
      let separatorIdx = buffer.indexOf("\n\n");
      while (separatorIdx !== -1) {
        const rawBlock = buffer.slice(0, separatorIdx);
        buffer = buffer.slice(separatorIdx + 2);
        separatorIdx = buffer.indexOf("\n\n");

        let eventType = "experiment";
        const dataLines: string[] = [];
        for (const line of rawBlock.split(/\r?\n/)) {
          if (line.startsWith("event:")) {
            eventType = line.slice(6).trim();
          } else if (line.startsWith("data:")) {
            dataLines.push(line.slice(5).trim());
          }
        }
        const joined = dataLines.join("\n");
        if (!joined) continue;
        if (eventType === "error") {
          const errObj = JSON.parse(joined) as { detail?: string };
          throw new Error(errObj.detail ?? "gRPC 스트림 오류가 발생했습니다.");
        }
        onEvent(JSON.parse(joined) as ExperimentStreamEvent);
      }
    }
  },
  listConcurrencyLabRuns(
    token: string,
    params: {
      cursorSeq?: number;
      limit?: number;
      experimentId?: ConcurrencyLabExperimentId;
    } = {},
    signal?: AbortSignal
  ): Promise<ConcurrencyLabHistoryPageView> {
    const qs = new URLSearchParams();
    if (params.cursorSeq && params.cursorSeq > 0) {
      qs.set("cursorSeq", String(params.cursorSeq));
    }
    if (params.limit && params.limit > 0) {
      qs.set("limit", String(params.limit));
    }
    if (params.experimentId && params.experimentId !== "ALL") {
      qs.set("experimentId", params.experimentId);
    }
    const suffix = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<ConcurrencyLabHistoryPageView>(
      `${API_BASE}/api/v1/experiments/concurrency-lab/runs${suffix}`,
      { signal: signal ?? null },
      token
    );
  },
  runConcurrencyLab(
    token: string,
    experimentId: ConcurrencyLabExperimentId,
    variant: ConcurrencyLabVariantId
  ): Promise<ConcurrencyLabRunRecordView> {
    return requestJson<ConcurrencyLabRunRecordView>(
      `${API_BASE}/api/v1/experiments/concurrency-lab/run`,
      {
        method: "POST",
        body: JSON.stringify({ experimentId, variant }),
      },
      token,
      EXPERIMENT_RUN_TIMEOUT_MS
    );
  },
  listVouchers(token: string, status?: string, signal?: AbortSignal): Promise<VoucherView[]> {
    const qs = status ? `?status=${encodeURIComponent(status)}` : "";
    return requestJson<VoucherView[]>(`${API_BASE}/api/v1/vouchers${qs}`, { signal: signal ?? null }, token);
  },
  replayVoucher(token: string, voucherId: string): Promise<unknown> {
    return requestJson(`${API_BASE}/api/v1/vouchers/${encodeURIComponent(voucherId)}/replay`, { method: "POST" }, token);
  },
  replayFailedVouchers(token: string): Promise<unknown[]> {
    return requestJson<unknown[]>(`${API_BASE}/api/v1/vouchers/replay-failed`, { method: "POST" }, token);
  },
  generateDailyBatchVouchers(token: string, businessDate: string): Promise<DailyBatchGenerationResult> {
    return requestJson<DailyBatchGenerationResult>(
      `${API_BASE}/api/v1/vouchers/generate-daily-batch`,
      {
        method: "POST",
        body: JSON.stringify({ businessDate }),
      },
      token
    );
  },
  circuitBreakerStatus(token: string, signal?: AbortSignal): Promise<CircuitBreakerStatus> {
    return requestJson<CircuitBreakerStatus>(
      `${API_BASE}/api/v1/vouchers/circuit-breaker`,
      { signal: signal ?? null },
      token
    );
  },
  listAdminStores(token: string, signal?: AbortSignal): Promise<AdminStoreView[]> {
    return requestJson<AdminStoreView[]>(`${API_BASE}/api/v1/admin/stores`, { signal: signal ?? null }, token);
  },
  createAdminStore(
    token: string,
    payload: { storeCode: string; name: string; businessRegistrationNo: string }
  ): Promise<AdminStoreView> {
    return requestJson<AdminStoreView>(
      `${API_BASE}/api/v1/admin/stores`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  updateAdminStore(
    token: string,
    storeId: string,
    payload: { name: string; businessRegistrationNo: string; status: "ACTIVE" | "INACTIVE" | "CLOSED" }
  ): Promise<AdminStoreView> {
    return requestJson<AdminStoreView>(
      `${API_BASE}/api/v1/admin/stores/${encodeURIComponent(storeId)}`,
      { method: "PATCH", body: JSON.stringify(payload) },
      token
    );
  },
  listAdminUsers(token: string, signal?: AbortSignal): Promise<AdminUserView[]> {
    return requestJson<AdminUserView[]>(`${API_BASE}/api/v1/admin/users`, { signal: signal ?? null }, token);
  },
  createAdminUser(
    token: string,
    payload: { email: string; password: string; role: "TENANT_ADMIN" | "FINANCE_VIEWER" }
  ): Promise<AdminUserView> {
    return requestJson<AdminUserView>(
      `${API_BASE}/api/v1/admin/users`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  updateAdminUser(
    token: string,
    userId: string,
    payload: { role: "TENANT_ADMIN" | "FINANCE_VIEWER"; enabled: boolean }
  ): Promise<AdminUserView> {
    return requestJson<AdminUserView>(
      `${API_BASE}/api/v1/admin/users/${encodeURIComponent(userId)}`,
      { method: "PATCH", body: JSON.stringify(payload) },
      token
    );
  },
  unlockAdminUser(token: string, userId: string): Promise<AdminUserView> {
    return requestJson<AdminUserView>(
      `${API_BASE}/api/v1/admin/users/${encodeURIComponent(userId)}/unlock`,
      { method: "POST" },
      token
    );
  },
  resetAdminUserMfa(token: string, userId: string): Promise<AdminUserView> {
    return requestJson<AdminUserView>(
      `${API_BASE}/api/v1/admin/users/${encodeURIComponent(userId)}/reset-mfa`,
      { method: "POST" },
      token
    );
  },
  listSecurityAuditLogs(
    token: string,
    params: { category?: string; outcome?: string; from?: string; to?: string; limit?: number } = {},
    signal?: AbortSignal
  ): Promise<SecurityAuditLogView[]> {
    const qs = new URLSearchParams();
    if (params.category) qs.set("category", params.category);
    if (params.outcome) qs.set("outcome", params.outcome);
    if (params.from) qs.set("from", params.from);
    if (params.to) qs.set("to", params.to);
    if (params.limit !== undefined) qs.set("limit", String(params.limit));
    const query = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<SecurityAuditLogView[]>(
      `${API_BASE}/api/v1/admin/audit-logs${query}`,
      { signal: signal ?? null },
      token
    );
  },
  summarizeSecurityAuditLogs(
    token: string,
    params: { from?: string; to?: string } = {},
    signal?: AbortSignal
  ): Promise<SecurityAuditSummaryView> {
    const qs = new URLSearchParams();
    if (params.from) qs.set("from", params.from);
    if (params.to) qs.set("to", params.to);
    const query = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<SecurityAuditSummaryView>(
      `${API_BASE}/api/v1/admin/audit-logs/summary${query}`,
      { signal: signal ?? null },
      token
    );
  },
  recordMonthlyAuditInspection(
    token: string,
    payload: { inspectionPeriod: string; reviewerNote?: string }
  ): Promise<SecurityAuditLogView> {
    return requestJson<SecurityAuditLogView>(
      `${API_BASE}/api/v1/admin/audit-logs/inspections`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  exportSecurityAuditLogsCsv(
    token: string,
    params: { category?: string; outcome?: string; from?: string; to?: string; limit?: number } = {}
  ): Promise<string> {
    const qs = new URLSearchParams();
    if (params.category) qs.set("category", params.category);
    if (params.outcome) qs.set("outcome", params.outcome);
    if (params.from) qs.set("from", params.from);
    if (params.to) qs.set("to", params.to);
    if (params.limit !== undefined) qs.set("limit", String(params.limit));
    const query = qs.toString() ? `?${qs.toString()}` : "";
    return requestTextWithAuthRetry(
      `${API_BASE}/api/v1/admin/audit-logs/export.csv${query}`,
      token,
      "보안 감사 로그 CSV 다운로드 실패"
    );
  },
  exportTenantComplianceBundle(token: string): Promise<TenantComplianceExportView> {
    return requestJson<TenantComplianceExportView>(
      `${API_BASE}/api/v1/admin/compliance/tenant-export`,
      {},
      token
    );
  },
  offboardTenant(
    token: string,
    payload: { confirmationPhrase: string; anonymizeUserPii: boolean; reason?: string }
  ): Promise<TenantOffboardingReceiptView> {
    return requestJson<TenantOffboardingReceiptView>(
      `${API_BASE}/api/v1/admin/compliance/offboard`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  listWebhookSecrets(token: string, signal?: AbortSignal): Promise<WebhookSecretSummaryView[]> {
    return requestJson<WebhookSecretSummaryView[]>(
      `${API_BASE}/api/v1/admin/webhook-secrets`,
      { signal: signal ?? null },
      token
    );
  },
  rotateWebhookSecret(token: string, platformCode: string): Promise<RotateWebhookSecretResponse> {
    return requestJson<RotateWebhookSecretResponse>(
      `${API_BASE}/api/v1/admin/webhook-secrets/rotate`,
      { method: "POST", body: JSON.stringify({ platformCode }) },
      token
    );
  },
  getAdminOpsStatus(token: string, signal?: AbortSignal): Promise<OpsStatusView> {
    return requestJson<OpsStatusView>(`${API_BASE}/api/v1/admin/ops/status`, { signal: signal ?? null }, token);
  },
  triggerRetentionPurge(token: string): Promise<RetentionPurgeSummary> {
    return requestJson<RetentionPurgeSummary>(
      `${API_BASE}/api/v1/admin/maintenance/retention`,
      { method: "POST" },
      token
    );
  },
  getChaosState(): Promise<ChaosSnapshot> {
    return requestJson<ChaosSnapshot>(`${SIM_BASE}/sim/chaos`);
  },
  setChaosState(
    erpFailureMode: ChaosSnapshot["erpFailureMode"],
    failNextCount: number,
    latencyMs = 0,
    token?: string
  ): Promise<ChaosSnapshot> {
    return requestJson<ChaosSnapshot>(
      `${SIM_BASE}/sim/chaos`,
      {
        method: "PUT",
        body: JSON.stringify({ erpFailureMode, failNextCount, latencyMs }),
      },
      token
    );
  },
  dispatchSimulatedWebhook(payload: Record<string, unknown>, token?: string): Promise<DispatchResult> {
    return requestJson<DispatchResult>(
      `${SIM_BASE}/sim/delivery/dispatch`,
      {
        method: "POST",
        body: JSON.stringify(payload),
      },
      token
    );
  },
};
