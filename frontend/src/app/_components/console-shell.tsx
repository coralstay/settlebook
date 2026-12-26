// ---
// title: frontend/src/app/_components/console-shell.tsx
// description: '경량 인증 게이트·전용 /login 및 공개 포털 우회·인증 후 동적 코드 분할 콘솔 크롬 로더 앱 셸'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-27'
// ---
// [왜] 미인증 방문자가 로그인 화면(/login 또는 미인증 접근)을 열 때 인증 콘솔 크롬(사이드바·헤더·UX 텔레메트리·
//   보안 모달) JavaScript 청크를 내려받지 않도록 경량 셸과 인증 전용 크롬을 동적 코드 분할로 격리한다(3안).
// [동작] /login·/tenants/* 경로는 인증 크롬 없이 children과 ToastStack만 렌더링하고,
//   hydrating 중 스켈레톤·미인증 시 LoginScreen을 표시하며, 인증 완료 시에만 AuthenticatedConsoleChrome을
//   next/dynamic으로 지연 로드한다.
// [확인] src/app/_components/console-shell.test.tsx, e2e/auth-and-navigation.spec.ts, e2e/login-split-and-cdn.spec.ts로 검증한다.
// [한계] 공개 유입 경로(/tenants/*)와 전용 로그인 경로(/login)는 인증 콘솔 크롬을 마운트하지 않는다.

"use client";

import dynamic from "next/dynamic";
import { usePathname } from "next/navigation";
import { type ReactNode, useEffect } from "react";
import { BookCheck } from "lucide-react";
import { ToastStack } from "@/components/common/toast-stack";
import { useAuth, useAuthToasts } from "@/features/auth";

function HydratingSessionSplash() {
  return (
    <div className="min-h-screen flex items-center justify-center bg-slate-50">
      <div className="flex flex-col items-center gap-3">
        <div className="h-10 w-10 rounded-xl bg-indigo-600/10 flex items-center justify-center animate-pulse">
          <BookCheck className="h-5 w-5 text-indigo-600" />
        </div>
        <p className="text-xs font-medium text-slate-500">세션을 확인하는 중...</p>
      </div>
    </div>
  );
}

const loadAuthenticatedConsoleChrome = () =>
  import("@/app/_components/authenticated-console-chrome").then(
    (chromeModule) => chromeModule.AuthenticatedConsoleChrome
  );

const AuthenticatedConsoleChrome = dynamic(loadAuthenticatedConsoleChrome, {
  loading: () => <HydratingSessionSplash />,
});

const DynamicLoginScreen = dynamic(
  () => import("@/features/auth").then((authModule) => authModule.LoginScreen),
  { loading: () => <HydratingSessionSplash /> }
);

function AuthToastOverlay() {
  const { toasts, dismissToast } = useAuthToasts();
  return <ToastStack toasts={toasts} onDismiss={dismissToast} />;
}

function isStandaloneUnauthenticatedRoute(pathname: string): boolean {
  return pathname === "/login" || pathname.startsWith("/tenants/");
}

export function ConsoleShell({ children }: { readonly children: ReactNode }) {
  const {
    session,
    capabilities,
    activeTenantId,
    hasFeature,
    experimentVariant,
    hydrating,
    logout,
  } = useAuth();
  const pathname = usePathname();
  const isStandaloneRoute = isStandaloneUnauthenticatedRoute(pathname);

  useEffect(() => {
    // Download the authenticated console chrome chunk concurrently with session hydration on protected routes only.
    if (!isStandaloneRoute && hydrating) {
      void loadAuthenticatedConsoleChrome();
    }
  }, [isStandaloneRoute, hydrating]);

  if (isStandaloneRoute) {
    return (
      <>
        {children}
        <AuthToastOverlay />
      </>
    );
  }
  if (hydrating) {
    return <HydratingSessionSplash />;
  }
  if (!session) {
    return (
      <>
        <DynamicLoginScreen />
        <AuthToastOverlay />
      </>
    );
  }

  return (
    <>
      <AuthenticatedConsoleChrome
        key={session.userId}
        pathname={pathname}
        session={session}
        activeTenantId={activeTenantId}
        capabilities={capabilities}
        hasFeature={hasFeature}
        experimentVariant={experimentVariant}
        logout={logout}
      >
        {children}
      </AuthenticatedConsoleChrome>
      <AuthToastOverlay />
    </>
  );
}
