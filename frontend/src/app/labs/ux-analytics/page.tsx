// ---
// title: frontend/src/app/labs/ux-analytics/page.tsx
// description: '퍼스트파티 UX 태깅 및 OpenFeature A/B 통계 리포트 실험실 라우트 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] Next.js App Router 페이지를 얇은 라우트 진입점으로 유지하고 UX 분석 UI는 analytics 피처로 위임한다.
// [동작] @/features/analytics 배럴에서 UxAnalyticsConsole을 가져와 렌더링한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 테넌트 소속 세션 기준 행 수준 보안(RLS) 리포트를 제공한다.

"use client";

import { UxAnalyticsConsole } from "@/features/analytics";

export default function UxAnalyticsLabPage() {
  return <UxAnalyticsConsole />;
}
