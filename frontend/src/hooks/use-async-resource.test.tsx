// ---
// title: frontend/src/hooks/use-async-resource.test.tsx
// description: '선언형 비동기 조회(useAsyncResource)와 중복 제출 방지 명령(useAsyncAction) 훅 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-28'
// ---
// [왜] 컴포넌트 리팩터링의 토대가 되는 비동기 조회·명령 훅이 Abort 취소, stale 응답 폐기, reload, mutate,
//   동시 중복 제출 차단을 정확히 보장하는지 독립 단위 테스트로 고정해야 한다.
// [동작] enabled 토글·queryKey 변경 시 이전 AbortSignal 중단 검증, 실패 시 fallback/Error 메시지 정규화,
//   useAsyncAction 연타 시 단일 실행만 통과하는 뮤텍스를 Vitest + Testing Library로 검증한다.
// [확인] npm --prefix frontend run test -- src/hooks/use-async-resource.test.tsx로 검증한다.
// [한계] 실제 HTTP 네트워크 지연 대신 제어된 Promise로 타이밍 경합을 결정적으로 재현한다.

import { act, renderHook, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { useAsyncAction } from "./use-async-action";
import { toErrorMessage, useAsyncResource } from "./use-async-resource";

describe("useAsyncResource", () => {
  it("stays idle when disabled and loads when enabled", async () => {
    const loader = vi.fn(() => Promise.resolve({ count: 42 }));
    const { result, rerender } = renderHook(
      ({ enabled, key }: { enabled: boolean; key: string }) =>
        useAsyncResource({
          enabled,
          queryKey: key,
          load: loader,
          fallbackError: "조회 실패",
        }),
      { initialProps: { enabled: false, key: "k1" } }
    );

    expect(result.current.state.status).toBe("idle");
    expect(loader).not.toHaveBeenCalled();

    rerender({ enabled: true, key: "k1" });
    expect(result.current.isLoading).toBe(true);

    await waitFor(() => {
      expect(result.current.state.status).toBe("ready");
    });
    expect(result.current.data).toEqual({ count: 42 });
  });

  it("aborts stale requests when queryKey changes and ignores late settlements", async () => {
    const signals: AbortSignal[] = [];
    let resolveFirst!: (val: string) => void;
    let resolveSecond!: (val: string) => void;

    const loader = vi.fn((signal: AbortSignal) => {
      signals.push(signal);
      return new Promise<string>((resolve) => {
        if (signals.length === 1) {
          resolveFirst = resolve;
        } else {
          resolveSecond = resolve;
        }
      });
    });

    const { result, rerender } = renderHook(
      ({ key }: { key: string }) =>
        useAsyncResource({
          enabled: true,
          queryKey: key,
          load: loader,
          fallbackError: "조회 실패",
        }),
      { initialProps: { key: "first" } }
    );

    rerender({ key: "second" });
    expect(signals[0]?.aborted).toBe(true);
    expect(signals[1]?.aborted).toBe(false);

    // Late resolution of aborted first request must be ignored
    await act(async () => {
      resolveFirst("stale-value");
      await Promise.resolve();
    });
    expect(result.current.data).toBeNull();

    await act(async () => {
      resolveSecond("fresh-value");
      await Promise.resolve();
    });
    await waitFor(() => {
      expect(result.current.data).toBe("fresh-value");
    });
  });

  it("normalizes errors, supports reload and optimistic mutate", async () => {
    const onError = vi.fn();
    let shouldFail = true;
    const loader = vi.fn(() =>
      shouldFail ? Promise.reject(new Error("서버 오류 500")) : Promise.resolve(["a", "b"])
    );

    const { result } = renderHook(() =>
      useAsyncResource({
        enabled: true,
        queryKey: "list",
        load: loader,
        fallbackError: "기본 오류",
        onError,
      })
    );

    await waitFor(() => {
      expect(result.current.state.status).toBe("error");
    });
    expect(result.current.errorMessage).toBe("서버 오류 500");
    expect(onError).toHaveBeenCalledWith("서버 오류 500");

    shouldFail = false;
    act(() => {
      result.current.reload();
    });
    await waitFor(() => {
      expect(result.current.data).toEqual(["a", "b"]);
    });

    act(() => {
      result.current.mutate((prev) => (prev ? [...prev, "c"] : ["c"]));
    });
    expect(result.current.data).toEqual(["a", "b", "c"]);
    expect(toErrorMessage("non-error", "fallback")).toBe("fallback");
  });

  it("clears previous queryKey data on key switch and aborts in-flight fetch on mutate", async () => {
    let resolveSlow!: (v: string) => void;
    const loader = vi.fn(() => {
      if (loader.mock.calls.length === 1) {
        return Promise.resolve("tenant-A-data");
      }
      return new Promise<string>((resolve) => {
        resolveSlow = resolve;
      });
    });

    const { result, rerender } = renderHook(
      ({ key }: { key: string }) =>
        useAsyncResource({
          enabled: true,
          queryKey: key,
          load: loader,
          fallbackError: "조회 실패",
        }),
      { initialProps: { key: "tenant-A" } }
    );

    await waitFor(() => {
      expect(result.current.data).toBe("tenant-A-data");
    });

    // Switching queryKey must NOT leak tenant-A data into tenant-B loading state
    rerender({ key: "tenant-B" });
    expect(result.current.isLoading).toBe(true);
    expect(result.current.data).toBeNull();

    // Mutate while tenant-B fetch is in flight must not be overwritten when slow fetch resolves
    act(() => {
      result.current.mutate(() => "mutated-B");
    });
    expect(result.current.data).toBe("mutated-B");

    await act(async () => {
      resolveSlow("stale-B-response");
      await Promise.resolve();
    });
    expect(result.current.data).toBe("mutated-B");
  });
});

describe("useAsyncAction", () => {
  it("prevents concurrent double-submit via ref mutex and normalizes failures", async () => {
    let release!: (val: string) => void;
    const action = vi.fn(
      () =>
        new Promise<string>((resolve) => {
          release = resolve;
        })
    );
    const onError = vi.fn();

    const { result } = renderHook(() =>
      useAsyncAction(action, { fallbackError: "실패", onError })
    );

    let firstPromise!: Promise<string | undefined>;
    let secondPromise!: Promise<string | undefined>;
    act(() => {
      firstPromise = result.current.run();
      secondPromise = result.current.run();
    });

    expect(action).toHaveBeenCalledTimes(1);
    expect(result.current.isRunning).toBe(true);
    expect(await secondPromise).toBeUndefined();

    await act(async () => {
      release("ok");
      expect(await firstPromise).toBe("ok");
    });
    expect(result.current.isRunning).toBe(false);

    const failing = renderHook(() =>
      useAsyncAction(
        () => Promise.reject<string>(new Error("거부됨")),
        { fallbackError: "기본 실패", onError }
      )
    );
    await act(async () => {
      const outcome = await failing.result.current.run();
      expect(outcome).toBeUndefined();
    });
    expect(failing.result.current.errorMessage).toBe("거부됨");
    expect(onError).toHaveBeenCalledWith("거부됨");

    act(() => {
      failing.result.current.clearError();
    });
    expect(failing.result.current.errorMessage).toBeNull();
  });

  it("synchronously reflects updated closure state via layout effect immediately after rerender", async () => {
    const { result, rerender } = renderHook(
      ({ capturedValue }: { capturedValue: string }) =>
        useAsyncAction(() => Promise.resolve(capturedValue), { fallbackError: "실패" }),
      { initialProps: { capturedValue: "initial" } },
    );

    rerender({ capturedValue: "updated-before-passive-effect" });

    let outcome: string | undefined;
    await act(async () => {
      outcome = await result.current.run();
    });
    expect(outcome).toBe("updated-before-passive-effect");
  });
});
