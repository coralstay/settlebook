import crypto from "k6/crypto";
import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  stages: [
    { duration: "15s", target: 10 },
    { duration: "30s", target: 30 },
    { duration: "15s", target: 0 },
  ],
  thresholds: {
    http_req_duration: ["p(95)<200", "p(99)<400"],
    http_req_failed: ["rate<0.001"],
  },
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const TENANT_CODE = __ENV.TENANT_CODE || "CHICKEN_KING";
const STORE_CODE = __ENV.STORE_CODE || "CK-GANGNAM";
const WEBHOOK_SECRET = __ENV.WEBHOOK_SECRET || "dev-baemin-hmac-secret";

export default function () {
  const uniqueId = `${__VU}-${__ITER}-${Date.now()}`;
  const payload = JSON.stringify({
    eventId: `k6-evt-${uniqueId}`,
    eventType: "ORDER_COMPLETED",
    storeCode: STORE_CODE,
    orderNo: `k6-ord-${uniqueId}`,
    orderedAt: new Date().toISOString(),
    amounts: {
      foodAmount: 28000,
      deliveryTip: 3000,
      baeminCoupon: 1000,
      brandCoupon: 500,
      storeCoupon: 500,
      sharedPromoCoupon: 0,
      vatExemptAmount: 0,
    },
  });

  const ts = Math.floor(Date.now() / 1000);
  const sig = "v1=" + crypto.hmac("sha256", WEBHOOK_SECRET, `${ts}.${payload}`, "hex");

  const res = http.post(`${BASE_URL}/webhooks/baemin_sim/events`, payload, {
    headers: {
      "Content-Type": "application/json",
      "X-Settlebook-Tenant-Code": TENANT_CODE,
      "X-Settlebook-Timestamp": String(ts),
      "X-Settlebook-Signature": sig,
    },
  });

  check(res, {
    "status is 202": (r) => r.status === 202,
    "event processed": (r) => r.json("status") === "PROCESSED",
  });

  sleep(0.1);
}
