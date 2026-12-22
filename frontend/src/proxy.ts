// ---
// title: frontend/src/proxy.ts
// description: 'Next.js 16 Node.js 런타임 프록시: API·시뮬레이터 리라이트, Cloud Run IAM ID 토큰 주입, /sim/* 관리자 가드 및 요청별 Nonce CSP'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-22'
// ---
// [왜] Cloud Run 서버리스 환경에서 settlebook-web 단일 진입점이 내부 settlebook-api·external-simulator로
//   요청을 전달할 때, /sim/* 쓰기 관리자 인증, 비공개 IAM(roles/run.invoker)용 X-Serverless-Authorization ID 토큰 주입,
//   그리고 모든 HTML 문서 응답의 요청별 암호학적 Nonce Content-Security-Policy를 한 경계에서 강제해야 한다.
// [동작] 프록시 경로는 외부 X-Serverless-Authorization 스푸핑 헤더를 제거하고, 필요 시 /sim/* 관리자 JWT 검증 및
//   Cloud Run 메타데이터 OIDC ID 토큰을 X-Serverless-Authorization에 주입해 리라이트한다. 비프록시 페이지 경로는
//   128비트 Nonce를 생성해 x-nonce 요청 헤더와 script-src 'nonce-...' 'strict-dynamic' CSP 응답 헤더를 부착한다.
// [확인] frontend/src/proxy.test.ts(Vitest), npm run verify, Playwright 33건(platform.spec.ts Nonce 단언 포함)으로 검증한다.
// [한계] 업스트림 응답 대기 시간은 next.config.ts experimental.proxyTimeout(55초)과 Cloud Run 타임아웃(60초) 상한을 따른다.

import { type NextRequest, NextResponse } from "next/server";
import { fetchCloudRunIdToken } from "@/lib/cloudrun-iam";
import { buildNonceContentSecurityPolicy, generateCspNonce } from "@/lib/csp";
import {
  DEFAULT_API_ORIGIN,
  hasDisallowedProxyPathSyntax,
  isAllowedSimulatorAdminRole,
  isInternalIamAuthEnabled,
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

async function authorizeSimulatorMutation(
  request: NextRequest,
  useInternalIam: boolean,
): Promise<NextResponse | null> {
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
    const verifyHeaders: Record<string, string> = {
      Authorization: authHeader,
      Accept: "application/json",
    };
    if (useInternalIam) {
      const idToken = await fetchCloudRunIdToken(apiOrigin);
      verifyHeaders["X-Serverless-Authorization"] = `Bearer ${idToken}`;
    }
    const verifyResp = await fetch(verifyUrl, {
      method: "GET",
      headers: verifyHeaders,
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
    const payload = (await verifyResp.json()) as {
      role?: unknown;
      features?: Record<string, unknown>;
    } | null;
    if (!isAllowedSimulatorAdminRole(payload?.role)) {
      return problemResponse(
        403,
        "access-denied",
        "Access Denied",
        "Simulator mutation requires TENANT_ADMIN or SUPER_ADMIN role",
      );
    }
    if (payload?.features?.chaos_simulator === false) {
      return problemResponse(
        403,
        "feature-disabled",
        "Feature Disabled",
        "Simulator mutation requires the chaos_simulator feature entitlement",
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
  if (hasDisallowedProxyPathSyntax(request.nextUrl.pathname) || hasDisallowedProxyPathSyntax(request.url)) {
    return problemResponse(
      400,
      "invalid-path",
      "Invalid Request Path",
      "Path traversal or percent-encoded path separator sequences are not allowed",
    );
  }

  const runtimeEnv = {
    INTERNAL_API_URL: process.env.INTERNAL_API_URL,
    INTERNAL_SIM_URL: process.env.INTERNAL_SIM_URL,
    SIM_MUTATION_REQUIRE_AUTH: process.env.SIM_MUTATION_REQUIRE_AUTH,
    INTERNAL_IAM_AUTH_ENABLED: process.env.INTERNAL_IAM_AUTH_ENABLED,
  };
  const target = resolveRuntimeProxyTarget(
    request.nextUrl.pathname,
    request.nextUrl.search,
    runtimeEnv,
  );
  if (target !== null) {
    const useInternalIam = isInternalIamAuthEnabled(runtimeEnv);
    if (
      isSimulatorMutationRequest(request.nextUrl.pathname, request.method) &&
      isSimulatorMutationAuthRequired(runtimeEnv)
    ) {
      const denied = await authorizeSimulatorMutation(request, useInternalIam);
      if (denied !== null) {
        return denied;
      }
    }

    const sameOrigin = isSameOriginProxyRequest(
      request.headers.get("origin"),
      request.headers.get("host"),
      request.headers.get("x-forwarded-proto"),
      request.nextUrl.protocol,
      request.headers.get("sec-fetch-site"),
    );
    const hasSpoofedServerlessAuth = request.headers.has("x-serverless-authorization");

    if (sameOrigin || useInternalIam || hasSpoofedServerlessAuth) {
      const requestHeaders = new Headers(request.headers);
      // Never allow external callers to spoof internal Cloud Run IAM authorization headers
      requestHeaders.delete("x-serverless-authorization");
      if (sameOrigin) {
        // Strip Origin ONLY for verified same-origin browser requests; keep cross-origin Origin intact for backend CORS/CSRF
        requestHeaders.delete("origin");
      }
      if (useInternalIam) {
        try {
          const idToken = await fetchCloudRunIdToken(target.origin);
          requestHeaders.set("x-serverless-authorization", `Bearer ${idToken}`);
        } catch {
          return problemResponse(
            503,
            "internal-iam-unavailable",
            "Service Temporarily Unavailable",
            "Unable to acquire internal Cloud Run IAM identity token",
          );
        }
      }
      return NextResponse.rewrite(target, {
        request: { headers: requestHeaders },
      });
    }
    return NextResponse.rewrite(target);
  }

  // Non-proxied page/route requests receive a per-request cryptographic CSP Nonce
  const nonce = generateCspNonce();
  const cspHeader = buildNonceContentSecurityPolicy(nonce);
  const requestHeaders = new Headers(request.headers);
  requestHeaders.set("x-nonce", nonce);
  requestHeaders.set("content-security-policy", cspHeader);

  const response = NextResponse.next({
    request: { headers: requestHeaders },
  });
  response.headers.set("Content-Security-Policy", cspHeader);
  return response;
}

export const config = {
  matcher: [
    "/((?!_next/static|_next/image|(?:favicon\\.ico|robots\\.txt|sitemap\\.xml|manifest\\.webmanifest|llms\\.txt|llms-full\\.txt)$).*)",
  ],
};
