// ---
// title: frontend/src/app/admin/page.tsx
// description: '가맹점·사용자·비밀키 회전·보존 점검·보안 감사·브랜드 설정 6탭 관리자 라우트 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] Next.js App Router 페이지를 얇은 라우트 진입점으로 유지하고 관리자 콘솔 UI는 admin 피처로 위임한다.
// [동작] @/features/admin 배럴에서 AdminConsole을 가져와 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 신규 테넌트 자체 온보딩은 지원하지 않으며 로그인된 현재 테넌트 소속 자원만 관리한다.

"use client";

import { AdminConsole } from "@/features/admin";

export default function AdminPage() {
  return <AdminConsole />;
}
