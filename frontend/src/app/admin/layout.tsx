// ---
// title: frontend/src/app/admin/layout.tsx
// description: '운영 관리·규제 준수·보안 감사(/admin) 라우트 전용 SEO 메타데이터 래퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 운영 관리 및 규제 준수 화면에 고유한 SEO 메타데이터를 제공한다.
// [동작] buildRouteMetadata("/admin")을 서버 레이아웃에서 export한다.
// [확인] npm --prefix frontend run build로 검증한다.
// [한계] 정적 메타데이터 정본 기준이다.

import type { Metadata } from "next";
import type { ReactNode } from "react";
import { buildRouteMetadata } from "@/lib/seo/site-config";

export const metadata: Metadata = buildRouteMetadata("/admin");

export default function AdminLayout({ children }: { children: ReactNode }) {
  return children;
}
