// ---
// title: k6 복식부기 원장 키셋 페이지네이션 조회 부하 스크립트
// description: '가상 사용자 20명으로 30초 동안 원장 목록 1페이지와 커서 기반 2페이지 조회 지연 시간과 오류율을 검증한다.'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 대용량 복식부기 원장 조회 API가 키셋 페이지네이션(business_date, id 복합 커서)으로
//   동시 조회 부하에서도 목표 지연 시간(p95 150ms, p99 300ms 미만)을 유지하는지 계측하기 위해 작성한다.
// [동작] setup()에서 /api/v1/auth/login으로 Bearer 액세스 토큰을 1회 발급받고, 각 반복마다
//   /api/v1/reports/ledgers 첫 페이지(limit=20)를 조회한 뒤 hasNext가 true이면 nextCursorDate와
//   nextCursorId로 두 번째 페이지를 이어 요청하며 HTTP 200과 임계치를 검사한다.
// [확인] 로컬 전체 스택(6,250+건 실원장 적재 후) 대상 실측 통과(2026-12-13):
//   9,643건(317.62 req/s, 290 MB), 실패율 0.00%, 체크 9,643/9,643 통과, p(95)=40.44ms, p(99)=68.50ms.
// [한계] 2페이지까지만 커서를 이동하고 조회 기간이 2026-12로 고정되어 있으며, 다중 테넌트 동시 접속이나
//   장시간 테스트 중 액세스 토큰 만료 갱신 시나리오는 포함하지 않는다.

import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  vus: 20,
  duration: "30s",
  thresholds: {
    http_req_duration: ["p(95)<150", "p(99)<300"],
    http_req_failed: ["rate<0.001"],
  },
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const EMAIL = __ENV.EMAIL || "viewer@settlebook.dev";
const PASSWORD = __ENV.PASSWORD || "Settlebook!2026";

export function setup() {
  const loginRes = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ email: EMAIL, password: PASSWORD }),
    { headers: { "Content-Type": "application/json" } }
  );
  check(loginRes, { "login succeeded": (r) => r.status === 200 });
  return { token: loginRes.json("accessToken") };
}

export default function (data) {
  const headers = { Authorization: `Bearer ${data.token}` };
  const page1 = http.get(
    `${BASE_URL}/api/v1/reports/ledgers?from=2026-12-01&to=2026-12-31&limit=20`,
    { headers }
  );
  check(page1, { "page1 200": (r) => r.status === 200 });

  if (page1.status === 200 && page1.json("hasNext") === true) {
    const cursorDate = page1.json("nextCursorDate");
    const cursorId = page1.json("nextCursorId");
    const page2 = http.get(
      `${BASE_URL}/api/v1/reports/ledgers?from=2026-12-01&to=2026-12-31&limit=20&cursorDate=${cursorDate}&cursorId=${cursorId}`,
      { headers }
    );
    check(page2, { "page2 keyset 200": (r) => r.status === 200 });
  }
  sleep(0.1);
}
