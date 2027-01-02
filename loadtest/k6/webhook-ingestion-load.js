// ---
// title: k6 서명된 배달 웹훅 수집 부하 스크립트 (다중 플랫폼 · 중복 · 취소 · Cloud Run 상한 지원)
// description: 'HMAC-SHA256 서명된 배민·쿠팡이츠 주문 완료, 중복 멱등성, 취소 역분개 웹훅 수집 지연과 오류율을 계측한다.'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-02'
// ---
// [왜] 외부 배달 플랫폼 웹훅 트래픽 유입 시 해시 기반 메시지 인증 코드(HMAC-SHA256) 검증, 다중 플랫폼 정규화,
//   중복 웹훅 멱등성, 취소 역분개, 원장 기입 경로가 지연·오류 목표를 지키는지 로컬과 Cloud Run 모두에서 검증한다.
// [동작] PROFILE=local(기본)은 10->30->0 가상 사용자 단계 부하를, PROFILE=cloudrun은 db-f1-micro 20 GB 보호를 위해
//   shared-iterations 상한(MAX_WRITES<=40, VUS<=6)과 콜드 스타트 워밍업을 적용해 배민 완료·중복·취소와 쿠팡이츠 완료를 혼합 전송한다.
// [확인] 로컬 전체 스택(2026-12-13: 6,248건, p95=151.84ms, 0% 실패) 및 Cloud Run 라이브 제한 쓰기 실측으로 검증한다.
// [한계] 회계 ERP 장애 주입 및 3자 대사 일괄 검증은 scripts/ops/run_synthetic_traffic.py(chaos-drill)와 cloudrun-mixed-traffic-profile.js에서 수행한다.

import crypto from "k6/crypto";
import http from "k6/http";
import { check, sleep } from "k6";

const PROFILE = (__ENV.PROFILE || "local").toLowerCase();
const IS_CLOUDRUN = PROFILE === "cloudrun";
const BASE_URL = (__ENV.BASE_URL || (IS_CLOUDRUN ? "https://settlebook-web-nwdgfa6bwq-du.a.run.app" : "http://localhost:8080")).replace(/\/+$/, "");
const TENANT_CODE = __ENV.TENANT_CODE || "CHICKEN_KING";
const BAEMIN_SECRET = __ENV.WEBHOOK_SECRET || __ENV.BAEMIN_SECRET || "dev-baemin-hmac-secret";
const COUPANG_SECRET = __ENV.COUPANG_SECRET || "dev-coupang-hmac-secret";

const CLOUDRUN_VUS = Math.min(Math.max(parseInt(__ENV.VUS || "4", 10), 1), 6);
const CLOUDRUN_MAX_WRITES = Math.min(Math.max(parseInt(__ENV.MAX_WRITES || "16", 10), 1), 40);

export const options = IS_CLOUDRUN
  ? {
      setupTimeout: "120s",
      scenarios: {
        bounded_writes: {
          executor: "shared-iterations",
          vus: CLOUDRUN_VUS,
          iterations: CLOUDRUN_MAX_WRITES,
          maxDuration: "90s",
        },
      },
      thresholds: {
        "http_req_duration{phase:measured}": ["p(95)<2500", "p(99)<5000"],
        "http_req_failed{phase:measured}": ["rate<0.01"],
        checks: ["rate>0.99"],
      },
    }
  : {
      setupTimeout: "60s",
      stages: [
        { duration: "15s", target: 10 },
        { duration: "30s", target: 30 },
        { duration: "15s", target: 0 },
      ],
      thresholds: {
        "http_req_duration{phase:measured}": ["p(95)<200", "p(99)<400"],
        "http_req_failed{phase:measured}": ["rate<0.001"],
      },
    };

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
    timeout: "25s",
    tags: { phase: "measured", platform: platformPath },
  });
}

function buildBaemin(eventId, orderNo, eventType, storeCode, foodAmount) {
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

function buildCoupang(eventId, orderId, action, storeCode, grossKrw) {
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

export function setup() {
  if (!IS_CLOUDRUN) {
    return {};
  }
  for (const path of ["/", "/v3/api-docs", "/sim/chaos"]) {
    for (let attempt = 1; attempt <= 3; attempt += 1) {
      const r = http.get(`${BASE_URL}${path}`, { timeout: "60s", tags: { phase: "warmup" } });
      if (r.status === 200) {
        break;
      }
      sleep(3);
    }
  }
  return {};
}

export default function () {
  const uniqueId = `${__VU}-${__ITER}-${Date.now()}`;
  const selector = (__VU + __ITER) % 4;

  if (selector === 0) {
    const payload = buildBaemin(`k6-bm-${uniqueId}`, `k6-ord-bm-${uniqueId}`, "ORDER_COMPLETED", "CK-GANGNAM", 28000);
    const res = postSigned("baemin_sim", BAEMIN_SECRET, payload);
    check(res, {
      "baemin status 202": (r) => r.status === 202,
      "baemin processed": (r) => r.json("status") === "PROCESSED",
    });
  } else if (selector === 1) {
    const payload = buildBaemin(`k6-dup-${uniqueId}`, `k6-ord-dup-${uniqueId}`, "ORDER_COMPLETED", "CK-GANGNAM", 26000);
    const first = postSigned("baemin_sim", BAEMIN_SECRET, payload);
    const dup = postSigned("baemin_sim", BAEMIN_SECRET, payload);
    check(first, {
      "dup first 202 processed": (r) => r.status === 202 && r.json("status") === "PROCESSED",
    });
    check(dup, {
      "dup second 202 ignored": (r) => r.status === 202 && r.json("status") === "DUPLICATE_IGNORED",
    });
  } else if (selector === 2) {
    const payload = buildCoupang(`k6-ce-${uniqueId}`, `k6-ord-ce-${uniqueId}`, "DELIVERED", "CK-HONGDAE", 32000);
    const res = postSigned("coupang_eats_sim", COUPANG_SECRET, payload);
    check(res, {
      "coupang status 202": (r) => r.status === 202,
      "coupang processed": (r) => r.json("status") === "PROCESSED",
    });
  } else {
    const orderNo = `k6-ord-rev-${uniqueId}`;
    const comp = postSigned(
      "baemin_sim",
      BAEMIN_SECRET,
      buildBaemin(`k6-rev-c-${uniqueId}`, orderNo, "ORDER_COMPLETED", "CK-GANGNAM", 22000)
    );
    const cancel = postSigned(
      "baemin_sim",
      BAEMIN_SECRET,
      buildBaemin(`k6-rev-x-${uniqueId}`, orderNo, "ORDER_CANCELLED", "CK-GANGNAM", 22000)
    );
    check(comp, {
      "reversal orig 202 processed": (r) => r.status === 202 && r.json("status") === "PROCESSED",
    });
    check(cancel, {
      "reversal cancel 202 reversed": (r) => r.status === 202 && r.json("status") === "REVERSED",
    });
  }

  sleep(IS_CLOUDRUN ? 0.25 : 0.1);
}
