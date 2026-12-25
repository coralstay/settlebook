// ---
// title: frontend/src/hooks/use-stable-access-token.ts
// description: '리프레시 토큰 갱신 시 불필요한 재요청 없이 최신 액세스 토큰을 참조하는 공용 React 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 콘솔 기능 훅마다 accessTokenRef·useEffect 동기화 보일러플레이트가 중복되지 않도록
//   공용 hooks 계층에서 단일 커스텀 훅으로 통합해 ESLint 훅 가드레일 적용 범위를 일치시킨다.
// [동작] session.accessToken 변경을 Ref에 동기화해 useCallback 의존성 폭증 없이 최신 토큰을 즉시 읽을 수 있게 한다.
// [확인] src/hooks/use-stable-access-token.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 토큰 자체의 만료 선제 갱신은 AuthProvider가 담당한다.

"use client";

import { useEffect, useRef } from "react";

export function useStableAccessToken(accessToken: string | null | undefined) {
  const tokenRef = useRef<string | null>(accessToken ?? null);
  useEffect(() => {
    tokenRef.current = accessToken ?? null;
  }, [accessToken]);
  return tokenRef;
}
