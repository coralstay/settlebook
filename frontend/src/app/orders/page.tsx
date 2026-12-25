// ---
// title: frontend/src/app/orders/page.tsx
// description: '배달 주문 필터 검색·1:1 추적 및 부분 환불 라우트 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] Next.js App Router 페이지를 얇은 라우트 진입점으로 유지하고 주문 검색·부분 환불 UI는 orders 피처로 위임한다.
// [동작] @/features/orders 배럴에서 OrdersConsole을 가져와 렌더링한다.
// [확인] src/app/orders/page.test.tsx(Vitest), e2e/accounting-and-orders.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 단일 검색 결과는 백엔드 상한 100건 조회 기준으로 동작한다.

"use client";

import { OrdersConsole } from "@/features/orders";

export default function OrdersPage() {
  return <OrdersConsole />;
}
