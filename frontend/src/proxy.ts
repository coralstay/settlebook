// ---
// title: frontend/src/proxy.ts
// description: 'Next.js 16 Node.js 런타임 프록시: API·웹훅·Swagger·시뮬레이터 요청을 런타임 환경 변수 출처로 동적 리라이트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-19'
// ---
// [왜] Cloud Run 서버리스 환경에서 별도 유료 로드밸런서 없이 settlebook-web 단일 HTTPS 진입점이
//   런타임에 주입된 settlebook-api 및 settlebook-simulator 주소로 요청을 전달해야 한다.
// [동작] matcher에 일치하는 /api·/webhooks·/sim·/swagger-ui·/v3/api-docs 요청에 대해 resolveRuntimeProxyTarget으로
//   대상 URL을 계산하고 NextResponse.rewrite로 투명 전달하며, 나머지 경로는 NextResponse.next()로 통과시킨다.
// [확인] frontend/src/proxy.test.ts(Vitest) 및 npm run verify · Playwright standalone 종단간 테스트로 검증한다.
// [한계] 업스트림 응답 대기 시간은 next.config.ts의 experimental.proxyTimeout(55초)과 Cloud Run 타임아웃(60초) 상한을 따른다.

import { type NextRequest, NextResponse } from "next/server";
import { isSameOriginProxyRequest, resolveRuntimeProxyTarget } from "@/lib/runtime-proxy";

export function proxy(request: NextRequest): NextResponse {
  const target = resolveRuntimeProxyTarget(
    request.nextUrl.pathname,
    request.nextUrl.search,
    {
      INTERNAL_API_URL: process.env.INTERNAL_API_URL,
      INTERNAL_SIM_URL: process.env.INTERNAL_SIM_URL,
    },
  );
  if (target !== null) {
    // Browsers send an Origin header on every same-origin POST/PUT/PATCH/DELETE.
    // Because NextResponse.rewrite targets a different internal Cloud Run host (settlebook-api),
    // forwarding a proven same-origin Origin causes Spring Security CorsFilter to misclassify the
    // request as cross-origin and reject it with 403 "Invalid CORS request".
    // Strip Origin ONLY when it strictly matches this gateway's own Host + protocol (same-origin);
    // preserve Origin untouched for any cross-origin request so backend CORS/CSRF defenses stay intact.
    if (
      isSameOriginProxyRequest(
        request.headers.get("origin"),
        request.headers.get("host"),
        request.headers.get("x-forwarded-proto"),
        request.nextUrl.protocol,
        request.headers.get("sec-fetch-site"),
      )
    ) {
      const requestHeaders = new Headers(request.headers);
      requestHeaders.delete("origin");
      return NextResponse.rewrite(target, {
        request: { headers: requestHeaders },
      });
    }
    return NextResponse.rewrite(target);
  }
  return NextResponse.next();
}

export const config = {
  matcher: [
    "/api/:path*",
    "/webhooks/:path*",
    "/sim/:path*",
    "/swagger-ui/:path*",
    "/swagger-ui.html",
    "/v3/api-docs",
    "/v3/api-docs/:path*",
  ],
};
