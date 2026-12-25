// ---
// title: frontend/src/features/auth/model/auth-policy.ts
// description: '역할 기반 쓰기 권한 판정·로그인 제출 라벨·2차 인증 페이로드·데모 프리셋 계정을 정의하는 auth 순수 모델'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 파일 수가 적은 auth 기능에도 components/hooks/model 세그먼트를 균일 적용해
//   역할 권한 판정과 로그인 폼 도메인 규칙을 리액트 컴포넌트 밖 순수 TypeScript로 격리한다.
// [동작] 쓰기 역할 판정(canRoleWrite), 데모 계정 프리셋, 제출 버튼 문구(resolveLoginSubmitLabel),
//   TOTP/복구 코드 페이로드 빌더(buildMfaLoginPayload)를 제공한다.
// [확인] src/features/auth/model/auth-policy.test.ts 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 실제 권한 강제는 백엔드 @PreAuthorize 및 PostgreSQL RLS가 단일 정본으로 수행한다.

export interface DemoAccountPreset {
  readonly email: string;
  readonly title: string;
  readonly subtitle: string;
  readonly hoverClass: string;
}

export const DEFAULT_DEMO_EMAIL = "admin@settlebook.dev";
export const DEFAULT_DEMO_PASSWORD = "Settlebook!2026";

export const DEMO_ACCOUNT_PRESETS: readonly DemoAccountPreset[] = [
  {
    email: "admin@settlebook.dev",
    title: "본사 관리자",
    subtitle: "TENANT_ADMIN · 쓰기",
    hoverClass: "hover:bg-indigo-50 hover:border-indigo-200",
  },
  {
    email: "viewer@settlebook.dev",
    title: "재무 감사자",
    subtitle: "FINANCE_VIEWER · 읽기",
    hoverClass: "hover:bg-slate-100",
  },
];

const WRITABLE_ROLES: ReadonlySet<string> = new Set(["TENANT_ADMIN", "SUPER_ADMIN"]);

export function canRoleWrite(role: string | null | undefined): boolean {
  return role !== null && role !== undefined && WRITABLE_ROLES.has(role);
}

export function resolveLoginSubmitLabel(submitting: boolean, mfaRequired: boolean): string {
  if (submitting) {
    return "인증 중...";
  }
  return mfaRequired ? "2차 인증 확인 후 입장" : "콘솔 입장";
}

export function buildMfaLoginPayload(
  mfaMode: "totp" | "backup",
  totpCode: string,
  backupCode: string
): { readonly totpCode?: string; readonly backupCode?: string } {
  return mfaMode === "totp" ? { totpCode: totpCode.trim() } : { backupCode: backupCode.trim() };
}
