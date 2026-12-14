// ---
// title: frontend/src/app/error.tsx
// description: '운영 콘솔 예기치 않은 클라이언트 렌더링 오류를 격리·복구하는 Next.js App Router 전역 오류 경계'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 하위 화면에서 예기치 않은 런타임 렌더링 오류가 발생했을 때 빈 백지 화면 대신 안전한 안내와 즉시 재시도 복구 경로를 제공해야 한다.
// [동작] Next.js App Router 오류 경계로 error와 reset 콜백을 받아 내부 스택을 노출하지 않고 다시 시도·홈 이동 버튼을 렌더링한다.
// [확인] npm run build(Next.js 프로덕션 빌드 및 TypeScript 타입 검사)로 검증한다.
// [한계] 루트 layout.tsx 자체의 오류는 global-error.tsx가 필요하며 본 컴포넌트는 페이지·자식 트리 오류를 격리한다.

"use client";

import Link from "next/link";

export default function ConsoleErrorBoundary({
  error,
  reset,
}: {
  error: Error & { digest?: string };
  reset: () => void;
}) {
  return (
    <div className="flex min-h-screen items-center justify-center bg-slate-950 px-6 text-slate-100">
      <div className="w-full max-w-md rounded-2xl border border-slate-800 bg-slate-900/90 p-8 shadow-xl">
        <p className="text-xs font-semibold uppercase tracking-wider text-rose-400">Console Recovery</p>
        <h1 className="mt-2 text-xl font-bold">화면을 표시하는 중 일시적인 오류가 발생했습니다</h1>
        <p className="mt-3 text-sm text-slate-400">
          일시적인 통신 또는 렌더링 오류입니다. 잠시 후 다시 시도해 주세요.
          {error.digest ? ` (참조 코드: ${error.digest})` : ""}
        </p>
        <div className="mt-6 flex gap-3">
          <button
            type="button"
            onClick={reset}
            className="rounded-lg bg-emerald-500 px-4 py-2 text-sm font-semibold text-slate-950 hover:bg-emerald-400"
          >
            다시 시도
          </button>
          <Link
            href="/"
            className="rounded-lg border border-slate-700 px-4 py-2 text-sm font-medium text-slate-200 hover:bg-slate-800"
          >
            대시보드로 이동
          </Link>
        </div>
      </div>
    </div>
  );
}
