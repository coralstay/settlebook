// ---
// title: frontend/src/features/auth/model/auth-policy.test.ts
// description: 'auth 순수 도메인 정책(canRoleWrite·resolveLoginSubmitLabel·buildMfaLoginPayload) 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] auth/model 계층의 쓰기 권한 판정·로그인 버튼 라벨·MFA 페이로드 트리밍 규칙을 UI 없이 즉시 검증한다.
// [동작] 역할별 canRoleWrite 결과, 제출 상태별 버튼 라벨, TOTP/복구 코드 공백 제거 결과를 단언한다.
// [확인] npm --prefix frontend run test -- src/features/auth/model/auth-policy.test.ts
// [한계] 실제 로그인 네트워크 흐름은 login-screen.test.tsx 및 auth-provider.test.tsx가 검증한다.

import { describe, expect, it } from "vitest";
import {
  buildMfaLoginPayload,
  canRoleWrite,
  DEMO_ACCOUNT_PRESETS,
  resolveLoginSubmitLabel,
} from "@/features/auth/model/auth-policy";

describe("auth-policy", () => {
  it("grants write capability strictly to TENANT_ADMIN and SUPER_ADMIN roles", () => {
    expect(canRoleWrite("TENANT_ADMIN")).toBe(true);
    expect(canRoleWrite("SUPER_ADMIN")).toBe(true);
    expect(canRoleWrite("FINANCE_VIEWER")).toBe(false);
    expect(canRoleWrite(null)).toBe(false);
    expect(canRoleWrite(undefined)).toBe(false);
  });

  it("resolves login submit labels and trims MFA payloads", () => {
    expect(resolveLoginSubmitLabel(true, false)).toBe("인증 중...");
    expect(resolveLoginSubmitLabel(false, false)).toBe("콘솔 입장");
    expect(resolveLoginSubmitLabel(false, true)).toBe("2차 인증 확인 후 입장");
    expect(buildMfaLoginPayload("totp", " 123456 ", "ABCD")).toEqual({ totpCode: "123456" });
    expect(buildMfaLoginPayload("backup", "123456", " ABCD-EFGH ")).toEqual({ backupCode: "ABCD-EFGH" });
    expect(DEMO_ACCOUNT_PRESETS).toHaveLength(2);
  });
});
