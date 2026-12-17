// ---
// title: frontend/next.config.ts
// description: 'Next.js 16 standalone 컨테이너 출력·OWASP 보안 헤더·서버리스 콜드스타트 대응 프록시 타임아웃 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] Cloud Run 서버리스 및 GKE 환경에서 단일 불변 standalone 컨테이너 이미지를 재빌드 없이 재사용하려면
//   API·시뮬레이터 프록시 대상을 빌드 시점 rewrites()가 아닌 런타임 src/proxy.ts로 분리하고, 콜드스타트를 흡수할 타임아웃이 필요하다.
// [동작] output을 standalone으로 고정하고, 모든 응답에 OWASP 보안 헤더(CSP·X-Frame-Options·X-Content-Type-Options·
//   Referrer-Policy·Permissions-Policy·HSTS)를 부여하며, experimental.proxyTimeout을 55초로 설정한다.
// [확인] npm run verify(ESLint·tsc·Vitest·next build) 및 Playwright standalone 종단간 테스트로 검증한다.
// [한계] Next.js 16 정적 하이드레이션 호환을 위해 script-src/style-src에 'unsafe-inline'을 허용하며,
//   동적 요청별 Nonce 기반 CSP 적용은 추후 과제로 남겨둔다.

import type { NextConfig } from "next";

const securityHeaders = [
  {
    key: "Content-Security-Policy",
    value: [
      "default-src 'self'",
      "script-src 'self' 'unsafe-inline'",
      "style-src 'self' 'unsafe-inline'",
      "img-src 'self' data: blob:",
      "font-src 'self' data:",
      "connect-src 'self'",
      "object-src 'none'",
      "base-uri 'self'",
      "form-action 'self'",
      "frame-ancestors 'none'",
    ].join("; "),
  },
  { key: "X-Frame-Options", value: "DENY" },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=()" },
  { key: "Strict-Transport-Security", value: "max-age=31536000; includeSubDomains" },
];

const nextConfig: NextConfig = {
  output: "standalone",
  poweredByHeader: false,
  serverExternalPackages: ["@grpc/grpc-js", "@grpc/proto-loader"],
  experimental: {
    proxyTimeout: 55_000,
  },
  headers() {
    return Promise.resolve([
      {
        source: "/(.*)",
        headers: securityHeaders,
      },
    ]);
  },
};

export default nextConfig;
