// ---
// title: frontend/src/app/sitemap.ts
// description: '정산 서비스 기능 화면과 엔지니어링 실험실 경로를 자동 열거하는 Next.js App Router sitemap.xml 메타데이터 라우트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 검색 엔진과 생성형 AI 검색기가 Settlebook의 정산 기능 경로와 분리된 엔지니어링 실험실 경로를
//   단일 정본(SEO_PUBLIC_ROUTES) 기준으로 누락 없이 탐색할 수 있어야 한다.
// [동작] SEO_PUBLIC_ROUTES와 /llms.txt를 resolveSiteUrl() 절대 주소·우선순위·갱신 주기로 매핑해 반환한다.
// [확인] npm --prefix frontend run build 및 Playwright /sitemap.xml E2E 검증으로 확인한다.
// [한계] 정적 라우트 카탈로그 기준이며 동적 주문·원장 상세 ID URL은 인증 보호 대상이므로 포함하지 않는다.

import type { MetadataRoute } from "next";
import { resolveSiteUrl, SEO_PUBLIC_ROUTES } from "@/lib/seo/site-config";

export default function sitemap(): MetadataRoute.Sitemap {
  const siteUrl = resolveSiteUrl();
  const lastModified = new Date("2026-12-22T00:00:00Z");

  return [
    ...SEO_PUBLIC_ROUTES.map((route) => ({
      url: new URL(route.path, siteUrl).toString(),
      lastModified,
      changeFrequency: route.changeFrequency,
      priority: route.priority,
    })),
    {
      url: new URL("/llms.txt", siteUrl).toString(),
      lastModified,
      changeFrequency: "weekly",
      priority: 0.7,
    },
  ];
}
