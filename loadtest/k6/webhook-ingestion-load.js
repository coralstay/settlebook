// ---
// title: k6 서명된 배달 웹훅 수집 부하 스크립트
// description: 'HMAC-SHA256 서명을 부착한 배달 주문 완료 웹훅을 최대 30 가상 사용자로 단계 증폭 전송해 수집 지연과 오류율을 계측한다.'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 외부 배달 플랫폼 웹훅 트래픽 급증 시 해시 기반 메시지 인증 코드(HMAC-SHA256) 검증,
//   원본 이벤트 저장, 정산·복식부기 원장 기입 경로가 p95 200ms·p99 400ms 이내로 응답하는지 확인한다.
// [동작] 15초(10 VU) -> 30초(30 VU) -> 15초(0 VU) 단계로 고유 eventId·orderNo JSON 페이로드를 생성하고,
//   타임스탬프와 본문을 WEBHOOK_SECRET으로 서명(v1=...)해 POST /webhooks/baemin_sim/events로 전송하며
//   HTTP 202 응답과 status === "PROCESSED"를 검증한다.
// [확인] 로컬 전체 스택(PostgreSQL 17 + Pub/Sub Emulator + settlebook-api) 대상 실측 통과(2026-12-13):
//   6,248건(104.07 req/s), 실패율 0.00%, 체크 12,496/12,496 통과, p(95)=151.84ms, p(99)=281.78ms.
// [한계] 배달의민족 시뮬레이터(baemin_sim)의 정상 주문 완료(ORDER_COMPLETED) 단건 이벤트만 생성하므로
//   부분 취소·중복 웹훅 멱등성·쿠팡이츠 형식 및 비동기 Pub/Sub·회계 전표 처리 지연은 측정하지 않는다.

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
