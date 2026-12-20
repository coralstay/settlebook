// ---
// title: frontend/src/proxy.test.ts
// description: 'Next.js 16 proxy() 런타임 리라이트·동일 출처 Origin 정제 및 /sim/* 쓰기 관리자 인증 가드 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-20'
// ---
// [왜] Next.js 16 src/proxy.ts가 런타임 환경 변수에 따라 안전하게 리라이트하고, SIM_MUTATION_REQUIRE_AUTH=true일 때
//   비인가 /sim/* 변경 요청을 401·403으로 차단하며 GET /sim/chaos 읽기 프로브와 관리자 쓰기는 허용하는지 검증해야 한다.
// [동작] vi.stubEnv·vi.stubGlobal(fetch)로 INTERNAL_API_URL·INTERNAL_SIM_URL·SIM_MUTATION_REQUIRE_AUTH 분기와
//   미인증 401, FINANCE_VIEWER 403, TENANT_ADMIN 통과, 동일·교차 출처 Origin 처리를 단위 테스트한다.
// [확인] npm --prefix frontend run test:coverage 및 GitHub Actions frontend-verify 잡으로 검증한다.
// [한계] Next.js 라우터의 matcher 정규식 평가 자체는 next build와 standalone 서버 실행으로 검증한다.

import { NextRequest } from "next/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { config, proxy } from "./proxy";

describe("Next.js runtime proxy", () => {
  afterEach(() => {
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
  });

  it("rewrites API and simulator requests using runtime environment variables", async () => {
    vi.stubEnv("INTERNAL_API_URL", "https://dev---settlebook-api-xyz.a.run.app");
    vi.stubEnv("INTERNAL_SIM_URL", "https://dev---settlebook-simulator-xyz.a.run.app");

    const apiResponse = await proxy(
      new NextRequest("https://dev---settlebook-web-xyz.a.run.app/api/v1/capabilities?mode=dev"),
    );
    expect(apiResponse.headers.get("x-middleware-rewrite")).toBe(
      "https://dev---settlebook-api-xyz.a.run.app/api/v1/capabilities?mode=dev",
    );

    const simResponse = await proxy(
      new NextRequest("https://dev---settlebook-web-xyz.a.run.app/sim/erp/vouchers"),
    );
    expect(simResponse.headers.get("x-middleware-rewrite")).toBe(
      "https://dev---settlebook-simulator-xyz.a.run.app/sim/erp/vouchers",
    );
  });

  it("passes non-proxied routes through via NextResponse.next()", async () => {
    const response = await proxy(new NextRequest("https://settlebook-web.a.run.app/simulator"));
    expect(response.headers.get("x-middleware-rewrite")).toBeNull();
    expect(response.headers.get("x-middleware-next")).toBe("1");
    expect(config.matcher).toContain("/api/:path*");
    expect(config.matcher).toContain("/sim/:path*");
  });

  it("strips Origin only for verified same-origin browser requests while preserving cross-origin Origin", async () => {
    vi.stubEnv("INTERNAL_API_URL", "https://settlebook-api-xyz.a.run.app");

    const sameOriginRes = await proxy(
      new NextRequest("https://settlebook-web-xyz.a.run.app/api/v1/auth/login", {
        method: "POST",
        headers: {
          host: "settlebook-web-xyz.a.run.app",
          "x-forwarded-proto": "https",
          origin: "https://settlebook-web-xyz.a.run.app",
          "sec-fetch-site": "same-origin",
          "content-type": "application/json",
        },
      }),
    );
    expect(sameOriginRes.headers.get("x-middleware-rewrite")).toBe(
      "https://settlebook-api-xyz.a.run.app/api/v1/auth/login",
    );
    expect(sameOriginRes.headers.get("x-middleware-override-headers")).toBeTruthy();
    expect(sameOriginRes.headers.get("x-middleware-request-origin")).toBeNull();
    expect(sameOriginRes.headers.get("x-middleware-request-content-type")).toBe("application/json");

    const crossOriginRes = await proxy(
      new NextRequest("https://settlebook-web-xyz.a.run.app/api/v1/auth/login", {
        method: "POST",
        headers: {
          host: "settlebook-web-xyz.a.run.app",
          "x-forwarded-proto": "https",
          origin: "https://evil.example.com",
          "sec-fetch-site": "cross-site",
        },
      }),
    );
    expect(crossOriginRes.headers.get("x-middleware-rewrite")).toBe(
      "https://settlebook-api-xyz.a.run.app/api/v1/auth/login",
    );
    // Cross-origin requests are NOT stripped so Spring Security CorsFilter rejects them with 403
    expect(crossOriginRes.headers.get("x-middleware-override-headers")).toBeNull();
  });

  it("enforces administrator JWT auth on /sim/* mutations when SIM_MUTATION_REQUIRE_AUTH=true while allowing GET", async () => {
    vi.stubEnv("INTERNAL_API_URL", "https://settlebook-api-xyz.a.run.app");
    vi.stubEnv("INTERNAL_SIM_URL", "https://external-simulator-xyz.a.run.app");
    vi.stubEnv("SIM_MUTATION_REQUIRE_AUTH", "true");

    // 1) Read-only GET /sim/chaos remains accessible without auth for probes
    const getRes = await proxy(new NextRequest("https://settlebook-web-xyz.a.run.app/sim/chaos", { method: "GET" }));
    expect(getRes.headers.get("x-middleware-rewrite")).toBe("https://external-simulator-xyz.a.run.app/sim/chaos");

    // 2) Anonymous PUT /sim/chaos is rejected with RFC 9457 401
    const unauthRes = await proxy(
      new NextRequest("https://settlebook-web-xyz.a.run.app/sim/chaos", { method: "PUT" }),
    );
    expect(unauthRes.status).toBe(401);
    expect(unauthRes.headers.get("content-type")).toContain("application/problem+json");

    // 3) Read-only FINANCE_VIEWER token is rejected with 403
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ role: "FINANCE_VIEWER" }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
    const viewerRes = await proxy(
      new NextRequest("https://settlebook-web-xyz.a.run.app/sim/delivery/dispatch", {
        method: "POST",
        headers: { authorization: "Bearer viewer-jwt" },
      }),
    );
    expect(viewerRes.status).toBe(403);

    // 4) TENANT_ADMIN token is verified against /api/v1/capabilities and allowed through
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ role: "TENANT_ADMIN" }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
    const adminRes = await proxy(
      new NextRequest("https://settlebook-web-xyz.a.run.app/sim/chaos", {
        method: "PUT",
        headers: { authorization: "Bearer admin-jwt" },
      }),
    );
    expect(adminRes.headers.get("x-middleware-rewrite")).toBe("https://external-simulator-xyz.a.run.app/sim/chaos");
  });
});
