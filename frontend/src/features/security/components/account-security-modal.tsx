// ---
// title: frontend/src/features/security/components/account-security-modal.tsx
// description: '자가 비밀번호 변경, 오프라인 SVG QR 기반 TOTP 2차 인증, 다중 기기 활성 세션 통제를 조합하는 계정 보안 대화상자'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 개인정보 안전성 확보조치 기준 제5~6조와 OWASP 세션 관리 권고를 콘솔 대화상자에서 제공하되,
//   비동기 상태 조율(useAccountSecurity)과 요약 카드·TOTP·세션 하위 섹션을 분리해 순환 복잡도 8 이하로 유지한다.
// [동작] useAccountSecurity 훅으로 프로필·활성 세션을 로드하고, 보안 요약 카드·비밀번호 변경 폼·
//   오프라인 SVG QR 포함 TotpMfaSection·ActiveSessionsSection을 조합 렌더링한다.
// [확인] src/features/security/components/account-security-modal.test.tsx 및 e2e/account-security.spec.ts로 검증한다.
// [한계] 비밀번호 정책 최종 판정과 TOTP 검증은 백엔드 AccountSecurityService가 강제한다.

"use client";

import { SubmitEvent, useState } from "react";
import { Lock, ShieldCheck, X } from "lucide-react";
import type { AccountSecurityProfileView } from "@/api/types";
import { ActiveSessionsSection } from "@/features/security/components/active-sessions-section";
import { TotpMfaSection } from "@/features/security/components/totp-mfa-section";
import { useAccountSecurity } from "@/features/security/hooks/use-account-security";

interface AccountSecurityModalProps {
  readonly onClose: () => void;
}

interface SecuritySummaryMetrics {
  readonly totpLabel: string;
  readonly passwordAgeLabel: string;
  readonly activeSessionsLabel: string;
  readonly rotationRecommended: boolean;
}

function buildSecuritySummaryMetrics(
  isLoading: boolean,
  profile: AccountSecurityProfileView | null,
  sessionCount: number
): SecuritySummaryMetrics {
  const totpLabel = isLoading ? "조회 중..." : profile?.totpEnabled ? "활성화됨" : "미설정";
  const passwordAgeLabel = profile ? `${profile.passwordAgeDays ?? 0}일` : "-";
  const activeSessionsLabel = `${profile ? profile.activeSessionCount : sessionCount}건`;
  return {
    totpLabel,
    passwordAgeLabel,
    activeSessionsLabel,
    rotationRecommended: Boolean(profile?.passwordRotationRecommended),
  };
}

export function AccountSecurityModal({ onClose }: AccountSecurityModalProps) {
  const security = useAccountSecurity(onClose);
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const summary = buildSecuritySummaryMetrics(security.isLoading, security.profile, security.sessions.length);

  async function handleChangePassword(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const succeeded = await security.changePassword(currentPassword, newPassword);
    if (succeeded) {
      setCurrentPassword("");
      setNewPassword("");
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/50 backdrop-blur-xs p-4"
      role="dialog"
      aria-modal="true"
      aria-label="계정 보안 설정"
    >
      <div className="w-full max-w-2xl max-h-[90vh] overflow-y-auto rounded-2xl border border-slate-200 bg-white shadow-2xl">
        <header className="sticky top-0 z-10 flex items-center justify-between border-b border-slate-200 bg-white px-6 py-4">
          <div className="flex items-center gap-2">
            <ShieldCheck className="h-5 w-5 text-indigo-600" />
            <div>
              <h2 className="text-sm font-bold text-slate-900">계정 보안 설정</h2>
              <p className="text-[11px] text-slate-500">
                자가 비밀번호 변경 · 오프라인 QR TOTP 2차 인증(RFC 6238) · 다중 기기 세션 통제
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="계정 보안 닫기"
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700 cursor-pointer"
          >
            <X className="h-4 w-4" />
          </button>
        </header>

        <div className="p-6 space-y-6 text-xs">
          <section className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
              <p className="text-[11px] text-slate-500">계정</p>
              <p className="font-mono font-semibold text-slate-800 truncate mt-0.5">{security.email}</p>
            </div>
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
              <p className="text-[11px] text-slate-500">2차 인증(TOTP)</p>
              <p className="font-bold mt-0.5 text-indigo-700">{summary.totpLabel}</p>
            </div>
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
              <p className="text-[11px] text-slate-500">비밀번호 경과일</p>
              <p className="font-mono font-bold text-slate-800 mt-0.5">{summary.passwordAgeLabel}</p>
            </div>
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
              <p className="text-[11px] text-slate-500">활성 세션</p>
              <p className="font-mono font-bold text-slate-800 mt-0.5">{summary.activeSessionsLabel}</p>
            </div>
          </section>

          {summary.rotationRecommended && (
            <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-amber-900 font-medium">
              비밀번호 마지막 변경 후 90일이 경과했습니다. 개인정보 안전성 확보조치 기준에 따라 새 비밀번호로 변경하는 것을 권장합니다.
            </div>
          )}

          <form
            onSubmit={(event) => void handleChangePassword(event)}
            className="rounded-2xl border border-slate-200 p-4 space-y-3"
          >
            <h3 className="font-bold text-slate-900 flex items-center gap-1.5">
              <Lock className="h-3.5 w-3.5 text-indigo-600" />
              비밀번호 변경 (변경 즉시 타 기기 세션 폐기)
            </h3>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <label className="space-y-1">
                <span className="font-semibold text-slate-700">현재 비밀번호</span>
                <input
                  type="password"
                  required
                  value={currentPassword}
                  onChange={(event) => setCurrentPassword(event.target.value)}
                  className="w-full rounded-xl border border-slate-200 px-3 py-2"
                />
              </label>
              <label className="space-y-1">
                <span className="font-semibold text-slate-700">새 비밀번호</span>
                <input
                  type="password"
                  required
                  minLength={8}
                  value={newPassword}
                  onChange={(event) => setNewPassword(event.target.value)}
                  placeholder="3종 8자+ 또는 2종 10자+"
                  className="w-full rounded-xl border border-slate-200 px-3 py-2"
                />
              </label>
            </div>
            <button
              type="submit"
              disabled={security.changingPassword}
              className="rounded-xl bg-indigo-600 px-4 py-2 font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
            >
              {security.changingPassword ? "변경 중..." : "비밀번호 변경"}
            </button>
          </form>

          <TotpMfaSection
            profile={security.profile}
            totpSetup={security.totpSetup}
            activationOnce={security.activationOnce}
            busy={security.mfaBusy}
            onBeginSetup={security.beginTotpSetup}
            onConfirmSetup={security.confirmTotpSetup}
            onDisable={security.disableTotp}
          />

          <ActiveSessionsSection
            sessions={security.sessions}
            revokingSessionId={security.revokingSessionId}
            onRevokeSession={security.revokeSession}
            onLogoutAll={security.logoutAll}
          />
        </div>
      </div>
    </div>
  );
}
