// ---
// title: frontend/src/features/tenants/components/public-tenant-portal-card.tsx
// description: '비인증 공개 테넌트 진입 포털 브랜드 카드·유입 귀속 배지·콘솔 로그인 링크 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2027-01-01'
// ---
// [왜] app/tenants/[tenantCode]/page.tsx(152줄)에서 브랜드 카드 렌더링과 중복 강조색 팔레트를 분리해
//   공용 BRAND_ACCENT_STYLE_BY_TOKEN을 재사용하고 라우트 진입점을 얇게 유지한다.
// [동작] usePublicTenantPortal 상태를 받아 브랜드 강조색·UTM/Referrer 유입 귀속 배지·콘솔 로그인 이동 버튼을 렌더링한다.
// [확인] src/app/tenants/[tenantCode]/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 공개 포털에는 테넌트 표시명·강조색·진입 안내만 표시하며 내부 정산 수치는 로그인 후 콘솔에서만 조회한다.

"use client";

import Link from "next/link";
import { ArrowRight, BookCheck, Compass, ShieldCheck } from "lucide-react";
import type { PublicTenantPortalView } from "@/api/types";
import { usePublicTenantPortal } from "@/features/tenants/hooks/use-public-tenant-portal";
import {
  formatAcquisitionTags,
  resolvePublicPortalAccentStyle,
} from "@/features/tenants/model/public-portal-view";
import { cn } from "@/lib/format";
import type { ExtractedAcquisitionAttributes } from "@/lib/ux-telemetry/acquisition";

const PORTAL_ONBOARDING_STEPS = [
  {
    step: "1단계 · 웹훅 수집",
    detail: "배달 3사 HMAC-SHA256 서명 검증 및 Pub/Sub 원시 버퍼 무손실 적재",
  },
  {
    step: "2단계 · 불변 원장 · 전표",
    detail: "정수 원화 복식부기 분개 및 트랜잭션 아웃박스 외부 회계 전표 발행",
  },
  {
    step: "3단계 · 3자 대사 · 마감",
    detail: "4축 내부 + 외부 정본 키 차집합 대사(0 KRW) 및 2인 교차 승인 마감",
  },
] as const;

function PortalBody({
  portalView,
  capturedAcquisition,
  buttonClass,
}: {
  readonly portalView: PublicTenantPortalView;
  readonly capturedAcquisition: ExtractedAcquisitionAttributes | null;
  readonly buttonClass: string;
}) {
  return (
    <>
      <div className="space-y-2">
        <h1 className="text-2xl font-bold text-slate-900">{portalView.landingHeadline}</h1>
        <p className="text-sm text-slate-600 leading-relaxed">{portalView.landingSubheadline}</p>
      </div>

      <ol className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
        {PORTAL_ONBOARDING_STEPS.map((onboardingStep) => (
          <li
            key={onboardingStep.step}
            className="rounded-xl border border-slate-200/80 bg-slate-50/80 px-3.5 py-3 space-y-1"
          >
            <p className="text-[11px] font-mono font-semibold text-slate-800">{onboardingStep.step}</p>
            <p className="text-[11px] text-slate-600 leading-relaxed">{onboardingStep.detail}</p>
          </li>
        ))}
      </ol>

      {capturedAcquisition && (
        <div className="rounded-2xl border border-slate-200 bg-slate-50 px-4 py-3 text-xs text-slate-600 flex flex-wrap items-center gap-3 font-mono">
          <span className="inline-flex items-center gap-1 font-semibold text-slate-800">
            <Compass className="h-3.5 w-3.5 text-indigo-600" />
            유입 귀속 감지:
          </span>
          {formatAcquisitionTags(capturedAcquisition).map((tag) => (
            <span key={tag}>{tag}</span>
          ))}
        </div>
      )}

      <div className="flex flex-wrap items-center justify-between gap-4 pt-2 border-t border-slate-100">
        <div className="flex items-center gap-2 text-xs text-slate-500">
          <ShieldCheck className="h-4 w-4 text-emerald-600 shrink-0" />
          <span>제3자 쿠키 없이 세션 기반 유입 귀속만 기록합니다.</span>
        </div>
        <Link
          href="/login"
          data-track-id="public-portal-enter-login"
          className={cn(
            "inline-flex items-center gap-2 rounded-xl px-5 py-2.5 text-xs font-semibold transition",
            buttonClass
          )}
        >
          콘솔 로그인으로 이동
          <ArrowRight className="h-4 w-4" />
        </Link>
      </div>
    </>
  );
}

export function PublicTenantPortalCard({ rawTenantCode }: { readonly rawTenantCode: string }) {
  const { portalView, errorMessage, capturedAcquisition } = usePublicTenantPortal(rawTenantCode);
  const accentStyle = resolvePublicPortalAccentStyle(portalView);

  return (
    <main className="min-h-screen bg-slate-50 flex items-center justify-center px-4 py-12">
      <div className={cn("w-full max-w-2xl rounded-3xl border bg-white p-8 shadow-sm space-y-6", accentStyle.borderClass)}>
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <div className="h-10 w-10 rounded-xl bg-slate-900 text-white flex items-center justify-center">
              <BookCheck className="h-5 w-5" />
            </div>
            <div>
              <p className="text-sm font-bold text-slate-900">Settlebook</p>
              <p className="text-[11px] font-mono text-slate-500">테넌트 공개 진입 포털</p>
            </div>
          </div>
          {portalView && (
            <span className={cn("rounded-full border px-3 py-1 text-[11px] font-mono font-semibold", accentStyle.badgeClass)}>
              {portalView.tenantCode}
            </span>
          )}
        </div>

        {errorMessage ? (
          <div className="rounded-2xl border border-rose-200 bg-rose-50 px-5 py-4 text-sm text-rose-800 space-y-3">
            <p className="font-semibold">{errorMessage}</p>
            <Link
              href="/"
              className="inline-flex items-center gap-1.5 text-xs font-semibold text-rose-900 underline"
            >
              기본 로그인 콘솔로 돌아가기
            </Link>
          </div>
        ) : portalView ? (
          <PortalBody
            portalView={portalView}
            capturedAcquisition={capturedAcquisition}
            buttonClass={accentStyle.buttonClass}
          />
        ) : (
          <div className="py-10 text-center text-xs text-slate-500">테넌트 포털 정보를 불러오는 중입니다...</div>
        )}
      </div>
    </main>
  );
}
