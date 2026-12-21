// ---
// title: frontend/src/app/layout.tsx
// description: 'Settlebook Next.js App Router 루트 레이아웃 및 전역 폰트·다크 모드·인증 셸 구성'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] 모든 Next.js 페이지에 한국어 메타데이터, Noto Sans KR·JetBrains Mono 서체,
//   다크 모드 초기 깜빡임 방지 스크립트(요청별 CSP Nonce 부착), 전역 스타일 및 ThemeProvider·AuthProvider·ConsoleShell을 일관되게 주입한다.
// [동작] 비동기 Server Component로서 proxy.ts가 주입한 x-nonce 요청 헤더를 읽어 초기 테마 동기화 스크립트에
//   nonce 속성을 부착하고 HTML 문서 골격과 Google Fonts 변수를 렌더링한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 Playwright 다크 모드·OWASP Nonce CSP 테스트로 검증한다.
// [한계] x-nonce를 읽기 위해 페이지 응답은 요청 단위 동적 렌더링으로 전환되며, Recharts 호환을 위해 style-src 'unsafe-inline'은 유지한다.

import type { Metadata } from "next";
import { JetBrains_Mono, Noto_Sans_KR } from "next/font/google";
import { headers } from "next/headers";
import { ReactNode } from "react";
import { AuthProvider } from "@/components/auth-provider";
import { ConsoleShell } from "@/components/console-shell";
import { ThemeProvider } from "@/components/theme-provider";
import "./globals.css";

const notoSansKr = Noto_Sans_KR({
  subsets: ["latin"],
  weight: ["400", "500", "600", "700"],
  variable: "--font-sans",
  display: "swap",
});

const jetbrainsMono = JetBrains_Mono({
  subsets: ["latin"],
  weight: ["400", "500", "600", "700"],
  variable: "--font-mono",
  display: "swap",
});

const THEME_INIT_SCRIPT = `(function(){try{var t=localStorage.getItem("settlebook-theme");if(t==="dark"||(!t&&window.matchMedia("(prefers-color-scheme: dark)").matches)){document.documentElement.classList.add("dark");document.documentElement.style.colorScheme="dark";}}catch(e){}})();`;

export const metadata: Metadata = {
  title: "Settlebook — 배달 매출 통합 정산 · 회계 자동 전표화 콘솔",
  description:
    "외식 프랜차이즈·다점포 기업을 위한 멀티테넌트 배달 매출 정산, 불변 복식부기 원장, 3자 차액 대사 운영 콘솔",
};

export default async function RootLayout({ children }: { children: ReactNode }) {
  const headerStore = await headers();
  const nonce = headerStore.get("x-nonce") ?? undefined;
  return (
    <html lang="ko" suppressHydrationWarning className={`${notoSansKr.variable} ${jetbrainsMono.variable}`}>
      <head>
        <script nonce={nonce} dangerouslySetInnerHTML={{ __html: THEME_INIT_SCRIPT }} />
      </head>
      <body className="font-sans antialiased">
        <ThemeProvider>
          <AuthProvider>
            <ConsoleShell>{children}</ConsoleShell>
          </AuthProvider>
        </ThemeProvider>
      </body>
    </html>
  );
}
