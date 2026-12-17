// ---
// title: frontend/next.config.ts
// description: 'Next.js 16 standalone 컨테이너 출력 및 로컬 개발 API·시뮬레이터 리라이트 프록시 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] Google Kubernetes Engine Autopilot 환경에서 경량 비루트 standalone 서버로 실행하면서도
//   로컬 개발 시 CORS 없이 /api·/webhooks·/sim 경로를 백엔드와 시뮬레이터로 프록시해야 한다.
// [동작] output을 standalone으로 고정하고, 모든 응답에 OWASP 보안 헤더(CSP·X-Frame-Options·X-Content-Type-Options·
//   Referrer-Policy·Permissions-Policy)를 부여하며, INTERNAL_API_URL·INTERNAL_SIM_URL 기반 rewrites를 구성한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 공인 주소 HTTP 보안 헤더 검증으로 확인한다.
// [한계] Next.js 16 정적 하이드레이션 호환을 위해 script-src/style-src에 'unsafe-inline'을 허용하며,
//   동적 요청별 Nonce 기반 CSP 적용은 추후 미들웨어 확장 과제로 남겨둔다.

import type { NextConfig } from "next";

function envOrDefault(value: string | undefined, fallback: string): string {
  return value !== undefined && value !== "" ? value : fallback;
}

const apiOrigin = envOrDefault(process.env.INTERNAL_API_URL, "http://127.0.0.1:8080");
const simOrigin = envOrDefault(process.env.INTERNAL_SIM_URL, "http://127.0.0.1:8081");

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
  headers() {
    return Promise.resolve([
      {
        source: "/(.*)",
        headers: securityHeaders,
      },
    ]);
  },
  rewrites() {
    return Promise.resolve([
      { source: "/api/v1/:path*", destination: `${apiOrigin}/api/v1/:path*` },
      { source: "/webhooks/:path*", destination: `${apiOrigin}/webhooks/:path*` },
      { source: "/sim/:path*", destination: `${simOrigin}/sim/:path*` },
    ]);
  },
};

export default nextConfig;
