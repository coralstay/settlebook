// ---
// title: frontend/src/app/robots.ts
// description: '검색 엔진 크롤러 및 생성형 AI 크롤러의 수집 경계와 사이트맵 경로를 선언하는 Next.js App Router robots.txt 메타데이터 라우트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 공개 엔지니어링 개요·실험실 경로와 비공개 API/시뮬레이터 프록시 경로(/api/*, /sim/*)의 크롤링 경계를
//   표준 robots.txt로 명시하고 sitemap.xml 위치를 노출해야 한다.
// [동작] resolveSiteUrl() 기준으로 /api/, /sim/, /health, /healthz를 Disallow하고 /sitemap.xml과 호스트를 반환한다.
// [확인] npm --prefix frontend run build 및 Playwright SEO/GEO 라우트 E2E(/robots.txt HTTP 200)로 검증한다.
// [한계] 실제 인증 데이터는 백엔드 JWT·행 수준 보안으로 보호되며 robots.txt는 검색 색인 가이드 역할만 수행한다.

import type { MetadataRoute } from "next";
import { resolveSiteUrl } from "@/lib/seo/site-config";

export default function robots(): MetadataRoute.Robots {
  const siteUrl = resolveSiteUrl();
  return {
    rules: [
      {
        userAgent: "*",
        allow: [
          "/",
          "/labs",
          "/labs/concurrency",
          "/labs/simulator",
          "/labs/ux-analytics",
          "/labs/caching",
          "/llms.txt",
          "/llms-full.txt",
        ],
        disallow: ["/api/", "/sim/", "/health", "/healthz"],
      },
    ],
    sitemap: `${siteUrl}/sitemap.xml`,
    host: siteUrl,
  };
}
