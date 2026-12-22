// ---
// title: frontend/src/app/reconciliation/layout.tsx
// description: '3자 차액 대사·회계 마감(/reconciliation) 라우트 전용 SEO 메타데이터 래퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 3자 차액 대사 및 회계 기간 마감 페이지에 고유한 SEO 메타데이터를 제공한다.
// [동작] buildRouteMetadata("/reconciliation")를 서버 레이아웃에서 export한다.
// [확인] npm --prefix frontend run build로 검증한다.
// [한계] 정적 메타데이터 정본 기준이다.

import type { Metadata } from "next";
import type { ReactNode } from "react";
import { buildRouteMetadata } from "@/lib/seo/site-config";

export const metadata: Metadata = buildRouteMetadata("/reconciliation");

export default function ReconciliationLayout({ children }: { children: ReactNode }) {
  return children;
}
