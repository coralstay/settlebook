// ---
// title: frontend/src/hooks/use-stable-access-token.test.ts
// description: 'useStableAccessToken 공용 훅의 Ref 정체성 유지 및 토큰 갱신 동기화 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 액세스 토큰 리프레시 이후에도 Ref 객체 정체성은 유지되면서 최신 토큰 문자열이 즉시 반영됨을 보장한다.
// [동작] renderHook으로 초기값·갱신값·null 초기화 시 tokenRef.current와 객체 참조 동일성을 단언한다.
// [확인] npm --prefix frontend run test -- src/hooks/use-stable-access-token.test.ts로 검증한다.
// [한계] 실제 JWT 만료 타이머와 리프레시 HTTP 호출은 auth-provider.test.tsx가 검증한다.

import { renderHook } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

describe("useStableAccessToken", () => {
  it("preserves ref identity across token refreshes and normalizes missing tokens to null", () => {
    const { result, rerender } = renderHook(
      ({ token }: { token: string | null | undefined }) => useStableAccessToken(token),
      { initialProps: { token: undefined as string | null | undefined } }
    );
    const initialRef = result.current;
    expect(initialRef.current).toBeNull();

    rerender({ token: "access-token-v1" });
    expect(result.current).toBe(initialRef);
    expect(result.current.current).toBe("access-token-v1");

    rerender({ token: "access-token-v2" });
    expect(result.current).toBe(initialRef);
    expect(result.current.current).toBe("access-token-v2");

    rerender({ token: null });
    expect(result.current).toBe(initialRef);
    expect(result.current.current).toBeNull();
  });
});
