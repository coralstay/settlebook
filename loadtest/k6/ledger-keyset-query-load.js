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
