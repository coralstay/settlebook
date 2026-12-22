// ---
// title: frontend/src/lib/runtime-proxy.ts
// description: 'Cloud Run·GKE·로컬 환경에서 빌드 없이 API·시뮬레이터 프록시 대상 URL을 런타임 환경 변수로 해석하는 순수 함수'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-22'
// ---
// [왜] next.config.ts rewrites()는 Docker 이미지 빌드 시점의 환경 변수를 고정하므로, 단일 불변 컨테이너 이미지를
//   Cloud Run dev·prod·GKE·로컬에서 재빌드 없이 재사용하려면 요청 시점에 INTERNAL_API_URL·INTERNAL_SIM_URL을 읽어야 한다.
// [동작] 요청 경로가 API(/api·/webhooks·/swagger-ui·/v3/api-docs) 또는 시뮬레이터(/sim) 허용 접두사인지 판별하고,
//   http·https 스킴 검증을 거친 환경 변수 출처에 원본 경로·쿼리를 결합하며, /sim/* 쓰기 인증 및 내부 IAM 인증 토글을 판별한다.
// [확인] frontend/src/lib/runtime-proxy.test.ts 및 frontend/src/proxy.test.ts(Vitest)로 검증한다.
// [한계] Cloud Run ID 토큰 발급·캐싱 자체는 frontend/src/lib/cloudrun-iam.ts와 frontend/src/proxy.ts가 담당한다.

export const DEFAULT_API_ORIGIN = "http://127.0.0.1:8080";
export const DEFAULT_SIM_ORIGIN = "http://127.0.0.1:8081";

export interface RuntimeProxyEnv {
  readonly INTERNAL_API_URL?: string | undefined;
  readonly INTERNAL_SIM_URL?: string | undefined;
  readonly SIM_MUTATION_REQUIRE_AUTH?: string | undefined;
  readonly INTERNAL_IAM_AUTH_ENABLED?: string | undefined;
}

const READ_ONLY_HTTP_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);
const SIMULATOR_ADMIN_ROLES = new Set(["TENANT_ADMIN", "SUPER_ADMIN"]);

export function isSimulatorMutationRequest(pathname: string, method: string): boolean {
  return matchesPrefix(pathname, "/sim") && !READ_ONLY_HTTP_METHODS.has(method.toUpperCase());
}

export function isSimulatorMutationAuthRequired(env: RuntimeProxyEnv): boolean {
  return (env.SIM_MUTATION_REQUIRE_AUTH ?? "").trim().toLowerCase() === "true";
}

export function isInternalIamAuthEnabled(env: RuntimeProxyEnv): boolean {
  return (env.INTERNAL_IAM_AUTH_ENABLED ?? "").trim().toLowerCase() === "true";
}

export function isAllowedSimulatorAdminRole(role: unknown): boolean {
  return typeof role === "string" && SIMULATOR_ADMIN_ROLES.has(role);
}

function matchesPrefix(pathname: string, prefix: string): boolean {
  return pathname === prefix || pathname.startsWith(`${prefix}/`);
}

export function normalizeOrigin(raw: string | undefined, fallback: string): string {
  const trimmed = raw?.trim();
  if (trimmed === undefined || trimmed === "") {
    return fallback;
  }
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
      return fallback;
    }
    return parsed.origin;
  } catch {
    return fallback;
  }
}

export function isSameOriginProxyRequest(
  originHeader: string | null,
  hostHeader: string | null,
  forwardedProtoHeader: string | null,
  fallbackProtocol: string,
  secFetchSiteHeader: string | null = null,
): boolean {
  if (originHeader === null || hostHeader === null) {
    return false;
  }
  const fetchSite = secFetchSiteHeader?.trim().toLowerCase();
  if (fetchSite !== undefined && fetchSite !== "" && fetchSite !== "same-origin") {
    return false;
  }
  const trimmedOrigin = originHeader.trim();
  const trimmedHost = hostHeader.trim();
  if (trimmedOrigin === "" || trimmedHost === "" || /[\s/@,]/.test(trimmedHost)) {
    return false;
  }
  const forwardedProto = forwardedProtoHeader?.split(",")[0]?.trim();
  const rawProto = (forwardedProto !== undefined && forwardedProto !== "" ? forwardedProto : fallbackProtocol)
    .replace(/:$/, "")
    .toLowerCase();
  if (rawProto !== "http" && rawProto !== "https") {
    return false;
  }
  try {
    const parsedOrigin = new URL(trimmedOrigin);
    if (parsedOrigin.protocol !== "http:" && parsedOrigin.protocol !== "https:") {
      return false;
    }
    const expectedOrigin = new URL(`${rawProto}://${trimmedHost}`).origin;
    return parsedOrigin.origin === expectedOrigin;
  } catch {
    return false;
  }
}

const PATH_TRAVERSAL_PATTERN = /(?:^|\/)\.\.(?:\/|$)|%2e|%2f|%5c|\\/i;

export function hasDisallowedProxyPathSyntax(pathname: string): boolean {
  return PATH_TRAVERSAL_PATTERN.test(pathname);
}

export function resolveRuntimeProxyTarget(
  pathname: string,
  search: string,
  env: RuntimeProxyEnv,
): URL | null {
  if (hasDisallowedProxyPathSyntax(pathname)) {
    return null;
  }

  // Keep local Next.js App Router Route Handlers (/api/grpc/*) inside settlebook-web
  // instead of rewriting them to Spring Boot (which only serves /api/v1/**).
  if (matchesPrefix(pathname, "/api/grpc")) {
    return null;
  }

  const matchedApiPrefix =
    matchesPrefix(pathname, "/api")
      ? "/api"
      : matchesPrefix(pathname, "/webhooks")
        ? "/webhooks"
        : matchesPrefix(pathname, "/swagger-ui") || pathname === "/swagger-ui.html"
          ? "/swagger-ui"
          : matchesPrefix(pathname, "/v3/api-docs")
            ? "/v3/api-docs"
            : null;

  if (matchedApiPrefix !== null) {
    const origin = normalizeOrigin(env.INTERNAL_API_URL, DEFAULT_API_ORIGIN);
    const target = new URL(`${pathname}${search}`, origin);
    if (
      target.origin !== origin ||
      (!matchesPrefix(target.pathname, matchedApiPrefix) && target.pathname !== "/swagger-ui.html")
    ) {
      return null;
    }
    return target;
  }

  if (matchesPrefix(pathname, "/sim")) {
    const origin = normalizeOrigin(env.INTERNAL_SIM_URL, DEFAULT_SIM_ORIGIN);
    const target = new URL(`${pathname}${search}`, origin);
    if (target.origin !== origin || !matchesPrefix(target.pathname, "/sim")) {
      return null;
    }
    return target;
  }

  return null;
}
