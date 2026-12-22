// ---
// title: frontend/src/api/types/auth.ts
// description: '인증 세션·역할 기반 기능 플래그·계정 보안(TOTP·다중 기기 세션) TypeScript DTO 계약'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 768줄 단일 types.ts에서 인증·계정 보안 도메인 계약을 분리해 모듈 경계와 가독성을 높인다.
// [동작] AuthSession, CapabilitiesView, AccountSecurityProfileView, ActiveSessionView, TOTP 관련 불변 인터페이스를 내보낸다.
// [확인] npm --prefix frontend run typecheck 및 src/test/builders.contract.test.ts로 검증한다.
// [한계] 백엔드 OpenAPI 스키마 변경 시 수동 동기화가 필요하며 builders.contract.test.ts가 불일치를 탐지한다.

export interface AuthSession {
  accessToken: string;
  tokenType: string;
  expiresAt: string;
  userId: string;
  tenantId: string | null;
  email: string;
  role: "SUPER_ADMIN" | "TENANT_ADMIN" | "FINANCE_VIEWER";
}

export type SettlebookFeatureKey =
  | "dashboard_overview"
  | "ledger_explorer"
  | "rule_studio"
  | "reconciliation_audit"
  | "voucher_dispatch"
  | "chaos_simulator"
  | "dev_beta_analytics";

export type SettlebookExperimentKey = "dashboard_insight_layout";

export interface CapabilitiesView {
  environment: string;
  tenantId: string | null;
  role: string;
  features: Record<string, boolean>;
  releaseFlags: string[];
  revision: string;
  experiments: Record<string, string>;
}

export interface AccountSecurityProfileView {
  userId: string;
  tenantId: string | null;
  email: string;
  role: "SUPER_ADMIN" | "TENANT_ADMIN" | "FINANCE_VIEWER";
  totpEnabled: boolean;
  totpVerifiedAt: string | null;
  passwordChangedAt: string | null;
  passwordAgeDays: number | null;
  passwordRotationRecommended: boolean;
  activeSessionCount: number;
}

export interface ActiveSessionView {
  familyId: string;
  issuedAt: string;
  expiresAt: string;
  clientIp: string;
  userAgentSummary: string;
  currentSession: boolean;
}

export interface TotpSetupView {
  secretBase32: string;
  otpauthUri: string;
  issuer: string;
  accountEmail: string;
}

export interface TotpActivationView {
  totpEnabled: boolean;
  verifiedAt: string;
  backupCodesOnce: string[];
}

export interface LogoutAllSessionsResponse {
  revokedSessionCount: number;
}
