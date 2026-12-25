// ---
// title: frontend/src/features/auth/components/login-mfa-fields.tsx
// description: '로그인 화면의 2차 인증(TOTP 6자리 코드 / 일회용 복구 코드) 조건부 입력 패널 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] LoginScreen의 MFA 챌린지 입력 UI를 독립 컴포넌트로 분리해 로그인 화면 파일 길이와 분기 복잡도를 낮춘다.
// [동작] TOTP 6자리 입력과 일회용 복구 코드 입력을 전환하며 다른 계정 로그인 초기화 콜백을 제공한다.
// [확인] src/features/auth/components/login-screen.test.tsx 및 e2e/account-security.spec.ts로 검증한다.
// [한계] 입력값 검증과 실제 인증 요청은 부모 LoginScreen이 조율한다.

"use client";

import { KeyRound } from "lucide-react";

interface LoginMfaFieldsProps {
  readonly mfaMode: "totp" | "backup";
  readonly totpCode: string;
  readonly backupCode: string;
  readonly onToggleMode: () => void;
  readonly onTotpChange: (value: string) => void;
  readonly onBackupChange: (value: string) => void;
  readonly onResetChallenge: () => void;
}

export function LoginMfaFields({
  mfaMode,
  totpCode,
  backupCode,
  onToggleMode,
  onTotpChange,
  onBackupChange,
  onResetChallenge,
}: LoginMfaFieldsProps) {
  return (
    <div className="rounded-xl border border-indigo-200 bg-indigo-50/60 p-4 space-y-3">
      <div className="flex items-center justify-between gap-2">
        <span className="inline-flex items-center gap-1.5 text-xs font-bold text-indigo-900">
          <KeyRound className="h-3.5 w-3.5" />
          2차 인증 (TOTP · RFC 6238)
        </span>
        <button
          type="button"
          onClick={onToggleMode}
          className="text-[11px] font-semibold text-indigo-700 hover:underline cursor-pointer"
        >
          {mfaMode === "totp" ? "복구 코드로 인증" : "6자리 TOTP 코드로 인증"}
        </button>
      </div>
      {mfaMode === "totp" ? (
        <div className="space-y-1">
          <label htmlFor="totp-code" className="block text-xs font-semibold text-slate-700">
            TOTP 6자리 인증 코드
          </label>
          <input
            id="totp-code"
            type="text"
            inputMode="numeric"
            autoComplete="one-time-code"
            required
            maxLength={6}
            value={totpCode}
            onChange={(event) => onTotpChange(event.target.value)}
            placeholder="000000"
            className="w-full rounded-xl border border-indigo-200 bg-white px-3.5 py-2 text-sm font-mono tracking-widest text-slate-900 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          />
        </div>
      ) : (
        <div className="space-y-1">
          <label htmlFor="backup-code" className="block text-xs font-semibold text-slate-700">
            일회용 복구 코드
          </label>
          <input
            id="backup-code"
            type="text"
            required
            value={backupCode}
            onChange={(event) => onBackupChange(event.target.value)}
            placeholder="XXXX-XXXX"
            className="w-full rounded-xl border border-indigo-200 bg-white px-3.5 py-2 text-sm font-mono uppercase text-slate-900 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          />
        </div>
      )}
      <button
        type="button"
        onClick={onResetChallenge}
        className="text-[11px] text-slate-500 hover:text-slate-700 cursor-pointer"
      >
        다른 계정으로 로그인
      </button>
    </div>
  );
}
