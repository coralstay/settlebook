// ---
// title: frontend/src/app/labs/ux-analytics/layout.tsx
// description: 'UX 태깅·OpenFeature A/B 리포트 실험실(/labs/ux-analytics) 전용 SEO 메타데이터 래퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] UX 태깅·A/B 리포트 실험실 라우트에 고유한 제목·설명·정규 URL을 부여해 검색 색인 및 공유 품질을 확보한다.
// [동작] buildRouteMetadata("/labs/ux-analytics")를 서버 레이아웃에서 export한다.
// [확인] npm --prefix frontend run build로 검증한다.
// [한계] 실험 키별 동적 메타데이터는 포함하지 않는다.

import type { Metadata } from "next";
import type { ReactNode } from "react";
import { buildRouteMetadata } from "@/lib/seo/site-config";

export const metadata: Metadata = buildRouteMetadata("/labs/ux-analytics");

export default function UxAnalyticsLabLayout({ children }: { children: ReactNode }) {
  return children;
}
