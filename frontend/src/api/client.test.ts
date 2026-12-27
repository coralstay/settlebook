// ---
// title: frontend/src/api/client.test.ts
// description: 'API 클라이언트의 401 재시도 오류 보존, 탭 간 세션 동기화 중복 방지, CSRF 헤더, 경로 인코딩 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-27'
// ---
// [왜] 401 토큰 갱신 후 재요청 오류 삼킴, 탭 간 리프레시 중복 호출, HTML 오류 페이지 노출, 경로 파라미터 미인코딩 버그의 재발을 차단해야 한다.
// [동작] globalThis.fetch와 navigator.locks를 모킹해 requestJson·refresh·logout·replayVoucher의 보안·오류 계약을 검증한다.
// [확인] npm --prefix frontend test 실행으로 검증한다.
// [한계] 실제 브라우저 HttpOnly 쿠키 저장소와 네트워크 TLS 검증은 별도 라이브 종단간 스크립트에서 수행한다.

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  ApiError,
  apiClient,
  AuthSession,
  registerSessionSyncHandler,
  syncKnownSession,
  syncScopedSuperAdminTenantId,
} from "./client";

function makeSession(accessToken: string, ttlMs = 15 * 60_000): AuthSession {
  return {
    accessToken,
    tokenType: "Bearer",
    expiresAt: new Date(Date.now() + ttlMs).toISOString(),
    userId: "user-1",
    tenantId: "tenant-1",
    email: "admin@settlebook.dev",
    role: "TENANT_ADMIN",
  };
}

describe("apiClient regression guards", () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    syncKnownSession(null);
    syncScopedSuperAdminTenantId(null);
    fetchMock.mockReset();
    vi.stubGlobal("fetch", fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("preserves downstream 403 error message after successful 401 token refresh instead of throwing stale 401", async () => {
    fetchMock
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ detail: "Token expired" }), { status: 401 })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify(makeSession("fresh-token")), { status: 200 })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ detail: "Insufficient permissions for reconciliation" }), { status: 403 })
      );

    await expect(apiClient.runReconciliation("expired-token", "2026-12-14")).rejects.toThrow(
      "Insufficient permissions for reconciliation"
    );
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });

  it("skips duplicate refresh under navigator.locks when another tab synced a fresh session", async () => {
    const fresh = makeSession("synced-from-other-tab", 10 * 60_000);
    syncKnownSession(fresh);

    const requestLock = vi.fn(async (_name: string, cb: () => Promise<AuthSession>) => cb());
    vi.stubGlobal("navigator", { locks: { request: requestLock } });

    const resolved = await apiClient.refresh();
    expect(resolved.accessToken).toBe("synced-from-other-tab");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("never short-circuits 401 refresh when the cached token with >2m remaining is the exact rejected token", async () => {
    const revokedEarly = makeSession("revoked-early-token", 10 * 60_000);
    syncKnownSession(revokedEarly);

    const requestLock = vi.fn(async (_name: string, cb: () => Promise<AuthSession>) => cb());
    vi.stubGlobal("navigator", { locks: { request: requestLock } });

    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: "Token revoked" }), { status: 401 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(makeSession("newly-issued-token")), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify([]), { status: 200 }));

    const stores = await apiClient.listStores("revoked-early-token");
    expect(stores).toEqual([]);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    const retriedAuthHeader = new Headers(fetchMock.mock.calls[2]?.[1]?.headers).get("Authorization");
    expect(retriedAuthHeader).toBe("Bearer newly-issued-token");
  });

  it("retries CSV export once after 401 single-flight refresh", async () => {
    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: "Expired" }), { status: 401 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(makeSession("csv-fresh-token")), { status: 200 }))
      .mockResolvedValueOnce(new Response("\uFEFFbusinessDate,storeCode\r\n2026-12-21,S1\r\n", { status: 200 }));

    const csv = await apiClient.downloadDailySettlementsCsv("expired-csv-token", "2026-12-01", "2026-12-21");
    expect(csv).toContain("2026-12-21,S1");
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });

  it("sends X-Requested-With anti-CSRF header on cookie-authenticated refresh and logout", async () => {
    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify(makeSession("tok-1")), { status: 200 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));

    await apiClient.refresh();
    await apiClient.logout();

    const refreshHeaders = new Headers(fetchMock.mock.calls[0]?.[1]?.headers);
    const logoutHeaders = new Headers(fetchMock.mock.calls[1]?.[1]?.headers);
    expect(refreshHeaders.get("X-Requested-With")).toBe("XMLHttpRequest");
    expect(logoutHeaders.get("X-Requested-With")).toBe("XMLHttpRequest");
  });

  it("URL-encodes voucherId and sanitizes HTML 502 error pages", async () => {
    fetchMock.mockResolvedValueOnce(
      new Response("<html><body><h1>502 Bad Gateway</h1></body></html>", { status: 502 })
    );

    await expect(apiClient.replayVoucher("tok-1", "../evil/id?x=1")).rejects.toThrow(
      "HTTP 502 요청 처리 중 오류가 발생했습니다."
    );
    expect(fetchMock.mock.calls[0]?.[0]).toBe("/api/v1/vouchers/..%2Fevil%2Fid%3Fx%3D1/replay");
  });

  it("appends Retry-After seconds hint on 429 and 503 responses", async () => {
    fetchMock
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ detail: "Database temporarily busy" }), {
          status: 503,
          headers: { "Retry-After": "4" },
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ detail: "Rate limit exceeded" }), {
          status: 429,
          headers: { "Retry-After": "15" },
        })
      );

    await expect(apiClient.listStores("tok-1")).rejects.toThrow(
      "Database temporarily busy (4초 후 다시 시도하세요.)"
    );
    await expect(apiClient.listStores("tok-1")).rejects.toThrow(
      "Rate limit exceeded (15초 후 다시 시도하세요.)"
    );
  });

  it("guards against malformed non-JSON 200 OK proxy responses", async () => {
    fetchMock.mockResolvedValueOnce(
      new Response("<html><body>Captive Portal</body></html>", { status: 200 })
    );

    await expect(apiClient.listStores("tok-1")).rejects.toThrow(
      "서버 응답 형식이 올바르지 않습니다."
    );
  });

  it("propagates caller AbortSignal while keeping timeout composition active", async () => {
    const controller = new AbortController();
    fetchMock.mockImplementationOnce((_input, init) => {
      const signal = init?.signal;
      expect(signal).toBeDefined();
      controller.abort();
      expect(signal?.aborted).toBe(true);
      return Promise.reject(new DOMException("Aborted", "AbortError"));
    });

    await expect(apiClient.listVouchers("tok-1", "FAILED", controller.signal)).rejects.toThrow("Aborted");
  });

  it("fetches experiment report, keyset runs, and parses SSE events from streamExperimentRun", async () => {
    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify({ reportDate: "2026-12-17", scenarios: [], architecturalLimits: [], reproducibleCommands: [] }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ items: [], hasNext: false, nextCursorSeq: 0, totalCount: 0 }), { status: 200 }));

    const report = await apiClient.getExperimentReport("tok-1");
    expect(report.reportDate).toBe("2026-12-17");

    const runs = await apiClient.listExperimentRuns("tok-1", {
      cursorSeq: 5,
      limit: 3,
      scenario: "C2",
      engine: "LOCAL_CLI_COMMAND",
    });
    expect(runs.totalCount).toBe(0);
    expect(fetchMock.mock.calls[1]?.[0]).toBe(
      "/api/labs/grpc/runs?cursorSeq=5&limit=3&scenario=C2&engine=LOCAL_CLI_COMMAND"
    );

    // SSE streaming happy path
    const encoder = new TextEncoder();
    const sseBody = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(
          encoder.encode(
            `event: experiment\ndata: ${JSON.stringify({
              runId: "r-1",
              sequence: 1,
              kind: "RUN_COMPLETED",
              scenarioId: "C2",
              message: "ok",
              timestampIso: "2026-12-17T08:00:00Z",
              passed: true,
              durationMs: 50,
              measuredMetrics: { post: "1" },
              assertions: [],
              reproCommand: "make experiment SCENARIO=C2",
            })}\n\n`
          )
        );
        controller.close();
      },
    });
    fetchMock.mockResolvedValueOnce(new Response(sseBody, { status: 200 }));

    const seen: string[] = [];
    await apiClient.streamExperimentRun("tok-1", { engine: "IN_PROCESS_JVM", scenario: "C2" }, (ev) => {
      seen.push(ev.kind);
    });
    expect(seen).toEqual(["RUN_COMPLETED"]);

    // SSE error event throws with server detail
    const errBody = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(encoder.encode(`event: error\ndata: ${JSON.stringify({ detail: "Forbidden" })}\n\n`));
        controller.close();
      },
    });
    fetchMock.mockResolvedValueOnce(new Response(errBody, { status: 200 }));
    await expect(
      apiClient.streamExperimentRun("tok-1", { engine: "IN_PROCESS_JVM", scenario: "C2" }, () => undefined)
    ).rejects.toThrow("Forbidden");

    // Non-200 HTTP error throws detail
    fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({ detail: "Bad Request" }), { status: 400 }));
    await expect(
      apiClient.streamExperimentRun("tok-1", { engine: "IN_PROCESS_JVM", scenario: "C2" }, () => undefined)
    ).rejects.toThrow("Bad Request");
  });

  it("attaches sanitized sticky X-Settlebook-Cohort header when requesting capabilities", async () => {
    const mockCaps = {
      environment: "prod",
      tenantId: "tenant-1",
      role: "TENANT_ADMIN",
      features: { dashboard_overview: true },
      releaseFlags: [],
      revision: "settlebook-api-00008-ab1",
      experiments: { dashboard_insight_layout: "treatment" },
    };
    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify(mockCaps), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(mockCaps), { status: 200 }));

    await apiClient.getCapabilities("tok-1", "sb-cohort-fixed-01");
    await apiClient.getCapabilities("tok-1", "../bad\r\nheader");

    const validHeaders = new Headers(fetchMock.mock.calls[0]?.[1]?.headers);
    const invalidHeaders = new Headers(fetchMock.mock.calls[1]?.[1]?.headers);
    expect(validHeaders.get("X-Settlebook-Cohort")).toBe("sb-cohort-fixed-01");
    expect(invalidHeaders.get("X-Settlebook-Cohort")).toBeNull();
  });

  it("supports V11 MFA login, self-service security, session control, and compliance admin APIs", async () => {
    fetchMock.mockResolvedValueOnce(
      new Response(JSON.stringify({ detail: "TOTP required", code: "MFA_REQUIRED" }), { status: 401 })
    );
    await expect(apiClient.login("admin@settlebook.dev", "pw")).rejects.toSatisfy(
      (err: unknown) => err instanceof ApiError && err.status === 401 && err.code === "MFA_REQUIRED"
    );

    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify(makeSession("mfa-tok")), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ email: "admin@settlebook.dev" }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(makeSession("pw-tok")), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ secretBase32: "ABC" }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ totpEnabled: true }), { status: 200 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response(JSON.stringify([]), { status: 200 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ revokedSessionCount: 2 }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ id: "u-1" }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ id: "u-1" }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify([]), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ totalEvents: 1 }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ id: "log-1" }), { status: 201 }))
      .mockResolvedValueOnce(new Response("id,action\n1,LOGIN\n", { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ tenantCode: "CHICKEN_KING" }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ newTenantStatus: "ARCHIVED" }), { status: 200 }));

    await apiClient.login("admin@settlebook.dev", "pw", { totpCode: "123456", backupCode: "ABCD-EFGH" });
    await apiClient.getSecurityProfile("tok");
    await apiClient.changePassword("tok", { currentPassword: "old", newPassword: "NewPassword#2026" });
    await apiClient.beginTotpSetup("tok");
    await apiClient.confirmTotpSetup("tok", "123456");
    await apiClient.disableTotp("tok", { currentPassword: "pw", totpCode: "123456" });
    await apiClient.listActiveSessions("tok");
    await apiClient.revokeSession("tok", "fam-1");
    await apiClient.logoutAllSessions("tok");
    await apiClient.unlockAdminUser("tok", "u-1");
    await apiClient.resetAdminUserMfa("tok", "u-1");
    await apiClient.listSecurityAuditLogs("tok", {
      category: "AUTH",
      outcome: "FAILURE",
      from: "2026-12-01",
      to: "2026-12-21",
      limit: 50,
    });
    await apiClient.summarizeSecurityAuditLogs("tok", { from: "2026-12-01", to: "2026-12-21" });
    await apiClient.recordMonthlyAuditInspection("tok", { inspectionPeriod: "2026-12", reviewerNote: "ok" });
    const auditCsv = await apiClient.exportSecurityAuditLogsCsv("tok", {
      category: "AUTH",
      outcome: "SUCCESS",
      from: "2026-12-01",
      to: "2026-12-21",
      limit: 100,
    });
    expect(auditCsv).toContain("LOGIN");
    await apiClient.exportTenantComplianceBundle("tok");
    await apiClient.offboardTenant("tok", {
      confirmationPhrase: "OFFBOARD-CHICKEN_KING",
      anonymizeUserPii: true,
      reason: "contract ended",
    });

    expect(fetchMock.mock.calls[12]?.[0]).toBe(
      "/api/v1/admin/audit-logs?category=AUTH&outcome=FAILURE&from=2026-12-01&to=2026-12-21&limit=50"
    );
    expect(fetchMock.mock.calls[13]?.[0]).toBe("/api/v1/admin/audit-logs/summary?from=2026-12-01&to=2026-12-21");
    expect(fetchMock.mock.calls[15]?.[0]).toBe(
      "/api/v1/admin/audit-logs/export.csv?category=AUTH&outcome=SUCCESS&from=2026-12-01&to=2026-12-21&limit=100"
    );
  });

  it("preserves session on transient 503/429 refresh failures while clearing session on definitive 401 refresh failure", async () => {
    const syncSpy = vi.fn();
    registerSessionSyncHandler(syncSpy);
    try {
      fetchMock
        .mockResolvedValueOnce(new Response(JSON.stringify({ detail: "DB busy" }), { status: 503, headers: { "Retry-After": "3" } }))
        .mockResolvedValueOnce(new Response(JSON.stringify({ detail: "Too fast" }), { status: 429 }))
        .mockResolvedValueOnce(new Response(JSON.stringify({ detail: "Expired cookie" }), { status: 401 }));

      await expect(apiClient.refresh()).rejects.toSatisfy(
        (err: unknown) => err instanceof ApiError && err.status === 503
      );
      await expect(apiClient.refresh()).rejects.toSatisfy(
        (err: unknown) => err instanceof ApiError && err.status === 429
      );
      expect(syncSpy).not.toHaveBeenCalled();

      await expect(apiClient.refresh()).rejects.toSatisfy(
        (err: unknown) => err instanceof ApiError && err.status === 401
      );
      expect(syncSpy).toHaveBeenCalledWith(null);
    } finally {
      registerSessionSyncHandler(null);
    }
  });

  it("handles non-object and non-string JSON error payloads without returning [object Object] or empty messages", async () => {
    fetchMock
      .mockResolvedValueOnce(new Response("null", { status: 500 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: { nested: true }, message: "   ", title: "Fallback Title" }), { status: 400 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(["array", "payload"]), { status: 422 }));

    await expect(apiClient.listStores("tok-1")).rejects.toThrow("HTTP 500");
    await expect(apiClient.listStores("tok-1")).rejects.toThrow("Fallback Title");
    await expect(apiClient.listStores("tok-1")).rejects.toThrow("HTTP 422");
  });

  it("propagates optional tenantId query param across analytics API endpoints for SUPER_ADMIN", async () => {
    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify([]), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ acceptedCount: 1 }), { status: 200 }));

    await apiClient.listTenantExperiments("tok-super", undefined, "tenant-alpha");
    await apiClient.ingestUxEvents("tok-super", { events: [] }, { tenantId: "tenant-alpha" });

    expect(fetchMock.mock.calls[0]?.[0]).toBe("/api/v1/analytics/experiments?tenantId=tenant-alpha");
    expect(fetchMock.mock.calls[1]?.[0]).toBe("/api/v1/analytics/events?tenantId=tenant-alpha");
  });

  it("discards an in-flight refresh response if logout runs before refresh settles (prevents session resurrection)", async () => {
    const syncSpy = vi.fn();
    registerSessionSyncHandler(syncSpy);
    const deferredRefresh: { resolve?: (resp: Response) => void } = {};
    fetchMock
      .mockImplementationOnce(
        () =>
          new Promise<Response>((resolve) => {
            deferredRefresh.resolve = resolve;
          })
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 }));

    try {
      const pendingRefresh = apiClient.refresh();
      await apiClient.logout();
      deferredRefresh.resolve?.(new Response(JSON.stringify(makeSession("resurrected-tok")), { status: 200 }));

      await expect(pendingRefresh).rejects.toSatisfy(
        (err: unknown) => err instanceof ApiError && err.code === "STALE_AUTH_REFRESH"
      );
      expect(syncSpy).not.toHaveBeenCalledWith(expect.objectContaining({ accessToken: "resurrected-tok" }));
    } finally {
      registerSessionSyncHandler(null);
    }
  });

  it("retries 401 with single-flight refresh on /api/v1/auth/me and Bearer-challenged change-password, but never on wrong password 401", async () => {
    fetchMock
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ detail: "Expired" }), {
          status: 401,
          headers: { "WWW-Authenticate": 'Bearer error="invalid_token"' },
        })
      )
      .mockResolvedValueOnce(new Response(JSON.stringify(makeSession("fresh-sec-tok")), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ email: "admin@settlebook.dev" }), { status: 200 }));

    const profile = await apiClient.getSecurityProfile("expired-tok");
    expect(profile.email).toBe("admin@settlebook.dev");
    expect(fetchMock).toHaveBeenCalledTimes(3);

    fetchMock.mockReset();
    fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({ detail: "Wrong current password" }), { status: 401 }));
    await expect(
      apiClient.changePassword("valid-tok", { currentPassword: "bad", newPassword: "NewPassword#2026" })
    ).rejects.toThrow("Wrong current password");
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("propagates scoped SUPER_ADMIN tenantId across admin and settlement query/body endpoints", async () => {
    syncScopedSuperAdminTenantId("tenant-super-99");
    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify([]), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ id: "s-1" }), { status: 201 }))
      .mockResolvedValueOnce(new Response(JSON.stringify([]), { status: 200 }));

    await apiClient.listAdminStores("tok-super");
    await apiClient.createAdminStore("tok-super", {
      storeCode: "S-99",
      name: "Super Store",
      businessRegistrationNo: "123-45-67890",
    });
    await apiClient.listOrders("tok-super", { limit: 10 });

    expect(fetchMock.mock.calls[0]?.[0]).toBe("/api/v1/admin/stores?tenantId=tenant-super-99");
    const createBody = fetchMock.mock.calls[1]?.[1]?.body;
    expect(typeof createBody === "string" ? (JSON.parse(createBody) as Record<string, unknown>) : null).toMatchObject({
      tenantId: "tenant-super-99",
      storeCode: "S-99",
    });
    expect(fetchMock.mock.calls[2]?.[0]).toBe("/api/v1/orders?limit=10&tenantId=tenant-super-99");
  });
});
