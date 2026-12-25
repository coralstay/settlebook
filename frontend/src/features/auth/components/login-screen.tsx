// ---
// title: frontend/src/features/auth/components/login-screen.tsx
// description: '아키텍처 신뢰 패널과 원클릭 데모 역할 전환을 제공하는 Settlebook 로그인 화면'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 미인증 사용자가 Settlebook의 보안·정산 아키텍처 특성을 한눈에 파악하고,
//   관리자(TENANT_ADMIN)와 재무 읽기 전용(FINANCE_VIEWER) 역할별 권한 차이와 2차 인증(TOTP) 절차를 즉시 체험할 수 있어야 한다.
// [동작] 이메일·비밀번호 폼 제출 시 useAuth().login을 호출해 RS256 액세스 토큰과 HttpOnly 리프레시
//   쿠키를 발급받으며, 서버가 MFA_REQUIRED(401)를 반환하면 LoginMfaFields 2차 인증 단계를 전개한다.
// [확인] src/features/auth/components/login-screen.test.tsx 및 e2e/account-security.spec.ts로 검증한다.
// [한계] 소셜 로그인이나 비밀번호 재설정 메일 발송 기능은 포함하지 않는다.

"use client";

import { SubmitEvent, useState } from "react";
import { ArrowRight, BookCheck, Lock } from "lucide-react";
import { ApiError } from "@/api/client";
import { LoginBrandShowcase } from "@/features/auth/components/login-brand-showcase";
import { LoginMfaFields } from "@/features/auth/components/login-mfa-fields";
import { useAuth } from "@/features/auth/components/auth-provider";
import { ThemeToggle } from "@/components/providers/theme-toggle";
import { toErrorMessage } from "@/lib/errors";

function submitButtonLabel(submitting: boolean, mfaRequired: boolean): string {
  if (submitting) {
    return "인증 중...";
  }
  return mfaRequired ? "2차 인증 확인 후 입장" : "콘솔 입장";
}

export function LoginScreen() {
  const { login } = useAuth();
  const [email, setEmail] = useState("admin@settlebook.dev");
  const [password, setPassword] = useState("Settlebook!2026");
  const [mfaRequired, setMfaRequired] = useState(false);
  const [mfaMode, setMfaMode] = useState<"totp" | "backup">("totp");
  const [totpCode, setTotpCode] = useState("");
  const [backupCode, setBackupCode] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  function resetMfaChallenge() {
    setMfaRequired(false);
    setTotpCode("");
    setBackupCode("");
    setError(null);
  }

  function selectDemoAccount(demoEmail: string) {
    resetMfaChallenge();
    setEmail(demoEmail);
    setPassword("Settlebook!2026");
  }

  async function onSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      if (mfaRequired) {
        const mfaPayload =
          mfaMode === "totp" ? { totpCode: totpCode.trim() } : { backupCode: backupCode.trim() };
        await login(email, password, mfaPayload);
      } else {
        await login(email, password);
      }
    } catch (loginError) {
      if (loginError instanceof ApiError && loginError.code === "MFA_REQUIRED") {
        setMfaRequired(true);
        setError("2차 인증이 활성화된 계정입니다. 인증 앱의 6자리 TOTP 코드 또는 일회용 복구 코드를 입력하세요.");
      } else {
        setError(toErrorMessage(loginError, "로그인에 실패했습니다."));
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="min-h-screen grid lg:grid-cols-12 bg-slate-50">
      <LoginBrandShowcase />

      <main className="lg:col-span-5 flex items-center justify-center p-6 sm:p-12 relative">
        <div className="absolute top-5 right-5">
          <ThemeToggle />
        </div>
        <div className="w-full max-w-md space-y-6">
          <div className="lg:hidden flex items-center gap-2.5 mb-2">
            <div className="h-9 w-9 rounded-xl bg-indigo-600 flex items-center justify-center text-white">
              <BookCheck className="h-5 w-5" />
            </div>
            <div>
              <p className="font-bold text-slate-900">Settlebook</p>
              <p className="text-xs text-slate-500">배달 매출 통합 정산 콘솔</p>
            </div>
          </div>

          <div className="bg-white rounded-2xl border border-slate-200/80 shadow-sm p-8 space-y-6">
            <div>
              <h2 className="text-xl font-bold text-slate-900 tracking-tight">운영 콘솔 로그인</h2>
              <p className="text-sm text-slate-500 mt-1">
                RS256 제이슨 웹 토큰과 HttpOnly 리프레시 쿠키로 인증합니다.
              </p>
            </div>

            {error && (
              <div className="rounded-xl bg-rose-50 border border-rose-200 px-4 py-3 text-xs text-rose-700 font-medium">
                {error}
              </div>
            )}

            <form onSubmit={(event) => void onSubmit(event)} className="space-y-4">
              <div className="space-y-1.5">
                <label htmlFor="email" className="block text-xs font-semibold text-slate-700">
                  이메일
                </label>
                <input
                  id="email"
                  type="email"
                  required
                  value={email}
                  onChange={(event) => setEmail(event.target.value)}
                  className="w-full rounded-xl border border-slate-200 bg-slate-50/50 px-3.5 py-2.5 text-sm text-slate-900 focus:bg-white focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 transition"
                />
              </div>

              <div className="space-y-1.5">
                <label htmlFor="password" className="block text-xs font-semibold text-slate-700">
                  비밀번호
                </label>
                <input
                  id="password"
                  type="password"
                  required
                  value={password}
                  onChange={(event) => setPassword(event.target.value)}
                  className="w-full rounded-xl border border-slate-200 bg-slate-50/50 px-3.5 py-2.5 text-sm text-slate-900 focus:bg-white focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 transition"
                />
              </div>

              {mfaRequired && (
                <LoginMfaFields
                  mfaMode={mfaMode}
                  totpCode={totpCode}
                  backupCode={backupCode}
                  onToggleMode={() =>
                    setMfaMode((previousMode) => (previousMode === "totp" ? "backup" : "totp"))
                  }
                  onTotpChange={setTotpCode}
                  onBackupChange={setBackupCode}
                  onResetChallenge={resetMfaChallenge}
                />
              )}

              <button
                type="submit"
                disabled={submitting}
                className="w-full inline-flex items-center justify-center gap-2 rounded-xl bg-indigo-600 px-4 py-2.5 text-sm font-semibold text-white shadow-sm hover:bg-indigo-700 disabled:opacity-60 transition cursor-pointer"
              >
                {submitButtonLabel(submitting, mfaRequired)}
                <ArrowRight className="h-4 w-4" />
              </button>
            </form>

            <div className="pt-4 border-t border-slate-100 space-y-2.5">
              <div className="flex items-center gap-1.5 text-[11px] font-semibold text-slate-500 uppercase tracking-wider">
                <Lock className="h-3.5 w-3.5" />
                데모 프랜차이즈 (CHICKEN_KING) 원클릭 계정
              </div>
              <div className="grid grid-cols-2 gap-2">
                <button
                  type="button"
                  onClick={() => selectDemoAccount("admin@settlebook.dev")}
                  className="rounded-xl border border-slate-200 bg-slate-50 hover:bg-indigo-50 hover:border-indigo-200 px-3 py-2 text-left transition cursor-pointer"
                >
                  <p className="text-xs font-semibold text-slate-800">본사 관리자</p>
                  <p className="text-[11px] text-slate-500">TENANT_ADMIN · 쓰기</p>
                </button>
                <button
                  type="button"
                  onClick={() => selectDemoAccount("viewer@settlebook.dev")}
                  className="rounded-xl border border-slate-200 bg-slate-50 hover:bg-slate-100 px-3 py-2 text-left transition cursor-pointer"
                >
                  <p className="text-xs font-semibold text-slate-800">재무 감사자</p>
                  <p className="text-[11px] text-slate-500">FINANCE_VIEWER · 읽기</p>
                </button>
              </div>
            </div>
          </div>
        </div>
      </main>
    </div>
  );
}
