// ---
// title: frontend/src/features/security/components/totp-mfa-section.tsx
// description: '오프라인 순수 SVG ISO/IEC 18004 QR 코드 렌더링과 Base32 수동 키·일회용 복구 코드를 제공하는 TOTP 2차 인증 섹션'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] TOTP 2차 인증 비밀키(otpauth:// URI)를 외부 QR 이미지 API로 전송하면 비밀키 유출 위험이 생기므로,
//   브라우저 내부에서 순수 TypeScript SVG로 100% 오프라인 QR 코드를 렌더링해야 한다.
// [동작] 등록 시작·QR 확인·해제 하위 섹션을 분리해 순환 복잡도(<=8)를 유지하면서 오프라인 QR SVG,
//   수동 입력용 Base32 비밀키, 6자리 검증 폼, 일회용 복구 코드 목록, TOTP 해제 폼을 렌더링한다.
// [확인] src/features/security/components/account-security-modal.test.tsx 및 src/lib/qr-svg.test.ts로 검증한다.
// [한계] otpauth URI가 ISO/IEC 18004 Version 10 ECC-M 용량(213바이트)을 넘으면 Base32 수동 등록으로 안전 폴백한다.

"use client";

import { SubmitEvent, useState } from "react";
import { KeyRound } from "lucide-react";
import type { AccountSecurityProfileView, TotpActivationView, TotpSetupView } from "@/api/types";
import { formatKstDateTime } from "@/lib/format";
import { encodeQrSvg } from "@/lib/qr-svg";

interface TotpMfaSectionProps {
  readonly profile: AccountSecurityProfileView | null;
  readonly totpSetup: TotpSetupView | null;
  readonly activationOnce: TotpActivationView | null;
  readonly busy: boolean;
  readonly onBeginSetup: () => Promise<void>;
  readonly onConfirmSetup: (code: string) => Promise<boolean | undefined>;
  readonly onDisable: (password: string, code: string) => Promise<boolean | undefined>;
}

function buildQrOrNull(uri: string) {
  try {
    return encodeQrSvg(uri);
  } catch {
    return null;
  }
}

function TotpSetupEnrollmentForm({
  totpSetup,
  busy,
  onConfirmSetup,
}: {
  readonly totpSetup: TotpSetupView;
  readonly busy: boolean;
  readonly onConfirmSetup: (code: string) => Promise<boolean | undefined>;
}) {
  const [verifyCode, setVerifyCode] = useState("");
  const qrSvg = buildQrOrNull(totpSetup.otpauthUri);

  async function handleConfirm(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const confirmed = await onConfirmSetup(verifyCode);
    if (confirmed) {
      setVerifyCode("");
    }
  }

  return (
    <form onSubmit={(event) => void handleConfirm(event)} className="space-y-3">
      <div className="rounded-xl border border-indigo-200 bg-indigo-50/60 p-3 flex flex-col sm:flex-row gap-4 items-center sm:items-start">
        {qrSvg && (
          <div className="shrink-0 rounded-xl border border-indigo-200 bg-white p-2 shadow-2xs">
            <svg
              role="img"
              aria-label="TOTP 오프라인 QR 코드"
              data-testid="totp-offline-qr-svg"
              viewBox={`0 0 ${qrSvg.viewBoxSize} ${qrSvg.viewBoxSize}`}
              width={136}
              height={136}
              shapeRendering="crispEdges"
            >
              <rect width={qrSvg.viewBoxSize} height={qrSvg.viewBoxSize} fill="#ffffff" />
              <path d={qrSvg.svgPath} fill="#0f172a" />
            </svg>
            <p className="mt-1 text-center text-[10px] font-semibold text-indigo-700">
              오프라인 QR (v{qrSvg.version})
            </p>
          </div>
        )}
        <div className="space-y-1.5 min-w-0 flex-1">
          <p className="font-semibold text-indigo-950">인증 앱 QR 스캔 또는 Base32 수동 등록</p>
          <p className="text-[11px] text-slate-600">
            외부 서버 통신 없이 브라우저 내부에서 생성된 오프라인 QR 코드입니다.
          </p>
          <p className="font-mono text-xs break-all text-indigo-900 select-all">{totpSetup.secretBase32}</p>
          <p className="text-[10px] font-mono break-all text-slate-500">{totpSetup.otpauthUri}</p>
        </div>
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
            onChange={(event) => setVerifyCode(event.target.value)}
            placeholder="000000"
            className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono tracking-widest"
          />
        </label>
        <button
          type="submit"
          disabled={busy}
          className="rounded-xl bg-emerald-600 px-4 py-2 font-semibold text-white hover:bg-emerald-700 disabled:opacity-50 cursor-pointer"
        >
          {busy ? "확인 중..." : "2차 인증 활성화"}
        </button>
      </div>
    </form>
  );
}

function TotpDisableForm({
  verifiedAt,
  busy,
  onDisable,
}: {
  readonly verifiedAt: string | null;
  readonly busy: boolean;
  readonly onDisable: (password: string, code: string) => Promise<boolean | undefined>;
}) {
  const [disablePassword, setDisablePassword] = useState("");
  const [disableCode, setDisableCode] = useState("");

  async function handleDisable(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const disabled = await onDisable(disablePassword, disableCode);
    if (disabled) {
      setDisablePassword("");
      setDisableCode("");
    }
  }

  return (
    <form onSubmit={(event) => void handleDisable(event)} className="space-y-3">
      <p className="text-slate-600">활성화 시각: {verifiedAt ? formatKstDateTime(verifiedAt) : "-"}</p>
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">현재 비밀번호 (해제 확인)</span>
          <input
            type="password"
            required
            value={disablePassword}
            onChange={(event) => setDisablePassword(event.target.value)}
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
            onChange={(event) => setDisableCode(event.target.value)}
            placeholder="000000"
            className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
          />
        </label>
      </div>
      <button
        type="submit"
        disabled={busy}
        className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-2 font-semibold text-rose-700 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
      >
        {busy ? "해제 중..." : "2차 인증 해제"}
      </button>
    </form>
  );
}

export function TotpMfaSection({
  profile,
  totpSetup,
  activationOnce,
  busy,
  onBeginSetup,
  onConfirmSetup,
  onDisable,
}: TotpMfaSectionProps) {
  const isTotpEnabled = Boolean(profile?.totpEnabled);

  return (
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

      {isTotpEnabled ? (
        <TotpDisableForm verifiedAt={profile?.totpVerifiedAt ?? null} busy={busy} onDisable={onDisable} />
      ) : totpSetup ? (
        <TotpSetupEnrollmentForm totpSetup={totpSetup} busy={busy} onConfirmSetup={onConfirmSetup} />
      ) : (
        <button
          type="button"
          disabled={busy}
          onClick={() => void onBeginSetup()}
          className="rounded-xl bg-slate-900 px-4 py-2 font-semibold text-white hover:bg-slate-800 disabled:opacity-50 cursor-pointer"
        >
          {busy ? "생성 중..." : "TOTP 2차 인증 등록 시작"}
        </button>
      )}
    </section>
  );
}
