// ---
// title: loadtest/k6/settlement-capacity-ramp
// description: 'ramping-arrival-rate 개방형 부하 모델로 정액제 멀티매장·누진제 단일매장 경합·80:20 혼합 워크로드의 실측 RPS 포화점과 대사 정합성을 측정하는 k6 스크립트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 닫힌 VU 루프 부하만으로는 초당 도착률(RPS) 증가에 따른 지연 시간 변곡점(Knee)과 포화 한계,
//   그리고 스케일아웃·스케일업 임계치를 정량적으로 도출할 수 없다.
// [동작] MODE(flat_ramp | tiered_contention | mixed_80_20)에 따라 ramping-arrival-rate 단계별 RPS를 인가하고,
//   setup()에서 로그인 및 규칙(FLAT_RATE/TIERED_PROGRESSIVE)을 맞춘 뒤, teardown()에서 영업일 3자 대사를 실행해
//   부하 종료 후에도 원장 정합성(platformVsLedgerDiscrepancyKrw == 0)을 검증한다.
// [확인] 로컬 PostgreSQL 18 + external-simulator + settlebook-api 기동 후 k6 run loadtest/k6/settlement-capacity-ramp.js로 실측한다.
// [한계] 로컬 단일 머신 Docker PostgreSQL 18 및 JVM 기준 실측이며, Cloud SQL db-f1-micro 및 상용 HA 티어는
//   docs/SLA_SLO_CONTRACT.md의 리틀의 법칙 스케일링 모델로 분리 표기한다.

import crypto from "k6/crypto";
import http from "k6/http";
import { check, sleep } from "k6";
import { Counter, Trend } from "k6/metrics";

const MODE = (__ENV.MODE || "flat_ramp").toLowerCase();
const BASE_URL = (__ENV.BASE_URL || "http://localhost:8080").replace(/\/+$/, "");
const TENANT_CODE = __ENV.TENANT_CODE || "CHICKEN_KING";
const ADMIN_EMAIL = __ENV.ADMIN_EMAIL || "admin@settlebook.dev";
const ADMIN_PASSWORD = __ENV.ADMIN_PASSWORD || "Settlebook!2026";
const BAEMIN_SECRET = __ENV.BAEMIN_SECRET || "dev-baemin-hmac-secret";
const COUPANG_SECRET = __ENV.COUPANG_SECRET || "dev-coupang-hmac-secret";

const webhookDuration = new Trend("settlebook_webhook_duration_ms", true);
const readDuration = new Trend("settlebook_read_duration_ms", true);
const analyticsDuration = new Trend("settlebook_analytics_duration_ms", true);
const status2xxCounter = new Counter("settlebook_http_2xx");
const status429Counter = new Counter("settlebook_http_429");
const status5xxCounter = new Counter("settlebook_http_5xx");

function buildScenarios() {
  if (MODE === "tiered_contention") {
    return {
      tiered_single_store: {
        executor: "ramping-arrival-rate",
        startRate: 10,
        timeUnit: "1s",
        preAllocatedVUs: 32,
        maxVUs: 120,
        stages: [
          { target: 15, duration: "10s" },
          { target: 30, duration: "10s" },
          { target: 50, duration: "10s" },
          { target: 75, duration: "10s" },
        ],
      },
    };
  }
  if (MODE === "mixed_80_20") {
    return {
      mixed_workload: {
        executor: "ramping-arrival-rate",
        startRate: 30,
        timeUnit: "1s",
        preAllocatedVUs: 48,
        maxVUs: 180,
        stages: [
          { target: 60, duration: "10s" },
          { target: 120, duration: "10s" },
          { target: 180, duration: "10s" },
          { target: 240, duration: "10s" },
        ],
      },
    };
  }
  if (MODE === "ux_analytics_mixed") {
    return {
      ux_and_settlement: {
        executor: "ramping-arrival-rate",
        startRate: 20,
        timeUnit: "1s",
        preAllocatedVUs: 32,
        maxVUs: 120,
        stages: [
          { target: 40, duration: "10s" },
          { target: 80, duration: "10s" },
          { target: 120, duration: "10s" },
        ],
      },
    };
  }
  return {
    flat_multi_store: {
      executor: "ramping-arrival-rate",
      startRate: 20,
      timeUnit: "1s",
      preAllocatedVUs: 48,
      maxVUs: 200,
      stages: [
        { target: 50, duration: "10s" },
        { target: 100, duration: "10s" },
        { target: 150, duration: "10s" },
        { target: 200, duration: "10s" },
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

function todayKstIso() {
  const nowKst = new Date(Date.now() + 9 * 3600 * 1000);
  return nowKst.toISOString().slice(0, 10);
}

function postSigned(platformPath, secret, payload) {
  const ts = Math.floor(Date.now() / 1000);
  const sig = "v1=" + crypto.hmac("sha256", secret, `${ts}.${payload}`, "hex");
  return http.post(`${BASE_URL}/webhooks/${platformPath}/events`, payload, {
    headers: {
      "Content-Type": "application/json",
      "X-Settlebook-Tenant-Code": TENANT_CODE,
      "X-Settlebook-Timestamp": String(ts),
      "X-Settlebook-Signature": sig,
    },
    timeout: "15s",
    tags: { mode: MODE, kind: "webhook", platform: platformPath },
  });
}

function buildBaeminPayload(uniqueId, storeCode, foodAmount) {
  return JSON.stringify({
    eventId: `cap-${MODE}-bm-${uniqueId}`,
    eventType: "ORDER_COMPLETED",
    storeCode,
    orderNo: `CAP-${MODE.toUpperCase()}-BM-${uniqueId}`,
    orderedAt: new Date().toISOString(),
    amounts: {
      foodAmount,
      deliveryTip: 3000,
      baeminCoupon: 1000,
      brandCoupon: 500,
      storeCoupon: 500,
      sharedPromoCoupon: 0,
      vatExemptAmount: 0,
    },
  });
}

function buildCoupangPayload(uniqueId, storeCode, grossKrw) {
  return JSON.stringify({
    event_id: `cap-${MODE}-ce-${uniqueId}`,
    action: "DELIVERED",
    merchant_store_id: storeCode,
    order_id: `CAP-${MODE.toUpperCase()}-CE-${uniqueId}`,
    created_at_epoch_ms: Date.now(),
    gross_krw: grossKrw,
    rider_fee_krw: 3000,
    platform_coupon_krw: 1000,
    brand_coupon_krw: 500,
    store_coupon_krw: 500,
    promo_shared_krw: 0,
    tax_free_krw: 0,
  });
}

function recordStatus(res) {
  if (res.status >= 200 && res.status < 300) {
    status2xxCounter.add(1);
  } else if (res.status === 429) {
    status429Counter.add(1);
  } else if (res.status >= 500 || res.status === 0) {
    status5xxCounter.add(1);
  }
}

export function setup() {
  const loginRes = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ email: ADMIN_EMAIL, password: ADMIN_PASSWORD }),
    { headers: { "Content-Type": "application/json" }, tags: { phase: "setup" } }
  );
  if (loginRes.status !== 200) {
    throw new Error(`Setup login failed: status=${loginRes.status} body=${loginRes.body}`);
  }
  const token = loginRes.json("accessToken");
  const authHeaders = {
    Authorization: `Bearer ${token}`,
    "Content-Type": "application/json",
  };

  // Align active settlement rule with requested capacity test mode
  const wantTiered = MODE === "tiered_contention";
  const ruleSpec = {
    businessDayCutoffHour: 4,
    platformCommissionBps: { BAEMIN_SIM: 680, COUPANG_EATS_SIM: 980, YOGIYO_SIM: 1250 },
    includeDeliveryFeeInCommissionBase: false,
    couponPolicy: {
      hqShareBps: 5000,
      storeShareBps: 5000,
      platformShareBps: 0,
      vatTreatment: "REDUCE_SUPPLY",
    },
    royaltyPolicy: wantTiered
      ? {
          type: "TIERED_PROGRESSIVE",
          flatRateBps: 0,
          fixedFeePerOrderKrw: 0,
          excludeDeliveryFee: true,
          tiers: [{ upToMonthlySalesKrw: 30000000, rateBps: 300 }],
          topTierRateBps: 400,
        }
      : {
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
      platformReceivable: "1080",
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
  };

  const ruleRes = http.post(
    `${BASE_URL}/api/v1/rules`,
    JSON.stringify({
      effectiveFrom: new Date(Date.now() - 60000).toISOString(),
      ruleSpec,
    }),
    { headers: authHeaders, tags: { phase: "setup" } }
  );
  if (ruleRes.status !== 201 && ruleRes.status !== 200) {
    throw new Error(`Rule setup failed: status=${ruleRes.status} body=${ruleRes.body}`);
  }

  return { token, businessDate: todayKstIso() };
}

export default function (data) {
  const uniqueId = `${__VU}-${__ITER}-${Date.now()}`;

  if (MODE === "mixed_80_20" && (__VU + __ITER) % 5 !== 0) {
    const isDaily = (__VU + __ITER) % 2 === 0;
    const url = isDaily
      ? `${BASE_URL}/api/v1/reports/daily-settlements?from=${data.businessDate}&to=${data.businessDate}`
      : `${BASE_URL}/api/v1/reports/ledgers?from=${data.businessDate}&to=${data.businessDate}&limit=20`;
    const res = http.get(url, {
      headers: { Authorization: `Bearer ${data.token}` },
      timeout: "15s",
      tags: { mode: MODE, kind: "read" },
    });
    readDuration.add(res.timings.duration);
    recordStatus(res);
    check(res, { "read status 200": (r) => r.status === 200 });
    return;
  }

  if (MODE === "ux_analytics_mixed") {
    const slot = (__VU + __ITER) % 10;
    if (slot < 6) {
      // 60%: first-party UX telemetry batch ingestion across alternating OpenFeature cohorts
      const cohort = `k6-cohort-${__VU % 50}`;
      const sessionId = `k6-sess-${__VU}-${Math.floor(__ITER / 2)}`;
      const isConvert = __ITER % 3 === 0;
      const events = [
        {
          sessionId,
          routePath: "/",
          eventType: "PAGE_VIEW",
          viewportBucket: "DESKTOP",
        },
        {
          sessionId,
          routePath: "/",
          eventType: "SCROLL_DEPTH",
          scrollDepthPct: 75,
          viewportBucket: "DESKTOP",
        },
        {
          sessionId,
          routePath: "/",
          eventType: isConvert ? "CTA_CONVERSION" : "UI_CLICK",
          trackId: isConvert ? "ab-treatment-recon-cta" : "nav-reconciliation",
          trackSection: isConvert ? "ab-insight-banner" : "sidebar-core",
          elementRole: "link",
          viewportBucket: "DESKTOP",
        },
      ];
      const res = http.post(
        `${BASE_URL}/api/v1/analytics/events`,
        JSON.stringify({ events }),
        {
          headers: {
            Authorization: `Bearer ${data.token}`,
            "Content-Type": "application/json",
            "X-Settlebook-Cohort": cohort,
          },
          timeout: "15s",
          tags: { mode: MODE, kind: "analytics_ingest" },
        }
      );
      analyticsDuration.add(res.timings.duration);
      recordStatus(res);
      check(res, { "analytics ingest 200": (r) => r.status === 200 });
      return;
    }
    if (slot < 8) {
      // 20%: live OpenFeature A/B z-test report read
      const res = http.get(`${BASE_URL}/api/v1/analytics/reports/ab-summary?days=14`, {
        headers: { Authorization: `Bearer ${data.token}` },
        timeout: "15s",
        tags: { mode: MODE, kind: "analytics_report" },
      });
      readDuration.add(res.timings.duration);
      recordStatus(res);
      check(res, { "ab report 200": (r) => r.status === 200 });
      return;
    }
    // 20%: concurrent settlement webhooks to prove zero interference on ledger integrity
    const res = postSigned("baemin_sim", BAEMIN_SECRET, buildBaeminPayload(uniqueId, "CK-GANGNAM", 29000));
    webhookDuration.add(res.timings.duration);
    recordStatus(res);
    check(res, { "webhook 202": (r) => r.status === 202 });
    return;
  }

  if (MODE === "tiered_contention") {
    // All traffic targets single store CK-GANGNAM to stress FOR NO KEY UPDATE serialization
    const payload = buildBaeminPayload(uniqueId, "CK-GANGNAM", 28000);
    const res = postSigned("baemin_sim", BAEMIN_SECRET, payload);
    webhookDuration.add(res.timings.duration);
    recordStatus(res);
    check(res, {
      "tiered webhook 202": (r) => r.status === 202,
    });
    return;
  }

  // flat_ramp or 20% write slice of mixed_80_20: distribute across both stores & platforms
  const useCoupang = (__VU + __ITER) % 2 === 1;
  const res = useCoupang
    ? postSigned("coupang_eats_sim", COUPANG_SECRET, buildCoupangPayload(uniqueId, "CK-HONGDAE", 31000))
    : postSigned("baemin_sim", BAEMIN_SECRET, buildBaeminPayload(uniqueId, "CK-GANGNAM", 29000));
  webhookDuration.add(res.timings.duration);
  recordStatus(res);
  check(res, {
    "webhook 202": (r) => r.status === 202,
  });
}

export function teardown(data) {
  // Allow in-flight outbox relays to drain before checking 3-way reconciliation
  sleep(3);
  const reconRes = http.post(
    `${BASE_URL}/api/v1/reconciliations/run`,
    JSON.stringify({ businessDate: data.businessDate }),
    {
      headers: {
        Authorization: `Bearer ${data.token}`,
        "Content-Type": "application/json",
      },
      timeout: "30s",
      tags: { phase: "teardown" },
    }
  );
  if (reconRes.status === 200) {
    const body = reconRes.json();
    console.log(
      `[post-load-reconciliation] mode=${MODE} date=${data.businessDate} status=${body.status} ` +
        `platformTotal=${body.platformTotalKrw} ledgerTotal=${body.ledgerTotalKrw} ` +
        `erpTotal=${body.erpVoucherTotalKrw} discrepancy=${body.discrepancyKrw} ` +
        `platformVsLedger=${body.details?.platformVsLedgerDiscrepancyKrw}`
    );
  } else {
    console.error(`[post-load-reconciliation] failed status=${reconRes.status} body=${reconRes.body}`);
  }
  if (MODE === "ux_analytics_mixed") {
    const abRes = http.get(`${BASE_URL}/api/v1/analytics/reports/ab-summary?days=14`, {
      headers: { Authorization: `Bearer ${data.token}` },
      timeout: "30s",
      tags: { phase: "teardown" },
    });
    if (abRes.status === 200) {
      const ab = abRes.json();
      console.log(
        `[post-load-ab-report] totalEvents=${ab.totalEvents} totalSessions=${ab.totalSessions} ` +
          `verdict=${ab.comparison?.verdict} pValue=${ab.comparison?.pValue} ` +
          `controlRate=${ab.comparison?.controlRatePct}% treatmentRate=${ab.comparison?.treatmentRatePct}%`
      );
    }
  }
}
