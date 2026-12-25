// ---
// title: frontend/src/features/security/model/totp-policy.ts
// description: '계정 보안 화면의 오프라인 QR 안전 인코딩·TOTP 코드 정규화·세션 스냅샷 파생 순수 모델'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 파일 수가 적은 security 기능에도 components/hooks/model 세그먼트를 균일 적용해
//   오프라인 QR 폴백, TOTP 코드 공백 정규화, 세션 폐기 후 스냅샷 불변 갱신을 순수 함수로 분리한다.
// [동작] tryEncodeOfflineTotpQr, normalizeTotpCode, resolveAccountSecurityDisplay,
//   removeRevokedSession 순수 함수를 제공한다.
// [확인] src/features/security/model/totp-policy.test.ts 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 실제 TOTP HMAC 검증과 세션 폐기 처리는 백엔드 API가 수행한다.

import type { AccountSecurityProfileView, ActiveSessionView } from "@/api/types";
import { encodeQrSvg, type QrSvgResult } from "@/lib/qr-svg";

export interface AccountSecuritySnapshot {
  readonly profile: AccountSecurityProfileView;
  readonly sessions: ActiveSessionView[];
}

export function normalizeTotpCode(rawCode: string): string {
  return rawCode.trim();
}

export function tryEncodeOfflineTotpQr(otpauthUri: string): QrSvgResult | null {
  try {
    return encodeQrSvg(otpauthUri);
  } catch {
    return null;
  }
}

export function resolveAccountSecurityDisplay(
  snapshot: AccountSecuritySnapshot | null,
  fallbackEmail: string | undefined
) {
  if (snapshot === null) {
    return { email: fallbackEmail ?? "-", profile: null, sessions: [] as ActiveSessionView[] };
  }
  const email = snapshot.profile.email.length > 0 ? snapshot.profile.email : (fallbackEmail ?? "-");
  return {
    email,
    profile: snapshot.profile,
    sessions: snapshot.sessions,
  };
}

export function removeRevokedSession(
  current: AccountSecuritySnapshot | null,
  familyId: string
): AccountSecuritySnapshot | null {
  if (current === null) {
    return null;
  }
  const nextSessions = current.sessions.filter((item) => item.familyId !== familyId);
  return {
    profile: { ...current.profile, activeSessionCount: nextSessions.length },
    sessions: nextSessions,
  };
}
