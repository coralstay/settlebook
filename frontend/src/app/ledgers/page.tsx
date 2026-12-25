// ---
// title: frontend/src/app/ledgers/page.tsx
// description: '점포별 일일 정산 집계와 복식부기 원장 키셋 탐색 라우트 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] Next.js App Router 페이지를 얇은 라우트 진입점으로 유지하고 원장 콘솔 UI는 ledgers 피처로 위임한다.
// [동작] @/features/ledgers 배럴에서 LedgersConsole을 가져와 렌더링한다.
// [확인] src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 계정과목별 검색 필터는 추후 확장 대상으로 남겨둔다.

"use client";

import { LedgersConsole } from "@/features/ledgers";

export default function LedgersPage() {
  return <LedgersConsole />;
}
