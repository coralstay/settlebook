// ---
// title: frontend/src/components/login-screen.tsx
// description: '아키텍처 신뢰 패널과 원클릭 데모 역할 전환을 제공하는 Settlebook 로그인 화면'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] 미인증 사용자가 Settlebook의 보안·정산 아키텍처 특성을 한눈에 파악하고,
//   관리자(TENANT_ADMIN)와 재무 읽기 전용(FINANCE_VIEWER) 역할별 권한 차이와 2차 인증(TOTP) 절차를 즉시 체험할 수 있어야 한다.
// [동작] 이메일·비밀번호 폼 제출 시 useAuth().login을 호출해 RS256 액세스 토큰과 HttpOnly 리프레시
//   쿠키를 발급받으며, 서버가 MFA_REQUIRED(401)를 반환하면 TOTP 6자리 또는 일회용 복구 코드 입력 단계를 전개한다.
// [확인] Next.js 프로덕션 빌드 및 GKE 배포 환경 로그인 시나리오로 검증한다. Vitest 회귀 테스트 src/components/login-screen.test.tsx도 실행한다.
// [한계] 소셜 로그인이나 비밀번호 재설정 메일 발송 기능은 포함하지 않는다.

"use client";

import { SubmitEvent, useState } from "react";
import { ArrowRight, BookCheck, Cloud, KeyRound, Lock, ShieldCheck, Zap } from "lucide-react";
import { ApiError } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { ThemeToggle } from "@/components/theme-toggle";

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

  async function onSubmit(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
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
    } catch (err) {
      if (err instanceof ApiError && err.code === "MFA_REQUIRED") {
        setMfaRequired(true);
        setError("2차 인증이 활성화된 계정입니다. 인증 앱의 6자리 TOTP 코드 또는 일회용 복구 코드를 입력하세요.");
      } else {
        setError(err instanceof Error ? err.message : "로그인에 실패했습니다.");
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="min-h-screen grid lg:grid-cols-12 bg-slate-50">
      {/* Left Brand & Architecture Showcase */}
      <aside className="hidden lg:flex lg:col-span-7 flex-col justify-between bg-slate-950 text-white p-12 relative overflow-hidden">
        <div
          className="pointer-events-none absolute -top-24 -right-24 h-96 w-96 rounded-full opacity-25 blur-3xl"
          style={{ background: "radial-gradient(circle, #6366f1 0%, transparent 70%)" }}
        />
        <div
          className="pointer-events-none absolute -bottom-32 -left-24 h-96 w-96 rounded-full opacity-20 blur-3xl"
          style={{ background: "radial-gradient(circle, #10b981 0%, transparent 70%)" }}
        />

        <div className="relative z-10 flex items-center gap-3">
          <div className="h-10 w-10 rounded-xl bg-indigo-500/20 border border-indigo-400/30 flex items-center justify-center">
            <BookCheck className="h-5 w-5 text-indigo-300" />
          </div>
          <div>
            <p className="text-lg font-semibold tracking-tight">Settlebook</p>
            <p className="text-xs text-slate-400">Multi-Tenant Delivery Settlement &amp; Double-Entry ERP</p>
          </div>
        </div>

        <div className="relative z-10 max-w-xl space-y-6">
          <div className="inline-flex items-center gap-2 rounded-full bg-emerald-500/10 border border-emerald-400/25 px-3.5 py-1 text-xs font-medium text-emerald-300">
            <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" />
            Google Kubernetes Engine Autopilot · PostgreSQL 18 Live
          </div>
          <h1 className="text-4xl font-bold leading-tight tracking-tight text-white">
            배달 매출 통합 정산부터
            <br />
            <span className="text-indigo-300">불변 복식부기·회계 전표화</span>까지
          </h1>
          <p className="text-slate-300 text-sm leading-relaxed">
            복수 배달 플랫폼의 상이한 주문·취소·쿠폰 이벤트를 정규화하고, 고객사별 버전 정산 규칙으로
            원 단위 오차 없는 복식부기 원장과 외부 회계 전표를 자동 생성·대사합니다.
          </p>

          <div className="grid grid-cols-2 gap-3 pt-2">
            {[
              {
                icon: ShieldCheck,
                title: "PostgreSQL 18 행 수준 보안",
                desc: "비슈퍼유저 NOBYPASSRLS로 고객사 데이터 완전 격리",
              },
              {
                icon: BookCheck,
                title: "불변 복식부기 · 역분개",
                desc: "COMMIT 지연 트리거로 차변=대변 수학적 균형 강제",
              },
              {
                icon: Zap,
                title: "트랜잭션 아웃박스 · Pub/Sub",
                desc: "SKIP LOCKED 리스와 Resilience4j 회로 차단기 격리",
              },
              {
                icon: Cloud,
                title: "Google Cloud 네이티브 보안",
                desc: "Cloud Armor WAF · Secret Manager · Workload Identity",
              },
            ].map((item) => (
              <div
                key={item.title}
                className="rounded-xl border border-white/10 bg-white/[0.04] p-4 backdrop-blur-sm"
              >
                <item.icon className="h-4 w-4 text-indigo-300 mb-2" />
                <p className="text-xs font-semibold text-white">{item.title}</p>
                <p className="text-[11px] text-slate-400 mt-1 leading-relaxed">{item.desc}</p>
              </div>
            ))}
          </div>
        </div>

        <div className="relative z-10 flex items-center justify-between text-xs text-slate-400 border-t border-white/10 pt-5">
          <span>Spring Boot 4.2 · Java 25 · Next.js 16 · jOOQ · ArchUnit</span>
          <span>서울 리전 (asia-northeast3)</span>
        </div>
      </aside>

      {/* Right Authentication Form */}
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

            <form onSubmit={(e) => void onSubmit(e)} className="space-y-4">
              <div className="space-y-1.5">
                <label htmlFor="email" className="block text-xs font-semibold text-slate-700">
                  이메일
                </label>
                <input
                  id="email"
                  type="email"
                  required
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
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
                  onChange={(e) => setPassword(e.target.value)}
                  className="w-full rounded-xl border border-slate-200 bg-slate-50/50 px-3.5 py-2.5 text-sm text-slate-900 focus:bg-white focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 transition"
                />
              </div>

              {mfaRequired && (
                <div className="rounded-xl border border-indigo-200 bg-indigo-50/60 p-4 space-y-3">
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1.5 text-xs font-bold text-indigo-900">
                      <KeyRound className="h-3.5 w-3.5" />
                      2차 인증 (TOTP · RFC 6238)
                    </span>
                    <button
                      type="button"
                      onClick={() => setMfaMode((prev) => (prev === "totp" ? "backup" : "totp"))}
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
                        onChange={(e) => setTotpCode(e.target.value)}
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
                        onChange={(e) => setBackupCode(e.target.value)}
                        placeholder="XXXX-XXXX"
                        className="w-full rounded-xl border border-indigo-200 bg-white px-3.5 py-2 text-sm font-mono uppercase text-slate-900 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
                      />
                    </div>
                  )}
                  <button
                    type="button"
                    onClick={resetMfaChallenge}
                    className="text-[11px] text-slate-500 hover:text-slate-700 cursor-pointer"
                  >
                    다른 계정으로 로그인
                  </button>
                </div>
              )}

              <button
                type="submit"
                disabled={submitting}
                className="w-full inline-flex items-center justify-center gap-2 rounded-xl bg-indigo-600 px-4 py-2.5 text-sm font-semibold text-white shadow-sm hover:bg-indigo-700 disabled:opacity-60 transition cursor-pointer"
              >
                {submitting ? "인증 중..." : mfaRequired ? "2차 인증 확인 후 입장" : "콘솔 입장"}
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
                  onClick={() => {
                    resetMfaChallenge();
                    setEmail("admin@settlebook.dev");
                    setPassword("Settlebook!2026");
                  }}
                  className="rounded-xl border border-slate-200 bg-slate-50 hover:bg-indigo-50 hover:border-indigo-200 px-3 py-2 text-left transition cursor-pointer"
                >
                  <p className="text-xs font-semibold text-slate-800">본사 관리자</p>
                  <p className="text-[11px] text-slate-500">TENANT_ADMIN · 쓰기</p>
                </button>
                <button
                  type="button"
                  onClick={() => {
                    resetMfaChallenge();
                    setEmail("viewer@settlebook.dev");
                    setPassword("Settlebook!2026");
                  }}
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
