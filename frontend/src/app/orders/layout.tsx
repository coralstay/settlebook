// ---
// title: frontend/src/app/orders/layout.tsx
// description: '주문 검색·부분 환불(/orders) 라우트 전용 SEO 메타데이터 래퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 주문 검색 및 부분 환불 페이지에 고유한 SEO 메타데이터를 제공한다.
// [동작] buildRouteMetadata("/orders")를 서버 레이아웃에서 export한다.
// [확인] npm --prefix frontend run build로 검증한다.
// [한계] 정적 메타데이터 정본 기준이다.

import type { Metadata } from "next";
import type { ReactNode } from "react";
import { buildRouteMetadata } from "@/lib/seo/site-config";

export const metadata: Metadata = buildRouteMetadata("/orders");

export default function OrdersLayout({ children }: { children: ReactNode }) {
  return children;
}
