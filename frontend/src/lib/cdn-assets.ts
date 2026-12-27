// ---
// title: frontend/src/lib/cdn-assets.ts
// description: '정적 CDN assetPrefix 정규화·CSP 출처 추출 및 로그인 후 안전 리다이렉트 경로 검증 순수 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-27'
// ---
// [왜] Next.js 16 standalone 컨테이너가 API 프록시·Nonce CSP를 유지하면서 .next/static/* 해시 정적 번들만
//   Cloud Storage + Cloud CDN으로 오프로드(3안)할 때, assetPrefix와 CSP 허용 출처를 단일 정본으로 검증해야 한다.
//   또한 전용 /login 라우트의 ?next= 파라미터에서 외부 도메인 오픈 리다이렉트를 원천 차단해야 한다.
// [동작] NEXT_PUBLIC_CDN_ASSET_PREFIX 문자열에서 http(s) URL과 출처(origin)를 추출·정규화하고,
//   로그인 후 이동 경로를 동일 출처 콘솔 상대 경로로 제한한다.
// [확인] src/lib/cdn-assets.test.ts, src/proxy.test.ts 및 e2e/login-split-and-cdn.spec.ts로 검증한다.
// [한계] NEXT_PUBLIC_CDN_ASSET_PREFIX가 비어 있으면 undefined/null을 반환해 로컬·단독 standalone 기본 동작을 유지한다.

const ALLOWED_CDN_PROTOCOLS = new Set(["https:", "http:"]);
const DISALLOWED_POST_LOGIN_PREFIXES = ["/login", "/api/", "/sim/", "/health", "/healthz", "/.well-known/"];

function isCleanCdnUrl(parsedUrl: URL): boolean {
  const hasAllowedProtocol = ALLOWED_CDN_PROTOCOLS.has(parsedUrl.protocol);
  const hasNoCredentials = parsedUrl.username === "" && parsedUrl.password === "";
  const hasNoQueryOrHash = parsedUrl.search === "" && parsedUrl.hash === "";
  return hasAllowedProtocol && hasNoCredentials && hasNoQueryOrHash;
}

function parseValidHttpUrl(rawValue: string | undefined | null): URL | null {
  const trimmedValue = rawValue?.trim() ?? "";
  if (trimmedValue.length === 0) {
    return null;
  }
  try {
    const parsedUrl = new URL(trimmedValue);
    return isCleanCdnUrl(parsedUrl) ? parsedUrl : null;
  } catch {
    return null;
  }
}

export function resolveCdnAssetPrefix(rawPrefix: string | undefined | null): string | undefined {
  const parsedUrl = parseValidHttpUrl(rawPrefix);
  if (parsedUrl === null) {
    return undefined;
  }
  const normalizedPathname = parsedUrl.pathname.replace(/\/+$/, "");
  return `${parsedUrl.origin}${normalizedPathname}`;
}

export function resolveCdnOrigin(rawPrefix: string | undefined | null): string | null {
  const parsedUrl = parseValidHttpUrl(rawPrefix);
  return parsedUrl ? parsedUrl.origin : null;
}

function hasUnsafePathSyntax(candidatePath: string): boolean {
  return (
    !candidatePath.startsWith("/") ||
    candidatePath.startsWith("//") ||
    candidatePath.includes("\\") ||
    /[\r\n\t]/.test(candidatePath)
  );
}

function isDisallowedPostLoginRoute(pathOnly: string): boolean {
  return (
    pathOnly === "/login" ||
    DISALLOWED_POST_LOGIN_PREFIXES.some((prefix) => pathOnly.startsWith(prefix))
  );
}

export function resolveSafePostLoginPath(rawNextPath: string | undefined | null): string {
  const trimmedPath = rawNextPath?.trim() ?? "";
  if (trimmedPath.length === 0 || hasUnsafePathSyntax(trimmedPath)) {
    return "/";
  }
  const pathOnly = trimmedPath.split(/[?#]/, 1)[0] ?? "/";
  return isDisallowedPostLoginRoute(pathOnly) ? "/" : trimmedPath;
}
