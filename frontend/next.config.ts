// ---
// title: frontend/next.config.ts
// description: 'Next.js 16 standalone 컨테이너 출력·OWASP 보안 헤더·서버리스 콜드스타트 대응 프록시 타임아웃 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] Cloud Run 서버리스 및 GKE 환경에서 단일 불변 standalone 컨테이너 이미지를 재빌드 없이 재사용하려면
//   API·시뮬레이터 프록시 대상을 빌드 시점 rewrites()가 아닌 런타임 src/proxy.ts로 분리하고, 콜드스타트를 흡수할 타임아웃이 필요하다.
// [동작] output을 standalone으로 고정하고, 모든 응답에 OWASP 보안 헤더(X-Frame-Options·X-Content-Type-Options·
//   Referrer-Policy·Permissions-Policy·HSTS)를 부여하며, 구 실험실 경로 비캐시 HTTP 307 + Cache-Control: no-store
//   리다이렉트와 요청별 Nonce 기반 Content-Security-Policy는 src/proxy.ts에 위임한다.
// [확인] npm run verify(ESLint·tsc·Vitest·next build) 및 Playwright standalone 종단간 테스트(platform.spec.ts)로 검증한다.
// [한계] 정적 애셋(/_next/static)에는 proxy.ts가 개입하지 않으며, 페이지 문서의 style-src 'unsafe-inline'은 Recharts 호환을 위해 유지한다.

import type { NextConfig } from "next";
import { resolveCdnAssetPrefix } from "./src/lib/cdn-assets";

const securityHeaders = [
  { key: "X-Frame-Options", value: "DENY" },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=(), usb=()" },
  { key: "Strict-Transport-Security", value: "max-age=63072000; includeSubDomains; preload" },
  { key: "Cross-Origin-Opener-Policy", value: "same-origin" },
  { key: "Cross-Origin-Resource-Policy", value: "same-origin" },
];

const cdnAssetPrefix = resolveCdnAssetPrefix(process.env.NEXT_PUBLIC_CDN_ASSET_PREFIX);

const nextConfig: NextConfig = {
  output: "standalone",
  ...(cdnAssetPrefix ? { assetPrefix: cdnAssetPrefix } : {}),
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
