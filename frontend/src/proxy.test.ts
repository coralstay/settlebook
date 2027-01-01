// ---
// title: frontend/src/proxy.test.ts
// description: 'Next.js 16 proxy() 런타임 리라이트·동일 출처 Origin 정제 및 /sim/* 쓰기 관리자 인증 가드 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2027-01-01'
// ---
// [왜] Next.js 16 src/proxy.ts가 런타임 환경 변수에 따라 안전하게 리라이트하고, SIM_MUTATION_REQUIRE_AUTH=true일 때
//   비인가 /sim/* 변경 요청을 401·403으로 차단하며 GET /sim/chaos 읽기 프로브와 관리자 쓰기는 허용하는지 검증해야 한다.
// [동작] vi.stubEnv·vi.stubGlobal(fetch)로 INTERNAL_API_URL·INTERNAL_SIM_URL·SIM_MUTATION_REQUIRE_AUTH 분기와
//   미인증 401, FINANCE_VIEWER 403, TENANT_ADMIN 통과, 동일·교차 출처 Origin 처리를 단위 테스트한다.
// [확인] npm --prefix frontend run test:coverage 및 GitHub Actions frontend-verify 잡으로 검증한다.
// [한계] Next.js 라우터의 matcher 정규식 평가 자체는 next build와 standalone 서버 실행으로 검증한다.

import { NextRequest } from "next/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { clearCloudRunIdTokenCache } from "./lib/cloudrun-iam";
import { config, proxy } from "./proxy";
import { resolveRuntimeProxyTarget } from "@/lib/runtime-proxy";

describe("Next.js runtime proxy", () => {
  afterEach(() => {
    clearCloudRunIdTokenCache();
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

  it("passes non-proxied routes through via NextResponse.next() with a unique per-request CSP nonce", async () => {
    const first = await proxy(new NextRequest("https://settlebook-web.a.run.app/labs/simulator"));
    const second = await proxy(new NextRequest("https://settlebook-web.a.run.app/labs/simulator"));
    expect(first.headers.get("x-middleware-rewrite")).toBeNull();
    expect(first.headers.get("x-middleware-next")).toBe("1");
    const firstCsp = first.headers.get("content-security-policy") ?? "";
    const secondCsp = second.headers.get("content-security-policy") ?? "";
    expect(firstCsp).toContain("script-src 'self' 'nonce-");
    expect(firstCsp).toContain("'strict-dynamic'");
    expect(firstCsp).not.toContain("script-src 'self' 'unsafe-inline'");
    expect(firstCsp).not.toBe(secondCsp);
    expect(first.headers.get("x-middleware-request-x-nonce")).toBeTruthy();
    expect(config.matcher).toEqual([
      "/((?!_next/static|_next/image|(?:favicon\\.ico|robots\\.txt|sitemap\\.xml|manifest\\.webmanifest|llms\\.txt|llms-full\\.txt)$).*)",
    ]);
  });

  it("aligns Nonce CSP asset directives with NEXT_PUBLIC_CDN_ASSET_PREFIX when configured", async () => {
    vi.stubEnv("NEXT_PUBLIC_CDN_ASSET_PREFIX", "https://cdn.settlebook.dev/static/");
    const response = await proxy(new NextRequest("https://settlebook-web.a.run.app/login"));
    const csp = response.headers.get("content-security-policy") ?? "";
    expect(csp).toContain("script-src 'self' https://cdn.settlebook.dev 'nonce-");
    expect(csp).toContain("'strict-dynamic'");
    expect(csp).not.toContain("script-src 'self' https://cdn.settlebook.dev 'unsafe-inline'");
    expect(csp).toContain("style-src 'self' https://cdn.settlebook.dev 'unsafe-inline'");
    expect(csp).toContain("img-src 'self' https://cdn.settlebook.dev data: blob:");
    expect(csp).toContain("font-src 'self' https://cdn.settlebook.dev data:");
  });

  it("redirects legacy lab routes with non-cacheable 307 and ignores spoofed X-Forwarded-Host", async () => {
    const concurrencyRedirect = await proxy(
      new NextRequest("https://settlebook-web.a.run.app/concurrency-lab", {
        headers: { "x-forwarded-host": "evil.example" },
      })
    );
    expect(concurrencyRedirect.status).toBe(307);
    expect(concurrencyRedirect.headers.get("location")).toBe("https://settlebook-web.a.run.app/labs/concurrency");
    expect(concurrencyRedirect.headers.get("cache-control")).toBe("no-store");

    const simulatorRedirect = await proxy(new NextRequest("https://settlebook-web.a.run.app/simulator?mode=chaos"));
    expect(simulatorRedirect.status).toBe(307);
    expect(simulatorRedirect.headers.get("location")).toBe("https://settlebook-web.a.run.app/labs/simulator?mode=chaos");
    expect(simulatorRedirect.headers.get("cache-control")).toBe("no-store");
  });

  it("blocks percent-encoded path traversal before proxying with Cloud Run IAM tokens", async () => {
    vi.stubEnv("INTERNAL_SIM_URL", "https://external-simulator-xyz.a.run.app");
    vi.stubEnv("INTERNAL_API_URL", "https://settlebook-api-xyz.a.run.app");
    vi.stubEnv("INTERNAL_IAM_AUTH_ENABLED", "true");

    // Direct resolver defense against raw percent-encoded traversal
    expect(
      resolveRuntimeProxyTarget("/sim/%2e%2e/erp/v1/vouchers", "", {
        INTERNAL_SIM_URL: "https://external-simulator-xyz.a.run.app",
      })
    ).toBeNull();
    expect(
      resolveRuntimeProxyTarget("/api/%2e%2e/actuator/prometheus", "", {
        INTERNAL_API_URL: "https://settlebook-api-xyz.a.run.app",
      })
    ).toBeNull();

    // Proxy defense against encoded separators, matrix semicolons, null bytes, and double-encoded dot segments
    const simEncodedSlash = await proxy(new NextRequest("https://settlebook-web.a.run.app/sim/..%2ferp/v1/vouchers"));
    expect(simEncodedSlash.status).toBe(400);

    const simMatrixTraversal = await proxy(new NextRequest("https://settlebook-web.a.run.app/sim/..;/actuator/prometheus"));
    expect(simMatrixTraversal.status).toBe(400);

    const simEncodedSemicolon = await proxy(new NextRequest("https://settlebook-web.a.run.app/sim/..%3b/erp/v1/vouchers"));
    expect(simEncodedSemicolon.status).toBe(400);

    const apiEncodedSlash = await proxy(
      new NextRequest("https://settlebook-web.a.run.app/api/v1/%2f..%2factuator/prometheus")
    );
    expect(apiEncodedSlash.status).toBe(400);

    // Percent-encoded slashes inside query parameters (such as /login?next=%2Forders) remain allowed
    const loginWithEncodedNext = await proxy(
      new NextRequest("https://settlebook-web.a.run.app/login?next=%2Forders")
    );
    expect(loginWithEncodedNext.status).toBe(200);
    expect(loginWithEncodedNext.headers.get("x-middleware-next")).toBe("1");
  });

  it("rejects simulator mutations with 403 when chaos_simulator entitlement is disabled or omitted (fail-closed)", async () => {
    vi.stubEnv("INTERNAL_API_URL", "https://settlebook-api-xyz.a.run.app");
    vi.stubEnv("INTERNAL_SIM_URL", "https://external-simulator-xyz.a.run.app");

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ role: "TENANT_ADMIN", features: { chaos_simulator: false } }), { status: 200 })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ role: "TENANT_ADMIN" }), { status: 200 })
      );
    vi.stubGlobal("fetch", fetchMock);

    const explicitFalseResp = await proxy(
      new NextRequest("https://settlebook-web.a.run.app/sim/chaos", {
        method: "PUT",
        headers: { Authorization: "Bearer valid-admin-jwt" },
      })
    );
    expect(explicitFalseResp.status).toBe(403);
    const body = (await explicitFalseResp.json()) as { type: string };
    expect(body.type).toContain("feature-disabled");

    const omittedFeatureResp = await proxy(
      new NextRequest("https://settlebook-web.a.run.app/sim/chaos", {
        method: "PUT",
        headers: { Authorization: "Bearer valid-admin-jwt" },
      })
    );
    expect(omittedFeatureResp.status).toBe(403);
  });

  it("strips user Authorization and Cookie headers before forwarding any /sim/* request and preserves upstream 503/429", async () => {
    vi.stubEnv("INTERNAL_API_URL", "https://settlebook-api-xyz.a.run.app");
    vi.stubEnv("INTERNAL_SIM_URL", "https://external-simulator-xyz.a.run.app");

    // 1) GET /sim/chaos must strip Cookie and Authorization even when INTERNAL_IAM_AUTH_ENABLED is off
    const getSimRes = await proxy(
      new NextRequest("https://settlebook-web.a.run.app/sim/chaos", {
        method: "GET",
        headers: {
          authorization: "Bearer secret-user-jwt",
          cookie: "sb_refresh_token=super-secret-refresh",
        },
      }),
    );
    expect(getSimRes.headers.get("x-middleware-rewrite")).toBe("https://external-simulator-xyz.a.run.app/sim/chaos");
    expect(getSimRes.headers.get("x-middleware-request-authorization")).toBeNull();
    expect(getSimRes.headers.get("x-middleware-request-cookie")).toBeNull();

    // 2) Upstream 503 and 429 from /api/v1/capabilities must NOT collapse to 401
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValueOnce(new Response("busy", { status: 503, headers: { "Retry-After": "3" } }))
        .mockResolvedValueOnce(new Response("throttled", { status: 429, headers: { "Retry-After": "12" } })),
    );
    const busyRes = await proxy(
      new NextRequest("https://settlebook-web.a.run.app/sim/chaos", {
        method: "PUT",
        headers: { authorization: "Bearer admin-jwt" },
      }),
    );
    expect(busyRes.status).toBe(503);
    expect(busyRes.headers.get("retry-after")).toBe("3");

    const throttledRes = await proxy(
      new NextRequest("https://settlebook-web.a.run.app/sim/chaos", {
        method: "PUT",
        headers: { authorization: "Bearer admin-jwt" },
      }),
    );
    expect(throttledRes.status).toBe(429);
    expect(throttledRes.headers.get("retry-after")).toBe("12");
  });

  it("attaches X-Serverless-Authorization ID token when INTERNAL_IAM_AUTH_ENABLED=true and strips spoofed & user auth headers on /sim/*", async () => {
    vi.stubEnv("INTERNAL_API_URL", "https://settlebook-api-xyz.a.run.app");
    vi.stubEnv("INTERNAL_SIM_URL", "https://external-simulator-xyz.a.run.app");
    vi.stubEnv("INTERNAL_IAM_AUTH_ENABLED", "true");
    vi.stubEnv("SIM_MUTATION_REQUIRE_AUTH", "true");

    const expFuture = Math.floor(Date.now() / 1_000) + 600;
    const fakeIdToken = `${Buffer.from('{"alg":"RS256"}').toString("base64url")}.${Buffer.from(JSON.stringify({ exp: expFuture })).toString("base64url")}.sig`;

    const fetchMock = vi.fn().mockImplementation((input: string | URL) => {
      const url = typeof input === "string" ? input : input.toString();
      if (url.includes("metadata.google.internal")) {
        return Promise.resolve(new Response(fakeIdToken, { status: 200 }));
      }
      return Promise.resolve(
        new Response(JSON.stringify({ role: "TENANT_ADMIN", features: { chaos_simulator: true } }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      );
    });
    vi.stubGlobal("fetch", fetchMock);

    const res = await proxy(
      new NextRequest("https://settlebook-web-xyz.a.run.app/sim/chaos", {
        method: "PUT",
        headers: {
          authorization: "Bearer user-jwt",
          cookie: "sb_refresh_token=secret",
          "x-serverless-authorization": "Bearer attacker-spoofed-token",
        },
      }),
    );
    expect(res.headers.get("x-middleware-rewrite")).toBe("https://external-simulator-xyz.a.run.app/sim/chaos");
    expect(res.headers.get("x-middleware-request-x-serverless-authorization")).toBe(`Bearer ${fakeIdToken}`);
    expect(res.headers.get("x-middleware-request-authorization")).toBeNull();
    expect(res.headers.get("x-middleware-request-cookie")).toBeNull();

    // Fail-closed 503 when metadata server fails
    clearCloudRunIdTokenCache();
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new Error("metadata unreachable")));
    const failRes = await proxy(
      new NextRequest("https://settlebook-web-xyz.a.run.app/api/v1/stores", { method: "GET" }),
    );
    expect(failRes.status).toBe(503);
    expect(failRes.headers.get("content-type")).toContain("application/problem+json");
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

    // 4) TENANT_ADMIN token with chaos_simulator=true is verified against /api/v1/capabilities and allowed through
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ role: "TENANT_ADMIN", features: { chaos_simulator: true } }), {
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
    expect(adminRes.headers.get("x-middleware-request-authorization")).toBeNull();
  });
});
