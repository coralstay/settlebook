// ---
// title: frontend/src/app/labs/layout.tsx
// description: '엔지니어링 실험실 허브(/labs) 라우트 전용 SEO·OpenGraph 메타데이터 래퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 클라이언트 페이지는 Next.js Metadata를 직접 export할 수 없으므로 서버 레이아웃에서 라우트별 SEO 메타데이터를 주입한다.
// [동작] buildRouteMetadata("/labs")로 제목·설명·정규 URL·OpenGraph를 내보내고 children을 그대로 통과시킨다.
// [확인] npm --prefix frontend run build 및 Playwright SEO 메타 태그 검증으로 확인한다.
// [한계] 동적 쿼리 파라미터 기반 메타데이터 분기는 제공하지 않는다.

import type { Metadata } from "next";
import type { ReactNode } from "react";
import { buildRouteMetadata } from "@/lib/seo/site-config";

export const metadata: Metadata = buildRouteMetadata("/labs");

export default function LabsLayout({ children }: { children: ReactNode }) {
  return children;
}
