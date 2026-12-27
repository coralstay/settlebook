// ---
// title: frontend/e2e/platform.spec.ts
// description: '실제 Chromium에서 운영 컨테이너와 같은 standalone 서버의 보안 헤더·헬스 체크·CSP 위반 없음·없는 경로 처리 종단간 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-27'
// ---
// [왜] next.config.ts의 보안 헤더(Content-Security-Policy·X-Frame-Options 등)와 /healthz는 서버를 실제로 띄워야만
//   확인되고, CSP가 프로덕션 번들의 스크립트를 막으면 화면이 하얗게 비므로 브라우저에서 위반 0건을 확인해야 한다.
// [동작] 준비: standalone server.js(playwright.config.ts webServer) → 실행: 문서·헬스 체크 요청, 화면 열기, 없는 경로 열기 →
//   단언: 응답 헤더 값, /healthz 200 "ok", 콘솔 CSP 위반 없음(support/test.ts 콘솔 감시), 404 화면.
// [확인] cd frontend && npm run test:e2e -- e2e/platform.spec.ts
// [한계] Cloud Armor·Ingress가 덧붙이는 헤더와 TLS·HTTP/3는 실운영 주소 점검(주간 운영 리포트)이 담당한다.

import { expect, test } from "./support/test";

test("serves the console with the OWASP security headers", async ({ page }) => {
  const response = await page.goto("/");
  expect(response?.status()).toBe(200);
  const headers = response?.headers() ?? {};
  const csp = headers["content-security-policy"] ?? "";
  expect(csp).toContain("default-src 'self'");
  expect(csp).toContain("script-src 'self' 'nonce-");
  expect(csp).toContain("'strict-dynamic'");
  expect(csp).not.toContain("script-src 'self' 'unsafe-inline'");
  expect(csp).toContain("frame-ancestors 'none'");
  expect(csp).toContain("object-src 'none'");
  expect(headers["x-frame-options"]).toBe("DENY");
  expect(headers["x-content-type-options"]).toBe("nosniff");
  expect(headers["referrer-policy"]).toBe("strict-origin-when-cross-origin");
  expect(headers["strict-transport-security"]).toBe("max-age=63072000; includeSubDomains; preload");
  expect(headers["cross-origin-opener-policy"]).toBe("same-origin");
  expect(headers["cross-origin-resource-policy"]).toBe("same-origin");
  expect(headers["permissions-policy"]).toContain("usb=()");
  expect(headers["x-powered-by"]).toBeUndefined();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");

  // Reload issues a distinct cryptographic nonce on every request
  const reloadResponse = await page.reload();
  expect(reloadResponse?.status()).toBe(200);
  const secondCsp = reloadResponse?.headers()["content-security-policy"] ?? "";
  expect(secondCsp).toContain("script-src 'self' 'nonce-");
  expect(secondCsp).not.toBe(csp);
});

test("answers the container health check", async ({ request }) => {
  for (const healthPath of ["/health", "/healthz"]) {
    const response = await request.get(healthPath);
    expect(response.status()).toBe(200);
    expect(await response.text()).toBe("ok\n");
    expect(response.headers()["cache-control"]).toBe("no-store");
  }
});

test("serves RFC 9116 security.txt disclosure metadata", async ({ request }) => {
  const response = await request.get("/.well-known/security.txt");
  expect(response.status()).toBe(200);
  const body = await response.text();
  expect(body).toContain("Contact:");
  expect(body).toContain("Expires:");
  expect(body).toContain("Canonical:");
});

test("serves non-cacheable 307 temporary redirects from legacy top-level lab URLs to /labs/*", async ({ request }) => {
  const concurrencyRedirect = await request.get("/concurrency-lab", { maxRedirects: 0 });
  expect(concurrencyRedirect.status()).toBe(307);
  expect(concurrencyRedirect.headers().location).toBe("/labs/concurrency");
  expect(concurrencyRedirect.headers()["cache-control"]).toContain("no-store");

  const simulatorRedirect = await request.get("/simulator", { maxRedirects: 0 });
  expect(simulatorRedirect.status()).toBe(307);
  expect(simulatorRedirect.headers().location).toBe("/labs/simulator");
  expect(simulatorRedirect.headers()["cache-control"]).toContain("no-store");
});

test("renders the not-found page for unknown routes", async ({ page, browserProblems }) => {
  const response = await page.goto("/does-not-exist");
  expect(response?.status()).toBe(404);
  await expect(page.getByText(/404|could not be found/i).first()).toBeVisible();
  const expected404 = browserProblems.filter((p) => p.includes("status of 404") && p.includes("/does-not-exist"));
  expect(expected404).toHaveLength(1);
  browserProblems.splice(0, browserProblems.length, ...browserProblems.filter((p) => !expected404.includes(p)));
});
