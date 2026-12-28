// ---
// title: frontend/src/lib/runtime-proxy.ts
// description: 'Cloud Run·GKE·로컬 환경에서 빌드 없이 API·시뮬레이터 프록시 대상 URL을 런타임 환경 변수로 해석하는 순수 함수'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-28'
// ---
// [왜] next.config.ts rewrites()는 Docker 이미지 빌드 시점의 환경 변수를 고정하므로, 단일 불변 컨테이너 이미지를
//   Cloud Run dev·prod·GKE·로컬에서 재빌드 없이 재사용하려면 요청 시점에 INTERNAL_API_URL·INTERNAL_SIM_URL을 읽어야 한다.
// [동작] 요청 경로가 구 실험실 경로(/concurrency-lab·/simulator)인지 판별해 /labs/* 대상 경로를 해석하고,
//   API(/api·/webhooks·/.well-known/jwks.json·/swagger-ui·/v3/api-docs) 또는 시뮬레이터(/sim) 허용 접두사인지 판별해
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
  readonly WEBHOOK_PUBSUB_INGEST_ENABLED?: string | undefined;
}

const READ_ONLY_HTTP_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);
const SIMULATOR_ADMIN_ROLES = new Set(["TENANT_ADMIN", "SUPER_ADMIN"]);
const API_PROXY_PREFIXES = ["/api", "/webhooks", "/.well-known/jwks.json", "/swagger-ui", "/v3/api-docs"] as const;
const LEGACY_LAB_REDIRECT_TARGETS: Readonly<Record<string, string>> = {
  "/concurrency-lab": "/labs/concurrency",
  "/simulator": "/labs/simulator",
};
const PATH_TRAVERSAL_PATTERN = /(?:^|\/)\.\.(?:[;/]|$)|[;\\]|%2e|%2f|%5c|%3b|%00/i;
const BUFFERED_WEBHOOK_EVENT_PATH_PATTERN = /^\/webhooks\/[A-Za-z0-9_-]+\/events$/;
const INVALID_HOST_CHARS = /[\s/@,]/;

function hasAsciiControlCharacter(value: string): boolean {
  for (let index = 0; index < value.length; index += 1) {
    const codePoint = value.charCodeAt(index);
    if (codePoint <= 0x1f || codePoint === 0x7f) {
      return true;
    }
  }
  return false;
}

export function resolveLegacyLabRedirectPath(pathname: string): string | null {
  return LEGACY_LAB_REDIRECT_TARGETS[pathname] ?? null;
}

export function isSimulatorProxyPath(pathname: string): boolean {
  return matchesPrefix(pathname, "/sim");
}

export function isSimulatorMutationRequest(pathname: string, method: string): boolean {
  return isSimulatorProxyPath(pathname) && !READ_ONLY_HTTP_METHODS.has(method.toUpperCase());
}

export function isSimulatorMutationAuthRequired(env: RuntimeProxyEnv): boolean {
  // Fail-closed by default: require administrator JWT on /sim/* mutations unless explicitly disabled via "false".
  return (env.SIM_MUTATION_REQUIRE_AUTH ?? "").trim().toLowerCase() !== "false";
}

export function isInternalIamAuthEnabled(env: RuntimeProxyEnv): boolean {
  return (env.INTERNAL_IAM_AUTH_ENABLED ?? "").trim().toLowerCase() === "true";
}

export function isWebhookPubSubIngestEnabled(env: RuntimeProxyEnv): boolean {
  return (env.WEBHOOK_PUBSUB_INGEST_ENABLED ?? "").trim().toLowerCase() === "true";
}

export function isBufferedWebhookEventPath(pathname: string): boolean {
  return BUFFERED_WEBHOOK_EVENT_PATH_PATTERN.test(pathname);
}

export function isAllowedSimulatorAdminRole(role: unknown): boolean {
  return typeof role === "string" && SIMULATOR_ADMIN_ROLES.has(role);
}

function matchesPrefix(pathname: string, prefix: string): boolean {
  return pathname === prefix || pathname.startsWith(`${prefix}/`);
}

function isHttpProtocol(protocol: string): boolean {
  return protocol === "http:" || protocol === "https:";
}

export function normalizeOrigin(raw: string | undefined, fallback: string): string {
  const trimmed = raw?.trim();
  if (!trimmed) {
    return fallback;
  }
  try {
    const parsed = new URL(trimmed);
    return isHttpProtocol(parsed.protocol) ? parsed.origin : fallback;
  } catch {
    return fallback;
  }
}

function isAllowedFetchSite(secFetchSiteHeader: string | null): boolean {
  const normalizedSite = secFetchSiteHeader?.trim().toLowerCase();
  return !normalizedSite || normalizedSite === "same-origin";
}

function resolveRequestProtocol(forwardedProtoHeader: string | null, fallbackProtocol: string): string | null {
  const firstForwarded = forwardedProtoHeader?.split(",")[0]?.trim();
  const baseProtocol = firstForwarded && firstForwarded.length > 0 ? firstForwarded : fallbackProtocol;
  const candidate = baseProtocol.replace(/:$/, "").toLowerCase();
  return candidate === "http" || candidate === "https" ? candidate : null;
}

function matchesExpectedOrigin(originText: string, protocol: string, hostText: string): boolean {
  try {
    const parsedOrigin = new URL(originText);
    if (!isHttpProtocol(parsedOrigin.protocol)) {
      return false;
    }
    return parsedOrigin.origin === new URL(`${protocol}://${hostText}`).origin;
  } catch {
    return false;
  }
}

function parseValidatedOriginAndHost(
  originHeader: string | null,
  hostHeader: string | null,
): { origin: string; host: string } | null {
  if (originHeader === null || hostHeader === null) {
    return null;
  }
  const trimmedOrigin = originHeader.trim();
  const trimmedHost = hostHeader.trim();
  if (!trimmedOrigin || !trimmedHost || INVALID_HOST_CHARS.test(trimmedHost)) {
    return null;
  }
  return { origin: trimmedOrigin, host: trimmedHost };
}

export function isSameOriginProxyRequest(
  originHeader: string | null,
  hostHeader: string | null,
  forwardedProtoHeader: string | null,
  fallbackProtocol: string,
  secFetchSiteHeader: string | null = null,
): boolean {
  if (!isAllowedFetchSite(secFetchSiteHeader)) {
    return false;
  }
  const pair = parseValidatedOriginAndHost(originHeader, hostHeader);
  if (!pair) {
    return false;
  }
  const protocol = resolveRequestProtocol(forwardedProtoHeader, fallbackProtocol);
  return protocol !== null && matchesExpectedOrigin(pair.origin, protocol, pair.host);
}

export function extractRawRequestPathname(rawUrl: string): string {
  const withoutFragment = rawUrl.split("#", 1)[0] ?? rawUrl;
  const withoutQuery = withoutFragment.split("?", 1)[0] ?? withoutFragment;
  const schemeIndex = withoutQuery.indexOf("://");
  if (schemeIndex === -1) {
    return withoutQuery;
  }
  const pathStartIndex = withoutQuery.indexOf("/", schemeIndex + 3);
  return pathStartIndex === -1 ? "/" : withoutQuery.slice(pathStartIndex);
}

export function hasDisallowedProxyPathSyntax(pathname: string): boolean {
  return PATH_TRAVERSAL_PATTERN.test(pathname) || hasAsciiControlCharacter(pathname);
}

function findMatchedApiPrefix(pathname: string): string | null {
  if (pathname === "/swagger-ui.html") {
    return "/swagger-ui";
  }
  return API_PROXY_PREFIXES.find((prefix) => matchesPrefix(pathname, prefix)) ?? null;
}

function buildVerifiedProxyUrl(
  pathname: string,
  search: string,
  origin: string,
  allowedPrefix: string,
): URL | null {
  const target = new URL(`${pathname}${search}`, origin);
  const hasAllowedPath =
    matchesPrefix(target.pathname, allowedPrefix) || target.pathname === "/swagger-ui.html";
  if (target.origin !== origin || !hasAllowedPath) {
    return null;
  }
  return target;
}

export function resolveRuntimeProxyTarget(
  pathname: string,
  search: string,
  env: RuntimeProxyEnv,
): URL | null {
  // Keep local Next.js App Router Route Handlers (/api/labs/grpc/* and buffered /webhooks/*/events) inside settlebook-web
  if (
    hasDisallowedProxyPathSyntax(pathname) ||
    matchesPrefix(pathname, "/api/labs/grpc") ||
    (isWebhookPubSubIngestEnabled(env) && isBufferedWebhookEventPath(pathname))
  ) {
    return null;
  }
  const matchedApiPrefix = findMatchedApiPrefix(pathname);
  if (matchedApiPrefix !== null) {
    return buildVerifiedProxyUrl(
      pathname,
      search,
      normalizeOrigin(env.INTERNAL_API_URL, DEFAULT_API_ORIGIN),
      matchedApiPrefix,
    );
  }
  if (matchesPrefix(pathname, "/sim")) {
    return buildVerifiedProxyUrl(
      pathname,
      search,
      normalizeOrigin(env.INTERNAL_SIM_URL, DEFAULT_SIM_ORIGIN),
      "/sim",
    );
  }
  return null;
}
