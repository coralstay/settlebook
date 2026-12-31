// ---
// title: frontend/src/hooks/use-async-action.ts
// description: '중복 제출 방지 뮤텍스와 일관된 오류 정규화를 제공하는 명령(Mutation) 실행 React 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-28'
// ---
// [왜] 모든 폼·버튼 핸들러에 반복되는 setSubmitting(true)/try/catch/finally 보일러플레이트와 연타 중복 요청 위험을
//   단일 명령 훅으로 캡슐화해 UI 컴포넌트를 선언적 표현에 집중시킨다.
// [동작] ref 기반 진행 중 잠금으로 동시 중복 호출을 차단하고, 성공 시 결과를 반환하며 실패 시 오류 메시지를 정규화해
//   상태와 onError 콜백에 전달한다.
// [확인] src/hooks/use-async-resource.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 자동 재시도나 오프라인 큐잉은 수행하지 않으며 금융 명령의 멱등성 제어는 백엔드 멱등 키에 위임한다.

"use client";

import { useCallback, useEffect, useLayoutEffect, useRef, useState } from "react";
import { toErrorMessage } from "./use-async-resource";

const useIsomorphicLayoutEffect = typeof window !== "undefined" ? useLayoutEffect : useEffect;

export interface UseAsyncActionOptions {
  readonly fallbackError: string;
  readonly onError?: (message: string) => void;
}

export interface AsyncActionHandle<TArgs extends readonly unknown[], TResult> {
  readonly run: (...args: TArgs) => Promise<TResult | undefined>;
  readonly isRunning: boolean;
  readonly errorMessage: string | null;
  readonly clearError: () => void;
}

export function useAsyncAction<TArgs extends readonly unknown[], TResult>(
  action: (...args: TArgs) => Promise<TResult>,
  { fallbackError, onError }: UseAsyncActionOptions
): AsyncActionHandle<TArgs, TResult> {
  const [isRunning, setIsRunning] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const inFlightRef = useRef(false);
  const actionRef = useRef(action);
  const fallbackRef = useRef(fallbackError);
  const onErrorRef = useRef(onError);

  useIsomorphicLayoutEffect(() => {
    actionRef.current = action;
    fallbackRef.current = fallbackError;
    onErrorRef.current = onError;
  });

  const run = useCallback(async (...args: TArgs): Promise<TResult | undefined> => {
    if (inFlightRef.current) {
      return undefined;
    }
    inFlightRef.current = true;
    setIsRunning(true);
    setErrorMessage(null);
    try {
      return await actionRef.current(...args);
    } catch (error: unknown) {
      const message = toErrorMessage(error, fallbackRef.current);
      setErrorMessage(message);
      onErrorRef.current?.(message);
      return undefined;
    } finally {
      inFlightRef.current = false;
      setIsRunning(false);
    }
  }, []);

  const clearError = useCallback(() => {
    setErrorMessage(null);
  }, []);

  return {
    run,
    isRunning,
    errorMessage,
    clearError,
  };
}
