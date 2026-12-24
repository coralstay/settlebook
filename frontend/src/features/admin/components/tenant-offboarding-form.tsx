// ---
// title: frontend/src/features/admin/components/tenant-offboarding-form.tsx
// description: '클라우드컴퓨팅법 제27조·개인정보 보호법 제21조 테넌트 오프보딩 및 개인정보 비식별 파기 폼 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 비가역적 ARCHIVED 전이 및 개인정보 비식별 파기 폼 상태를 일반 감사 조회 UI와 격리해
//   ComplianceAuditTab을 간결하게 유지한다.
// [동작] 확인 문구·사유·개인정보 비식별 옵션을 입력받아 오프보딩을 실행하고 완료 영수증을 표시한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 확인 문구(OFFBOARD-<테넌트코드>) 일치 여부는 백엔드에서 최종 검증한다.

"use client";

import { type SubmitEvent, useState } from "react";
import { ShieldAlert } from "lucide-react";
import type { TenantOffboardingReceiptView } from "@/api/types";

interface TenantOffboardingFormProps {
  readonly offboarding: boolean;
  readonly offboardReceipt: TenantOffboardingReceiptView | null;
  readonly onOffboard: (
    confirmationPhrase: string,
    anonymizeUserPii: boolean,
    reason: string
  ) => Promise<boolean | undefined>;
}

export function TenantOffboardingForm({
  offboarding,
  offboardReceipt,
  onOffboard,
}: TenantOffboardingFormProps) {
  const [offboardPhrase, setOffboardPhrase] = useState("");
  const [anonymizePii, setAnonymizePii] = useState(true);
  const [offboardReason, setOffboardReason] = useState("");

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const succeeded = await onOffboard(offboardPhrase, anonymizePii, offboardReason);
    if (succeeded) {
      setOffboardPhrase("");
    }
  }

  return (
    <form
      onSubmit={(event) => void handleSubmit(event)}
      className="rounded-2xl border border-rose-200 bg-rose-50/40 p-6 space-y-3 text-xs"
    >
      <h2 className="text-sm font-bold text-rose-950 flex items-center gap-1.5">
        <ShieldAlert className="h-4 w-4 text-rose-600" />
        계약 종료 테넌트 오프보딩 · 개인정보 비식별 파기 (클라우드컴퓨팅법 제27조 · 개인정보 보호법 제21조)
      </h2>
      <p className="text-rose-900/80 leading-relaxed">
        테넌트를 ARCHIVED 상태로 전환하고 모든 사용자 로그인·활성 세션·웹훅 비밀키를 즉시 차단합니다. 상법(10년)·세법(5년)·
        권한 감사(3년) 법정 불변 원장은 관계 법령에 따라 보존됩니다.
      </p>
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
        <label className="space-y-1">
          <span className="font-semibold text-rose-900">확인 문구 (OFFBOARD-테넌트코드)</span>
          <input
            type="text"
            required
            value={offboardPhrase}
            onChange={(event) => setOffboardPhrase(event.target.value)}
            placeholder="OFFBOARD-CHICKEN_KING"
            className="w-full rounded-xl border border-rose-200 bg-white px-3 py-2 font-mono"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-rose-900">종료 사유</span>
          <input
            type="text"
            value={offboardReason}
            onChange={(event) => setOffboardReason(event.target.value)}
            placeholder="계약 기간 만료 및 데이터 반환 완료"
            className="w-full rounded-xl border border-rose-200 bg-white px-3 py-2"
          />
        </label>
        <label className="flex items-center gap-2 pt-5 font-semibold text-rose-900">
          <input
            type="checkbox"
            checked={anonymizePii}
            onChange={(event) => setAnonymizePii(event.target.checked)}
            className="rounded border-rose-300"
          />
          사용자 이메일 비식별 파기 병행
        </label>
      </div>
      <button
        type="submit"
        disabled={offboarding}
        className="inline-flex items-center gap-1.5 rounded-xl bg-rose-700 px-4 py-2 text-xs font-semibold text-white hover:bg-rose-800 disabled:opacity-50 cursor-pointer"
      >
        {offboarding ? "오프보딩 처리 중..." : "테넌트 오프보딩 확정 실행"}
      </button>
      {offboardReceipt && (
        <div className="rounded-xl border border-rose-300 bg-white p-3 font-mono text-[11px] text-rose-950">
          오프보딩 영수증: {offboardReceipt.tenantCode} → {offboardReceipt.newTenantStatus} · 비활성 계정{" "}
          {offboardReceipt.disabledUserCount}명 · 세션 폐기 {offboardReceipt.revokedSessionCount}건 · 비밀키 비활성{" "}
          {offboardReceipt.deactivatedWebhookSecretCount}건 · 법정 보존 정책{" "}
          {offboardReceipt.preservedStatutoryRecords.length}종 유지
        </div>
      )}
    </form>
  );
}
