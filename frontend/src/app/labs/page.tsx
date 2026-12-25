// ---
// title: frontend/src/app/labs/page.tsx
// description: '정산 서비스 기능·엔지니어링 실험실 1:1 매트릭스 라우트 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] Next.js App Router 페이지를 얇은 라우트 진입점으로 유지하고 실험실 허브 UI는 labs 피처로 위임한다.
// [동작] @/features/labs 배럴에서 LabsHubConsole을 가져와 렌더링한다.
// [확인] src/app/labs/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 실험 실행 자체는 각 전용 실험실 라우트에서 수행한다.

"use client";

import { LabsHubConsole } from "@/features/labs";

export default function LabsHubPage() {
  return <LabsHubConsole />;
}
