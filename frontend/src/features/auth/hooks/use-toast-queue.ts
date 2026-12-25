// ---
// title: frontend/src/features/auth/hooks/use-toast-queue.ts
// description: '전역 알림 토스트 큐(최대 4건)와 자동 만료 타이머 회수를 관리하는 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] AuthProvider에서 토스트 타이머 맵과 만료 회수 로직을 분리해 인증 상태 기계와 알림 상태 기계를 독립시킨다.
// [동작] notify 호출 시 단조 증가 ID로 최대 4건의 토스트를 유지하고 4.5초 후 자동 제거하며 언마운트 시 모든 타이머를 정리한다.
// [확인] src/features/auth/components/auth-provider.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 인메모리 탭 단위 알림 큐이며 페이지 새로고침 시 초기화된다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import type { ToastItem } from "@/components/common/toast-stack";

export type { ToastItem };

const TOAST_AUTO_DISMISS_MS = 4_500;

export function useToastQueue() {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastSequenceRef = useRef(0);
  const toastTimersRef = useRef<Map<number, ReturnType<typeof setTimeout>>>(new Map());

  const dismissToast = useCallback((toastId: number) => {
    const existingTimer = toastTimersRef.current.get(toastId);
    if (existingTimer !== undefined) {
      clearTimeout(existingTimer);
      toastTimersRef.current.delete(toastId);
    }
    setToasts((previous) => previous.filter((item) => item.id !== toastId));
  }, []);

  const notify = useCallback((kind: ToastItem["kind"], message: string) => {
    toastSequenceRef.current += 1;
    const toastId = toastSequenceRef.current;
    setToasts((previous) => [...previous.slice(-3), { id: toastId, kind, message }]);
    const timer = setTimeout(() => {
      toastTimersRef.current.delete(toastId);
      setToasts((previous) => previous.filter((item) => item.id !== toastId));
    }, TOAST_AUTO_DISMISS_MS);
    toastTimersRef.current.set(toastId, timer);
  }, []);

  useEffect(() => {
    const timers = toastTimersRef.current;
    return () => {
      timers.forEach((timerId) => clearTimeout(timerId));
      timers.clear();
    };
  }, []);

  return { toasts, notify, dismissToast };
}
