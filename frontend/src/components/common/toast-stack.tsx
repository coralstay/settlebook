// ---
// title: frontend/src/components/common/toast-stack.tsx
// description: '우측 하단 전역 상태 알림 토스트 스택(role=status, aria-live=polite) 프레젠테이션 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] ConsoleShell(371줄)에서 알림 스택 UI를 분리하고 토스트 종류별 스타일 매핑을 테이블화해 순환 복잡도를 낮춘다.
// [동작] success·error·info 토스트 항목을 ARIA 라이브 영역으로 렌더링하고 닫기 버튼 클릭 시 onDismiss를 호출한다.
// [확인] src/app/_components/console-shell.test.tsx 및 Playwright E2E로 검증한다.
// [한계] 자동 만료 타이머 관리는 useToastQueue가 담당한다.

"use client";

import { CheckCircle2, X, XCircle } from "lucide-react";
import { cn } from "@/lib/format";

export interface ToastItem {
  id: number;
  kind: "success" | "error" | "info";
  message: string;
}

const TOAST_CARD_STYLES: Record<ToastItem["kind"], string> = {
  success: "border-emerald-200 text-emerald-900",
  error: "border-rose-200 text-rose-900",
  info: "border-indigo-200 text-indigo-900",
};

const TOAST_ICON_STYLES: Record<ToastItem["kind"], string> = {
  success: "text-emerald-500",
  error: "text-rose-500",
  info: "text-indigo-500",
};

interface ToastStackProps {
  readonly toasts: readonly ToastItem[];
  readonly onDismiss: (toastId: number) => void;
}

export function ToastStack({ toasts, onDismiss }: ToastStackProps) {
  return (
    <div
      role="status"
      aria-live="polite"
      className="fixed bottom-5 right-5 z-50 flex flex-col gap-2 max-w-sm w-full pointer-events-none"
    >
      {toasts.map((toast) => (
        <div
          key={toast.id}
          className={cn(
            "pointer-events-auto flex items-start gap-2.5 rounded-xl border px-4 py-3 shadow-lg text-xs font-medium bg-white",
            TOAST_CARD_STYLES[toast.kind]
          )}
        >
          {toast.kind === "error" ? (
            <XCircle className="h-4 w-4 text-rose-500 shrink-0 mt-0.5" />
          ) : (
            <CheckCircle2 className={cn("h-4 w-4 shrink-0 mt-0.5", TOAST_ICON_STYLES[toast.kind])} />
          )}
          <p className="flex-1 leading-relaxed">{toast.message}</p>
          <button
            type="button"
            aria-label="알림 닫기"
            onClick={() => onDismiss(toast.id)}
            className="text-slate-400 hover:text-slate-600 cursor-pointer"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
      ))}
    </div>
  );
}
