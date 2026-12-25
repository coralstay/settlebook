// ---
// title: frontend/src/app/page.tsx
// description: '핵심 정산 KPI·차트·대사 현황 통합 대시보드 라우트 진입점 (동적 코드 분할)'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 루트 페이지를 얇은 진입점으로 유지하고 Recharts 차트가 포함된 OverviewConsole을 next/dynamic으로 분리해
//   미인증 초기 로드 시 인증 후 대시보드·차트 청크가 내려가지 않도록 격리한다(3안).
// [동작] @/features/overview 배럴에서 OverviewConsole을 동적 임포트해 인증 완료 후 렌더링한다.
// [확인] src/app/page.test.tsx, src/features/overview/model/overview-aggregates.test.ts 및 e2e/dashboard.spec.ts로 검증한다.
// [한계] 차트 집계 기간은 당월 1일부터 오늘(Asia/Seoul 기준)로 고정되며 수동 새로고침을 사용한다.

"use client";

import dynamic from "next/dynamic";

const OverviewConsole = dynamic(() =>
  import("@/features/overview").then((overviewModule) => overviewModule.OverviewConsole)
);

export default function OverviewPage() {
  return <OverviewConsole />;
}
