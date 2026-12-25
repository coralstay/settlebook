// ---
// title: frontend/src/hooks/use-async-resource.ts
// description: '판별 유니온 상태와 AbortController 자동 취소로 중복 fetch·경합 상태를 제거하는 선언형 비동기 조회 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 여러 화면과 모달에 분산된 useEffect + cancelled 플래그 + 수동 loadData 중복 코드를 단일 판별 유니온 훅으로
//   흡수하고, React 19 Compiler 규칙(effect 본문 내 동기 setState 금지)을 만족해 연쇄 리렌더와 경합 상태를 차단한다.
// [동작] enabled와 queryKey·reloadTick으로 계산된 activeRequestKey가 settled.requestKey와 다르면 렌더 단계에서
//   즉시 loading 상태를 파생하고, effect에서는 비동기 콜백(.then/.catch)에서만 setSettled를 호출하며 이전 요청을 Abort한다.
// [확인] src/hooks/use-async-resource.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 다중 컴포넌트 간 전역 캐시 공유나 백그라운드 폴링은 의도적으로 제외하고 컴포넌트 수명 주기 범위에 집중한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { toErrorMessage } from "@/lib/errors";

export { toErrorMessage };

export type AsyncResourceState<T> =
  | { readonly status: "idle"; readonly data: null; readonly errorMessage: null }
  | { readonly status: "loading"; readonly data: T | null; readonly errorMessage: null }
  | { readonly status: "ready"; readonly data: T; readonly errorMessage: null }
  | { readonly status: "error"; readonly data: T | null; readonly errorMessage: string };

export interface UseAsyncResourceOptions<T> {
  readonly enabled: boolean;
  readonly queryKey: string;
  readonly load: (signal: AbortSignal) => Promise<T>;
  readonly fallbackError: string;
  readonly onError?: (message: string) => void;
}

export interface AsyncResourceHandle<T> {
  readonly state: AsyncResourceState<T>;
  readonly data: T | null;
  readonly isLoading: boolean;
  readonly errorMessage: string | null;
  readonly reload: () => void;
  readonly mutate: (updater: (current: T | null) => T | null) => void;
}

interface SettledSnapshot<T> {
  readonly queryKey: string | null;
  readonly requestKey: string | null;
  readonly status: "idle" | "ready" | "error";
  readonly data: T | null;
  readonly errorMessage: string | null;
}

const INITIAL_SETTLED: SettledSnapshot<never> = {
  queryKey: null,
  requestKey: null,
  status: "idle",
  data: null,
  errorMessage: null,
};

const IDLE_STATE: AsyncResourceState<never> = {
  status: "idle",
  data: null,
  errorMessage: null,
};

function deriveSettledResourceState<T>(
  settled: SettledSnapshot<T>,
  sameQueryData: T | null
): AsyncResourceState<T> {
  if (settled.status === "ready" && settled.data !== null) {
    return { status: "ready", data: settled.data, errorMessage: null };
  }
  if (settled.status === "error" && settled.errorMessage !== null) {
    return { status: "error", data: sameQueryData, errorMessage: settled.errorMessage };
  }
  return IDLE_STATE;
}

function deriveAsyncResourceState<T>(
  activeRequestKey: string | null,
  queryKey: string,
  settled: SettledSnapshot<T>
): AsyncResourceState<T> {
  if (activeRequestKey === null) {
    return IDLE_STATE;
  }
  const sameQueryData = settled.queryKey === queryKey ? settled.data : null;
  if (settled.requestKey !== activeRequestKey) {
    return { status: "loading", data: sameQueryData, errorMessage: null };
  }
  return deriveSettledResourceState(settled, sameQueryData);
}

export function useAsyncResource<T>({
  enabled,
  queryKey,
  load,
  fallbackError,
  onError,
}: UseAsyncResourceOptions<T>): AsyncResourceHandle<T> {
  const [reloadTick, setReloadTick] = useState(0);
  const [enableEpoch, setEnableEpoch] = useState(0);
  const [prevEnabled, setPrevEnabled] = useState(enabled);
  const [settled, setSettled] = useState<SettledSnapshot<T>>(INITIAL_SETTLED);

  if (enabled !== prevEnabled) {
    setPrevEnabled(enabled);
    if (enabled) {
      setEnableEpoch((epoch) => epoch + 1);
    }
  }

  const activeRequestKey = enabled ? `${queryKey}#${enableEpoch}#${reloadTick}` : null;

  const loadRef = useRef(load);
  const fallbackRef = useRef(fallbackError);
  const onErrorRef = useRef(onError);
  const activeControllerRef = useRef<AbortController | null>(null);
  const generationRef = useRef(0);

  useEffect(() => {
    loadRef.current = load;
    fallbackRef.current = fallbackError;
    onErrorRef.current = onError;
  });

  useEffect(() => {
    if (activeRequestKey === null) {
      activeControllerRef.current?.abort();
      activeControllerRef.current = null;
      return;
    }

    const controller = new AbortController();
    activeControllerRef.current = controller;
    const myGeneration = ++generationRef.current;
    let active = true;

    let pending: Promise<T>;
    try {
      pending = Promise.resolve(loadRef.current(controller.signal));
    } catch (syncError: unknown) {
      pending = Promise.reject(syncError instanceof Error ? syncError : new Error(String(syncError)));
    }

    void pending
      .then((result) => {
        if (!active || controller.signal.aborted || myGeneration !== generationRef.current) return;
        setSettled({
          queryKey,
          requestKey: activeRequestKey,
          status: "ready",
          data: result,
          errorMessage: null,
        });
      })
      .catch((error: unknown) => {
        if (!active || controller.signal.aborted || myGeneration !== generationRef.current) return;
        const message = toErrorMessage(error, fallbackRef.current);
        setSettled((previousState) => ({
          queryKey,
          requestKey: activeRequestKey,
          status: "error",
          data: previousState.queryKey === queryKey ? previousState.data : null,
          errorMessage: message,
        }));
        onErrorRef.current?.(message);
      });

    return () => {
      active = false;
      controller.abort();
      if (activeControllerRef.current === controller) {
        activeControllerRef.current = null;
      }
    };
  }, [activeRequestKey, queryKey]);

  const reload = useCallback(() => {
    setReloadTick((tick) => tick + 1);
  }, []);

  const mutate = useCallback(
    (updater: (current: T | null) => T | null) => {
      generationRef.current += 1;
      activeControllerRef.current?.abort();
      activeControllerRef.current = null;
      setSettled((previousState) => {
        const currentForKey = previousState.queryKey === queryKey ? previousState.data : null;
        const next = updater(currentForKey);
        if (next === null) {
          return {
            queryKey,
            requestKey: activeRequestKey,
            status: "idle",
            data: null,
            errorMessage: null,
          };
        }
        return {
          queryKey,
          requestKey: activeRequestKey,
          status: "ready",
          data: next,
          errorMessage: null,
        };
      });
    },
    [activeRequestKey, queryKey]
  );

  const state = deriveAsyncResourceState(activeRequestKey, queryKey, settled);

  return {
    state,
    data: state.data,
    isLoading: state.status === "loading",
    errorMessage: state.errorMessage,
    reload,
    mutate,
  };
}
