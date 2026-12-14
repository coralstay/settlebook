// ---
// title: frontend/src/api/client.ts
// description: 'Settlebook 백엔드 및 외부 시뮬레이터의 타입 안전 HTTP API 클라이언트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-15'
// ---
// [왜] Next.js 운영 콘솔의 6개 업무 화면이 백엔드 16개 엔드포인트와 외부 시뮬레이터를 일관된
//   TypeScript 타입 계약, HttpOnly 쿠키 리프레시, RFC 9457 오류 파싱 규칙으로 호출하기 위해 단일 클라이언트로 분리한다.
// [동작] requestJson()이 기본 15초 타임아웃(AbortSignal.timeout), credentials: "include", Bearer 토큰을 부착해 fetch를 수행하고,
//   401 응답 시 단일 실행(single-flight) 및 브라우저 웹 락(navigator.locks)으로 1회용 리프레시 쿠키 경합 없이 토큰을 갱신해 1회 재시도한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실제 GKE 배포 공인 주소 종단 간 호출로 검증한다.
// [한계] 오프라인 요청 큐잉이나 네트워크 단절 시 지수 백오프 자동 재전송은 제공하지 않으며,
//   동일 출처(/api, /sim) 프록시 또는 NEXT_PUBLIC_* 환경 변수 설정을 전제로 동작한다.

import type {
  AuthSession,
  CapabilitiesView,
  ChaosSnapshot,
  CircuitBreakerStatus,
  DailySettlementView,
  DispatchResult,
  KeysetLedgerPage,
  ReconciliationRunView,
  RuleSnapshot,
  SettlementCalculationResult,
  SettlementRuleSpec,
  StoreView,
  VoucherView,
} from "./types";

export type * from "./types";

const API_BASE = process.env.NEXT_PUBLIC_API_BASE_URL ?? "";
const SIM_BASE = process.env.NEXT_PUBLIC_SIM_BASE_URL ?? "";
const DEFAULT_REQUEST_TIMEOUT_MS = 15_000;
const AUTH_BROADCAST_CHANNEL = "settlebook-auth";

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

function withDefaultTimeout(signal?: AbortSignal | null): AbortSignal | undefined {
  if (signal) {
    return signal;
  }
  if (typeof AbortSignal !== "undefined" && typeof AbortSignal.timeout === "function") {
    return AbortSignal.timeout(DEFAULT_REQUEST_TIMEOUT_MS);
  }
  return undefined;
}

interface RawFetchResult {
  status: number;
  data?: unknown;
  errorMessage?: string;
}

async function rawFetchJson(url: string, options: RequestInit = {}, accessToken?: string): Promise<RawFetchResult> {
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
    signal: withDefaultTimeout(options.signal) ?? null,
  });
  if (!resp.ok) {
    const text = await resp.text();
    const trimmed = text.trim();
    let detail = `HTTP ${resp.status}`;
    if (trimmed) {
      try {
        const parsed = JSON.parse(trimmed) as { detail?: string; title?: string; message?: string };
        detail = parsed.detail ?? parsed.message ?? parsed.title ?? detail;
      } catch {
        // Avoid dumping raw HTML proxy error pages (502/504) into UI toasts
        detail = trimmed.startsWith("<") ? `HTTP ${resp.status} 요청 처리 중 오류가 발생했습니다.` : trimmed.slice(0, 200);
      }
    }
    return { status: resp.status, errorMessage: detail };
  }
  if (resp.status === 204) {
    return { status: 204 };
  }
  const bodyText = await resp.text();
  if (!bodyText.trim()) {
    return { status: resp.status };
  }
  return { status: resp.status, data: JSON.parse(bodyText) as unknown };
}

async function executeRefreshLocked(): Promise<AuthSession> {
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

  // Serialize cross-tab refresh calls so 2 tabs reloading simultaneously never submit the same 1-time refresh cookie
  if (typeof navigator !== "undefined" && "locks" in navigator && typeof navigator.locks.request === "function") {
    return navigator.locks.request("settlebook-refresh-lock", async () => {
      if (lastKnownSession) {
        const remainingMs = Date.parse(lastKnownSession.expiresAt) - Date.now();
        if (remainingMs > 120_000) {
          return lastKnownSession;
        }
      }
      return runRefresh();
    });
  }
  return runRefresh();
}

function refreshSingleFlight(): Promise<AuthSession> {
  inFlightRefresh ??= executeRefreshLocked().finally(() => {
    inFlightRefresh = null;
  });
  return inFlightRefresh;
}

async function requestJson<T>(
  url: string,
  options: RequestInit = {},
  accessToken?: string
): Promise<T> {
  const first = await rawFetchJson(url, options, accessToken);
  if (first.errorMessage === undefined) {
    return first.data as T;
  }
  // Auto-refresh once on expired access token (401) for authenticated non-auth API calls
  if (first.status === 401 && accessToken && !url.includes("/api/v1/auth/")) {
    let refreshed: AuthSession;
    try {
      refreshed = await refreshSingleFlight();
    } catch {
      throw new Error(first.errorMessage);
    }
    // Preserve exact downstream 400/403/500 error from the retried request instead of overwriting with stale 401
    const retried = await rawFetchJson(url, options, refreshed.accessToken);
    if (retried.errorMessage === undefined) {
      return retried.data as T;
    }
    throw new Error(retried.errorMessage);
  }
  throw new Error(first.errorMessage);
}

export const apiClient = {
  async login(email: string, password: string): Promise<AuthSession> {
    const session = await requestJson<AuthSession>(`${API_BASE}/api/v1/auth/login`, {
      method: "POST",
      body: JSON.stringify({ email, password }),
    });
    broadcastAuthEvent({ type: "SESSION_UPDATED", session });
    return session;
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
  getCapabilities(token: string): Promise<CapabilitiesView> {
    return requestJson<CapabilitiesView>(`${API_BASE}/api/v1/capabilities`, {}, token);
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
    return requestJson(`${API_BASE}/api/v1/vouchers/${encodeURIComponent(voucherId)}/replay`, { method: "POST" }, token);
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
