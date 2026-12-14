// ---
// title: frontend/src/test/setup.ts
// description: 'Vitest 공통 준비: 테스트 중 console.error·console.warn이 찍히면 해당 테스트를 실패시키고 DOM을 정리'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] React 키 중복(목록 순서 꼬임 원인), act 밖 상태 갱신, 잘못된 DOM 속성 경고는 테스트를 통과시킨 채 콘솔에만
//   남아 회귀를 놓치게 하므로, 경고 자체를 실패로 바꿔야 한다.
// [동작] 각 테스트 전에 console.error·warn을 가로채 메시지를 모으고, 테스트 후 DOM을 정리한 뒤 모인 메시지가 있으면
//   그 내용을 담아 예외를 던져 테스트를 실패시킨다.
// [확인] npx vitest run 전체 통과(경고 0건) 및 키 중복을 일부러 넣은 렌더링이 실패하는 것으로 확인했다.
// [한계] 테스트가 직접 console을 다시 spyOn하면 그 테스트에서는 이 감시가 덮인다.

import { cleanup } from "@testing-library/react";
import { format } from "node:util";
import { afterEach, beforeEach, vi } from "vitest";

let consoleProblems: string[] = [];

beforeEach(() => {
  consoleProblems = [];
  for (const level of ["error", "warn"] as const) {
    vi.spyOn(console, level).mockImplementation((...args: unknown[]) => {
      consoleProblems.push(`console.${level}: ${format(...args)}`);
    });
  }
});

afterEach(() => {
  cleanup();
  if (consoleProblems.length > 0) {
    const problems = consoleProblems.join("\n");
    consoleProblems = [];
    throw new Error(`테스트 중 콘솔 경고가 발생했습니다:\n${problems}`);
  }
});
