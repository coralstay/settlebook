// ---
// title: frontend/src/lib/ux-telemetry/acquisition.ts
// description: '익명 방문자 식별자(sessionStorage) 관리와 개인정보 차단 UTM·Referrer 호스트 추출 순수 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 로그인 전 공개 유입(/tenants/[tenantCode]?utm_source=...)에서 제3자 쿠키나 개인정보 없이 익명 방문자 ID와
//   허용된 UTM 매개변수·Referrer 호스트만 추출해 로그인 시점 신원 연결(X-Settlebook-Visitor)까지 이어줘야 한다.
// [동작] sessionStorage에 vis-<uuid> 익명 식별자를 저장·조회하고, URL 쿼리에서 5개 UTM 매개변수와
//   외부 document.referrer의 호스트명만 추출하며 이메일(@)·로컬호스트·IPv4는 모두 차단한다.
// [확인] src/lib/ux-telemetry/acquisition.test.ts 및 Playwright 유입 퍼널 E2E로 검증한다.
// [한계] 브라우저 탭을 닫으면 sessionStorage가 초기화되며 교차 기기 추적은 의도적으로 수행하지 않는다.

const ANONYMOUS_VISITOR_STORAGE_KEY = "settlebook_anonymous_visitor_id";
const SAFE_VISITOR_ID_PATTERN = /^[A-Za-z0-9._-]{4,64}$/;
const SAFE_UTM_TOKEN_PATTERN = /[^A-Za-z0-9._-]/g;
const IPV4_HOST_PATTERN = /^\d{1,3}(?:\.\d{1,3}){3}$/;

export interface ExtractedAcquisitionAttributes {
  readonly landingRoute: string;
  readonly utmSource: string;
  readonly utmMedium: string;
  readonly utmCampaign: string | null;
  readonly utmContent: string | null;
  readonly utmTerm: string | null;
  readonly referrerHost: string | null;
}

export function readStoredAnonymousVisitorId(): string | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    const existingVisitorId = window.sessionStorage.getItem(ANONYMOUS_VISITOR_STORAGE_KEY);
    if (existingVisitorId && SAFE_VISITOR_ID_PATTERN.test(existingVisitorId)) {
      return existingVisitorId;
    }
    return null;
  } catch {
    return null;
  }
}

export function getOrCreateAnonymousVisitorId(): string {
  const storedVisitorId = readStoredAnonymousVisitorId();
  if (storedVisitorId) {
    return storedVisitorId;
  }
  const generatedVisitorId =
    typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
      ? `vis-${crypto.randomUUID()}`
      : `vis-${Date.now().toString(36)}`;
  if (typeof window !== "undefined") {
    try {
      window.sessionStorage.setItem(ANONYMOUS_VISITOR_STORAGE_KEY, generatedVisitorId);
    } catch {
      // Ignore restricted sessionStorage contexts
    }
  }
  return generatedVisitorId;
}

export function sanitizeUtmValue(rawValue: string | null, maxLength: number): string | null {
  if (!rawValue) {
    return null;
  }
  const trimmedValue = rawValue.trim();
  if (!trimmedValue || trimmedValue.includes("@")) {
    return null;
  }
  const cleanedValue = trimmedValue
    .toLowerCase()
    .replace(SAFE_UTM_TOKEN_PATTERN, "-")
    .replace(/-{2,}/g, "-")
    .replace(/^-|-$/g, "")
    .slice(0, maxLength);
  return cleanedValue.length > 0 ? cleanedValue : null;
}

function isSafeExternalHostname(hostname: string): boolean {
  if (!hostname || hostname === "localhost") {
    return false;
  }
  return !IPV4_HOST_PATTERN.test(hostname) && !hostname.includes("@");
}

function isExternalHttpUrl(parsedUrl: URL, currentOrigin: string | null): boolean {
  const isHttpScheme = parsedUrl.protocol === "http:" || parsedUrl.protocol === "https:";
  return isHttpScheme && (!currentOrigin || parsedUrl.origin !== currentOrigin);
}

export function extractSafeReferrerHost(rawReferrer: string | null | undefined, currentOrigin: string | null): string | null {
  if (!rawReferrer) {
    return null;
  }
  try {
    const parsedReferrer = new URL(rawReferrer);
    if (!isExternalHttpUrl(parsedReferrer, currentOrigin)) {
      return null;
    }
    const hostname = parsedReferrer.hostname.toLowerCase();
    return isSafeExternalHostname(hostname) ? hostname.slice(0, 120) : null;
  } catch {
    return null;
  }
}

export function extractAcquisitionFromLocation(
  pathname: string,
  search: string,
  referrer: string | null | undefined,
  currentOrigin: string | null
): ExtractedAcquisitionAttributes {
  const searchParams = new URLSearchParams(search);
  const utmSource = sanitizeUtmValue(searchParams.get("utm_source"), 64) ?? "direct";
  const utmMedium = sanitizeUtmValue(searchParams.get("utm_medium"), 64) ?? "none";
  const utmCampaign = sanitizeUtmValue(searchParams.get("utm_campaign"), 96);
  const utmContent = sanitizeUtmValue(searchParams.get("utm_content"), 96);
  const utmTerm = sanitizeUtmValue(searchParams.get("utm_term"), 96);
  const referrerHost = extractSafeReferrerHost(referrer, currentOrigin);
  const normalizedLandingRoute = (pathname.startsWith("/") ? pathname : `/${pathname}`).slice(0, 160);

  return {
    landingRoute: normalizedLandingRoute,
    utmSource,
    utmMedium,
    utmCampaign,
    utmContent,
    utmTerm,
    referrerHost,
  };
}
