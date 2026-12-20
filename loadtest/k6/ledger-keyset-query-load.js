// ---
// title: k6 복식부기 원장 키셋 페이지네이션 조회 부하 스크립트 (로컬 · Cloud Run 겸용)
// description: '동적 조회 기간으로 원장 목록 1페이지와 키셋 커서 기반 2페이지 조회 지연 시간과 오류율을 검증한다.'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-20'
// ---
// [왜] 복식부기 원장 조회 API가 키셋 페이지네이션(business_date, id 복합 커서)으로
//   로컬 및 Cloud Run(db-f1-micro 최대 연결 25개) 동시 조회 부하에서도 목표 지연 시간을 유지하는지 계측한다.
// [동작] setup()에서 콜드 스타트 워밍업(PROFILE=cloudrun)과 /api/v1/auth/login 토큰 발급을 1회 수행하고,
//   동적 30일 조회 기간(FROM_DATE..TO_DATE)으로 /api/v1/reports/ledgers 1페이지(limit=20)와 hasNext 시
//   nextCursorDate·nextCursorId 기반 2페이지를 조회하며 환경별 p95·p99·오류율 임계치를 검사한다.
// [확인] 로컬 전체 스택(2026-12-13: 9,643건, p95=40.44ms, 0% 실패) 및 Cloud Run 라이브 k6 실행으로 검증한다.
// [한계] 2페이지 커서 이동까지만 검증하며 다중 테넌트 동시 접속이나 액세스 토큰 만료 갱신은 다루지 않는다.

import http from "k6/http";
import { check, sleep } from "k6";

const PROFILE = (__ENV.PROFILE || "local").toLowerCase();
const IS_CLOUDRUN = PROFILE === "cloudrun";
const BASE_URL = (__ENV.BASE_URL || (IS_CLOUDRUN ? "https://settlebook-web-nwdgfa6bwq-du.a.run.app" : "http://localhost:8080")).replace(/\/+$/, "");
const EMAIL = __ENV.EMAIL || "viewer@settlebook.dev";
const PASSWORD = __ENV.PASSWORD || "Settlebook!2026";
const VUS = Math.min(Math.max(parseInt(__ENV.VUS || (IS_CLOUDRUN ? "6" : "20"), 10), 1), IS_CLOUDRUN ? 10 : 50);
const DURATION = __ENV.DURATION || "30s";

function formatUtcDate(dateObj) {
  return dateObj.toISOString().slice(0, 10);
}

const NOW = new Date();
const DEFAULT_FROM = formatUtcDate(new Date(NOW.getTime() - 30 * 24 * 60 * 60 * 1000));
const DEFAULT_TO = formatUtcDate(new Date(NOW.getTime() + 24 * 60 * 60 * 1000));
const FROM_DATE = __ENV.FROM_DATE || DEFAULT_FROM;
const TO_DATE = __ENV.TO_DATE || DEFAULT_TO;

export const options = {
  setupTimeout: "120s",
  vus: VUS,
  duration: DURATION,
  thresholds: IS_CLOUDRUN
    ? {
        "http_req_duration{phase:measured}": ["p(95)<2000", "p(99)<4000"],
        "http_req_failed{phase:measured}": ["rate<0.01"],
        checks: ["rate>0.99"],
      }
    : {
        "http_req_duration{phase:measured}": ["p(95)<150", "p(99)<300"],
        "http_req_failed{phase:measured}": ["rate<0.001"],
      },
};

export function setup() {
  if (IS_CLOUDRUN) {
    http.get(`${BASE_URL}/v3/api-docs`, { timeout: "60s", tags: { phase: "warmup" } });
  }
  let loginRes;
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    loginRes = http.post(
      `${BASE_URL}/api/v1/auth/login`,
      JSON.stringify({ email: EMAIL, password: PASSWORD }),
      { headers: { "Content-Type": "application/json" }, timeout: "60s", tags: { phase: "warmup" } }
    );
    if (loginRes.status === 200) {
      break;
    }
    sleep(3);
  }
  check(loginRes, { "login succeeded": (r) => r.status === 200 });
  return { token: loginRes.json("accessToken") };
}

export default function (data) {
  const params = {
    headers: { Authorization: `Bearer ${data.token}` },
    timeout: "25s",
    tags: { phase: "measured" },
  };
  const page1 = http.get(
    `${BASE_URL}/api/v1/reports/ledgers?from=${FROM_DATE}&to=${TO_DATE}&limit=20`,
    params
  );
  check(page1, { "page1 200": (r) => r.status === 200 });

  if (page1.status === 200 && page1.json("hasNext") === true) {
    const cursorDate = page1.json("nextCursorDate");
    const cursorId = page1.json("nextCursorId");
    const page2 = http.get(
      `${BASE_URL}/api/v1/reports/ledgers?from=${FROM_DATE}&to=${TO_DATE}&limit=20&cursorDate=${cursorDate}&cursorId=${cursorId}`,
      params
    );
    check(page2, { "page2 keyset 200": (r) => r.status === 200 });
  }
  sleep(IS_CLOUDRUN ? 0.25 : 0.1);
}
