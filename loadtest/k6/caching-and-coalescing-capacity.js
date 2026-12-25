// ---
// title: loadtest/k6/caching-and-coalescing-capacity
// description: 'PostgreSQL 18 + Valkey 8 + HikariCP pool=4 실스택에서 L4 캐시 읽기·열린 정산 동시 병합·무효화 스탬피드·공개 CDN 오리진 한계를 실측하는 k6 스크립트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] PR #89(L4a Caffeine + L4b Valkey Lua 세대 무효화 + InFlightReadCoalescer + Cloud CDN 오리진) 도입 이후
//   Tier 0 단일 복제본 커넥션 풀(HIKARI_MAX_POOL_SIZE=4) 환경에서 각 캐시 경로가 실제로 초당 몇 요청(req/s)까지
//   HTTP 5xx 0건 및 2,000ms 상한 이내로 버티는지 실측 정본이 필요하다.
// [동작] MODE(l4_cached_read_ramp | open_financial_coalescing_storm | stampede_invalidation_wave | public_cdn_origin_ramp)에
//   따라 단계별 도착률 또는 동시 스탬피드 부하를 인가하고 응답 코드·Cache-Status·지연 분포·텔레메트리 변화량을 수집한다.
// [확인] 로컬 PostgreSQL 18 + Valkey 8 + settlebook-api(pool=4) + settlebook-web standalone 기동 후 k6 run으로 실행한다.
// [한계] 로컬 단일 머신 Docker PostgreSQL 18·Valkey 8·JVM 실측이며, 원격 Cloud SQL db-f1-micro 및 Cloud CDN 엣지 POP과는 구분한다.

import http from "k6/http";
import { check, sleep } from "k6";
import { Counter, Trend } from "k6/metrics";

const MODE = (__ENV.MODE || "l4_cached_read_ramp").toLowerCase();
const API_BASE_URL = (__ENV.API_BASE_URL || "http://127.0.0.1:18080").replace(/\/+$/, "");
const WEB_BASE_URL = (__ENV.WEB_BASE_URL || "http://127.0.0.1:13000").replace(/\/+$/, "");
const ADMIN_EMAIL = __ENV.ADMIN_EMAIL || "admin@settlebook.dev";
const ADMIN_PASSWORD = __ENV.ADMIN_PASSWORD || "Settlebook!2026";
const TENANT_CODE = __ENV.TENANT_CODE || "CHICKEN_KING";

const primaryLatency = new Trend("sb_cache_primary_latency_ms", true);
const status2xx = new Counter("sb_cache_http_2xx");
const status503 = new Counter("sb_cache_http_503");
const statusOtherErr = new Counter("sb_cache_http_other_err");
const l4HitCounter = new Counter("sb_cache_l4_hit");
const l4MissCounter = new Counter("sb_cache_l4_miss");
const openBypassCounter = new Counter("sb_cache_open_bypass");
const invalidationWrites = new Counter("sb_cache_invalidation_writes");

function buildScenarios() {
  if (MODE === "open_financial_coalescing_storm") {
    return {
      open_refresh_storm: {
        executor: "ramping-arrival-rate",
        startRate: 50,
        timeUnit: "1s",
        preAllocatedVUs: 60,
        maxVUs: 200,
        stages: [
          { target: 100, duration: "10s" },
          { target: 200, duration: "10s" },
          { target: 300, duration: "10s" },
          { target: 400, duration: "10s" },
        ],
      },
    };
  }
  if (MODE === "stampede_invalidation_wave") {
    return {
      stampede_readers: {
        executor: "constant-arrival-rate",
        rate: 200,
        timeUnit: "1s",
        duration: "30s",
        preAllocatedVUs: 50,
        maxVUs: 160,
        exec: "runStampedeReader",
      },
      invalidation_writer: {
        executor: "constant-vus",
        vus: 1,
        duration: "30s",
        exec: "runInvalidationWriter",
      },
    };
  }
  if (MODE === "public_cdn_origin_ramp") {
    return {
      public_origin_ramp: {
        executor: "ramping-arrival-rate",
        startRate: 40,
        timeUnit: "1s",
        preAllocatedVUs: 40,
        maxVUs: 160,
        stages: [
          { target: 80, duration: "10s" },
          { target: 150, duration: "10s" },
          { target: 250, duration: "10s" },
        ],
      },
    };
  }
  return {
    l4_cached_ramp: {
      executor: "ramping-arrival-rate",
      startRate: 100,
      timeUnit: "1s",
      preAllocatedVUs: 60,
      maxVUs: 250,
      stages: [
        { target: 250, duration: "10s" },
        { target: 500, duration: "10s" },
        { target: 750, duration: "10s" },
        { target: 1000, duration: "10s" },
      ],
    },
  };
}

export const options = {
  setupTimeout: "60s",
  teardownTimeout: "60s",
  scenarios: buildScenarios(),
  summaryTrendStats: ["avg", "min", "med", "p(90)", "p(95)", "p(99)", "max"],
};

function recordResponseMetrics(response) {
  primaryLatency.add(response.timings.duration);
  if (response.status >= 200 && response.status < 300) {
    status2xx.add(1);
  } else if (response.status === 503) {
    status503.add(1);
  } else {
    statusOtherErr.add(1);
  }
  const cacheStatus = (response.headers["Cache-Status"] || response.headers["cache-status"] || "").toLowerCase();
  if (cacheStatus.includes("open-financial-no-cache")) {
    openBypassCounter.add(1);
  } else if (cacheStatus.includes("; hit")) {
    l4HitCounter.add(1);
  } else if (cacheStatus.includes("fwd=miss")) {
    l4MissCounter.add(1);
  }
}

export function setup() {
  if (MODE === "public_cdn_origin_ramp") {
    return { token: "", telemetryBefore: null };
  }
  const loginResp = http.post(
    `${API_BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ email: ADMIN_EMAIL, password: ADMIN_PASSWORD }),
    { headers: { "Content-Type": "application/json" } }
  );
  if (loginResp.status !== 200) {
    throw new Error(`Login failed: status=${loginResp.status} body=${loginResp.body}`);
  }
  const token = loginResp.json("accessToken");
  const authHeaders = { Authorization: `Bearer ${token}`, "Content-Type": "application/json" };

  const rulesResp = http.get(`${API_BASE_URL}/api/v1/rules`, { headers: authHeaders });
  const existingRules = rulesResp.status === 200 ? rulesResp.json() : [];
  const baseRuleSpec = Array.isArray(existingRules) && existingRules.length > 0 ? existingRules[0].ruleSpec : null;

  // Ensure 2026-01-31 is closed so closed_month_summary is eligible for L4 caching in cached-read benchmarks
  if (MODE === "l4_cached_read_ramp" || MODE === "stampede_invalidation_wave") {
    http.post(
      `${API_BASE_URL}/api/v1/accounting/periods/close`,
      JSON.stringify({ closedThroughDate: "2026-01-31", reason: "k6 closed-month benchmark" }),
      { headers: authHeaders }
    );
    // Prime L4a/L4b once before ramp
    http.get(`${API_BASE_URL}/api/v1/rules`, { headers: authHeaders });
    http.get(`${API_BASE_URL}/api/v1/reports/daily-settlements?from=2026-01-01&to=2026-01-31`, {
      headers: authHeaders,
    });
  }

  const telemetryResp = http.get(`${API_BASE_URL}/api/v1/labs/caching/telemetry`, { headers: authHeaders });
  const telemetryBefore = telemetryResp.status === 200 ? telemetryResp.json() : null;
  return { token, telemetryBefore, baseRuleSpec };
}

export default function runDefaultScenario(data) {
  if (MODE === "public_cdn_origin_ramp") {
    const publicTargets = [
      `${WEB_BASE_URL}/api/v1/public/tenants/${TENANT_CODE}`,
      `${WEB_BASE_URL}/.well-known/jwks.json`,
      `${WEB_BASE_URL}/llms.txt`,
    ];
    const targetUrl = publicTargets[__ITER % publicTargets.length];
    const response = http.get(targetUrl);
    recordResponseMetrics(response);
    check(response, {
      "public status 200": (r) => r.status === 200,
      "public cdn cacheable": (r) =>
        (r.headers["Cdn-Cache-Control"] || r.headers["cdn-cache-control"] || "").toLowerCase().includes("public"),
    });
    return;
  }

  const authHeaders = { Authorization: `Bearer ${data.token}` };
  if (MODE === "open_financial_coalescing_storm") {
    const response = http.get(`${API_BASE_URL}/api/v1/reports/daily-settlements?from=2026-12-01&to=2026-12-25`, {
      headers: authHeaders,
    });
    recordResponseMetrics(response);
    check(response, {
      "open financial 200": (r) => r.status === 200,
      "open financial no-store": (r) =>
        (r.headers["Cache-Control"] || r.headers["cache-control"] || "").toLowerCase().includes("no-store"),
    });
    return;
  }

  // l4_cached_read_ramp: 50% rules snapshot + 50% closed-month daily settlements
  const targetUrl =
    __ITER % 2 === 0
      ? `${API_BASE_URL}/api/v1/rules`
      : `${API_BASE_URL}/api/v1/reports/daily-settlements?from=2026-01-01&to=2026-01-31`;
  const response = http.get(targetUrl, { headers: authHeaders });
  recordResponseMetrics(response);
  check(response, {
    "cached read 200": (r) => r.status === 200,
    "cached read private no-store": (r) =>
      (r.headers["Cache-Control"] || r.headers["cache-control"] || "").toLowerCase().includes("no-store"),
  });
}

export function runStampedeReader(data) {
  const authHeaders = { Authorization: `Bearer ${data.token}` };
  const targetUrl =
    __ITER % 2 === 0
      ? `${API_BASE_URL}/api/v1/rules`
      : `${API_BASE_URL}/api/v1/reports/daily-settlements?from=2026-01-01&to=2026-01-31`;
  const response = http.get(targetUrl, { headers: authHeaders });
  recordResponseMetrics(response);
  check(response, { "stampede read 200": (r) => r.status === 200 });
}

export function runInvalidationWriter(data) {
  const authHeaders = { Authorization: `Bearer ${data.token}`, "Content-Type": "application/json" };
  // Periodically publish a fresh rule version and toggle period close/reopen to force live L4a/L4b invalidation waves
  sleep(3);
  if (data.baseRuleSpec) {
    const mutatedSpec = JSON.parse(JSON.stringify(data.baseRuleSpec));
    mutatedSpec.platformCommissionBps.BAEMIN_SIM = 680 + (__ITER % 20);
    const effectiveFrom = new Date(Date.now() + (__ITER + 1) * 60_000).toISOString();
    const ruleResp = http.post(
      `${API_BASE_URL}/api/v1/rules`,
      JSON.stringify({ effectiveFrom, ruleSpec: mutatedSpec }),
      { headers: authHeaders }
    );
    if (ruleResp.status >= 200 && ruleResp.status < 300) {
      invalidationWrites.add(1);
    }
  }
  const reopenResp = http.post(
    `${API_BASE_URL}/api/v1/accounting/periods/reopen`,
    JSON.stringify({ newClosedThroughDate: null, reason: `k6 wave ${__ITER} reopen` }),
    { headers: authHeaders }
  );
  if (reopenResp.status >= 200 && reopenResp.status < 300) {
    invalidationWrites.add(1);
  }
  sleep(1);
  const closeResp = http.post(
    `${API_BASE_URL}/api/v1/accounting/periods/close`,
    JSON.stringify({ closedThroughDate: "2026-01-31", reason: `k6 wave ${__ITER} close` }),
    { headers: authHeaders }
  );
  if (closeResp.status >= 200 && closeResp.status < 300) {
    invalidationWrites.add(1);
  }
}

export function teardown(data) {
  if (MODE === "public_cdn_origin_ramp" || !data.token) {
    return;
  }
  const authHeaders = { Authorization: `Bearer ${data.token}` };
  const telemetryResp = http.get(`${API_BASE_URL}/api/v1/labs/caching/telemetry`, { headers: authHeaders });
  if (telemetryResp.status !== 200) {
    return;
  }
  const after = telemetryResp.json();
  const before = data.telemetryBefore || {};
  const coalescedDelta = (after.openFinancialCoalescedReads || 0) - (before.openFinancialCoalescedReads || 0);
  const invalidationDelta = (after.totalInvalidationSignals || 0) - (before.totalInvalidationSignals || 0);
  const ruleNs = (after.namespaces || []).find((n) => n.namespaceKey === "rule_version_snapshot") || {};
  const closedNs = (after.namespaces || []).find((n) => n.namespaceKey === "closed_month_summary") || {};
  console.log(
    JSON.stringify({
      mode: MODE,
      l4bEnabled: after.l4bEnabled,
      l4bHealthy: after.l4bHealthy,
      pgBufferHitRatioPercent: (after.databaseBufferStats || {}).bufferHitRatioPercent,
      pgActiveBackends: (after.databaseBufferStats || {}).activeBackends,
      openFinancialCoalescedDelta: coalescedDelta,
      invalidationSignalsDelta: invalidationDelta,
      ruleNamespace: {
        windowHitRatePercent: ruleNs.windowHitRatePercent,
        windowRequestCount: ruleNs.windowRequestCount,
        stampedeCoalescedCount: ruleNs.stampedeCoalescedCount,
        explicitInvalidationCount: ruleNs.explicitInvalidationCount,
        healthStatus: ruleNs.healthStatus,
      },
      closedMonthNamespace: {
        windowHitRatePercent: closedNs.windowHitRatePercent,
        windowRequestCount: closedNs.windowRequestCount,
        stampedeCoalescedCount: closedNs.stampedeCoalescedCount,
        explicitInvalidationCount: closedNs.explicitInvalidationCount,
        healthStatus: closedNs.healthStatus,
      },
    })
  );
}
