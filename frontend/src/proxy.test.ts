// ---
// title: frontend/src/proxy.test.ts
// description: 'Next.js 16 proxy() 엔트리포인트의 런타임 환경 변수 리라이트 및 통과 분기 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-19'
// ---
// [왜] Next.js 16 src/proxy.ts가 런타임 process.env 변화에 즉시 반응해 NextResponse.rewrite와 NextResponse.next를
//   올바르게 분기하는지 빌드 전 단위 테스트로 확인해야 한다.
// [동작] vi.stubEnv로 INTERNAL_API_URL·INTERNAL_SIM_URL을 주입하고 NextRequest를 proxy()에 전달해
//   x-middleware-rewrite 헤더와 x-middleware-next 헤더를 단언한다.
// [확인] npm --prefix frontend run test:coverage 및 GitHub Actions frontend-verify 잡으로 검증한다.
// [한계] Next.js 라우터의 matcher 정규식 평가 자체는 next build와 standalone 서버 실행으로 검증한다.

import { NextRequest } from "next/server";
import { describe, expect, it, vi } from "vitest";
import { config, proxy } from "./proxy";

describe("Next.js runtime proxy", () => {
  it("rewrites API and simulator requests using runtime environment variables", () => {
    vi.stubEnv("INTERNAL_API_URL", "https://dev---settlebook-api-xyz.a.run.app");
    vi.stubEnv("INTERNAL_SIM_URL", "https://dev---settlebook-simulator-xyz.a.run.app");

    const apiResponse = proxy(
      new NextRequest("https://dev---settlebook-web-xyz.a.run.app/api/v1/capabilities?mode=dev"),
    );
    expect(apiResponse.headers.get("x-middleware-rewrite")).toBe(
      "https://dev---settlebook-api-xyz.a.run.app/api/v1/capabilities?mode=dev",
    );

    const simResponse = proxy(
      new NextRequest("https://dev---settlebook-web-xyz.a.run.app/sim/erp/vouchers"),
    );
    expect(simResponse.headers.get("x-middleware-rewrite")).toBe(
      "https://dev---settlebook-simulator-xyz.a.run.app/sim/erp/vouchers",
    );
  });

  it("passes non-proxied routes through via NextResponse.next()", () => {
    const response = proxy(new NextRequest("https://settlebook-web.a.run.app/simulator"));
    expect(response.headers.get("x-middleware-rewrite")).toBeNull();
    expect(response.headers.get("x-middleware-next")).toBe("1");
    expect(config.matcher).toContain("/api/:path*");
    expect(config.matcher).toContain("/sim/:path*");
  });

  it("strips Origin only for verified same-origin browser requests while preserving cross-origin Origin", () => {
    vi.stubEnv("INTERNAL_API_URL", "https://settlebook-api-xyz.a.run.app");

    const sameOriginRes = proxy(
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

    const crossOriginRes = proxy(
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
});
