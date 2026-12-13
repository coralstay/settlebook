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
