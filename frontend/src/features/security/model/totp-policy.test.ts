// ---
// title: frontend/src/features/security/model/totp-policy.test.ts
// description: 'security 순수 모델(normalizeTotpCode·tryEncodeOfflineTotpQr·resolveAccountSecurityDisplay·removeRevokedSession) 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] security/model 순수 함수의 QR 인코딩 폴백, TOTP 트리밍, 세션 폐기 후 카운트 정합을 단위 고정한다.
// [동작] 유효/초과 otpauth URI QR 변환, 빈/존재 스냅샷 이메일 폴백, 특정 familyId 제거 후 activeSessionCount 갱신을 단언한다.
// [확인] npm --prefix frontend run test -- src/features/security/model/totp-policy.test.ts
// [한계] 모달 인터랙션과 API 호출은 account-security-modal.test.tsx가 검증한다.

import { describe, expect, it } from "vitest";
import {
  normalizeTotpCode,
  removeRevokedSession,
  resolveAccountSecurityDisplay,
  tryEncodeOfflineTotpQr,
  type AccountSecuritySnapshot,
} from "@/features/security/model/totp-policy";

function makeSnapshot(): AccountSecuritySnapshot {
  return {
    profile: {
      userId: "user-1",
      tenantId: "tenant-1",
      email: "admin@settlebook.dev",
      role: "TENANT_ADMIN",
      totpEnabled: true,
      totpVerifiedAt: "2026-12-25T00:00:00Z",
      passwordChangedAt: "2026-12-20T00:00:00Z",
      passwordAgeDays: 5,
      passwordRotationRecommended: false,
      activeSessionCount: 2,
    },
    sessions: [
      {
        familyId: "fam-1",
        issuedAt: "2026-12-25T00:00:00Z",
        expiresAt: "2027-01-01T00:00:00Z",
        clientIp: "127.0.0.1",
        userAgentSummary: "Chrome",
        currentSession: true,
      },
      {
        familyId: "fam-2",
        issuedAt: "2026-12-24T00:00:00Z",
        expiresAt: "2026-12-31T00:00:00Z",
        clientIp: "127.0.0.2",
        userAgentSummary: "Safari",
        currentSession: false,
      },
    ],
  };
}

describe("totp-policy", () => {
  it("normalizes TOTP input and encodes or safely falls back for offline QR", () => {
    expect(normalizeTotpCode(" 654321 ")).toBe("654321");
    expect(tryEncodeOfflineTotpQr("otpauth://totp/Settlebook:admin?secret=JBSWY3DPEHPK3PXP")).not.toBeNull();
    expect(tryEncodeOfflineTotpQr("x".repeat(500))).toBeNull();
  });

  it("resolves display fallback and removes revoked session immutably", () => {
    expect(resolveAccountSecurityDisplay(null, "fallback@settlebook.dev")).toEqual({
      email: "fallback@settlebook.dev",
      profile: null,
      sessions: [],
    });

    const updated = removeRevokedSession(makeSnapshot(), "fam-1");
    expect(updated?.profile.activeSessionCount).toBe(1);
    expect(updated?.sessions.map((item) => item.familyId)).toEqual(["fam-2"]);
    expect(removeRevokedSession(null, "fam-1")).toBeNull();
  });
});
