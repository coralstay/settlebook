// ---
// title: frontend/src/proxy.ts
// description: 'Next.js 16 Node.js 런타임 프록시: API·웹훅·Swagger·시뮬레이터 동적 리라이트 및 운영 환경 /sim/* 쓰기 관리자 인증 가드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-20'
// ---
// [왜] Cloud Run 서버리스 환경에서 별도 유료 로드밸런서 없이 settlebook-web 단일 HTTPS 진입점이
//   내부 settlebook-api·external-simulator로 요청을 전달하되, 운영 환경에서 /sim/* 쓰기(POST·PUT·DELETE)가
//   인증 없는 외부 호출에 악용되지 않도록 백엔드 JWT·관리자 역할을 게이트웨이에서 선행 검증해야 한다.
// [동작] SIM_MUTATION_REQUIRE_AUTH=true일 때 /sim/*의 변경 메서드(POST·PUT·PATCH·DELETE)는
//   Authorization Bearer 토큰으로 INTERNAL_API_URL/api/v1/capabilities를 조회해 TENANT_ADMIN·SUPER_ADMIN 역할일 때만
//   external-simulator로 전달하고, 미인증은 RFC 9457 401, 권한 부족은 403을 반환한다. 읽기(GET /sim/chaos)는 유지한다.
// [확인] frontend/src/proxy.test.ts(Vitest), npm run verify, Playwright 종단간 테스트 및 라이브 Cloud Run 호출로 검증한다.
// [한계] 업스트림 응답 대기 시간은 next.config.ts의 experimental.proxyTimeout(55초)과 Cloud Run 타임아웃(60초) 상한을 따른다.

import { type NextRequest, NextResponse } from "next/server";
import {
  DEFAULT_API_ORIGIN,
  isAllowedSimulatorAdminRole,
  isSameOriginProxyRequest,
  isSimulatorMutationAuthRequired,
  isSimulatorMutationRequest,
  normalizeOrigin,
  resolveRuntimeProxyTarget,
} from "@/lib/runtime-proxy";

function problemResponse(status: number, typeSlug: string, title: string, detail: string): NextResponse {
  return NextResponse.json(
    {
      type: `https://settlebook.dev/problems/${typeSlug}`,
      title,
      status,
      detail,
    },
    {
      status,
      headers: {
        "Content-Type": "application/problem+json",
        "Cache-Control": "no-store",
      },
    },
  );
}

async function authorizeSimulatorMutation(request: NextRequest): Promise<NextResponse | null> {
  const authHeader = request.headers.get("authorization")?.trim() ?? "";
  if (!authHeader.startsWith("Bearer ") || authHeader.slice(7).trim() === "") {
    return problemResponse(
      401,
      "authentication-failed",
      "Authentication Required",
      "Simulator mutation requires an authenticated administrator Bearer token",
    );
  }

  const apiOrigin = normalizeOrigin(process.env.INTERNAL_API_URL, DEFAULT_API_ORIGIN);
  const verifyUrl = new URL("/api/v1/capabilities", apiOrigin);
  try {
    const verifyResp = await fetch(verifyUrl, {
      method: "GET",
      headers: {
        Authorization: authHeader,
        Accept: "application/json",
      },
      cache: "no-store",
      signal: typeof AbortSignal !== "undefined" && typeof AbortSignal.timeout === "function"
        ? AbortSignal.timeout(5_000)
        : null,
    });
    if (!verifyResp.ok) {
      return problemResponse(
        401,
        "authentication-failed",
        "Authentication Failed",
        "Administrator token verification failed",
      );
    }
    const payload = (await verifyResp.json()) as { role?: unknown } | null;
    if (!isAllowedSimulatorAdminRole(payload?.role)) {
      return problemResponse(
        403,
        "access-denied",
        "Access Denied",
        "Simulator mutation requires TENANT_ADMIN or SUPER_ADMIN role",
      );
    }
    return null;
  } catch {
    return problemResponse(
      503,
      "service-temporarily-unavailable",
      "Service Temporarily Unavailable",
      "Unable to verify administrator credentials for simulator mutation",
    );
  }
}

export async function proxy(request: NextRequest): Promise<NextResponse> {
  const target = resolveRuntimeProxyTarget(
    request.nextUrl.pathname,
    request.nextUrl.search,
    {
      INTERNAL_API_URL: process.env.INTERNAL_API_URL,
      INTERNAL_SIM_URL: process.env.INTERNAL_SIM_URL,
      SIM_MUTATION_REQUIRE_AUTH: process.env.SIM_MUTATION_REQUIRE_AUTH,
    },
  );
  if (target !== null) {
    if (
      isSimulatorMutationRequest(request.nextUrl.pathname, request.method) &&
      isSimulatorMutationAuthRequired({
        SIM_MUTATION_REQUIRE_AUTH: process.env.SIM_MUTATION_REQUIRE_AUTH,
      })
    ) {
      const denied = await authorizeSimulatorMutation(request);
      if (denied !== null) {
        return denied;
      }
    }

    // Browsers send an Origin header on every same-origin POST/PUT/PATCH/DELETE.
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
