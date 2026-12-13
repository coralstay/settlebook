// ---
// title: frontend/src/app/layout.tsx
// description: 'Settlebook Next.js App Router 루트 레이아웃 및 전역 폰트·인증 셸 구성'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 모든 Next.js 페이지에 한국어 메타데이터, Noto Sans KR·JetBrains Mono 서체,
//   전역 스타일 및 AuthProvider·ConsoleShell을 일관되게 주입한다.
// [동작] Server Component로서 HTML 문서 골격과 Google Fonts 변수를 로드하고,
//   AuthProvider 내부에 ConsoleShell로 하위 라우트를 감싼다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 배포 화면 렌더링으로 검증한다.
// [한계] 다크 모드 테마 전환 토글은 구현하지 않고 밝은 금융 대시보드 팔레트로 통일했다.

import type { Metadata } from "next";
import { JetBrains_Mono, Noto_Sans_KR } from "next/font/google";
import { ReactNode } from "react";
import { AuthProvider } from "@/components/auth-provider";
import { ConsoleShell } from "@/components/console-shell";
import "./globals.css";

const notoSansKr = Noto_Sans_KR({
  subsets: ["latin"],
  weight: ["400", "500", "600", "700"],
  variable: "--font-sans",
  display: "swap",
});

const jetbrainsMono = JetBrains_Mono({
  subsets: ["latin"],
  weight: ["400", "500", "600"],
  variable: "--font-mono",
  display: "swap",
});

export const metadata: Metadata = {
  title: "Settlebook — 배달 매출 통합 정산 · 회계 자동 전표화 콘솔",
  description:
    "외식 프랜차이즈·다점포 기업을 위한 멀티테넌트 배달 매출 정산, 불변 복식부기 원장, 3자 차액 대사 운영 콘솔",
};

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="ko" className={`${notoSansKr.variable} ${jetbrainsMono.variable}`}>
      <body className="font-sans antialiased">
        <AuthProvider>
          <ConsoleShell>{children}</ConsoleShell>
        </AuthProvider>
      </body>
    </html>
  );
}
