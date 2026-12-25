// ---
// title: frontend/src/app/login/page.tsx
// description: '인증 후 콘솔 번들과 완전히 분리된 경량 전용 로그인 라우트(/login) 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 미인증 사용자가 로그인 화면을 열 때 대시보드·Recharts·운영 콘솔 크롬·실험실 JavaScript 청크를
//   내려받지 않도록 /login 라우트를 독립 엔트리포인트로 분리한다(3안).
// [동작] 세션이 이미 유효하거나 로그인에 성공하면 ?next= 경로를 오픈 리다이렉트 검증 후 router.replace로 이동한다.
// [확인] src/app/login/page.test.tsx 및 e2e/login-split-and-cdn.spec.ts로 검증한다.
// [한계] 로그인 자체의 폼 검증과 TOTP 2차 인증 UI는 @/features/auth의 LoginScreen이 담당한다.

"use client";

import { Suspense, useEffect } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { LoginScreen, useAuth } from "@/features/auth";
import { resolveSafePostLoginPath } from "@/lib/cdn-assets";

function LoginRouteContent() {
  const { session, hydrating } = useAuth();
  const router = useRouter();
  const searchParams = useSearchParams();
  const safeNextPath = resolveSafePostLoginPath(searchParams.get("next"));

  useEffect(() => {
    if (!hydrating && session) {
      router.replace(safeNextPath);
    }
  }, [hydrating, router, safeNextPath, session]);

  return <LoginScreen />;
}

export default function LoginPage() {
  return (
    <Suspense fallback={<LoginScreen />}>
      <LoginRouteContent />
    </Suspense>
  );
}
