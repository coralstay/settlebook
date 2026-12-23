// ---
// title: frontend/src/app/labs/concurrency/layout.tsx
// description: '동시성·락·균형 4축 실험실(/labs/concurrency) 라우트 전용 SEO 메타데이터 래퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 동시성 제어 실험실 라우트에 독립된 제목·설명·정규 URL을 제공한다.
// [동작] buildRouteMetadata("/labs/concurrency")를 서버 레이아웃에서 export한다.
// [확인] npm --prefix frontend run build로 검증한다.
// [한계] 정적 메타데이터 정본 기준이다.

import type { Metadata } from "next";
import type { ReactNode } from "react";
import { buildRouteMetadata } from "@/lib/seo/site-config";

export const metadata: Metadata = buildRouteMetadata("/labs/concurrency");

export default function ConcurrencyLabLayout({ children }: { children: ReactNode }) {
  return children;
}
