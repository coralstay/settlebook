// ---
// title: frontend/src/app/labs/caching/layout.tsx
// description: '전 계층 캐싱 전략·계층도 실험실(/labs/caching) 라우트 전용 SEO 메타데이터 래퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 캐싱 전략·계층도 실험실 라우트에 독립된 제목·설명·정규 URL 메타데이터를 제공한다.
// [동작] buildRouteMetadata("/labs/caching")를 서버 레이아웃에서 export한다.
// [확인] npm --prefix frontend run build 및 Playwright SEO 검증으로 확인한다.
// [한계] 정적 메타데이터 정본 기준이다.

import type { Metadata } from "next";
import type { ReactNode } from "react";
import { buildRouteMetadata } from "@/lib/seo/site-config";

export const metadata: Metadata = buildRouteMetadata("/labs/caching");

export default function CachingLabLayout({ children }: { children: ReactNode }) {
  return children;
}
