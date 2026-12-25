// ---
// title: frontend/src/app/reconciliation/page.tsx
// description: '배달 플랫폼·복식부기 원장·회계 전표 3자 차액 대사 라우트 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] Next.js App Router 페이지를 얇은 라우트 진입점으로 유지하고 대사 콘솔 UI는 reconciliation 피처로 위임한다.
// [동작] @/features/reconciliation 배럴에서 ReconciliationConsole을 가져와 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx, e2e/operations.spec.ts, e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 다중 영업일 일괄 대사 예약과 불일치 건 자동 재전송 트리거는 별도 회계 전표 탭과 연계해 수동 수행한다.

"use client";

import { ReconciliationConsole } from "@/features/reconciliation";

export default function ReconciliationPage() {
  return <ReconciliationConsole />;
}
