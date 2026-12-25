// ---
// title: frontend/src/lib/csp.ts
// description: '요청별 128비트 암호학적 Nonce 생성 및 script-src unsafe-inline 제거형 Content-Security-Policy 헤더 빌더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] script-src 'unsafe-inline'은 교차 사이트 스크립팅(XSS) 방어 강도를 낮추므로,
//   매 HTML 요청마다 128비트 난수 Nonce와 'strict-dynamic'을 적용해 인가된 스크립트만 실행되도록 강화해야 한다.
// [동작] Web Crypto API(crypto.getRandomValues)로 16바이트 Base64 난수를 생성하고,
//   script-src 'self' 'nonce-<nonce>' 'strict-dynamic'과 OWASP 권장 지시어를 조합한 CSP 문자열을 반환한다.
// [확인] frontend/src/proxy.test.ts(Vitest) 및 frontend/e2e/platform.spec.ts(Playwright 실제 Chromium)로 검증한다.
// [한계] Recharts SVG 및 Tailwind 런타임 인라인 스타일 호환을 위해 style-src 'unsafe-inline'은 유지한다.

export function generateCspNonce(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Buffer.from(bytes).toString("base64");
}

export function buildNonceContentSecurityPolicy(
  nonce: string,
  cdnOrigin?: string | null
): string {
  const originSuffix = cdnOrigin && cdnOrigin.trim().length > 0 ? ` ${cdnOrigin.trim()}` : "";
  return [
    "default-src 'self'",
    `script-src 'self'${originSuffix} 'nonce-${nonce}' 'strict-dynamic'`,
    `style-src 'self'${originSuffix} 'unsafe-inline'`,
    `img-src 'self'${originSuffix} data: blob:`,
    `font-src 'self'${originSuffix} data:`,
    "connect-src 'self'",
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "frame-ancestors 'none'",
  ].join("; ");
}
