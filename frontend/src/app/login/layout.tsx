// ---
// title: frontend/src/app/login/layout.tsx
// description: '전용 로그인 라우트(/login) 메타데이터 레이아웃'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 비인증 로그인 화면을 전용 /login 경로로 분리해 검색 색인 오염을 막고 페이지 제목을 명확히 제공한다.
// [동작] Next.js Metadata API로 제목과 noindex 지시어를 부여하고 자식 페이지를 그대로 렌더링한다.
// [확인] npm --prefix frontend run build 및 e2e/login-split-and-cdn.spec.ts로 검증한다.
// [한계] 인증 콘솔 사이드바·헤더는 이 레이아웃에 포함하지 않는다.

import type { Metadata } from "next";
import type { ReactNode } from "react";

export const metadata: Metadata = {
  title: "로그인",
  description: "Settlebook 멀티테넌트 배달 정산 콘솔 로그인 화면",
  robots: {
    index: false,
    follow: true,
  },
};

export default function LoginLayout({ children }: { readonly children: ReactNode }) {
  return children;
}
