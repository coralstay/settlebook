// ---
// title: k6 무중단 배포 준비 상태 스모크 검증 스크립트 (로컬 · Cloud Run 겸용)
// description: '로컬(/actuator/health/readiness) 또는 Cloud Run 공개 게이트웨이(/ · /v3/api-docs · /sim/chaos)를 연속 폴링해 실패율 0%를 검증한다.'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-20'
// ---
// [왜] 롤링·블루-그린·카나리 배포 전환 과정에서 트래픽 단절이나 5xx 오류가 단 한 건도 발생하지 않는지
//   로컬 Kubernetes와 Cloud Run 공개 3계층 프록시 양쪽에서 연속 프로브로 확인해야 한다.
// [동작] PROFILE=local(기본)에서는 GET /actuator/health/readiness의 HTTP 200·status UP을 검증한다.
//   PROFILE=cloudrun에서는 setup()에서 3계층 콜드 스타트 워밍업을 완료한 뒤 가상 사용자(기본 4명)가
//   GET /, GET /v3/api-docs, GET /sim/chaos를 연속 호출하며 오류율 0%와 p95 2000ms 미만(워밍업 제외)을 강제한다.
// [확인] 로컬 전체 스택(DURATION=15s, 2026-12-13: 365건 0% 실패) 및 Cloud Run 라이브 synthetic-traffic.yml(k6-zero-downtime)로 검증한다.
// [한계] 읽기 전용 헬스·프록시 경로만 점검하므로 쓰기 트랜잭션 락 경합과 3자 대사는 cloudrun-mixed-traffic-profile.js로 병행 검증한다.

import http from "k6/http";
import { check, sleep } from "k6";

const PROFILE = (__ENV.PROFILE || "local").toLowerCase();
const IS_CLOUDRUN = PROFILE === "cloudrun";
const BASE_URL = (__ENV.BASE_URL || (IS_CLOUDRUN ? "https://settlebook-web-nwdgfa6bwq-du.a.run.app" : "http://localhost:8080")).replace(/\/+$/, "");
const VUS = Math.min(Math.max(parseInt(__ENV.VUS || (IS_CLOUDRUN ? "4" : "5"), 10), 1), 10);
const DURATION = __ENV.DURATION || (IS_CLOUDRUN ? "30s" : "60s");

export const options = {
  setupTimeout: "120s",
  vus: VUS,
  duration: DURATION,
  thresholds: IS_CLOUDRUN
    ? {
        "http_req_failed{phase:measured}": ["rate==0"],
        "http_req_duration{phase:measured}": ["p(95)<2000", "p(99)<4000"],
        checks: ["rate==1.0"],
      }
    : {
        http_req_failed: ["rate==0"],
        checks: ["rate==1.0"],
      },
};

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
  if (!IS_CLOUDRUN) {
    return { profile: PROFILE };
  }
  const rWeb = warmupGet("/");
  const rApi = warmupGet("/v3/api-docs");
  const rSim = warmupGet("/sim/chaos");
  check(rWeb, { "warmup web 200": (r) => r.status === 200 });
  check(rApi, { "warmup api openapi 200": (r) => r.status === 200 });
  check(rSim, { "warmup simulator chaos 200": (r) => r.status === 200 });
  return { profile: PROFILE };
}

export default function () {
  if (!IS_CLOUDRUN) {
    const res = http.get(`${BASE_URL}/actuator/health/readiness`, { tags: { phase: "measured" } });
    check(res, {
      "readiness 200": (r) => r.status === 200,
      "status UP": (r) => r.json("status") === "UP",
    });
    sleep(0.2);
    return;
  }

  const paths = ["/", "/v3/api-docs", "/sim/chaos"];
  const targetPath = paths[(__VU + __ITER) % paths.length];
  const res = http.get(`${BASE_URL}${targetPath}`, { timeout: "25s", tags: { phase: "measured" } });
  check(res, {
    "cloudrun gateway 200": (r) => r.status === 200,
  });
  sleep(0.25);
}
