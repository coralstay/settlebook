// ---
// title: frontend/src/features/admin/components/secrets-tab.tsx
// description: '운영 관리 콘솔(/admin) 플랫폼별 웹훅 HMAC-SHA256 비밀키 마스킹 조회 및 1회성 회전 탭 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 웹훅 HMAC 비밀키 회전 UI와 1회성 평문 노출 배너를 독립 컴포넌트로 분리해 관리자 페이지 가독성을 높인다.
// [동작] 플랫폼별 회전 버튼, 1회성 새 비밀키 경고 배너, 마스킹 비밀키 이력 테이블을 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 1회성 새 비밀키는 화면을 닫거나 새로고침하면 재조회할 수 없다.

"use client";

import { KeyRound, ShieldAlert } from "lucide-react";
import type { RotateWebhookSecretResponse, WebhookSecretSummaryView } from "@/api/types";
import { cn, formatKstDateTime } from "@/lib/format";

const PLATFORMS = ["BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM"] as const;

interface SecretsTabProps {
  secrets: WebhookSecretSummaryView[];
  rotatedSecretOnce: RotateWebhookSecretResponse | null;
  rotatingPlatform: string | null;
  onRotateSecret: (platformCode: string) => Promise<void>;
  onDismissRotatedSecret: () => void;
}

export function SecretsTab({
  secrets,
  rotatedSecretOnce,
  rotatingPlatform,
  onRotateSecret,
  onDismissRotatedSecret,
}: SecretsTabProps) {
  return (
    <div className="space-y-6">
      {rotatedSecretOnce && (
        <section className="rounded-2xl border border-rose-300 bg-rose-50 p-5 shadow-xs space-y-2">
          <div className="flex items-center justify-between">
            <h3 className="text-xs font-bold text-rose-900 flex items-center gap-1.5">
              <ShieldAlert className="h-4 w-4 text-rose-600" />
              1회성 새 웹훅 비밀키 ({rotatedSecretOnce.platformCode}) — 이 화면을 벗어나면 다시 조회할 수 없습니다
            </h3>
            <button
              type="button"
              onClick={onDismissRotatedSecret}
              className="text-[11px] font-semibold text-rose-700 underline cursor-pointer"
            >
              닫기
            </button>
          </div>
          <pre className="rounded-xl bg-slate-950 text-emerald-300 p-3 text-xs font-mono break-all select-all">
            {rotatedSecretOnce.rawSecretOnce}
          </pre>
        </section>
      )}

      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-bold text-slate-900">플랫폼별 웹훅 HMAC-SHA256 비밀키</h2>
            <p className="text-xs text-slate-500 mt-0.5">
              조회 API는 항상 마스킹된 값만 반환하며, 회전 시 기존 키는 즉시 무효화되고 새 256비트 키가 1회만 발급됩니다.
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            {PLATFORMS.map((platform) => (
              <button
                key={platform}
                type="button"
                disabled={rotatingPlatform !== null}
                onClick={() => void onRotateSecret(platform)}
                className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-50 cursor-pointer"
              >
                <KeyRound className="h-3.5 w-3.5 text-amber-300" />
                {rotatingPlatform === platform ? `${platform} 회전 중...` : `${platform} 비밀키 즉시 회전`}
              </button>
            ))}
          </div>
        </div>

        <div className="rounded-xl border border-indigo-200 bg-indigo-50/40 p-3.5 text-[11px] text-slate-700 leading-relaxed space-y-1">
          <p className="font-bold text-slate-900">비밀키 회전 직후 반드시 이어서 수행할 절차</p>
          <p>
            ① 회전 직후 상단에 1회만 표시되는 256비트 새 비밀키를 복사합니다 →
            ② 해당 배달 플랫폼 웹훅 설정(또는 시뮬레이터)의 서명 키를 새 값으로 교체합니다 →
            ③ 교체 직후부터 구 키 서명은 WebhookSignatureVerificationFilter에서 즉시 401로 차단되며, 새 키로 서명된 요청만 5분 허용 창 안에서 통과합니다.
          </p>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2 pr-3">플랫폼</th>
                <th className="py-2 pr-3">마스킹 키</th>
                <th className="py-2 pr-3">상태</th>
                <th className="py-2 pr-3">발급 시각</th>
                <th className="py-2">만료(회전) 시각</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {secrets.map((sec) => (
                <tr key={sec.id}>
                  <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{sec.platformCode}</td>
                  <td className="py-3 pr-3 font-mono text-indigo-700">{sec.maskedSecret}</td>
                  <td className="py-3 pr-3">
                    <span
                      className={cn(
                        "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                        sec.active ? "bg-emerald-100 text-emerald-700" : "bg-slate-200 text-slate-600"
                      )}
                    >
                      {sec.active ? "ACTIVE" : "ROTATED"}
                    </span>
                  </td>
                  <td className="py-3 pr-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(sec.createdAt)}</td>
                  <td className="py-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(sec.rotatedAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
