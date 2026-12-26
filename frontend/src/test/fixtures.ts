// ---
// title: frontend/src/test/fixtures.ts
// description: '화면 회귀 테스트용 API 응답 픽스처 생성기·useAuth 모의 값·표 읽기 도우미'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-27'
// ---
// [왜] 화면별 회귀 테스트가 같은 API 응답 모양과 인증 컨텍스트를 반복 작성하면 타입 변경 시 테스트마다 어긋나므로,
//   api/types.ts 타입에 묶인 생성기 한 곳에서 만든다.
// [동작] builders.ts의 make*() 생성기를 다시 내보내고, authValue()가 useAuth 반환값을,
//   headerTexts()·bodyRows()가 표의 머리글·본문 행 텍스트를 화면 순서대로 돌려준다.
// [확인] 이 파일을 쓰는 *.test.tsx 전체가 npx vitest run에서 통과하는 것으로 확인한다.
// [한계] 서버 응답의 실제 정렬은 백엔드 저장소 테스트가 보장하며, 여기서는 그 순서를 받은 화면 동작만 다룬다.

import { vi } from "vitest";
import type { AuthToastContextValue, useAuth } from "@/features/auth";
import { makeSession, TENANT_ID } from "./builders";

export * from "./builders";

type AuthValue = ReturnType<typeof useAuth>;

export function authValue(overrides: Partial<AuthValue> = {}): AuthValue {
  return {
    session: makeSession(),
    capabilities: null,
    activeTenantId: TENANT_ID,
    setActiveTenantId: vi.fn(),
    hydrating: false,
    canWrite: true,
    hasFeature: () => true,
    experimentVariant: (_experiment, fallback = "control") => fallback,
    login: vi.fn(() => Promise.resolve()),
    refreshCapabilities: vi.fn(() => Promise.resolve()),
    updateSession: vi.fn(),
    clearLocalSession: vi.fn(),
    logout: vi.fn(() => Promise.resolve()),
    notify: vi.fn(),
    ...overrides,
  };
}

export function authToastsValue(overrides: Partial<AuthToastContextValue> = {}): AuthToastContextValue {
  return {
    toasts: [],
    dismissToast: vi.fn(),
    ...overrides,
  };
}

export function headerTexts(table: HTMLElement): string[] {
  return [...table.querySelectorAll("thead th")].map((th) => th.textContent.trim());
}

export function bodyRows(table: HTMLElement): HTMLTableRowElement[] {
  return [...table.querySelectorAll<HTMLTableRowElement>("tbody > tr")];
}

export function firstCellTexts(table: HTMLElement): string[] {
  return bodyRows(table).map((row) => row.cells[0]?.textContent.trim() ?? "");
}
