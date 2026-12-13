// ---
// title: k6 무중단 롤링 배포 준비 상태 스모크 검증 스크립트
// description: '롤링 배포 중 /actuator/health/readiness 엔드포인트를 연속 폴링해 실패율 0%와 상태 UP 100%를 검증한다.'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] Kubernetes 롤링 배포 및 우아한 종료(graceful shutdown) 과정에서 트래픽 단절이나
//   5xx 오류가 단 한 건도 발생하지 않는지 배포 중 연속 프로브로 확인하기 위해 작성한다.
// [동작] 가상 사용자 5명이 DURATION(기본 60초) 동안 0.2초 간격으로 GET /actuator/health/readiness를
//   호출하며 HTTP 200 및 JSON status === "UP"을 확인하고, http_req_failed rate==0과 checks rate==1.0
//   임계치를 강제한다.
// [확인] 로컬 전체 스택 대상 실측 통과(DURATION=15s, 2026-12-13):
//   365건, 실패율 0.00%, 체크 730/730(100%), p(95)=9.28ms, avg=4.04ms. 실운영 롤링 배포 중 검증은 클라우드 배포 후 수행.
// [한계] Actuator readiness 프로브 응답만 점검하므로 배포 중 실제 쓰기 트랜잭션(웹훅 수집·원장 기입)의
//   커넥션 드레인이나 데이터베이스 락 경합은 별도 쓰기 부하 테스트로 확인해야 한다.

import http from "k6/http";
import { check, sleep } from "k6";

// Continuous zero-downtime rolling deployment verifier (asserts 0% failed requests)
export const options = {
  vus: 5,
  duration: __ENV.DURATION || "60s",
  thresholds: {
    http_req_failed: ["rate==0"],
    checks: ["rate==1.0"],
  },
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";

export default function () {
  const res = http.get(`${BASE_URL}/actuator/health/readiness`);
  check(res, {
    "readiness 200": (r) => r.status === 200,
    "status UP": (r) => r.json("status") === "UP",
  });
  sleep(0.2);
}
