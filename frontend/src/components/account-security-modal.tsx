// ---
// title: frontend/src/components/account-security-modal.tsx
// description: '자가 비밀번호 변경, RFC 6238 TOTP 2차 인증 등록·해제, 다중 기기 활성 세션 조회·폐기를 제공하는 계정 보안 대화상자'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 개인정보 안전성 확보조치 기준 제5조(비밀번호 변경), 제6조(외부 접속 관리자 2차 인증), OWASP Session Management
//   권고(다중 기기 세션 가시화 및 전체 로그아웃)를 로그인된 모든 사용자가 콘솔에서 직접 제어할 수 있어야 한다.
// [동작] 모달이 열리면 /api/v1/auth/me 및 /api/v1/auth/sessions를 병렬 조회해 보안 요약, 자가 비밀번호 변경 폼,
//   TOTP 등록/검증/1회성 복구 코드/해제 패널, 활성 세션 목록과 개별·전체 폐기 버튼을 제공한다.
// [확인] src/components/account-security-modal.test.tsx 및 Next.js 프로덕션 빌드로 검증한다.
// [한계] QR 코드 이미지 렌더링 대신 인증 앱 수동 등록용 Base32 비밀키와 표준 otpauth:// URI를 표시한다.

"use client";

import { SubmitEvent, useCallback, useEffect, useState } from "react";
import { KeyRound, Laptop, Lock, LogOut, ShieldCheck, Trash2, X } from "lucide-react";
import { apiClient } from "@/api/client";
import type {
  AccountSecurityProfileView,
  ActiveSessionView,
  TotpActivationView,
  TotpSetupView,
} from "@/api/types";
import { useAuth } from "@/components/auth-provider";
import { formatKstDateTime } from "@/lib/format";

interface AccountSecurityModalProps {
  onClose: () => void;
}

export function AccountSecurityModal({ onClose }: AccountSecurityModalProps) {
  const { session, updateSession, logout, notify } = useAuth();
  const [profile, setProfile] = useState<AccountSecurityProfileView | null>(null);
  const [sessions, setSessions] = useState<ActiveSessionView[]>([]);
  const [loading, setLoading] = useState(true);

  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [changingPassword, setChangingPassword] = useState(false);

  const [totpSetup, setTotpSetup] = useState<TotpSetupView | null>(null);
  const [verifyCode, setVerifyCode] = useState("");
  const [activationOnce, setActivationOnce] = useState<TotpActivationView | null>(null);
  const [disablePassword, setDisablePassword] = useState("");
  const [disableCode, setDisableCode] = useState("");
  const [mfaBusy, setMfaBusy] = useState(false);

  const [sessionBusyId, setSessionBusyId] = useState<string | null>(null);

  const accessToken = session?.accessToken ?? null;

  const loadAccountSecurity = useCallback(async () => {
    if (!accessToken) return;
    setLoading(true);
    try {
      const [me, activeSessions] = await Promise.all([
        apiClient.getSecurityProfile(accessToken),
        apiClient.listActiveSessions(accessToken),
      ]);
      setProfile(me);
      setSessions(activeSessions);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "계정 보안 정보를 불러오지 못했습니다.");
    } finally {
      setLoading(false);
    }
  }, [accessToken, notify]);

  useEffect(() => {
    if (!accessToken) return;
    let cancelled = false;
    const controller = new AbortController();
    void Promise.all([
      apiClient.getSecurityProfile(accessToken, controller.signal),
      apiClient.listActiveSessions(accessToken, controller.signal),
    ])
      .then(([me, activeSessions]) => {
        if (cancelled) return;
        setProfile(me);
        setSessions(activeSessions);
      })
      .catch((err: unknown) => {
        if (cancelled || controller.signal.aborted) return;
        notify("error", err instanceof Error ? err.message : "계정 보안 정보를 불러오지 못했습니다.");
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [accessToken, notify]);

  async function handleChangePassword(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!accessToken || changingPassword) return;
    setChangingPassword(true);
    try {
      const nextSession = await apiClient.changePassword(accessToken, {
        currentPassword,
        newPassword,
      });
      updateSession(nextSession);
      setCurrentPassword("");
      setNewPassword("");
      notify("success", "비밀번호를 변경하고 기존 기기의 세션을 모두 폐기했습니다.");
      await loadAccountSecurity();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "비밀번호 변경에 실패했습니다.");
    } finally {
      setChangingPassword(false);
    }
  }

  async function handleBeginTotpSetup() {
    if (!accessToken || mfaBusy) return;
    setMfaBusy(true);
    try {
      const setup = await apiClient.beginTotpSetup(accessToken);
      setTotpSetup(setup);
      setActivationOnce(null);
      setVerifyCode("");
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "TOTP 등록 시작에 실패했습니다.");
    } finally {
      setMfaBusy(false);
    }
  }

  async function handleConfirmTotp(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!accessToken || mfaBusy) return;
    setMfaBusy(true);
    try {
      const activated = await apiClient.confirmTotpSetup(accessToken, verifyCode.trim());
      setActivationOnce(activated);
      setTotpSetup(null);
      setVerifyCode("");
      notify("success", "2차 인증(TOTP)을 활성화했습니다. 아래 일회용 복구 코드를 안전하게 보관하세요.");
      await loadAccountSecurity();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "TOTP 코드 검증에 실패했습니다.");
    } finally {
      setMfaBusy(false);
    }
  }

  async function handleDisableTotp(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!accessToken || mfaBusy) return;
    setMfaBusy(true);
    try {
      await apiClient.disableTotp(accessToken, {
        currentPassword: disablePassword,
        totpCode: disableCode.trim(),
      });
      setDisablePassword("");
      setDisableCode("");
      setActivationOnce(null);
      notify("info", "2차 인증(TOTP)을 해제했습니다.");
      await loadAccountSecurity();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "2차 인증 해제에 실패했습니다.");
    } finally {
      setMfaBusy(false);
    }
  }

  async function handleRevokeSession(familyId: string) {
    if (!accessToken || sessionBusyId) return;
    setSessionBusyId(familyId);
    try {
      await apiClient.revokeSession(accessToken, familyId);
      setSessions((prev) => prev.filter((s) => s.familyId !== familyId));
      notify("success", "선택한 세션을 즉시 폐기했습니다.");
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "세션 폐기에 실패했습니다.");
    } finally {
      setSessionBusyId(null);
    }
  }

  async function handleLogoutAll() {
    if (!accessToken || sessionBusyId) return;
    setSessionBusyId("ALL");
    try {
      const res = await apiClient.logoutAllSessions(accessToken);
      notify("info", `모든 기기의 활성 세션 ${res.revokedSessionCount}건을 폐기했습니다.`);
      onClose();
      await logout();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "전체 로그아웃에 실패했습니다.");
    } finally {
      setSessionBusyId(null);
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
                자가 비밀번호 변경 · TOTP 2차 인증(RFC 6238) · 다중 기기 세션 통제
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
          {/* Security Profile Summary */}
          <section className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
              <p className="text-[11px] text-slate-500">계정</p>
              <p className="font-mono font-semibold text-slate-800 truncate mt-0.5">
                {profile?.email ?? session?.email ?? "-"}
              </p>
            </div>
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
              <p className="text-[11px] text-slate-500">2차 인증(TOTP)</p>
              <p className="font-bold mt-0.5 text-indigo-700">
                {loading ? "조회 중..." : profile?.totpEnabled ? "활성화됨" : "미설정"}
              </p>
            </div>
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
              <p className="text-[11px] text-slate-500">비밀번호 경과일</p>
              <p className="font-mono font-bold text-slate-800 mt-0.5">
                {profile ? `${profile.passwordAgeDays}일` : "-"}
              </p>
            </div>
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
              <p className="text-[11px] text-slate-500">활성 세션</p>
              <p className="font-mono font-bold text-slate-800 mt-0.5">
                {profile ? `${profile.activeSessionCount}건` : `${sessions.length}건`}
              </p>
            </div>
          </section>

          {profile?.passwordRotationRecommended && (
            <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-amber-900 font-medium">
              비밀번호 마지막 변경 후 90일이 경과했습니다. 개인정보 안전성 확보조치 기준에 따라 새 비밀번호로 변경하는 것을 권장합니다.
            </div>
          )}

          {/* Self-Service Password Change */}
          <form
            onSubmit={(e) => void handleChangePassword(e)}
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
                  onChange={(e) => setCurrentPassword(e.target.value)}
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
                  onChange={(e) => setNewPassword(e.target.value)}
                  placeholder="3종 8자+ 또는 2종 10자+"
                  className="w-full rounded-xl border border-slate-200 px-3 py-2"
                />
              </label>
            </div>
            <button
              type="submit"
              disabled={changingPassword}
              className="rounded-xl bg-indigo-600 px-4 py-2 font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
            >
              {changingPassword ? "변경 중..." : "비밀번호 변경"}
            </button>
          </form>

          {/* TOTP 2FA Management */}
          <section className="rounded-2xl border border-slate-200 p-4 space-y-3">
            <h3 className="font-bold text-slate-900 flex items-center gap-1.5">
              <KeyRound className="h-3.5 w-3.5 text-indigo-600" />
              2차 인증 (TOTP · RFC 6238 · 개인정보 안전성 확보조치 제6조)
            </h3>

            {activationOnce && (
              <div className="rounded-xl border border-emerald-300 bg-emerald-50 p-3 space-y-2">
                <p className="font-bold text-emerald-950">
                  1회성 복구 코드 (이 창을 닫으면 다시 확인할 수 없습니다)
                </p>
                <div className="grid grid-cols-2 sm:grid-cols-4 gap-1.5 font-mono text-[11px] text-emerald-900">
                  {activationOnce.backupCodesOnce.map((code) => (
                    <span key={code} className="rounded bg-white px-2 py-1 border border-emerald-200 text-center">
                      {code}
                    </span>
                  ))}
                </div>
              </div>
            )}

            {!profile?.totpEnabled ? (
              <div className="space-y-3">
                {!totpSetup ? (
                  <button
                    type="button"
                    disabled={mfaBusy}
                    onClick={() => void handleBeginTotpSetup()}
                    className="rounded-xl bg-slate-900 px-4 py-2 font-semibold text-white hover:bg-slate-800 disabled:opacity-50 cursor-pointer"
                  >
                    {mfaBusy ? "생성 중..." : "TOTP 2차 인증 등록 시작"}
                  </button>
                ) : (
                  <form onSubmit={(e) => void handleConfirmTotp(e)} className="space-y-3">
                    <div className="rounded-xl border border-indigo-200 bg-indigo-50/60 p-3 space-y-1.5">
                      <p className="font-semibold text-indigo-950">인증 앱 수동 등록 키 (Base32)</p>
                      <p className="font-mono text-xs break-all text-indigo-900 select-all">
                        {totpSetup.secretBase32}
                      </p>
                      <p className="text-[10px] font-mono break-all text-slate-500">{totpSetup.otpauthUri}</p>
                    </div>
                    <div className="flex flex-wrap items-end gap-2">
                      <label className="space-y-1 flex-1 min-w-[180px]">
                        <span className="font-semibold text-slate-700">인증 앱 6자리 코드 확인</span>
                        <input
                          type="text"
                          inputMode="numeric"
                          required
                          maxLength={6}
                          value={verifyCode}
                          onChange={(e) => setVerifyCode(e.target.value)}
                          placeholder="000000"
                          className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono tracking-widest"
                        />
                      </label>
                      <button
                        type="submit"
                        disabled={mfaBusy}
                        className="rounded-xl bg-emerald-600 px-4 py-2 font-semibold text-white hover:bg-emerald-700 disabled:opacity-50 cursor-pointer"
                      >
                        {mfaBusy ? "확인 중..." : "2차 인증 활성화"}
                      </button>
                    </div>
                  </form>
                )}
              </div>
            ) : (
              <form onSubmit={(e) => void handleDisableTotp(e)} className="space-y-3">
                <p className="text-slate-600">
                  활성화 시각: {profile.totpVerifiedAt ? formatKstDateTime(profile.totpVerifiedAt) : "-"}
                </p>
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  <label className="space-y-1">
                    <span className="font-semibold text-slate-700">현재 비밀번호 (해제 확인)</span>
                    <input
                      type="password"
                      required
                      value={disablePassword}
                      onChange={(e) => setDisablePassword(e.target.value)}
                      className="w-full rounded-xl border border-slate-200 px-3 py-2"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="font-semibold text-slate-700">현재 6자리 TOTP 코드</span>
                    <input
                      type="text"
                      inputMode="numeric"
                      required
                      maxLength={6}
                      value={disableCode}
                      onChange={(e) => setDisableCode(e.target.value)}
                      placeholder="000000"
                      className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
                    />
                  </label>
                </div>
                <button
                  type="submit"
                  disabled={mfaBusy}
                  className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-2 font-semibold text-rose-700 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
                >
                  {mfaBusy ? "해제 중..." : "2차 인증 해제"}
                </button>
              </form>
            )}
          </section>

          {/* Active Sessions */}
          <section className="rounded-2xl border border-slate-200 p-4 space-y-3">
            <div className="flex items-center justify-between gap-2">
              <h3 className="font-bold text-slate-900 flex items-center gap-1.5">
                <Laptop className="h-3.5 w-3.5 text-indigo-600" />
                활성 세션 목록 ({sessions.length}건)
              </h3>
              <button
                type="button"
                disabled={sessionBusyId !== null}
                onClick={() => void handleLogoutAll()}
                className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-2.5 py-1 text-[11px] font-semibold text-rose-700 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
              >
                <LogOut className="h-3 w-3" />
                모든 기기 로그아웃
              </button>
            </div>
            <div className="divide-y divide-slate-100">
              {sessions.length === 0 ? (
                <p className="py-3 text-slate-400">조회된 활성 세션이 없습니다.</p>
              ) : (
                sessions.map((item) => (
                  <div key={item.familyId} className="py-2.5 flex items-center justify-between gap-3">
                    <div className="min-w-0">
                      <p className="font-mono text-slate-800 truncate">
                        {item.clientIp || "unknown"} · {item.userAgentSummary || "browser"}
                        {item.currentSession && (
                          <span className="ml-2 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-700">
                            현재 세션
                          </span>
                        )}
                      </p>
                      <p className="text-[10px] font-mono text-slate-400">
                        발급: {formatKstDateTime(item.issuedAt)} · 만료: {formatKstDateTime(item.expiresAt)}
                      </p>
                    </div>
                    <button
                      type="button"
                      disabled={sessionBusyId === item.familyId}
                      onClick={() => void handleRevokeSession(item.familyId)}
                      className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 disabled:opacity-50 cursor-pointer shrink-0"
                    >
                      <Trash2 className="h-3 w-3" />
                      세션 폐기
                    </button>
                  </div>
                ))
              )}
            </div>
          </section>
        </div>
      </div>
    </div>
  );
}
