// ---
// title: k6 Cloud Run 혼합 업무 트래픽 · 피크 스파이크 프로파일 스크립트
// description: '외식 프랜차이즈 점심·저녁 피크 조회 스파이크(읽기 위주)와 상한이 걸린 다중 플랫폼 웹훅 쓰기 및 최종 3자 대사를 Cloud Run에서 안전하게 재현한다.'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] 실제 사용자·가맹점 패킷이 없는 Cloud Run 서버리스 환경에서 Cloud Monitoring 대시보드 6개 패널,
//   인스턴스 자동 확장(0->1->2), db-f1-micro 연결 예산(최대 25개), 다중 플랫폼 정산·3자 대사 정합성을 한 번에 실측해야 한다.
// [동작] setup()에서 3계층 콜드 스타트 워밍업·로그인·초기 웹훅 1건으로 서버 영업일(businessDate)을 확보하고,
//   read_spike 시나리오(0->4->8->0 VU, 읽기 비중 높음)와 bounded_webhook_writes 시나리오(MAX_WRITES<=30, 배민·쿠팡이츠·중복·취소)를
//   병행 실행한 뒤 teardown()에서 POST /api/v1/reconciliations/run으로 MATCHED(차액 0원)를 검증한다.
// [확인] GitHub Actions synthetic-traffic.yml(mode=k6-cloudrun-mixed) 원격 라이브 실행과 k6 임계치 판정으로 검증한다.
// [한계] db-f1-micro 20 GB 디스크 보호를 위해 쓰기 반복 횟수를 최대 30건으로 강제 제한하며,
//   대규모 지속 쓰기 부하(수만 건)는 로컬 또는 전용 부하 테스트 데이터베이스에서 별도 수행해야 한다.

import crypto from "k6/crypto";
import http from "k6/http";
import { check, sleep } from "k6";

const BASE_URL = (__ENV.BASE_URL || "https://settlebook-web-nwdgfa6bwq-du.a.run.app").replace(/\/+$/, "");
const TENANT_CODE = __ENV.TENANT_CODE || "CHICKEN_KING";
const ADMIN_EMAIL = __ENV.ADMIN_EMAIL || "admin@settlebook.dev";
const ADMIN_PASSWORD = __ENV.ADMIN_PASSWORD || "Settlebook!2026";
const BAEMIN_SECRET = __ENV.BAEMIN_SECRET || "dev-baemin-hmac-secret";
const COUPANG_SECRET = __ENV.COUPANG_SECRET || "dev-coupang-hmac-secret";

const PEAK_READ_VUS = Math.min(Math.max(parseInt(__ENV.PEAK_READ_VUS || "8", 10), 2), 10);
const MAX_WRITES = Math.min(Math.max(parseInt(__ENV.MAX_WRITES || "12", 10), 4), 30);

export const options = {
  setupTimeout: "120s",
  teardownTimeout: "60s",
  scenarios: {
    read_spike: {
      executor: "ramping-vus",
      exec: "readWorkload",
      startVUs: 0,
      stages: [
        { duration: "10s", target: Math.max(2, Math.floor(PEAK_READ_VUS / 2)) },
        { duration: "20s", target: PEAK_READ_VUS },
        { duration: "10s", target: 0 },
      ],
      gracefulRampDown: "5s",
    },
    bounded_webhook_writes: {
      executor: "shared-iterations",
      exec: "writeWorkload",
      vus: 2,
      iterations: MAX_WRITES,
      maxDuration: "60s",
    },
  },
  thresholds: {
    "http_req_failed{phase:measured}": ["rate<0.01"],
    "http_req_duration{scenario:read_spike,phase:measured}": ["p(95)<2000", "p(99)<4000"],
    "http_req_duration{scenario:bounded_webhook_writes,phase:measured}": ["p(95)<3000", "p(99)<5000"],
    checks: ["rate>0.99"],
  },
};

function postSignedWebhook(platformPath, secret, payload, phaseTag) {
  const ts = Math.floor(Date.now() / 1000);
  const sig = "v1=" + crypto.hmac("sha256", secret, `${ts}.${payload}`, "hex");
  return http.post(`${BASE_URL}/webhooks/${platformPath}/events`, payload, {
    headers: {
      "Content-Type": "application/json",
      "X-Settlebook-Tenant-Code": TENANT_CODE,
      "X-Settlebook-Timestamp": String(ts),
      "X-Settlebook-Signature": sig,
    },
    timeout: phaseTag === "warmup" ? "60s" : "25s",
    tags: { phase: phaseTag, platform: platformPath },
  });
}

function baeminPayload(eventId, orderNo, eventType, storeCode, foodAmount) {
  return JSON.stringify({
    eventId,
    eventType,
    storeCode,
    orderNo,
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

function coupangPayload(eventId, orderId, action, storeCode, grossKrw) {
  return JSON.stringify({
    event_id: eventId,
    action,
    merchant_store_id: storeCode,
    order_id: orderId,
    created_at_epoch_ms: Date.now(),
    gross_krw: grossKrw,
    rider_fee_krw: 3500,
    platform_coupon_krw: 1500,
    brand_coupon_krw: 500,
    store_coupon_krw: 500,
    promo_shared_krw: 0,
    tax_free_krw: 0,
  });
}

function warmupGet(path) {
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    const res = http.get(`${BASE_URL}${path}`, { timeout: "60s", tags: { phase: "warmup" } });
    if (res.status === 200) {
      return res;
    }
    sleep(3);
  }
  return http.get(`${BASE_URL}${path}`, { timeout: "60s", tags: { phase: "warmup" } });
}

export function setup() {
  const rWeb = warmupGet("/");
  const rApi = warmupGet("/v3/api-docs");
  const rSim = warmupGet("/sim/chaos");
  check(rWeb, { "setup web 200": (r) => r.status === 200 });
  check(rApi, { "setup api openapi 200": (r) => r.status === 200 });
  check(rSim, {
    "setup sim chaos clean": (r) => r.status === 200 && r.json("erpFailureMode") === "NONE",
  });

  let loginRes;
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    loginRes = http.post(
      `${BASE_URL}/api/v1/auth/login`,
      JSON.stringify({ email: ADMIN_EMAIL, password: ADMIN_PASSWORD }),
      { headers: { "Content-Type": "application/json" }, timeout: "60s", tags: { phase: "warmup" } }
    );
    if (loginRes.status === 200) {
      break;
    }
    sleep(3);
  }
  check(loginRes, { "setup admin login 200": (r) => r.status === 200 && Boolean(r.json("accessToken")) });

  const seedId = `k6-mix-seed-${Date.now()}`;
  const seedRes = postSignedWebhook(
    "baemin_sim",
    BAEMIN_SECRET,
    baeminPayload(seedId, `k6-ord-${seedId}`, "ORDER_COMPLETED", "CK-GANGNAM", 25000),
    "warmup"
  );
  check(seedRes, { "setup seed order 202": (r) => r.status === 202 && r.json("status") === "PROCESSED" });

  return {
    token: loginRes.json("accessToken"),
    businessDate: seedRes.json("businessDate") || new Date().toISOString().slice(0, 10),
  };
}

export function readWorkload(data) {
  const authParams = {
    headers: { Authorization: `Bearer ${data.token}` },
    timeout: "25s",
    tags: { phase: "measured" },
  };
  const bd = data.businessDate;
  const pick = (__VU + __ITER) % 10;

  if (pick <= 1) {
    const r = http.get(`${BASE_URL}/`, { timeout: "25s", tags: { phase: "measured" } });
    check(r, { "read web root 200": (res) => res.status === 200 });
  } else if (pick <= 2) {
    const r = http.get(`${BASE_URL}/api/v1/reports/stores`, authParams);
    check(r, { "read stores 200": (res) => res.status === 200 });
  } else if (pick <= 5) {
    const page1 = http.get(`${BASE_URL}/api/v1/reports/ledgers?from=${bd}&to=${bd}&limit=20`, authParams);
    check(page1, { "read ledgers p1 200": (res) => res.status === 200 });
    if (page1.status === 200 && page1.json("hasNext") === true) {
      const cDate = page1.json("nextCursorDate");
      const cId = page1.json("nextCursorId");
      const page2 = http.get(
        `${BASE_URL}/api/v1/reports/ledgers?from=${bd}&to=${bd}&limit=20&cursorDate=${cDate}&cursorId=${cId}`,
        authParams
      );
      check(page2, { "read ledgers p2 200": (res) => res.status === 200 });
    }
  } else if (pick <= 7) {
    const r = http.get(`${BASE_URL}/api/v1/reports/daily-settlements?from=${bd}&to=${bd}`, authParams);
    check(r, { "read daily settlements 200": (res) => res.status === 200 });
  } else {
    const r = http.get(`${BASE_URL}/api/v1/vouchers/circuit-breaker`, authParams);
    check(r, {
      "read circuit breaker 200 CLOSED": (res) => res.status === 200 && res.json("state") === "CLOSED",
    });
  }
  sleep(0.2);
}

export function writeWorkload() {
  const uniqueId = `mix-${__VU}-${__ITER}-${Date.now()}`;
  const kind = __ITER % 4;

  if (kind === 0) {
    const res = postSignedWebhook(
      "baemin_sim",
      BAEMIN_SECRET,
      baeminPayload(`k6-${uniqueId}`, `k6-ord-${uniqueId}`, "ORDER_COMPLETED", "CK-GANGNAM", 28000),
      "measured"
    );
    check(res, { "write baemin 202 processed": (r) => r.status === 202 && r.json("status") === "PROCESSED" });
  } else if (kind === 1) {
    const payload = baeminPayload(`k6-dup-${uniqueId}`, `k6-ord-dup-${uniqueId}`, "ORDER_COMPLETED", "CK-GANGNAM", 27000);
    const first = postSignedWebhook("baemin_sim", BAEMIN_SECRET, payload, "measured");
    const dup = postSignedWebhook("baemin_sim", BAEMIN_SECRET, payload, "measured");
    check(first, { "write dup-1 202 processed": (r) => r.status === 202 && r.json("status") === "PROCESSED" });
    check(dup, { "write dup-2 202 ignored": (r) => r.status === 202 && r.json("status") === "DUPLICATE_IGNORED" });
  } else if (kind === 2) {
    const res = postSignedWebhook(
      "coupang_eats_sim",
      COUPANG_SECRET,
      coupangPayload(`k6-ce-${uniqueId}`, `k6-ord-ce-${uniqueId}`, "DELIVERED", "CK-HONGDAE", 31000),
      "measured"
    );
    check(res, { "write coupang 202 processed": (r) => r.status === 202 && r.json("status") === "PROCESSED" });
  } else {
    const orderNo = `k6-ord-rev-${uniqueId}`;
    const comp = postSignedWebhook(
      "baemin_sim",
      BAEMIN_SECRET,
      baeminPayload(`k6-rc-${uniqueId}`, orderNo, "ORDER_COMPLETED", "CK-GANGNAM", 23000),
      "measured"
    );
    const cancel = postSignedWebhook(
      "baemin_sim",
      BAEMIN_SECRET,
      baeminPayload(`k6-rx-${uniqueId}`, orderNo, "ORDER_CANCELLED", "CK-GANGNAM", 23000),
      "measured"
    );
    check(comp, { "write rev-comp 202 processed": (r) => r.status === 202 && r.json("status") === "PROCESSED" });
    check(cancel, { "write rev-cancel 202 reversed": (r) => r.status === 202 && r.json("status") === "REVERSED" });
  }
  sleep(0.35);
}

export function teardown(data) {
  const res = http.post(
    `${BASE_URL}/api/v1/reconciliations/run`,
    JSON.stringify({ businessDate: data.businessDate }),
    {
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${data.token}`,
      },
      timeout: "30s",
      tags: { phase: "teardown" },
    }
  );
  check(res, {
    "teardown reconciliation 200 MATCHED": (r) =>
      r.status === 200 && r.json("status") === "MATCHED" && r.json("discrepancyKrw") === 0,
  });
}
