// ---
// title: frontend/src/app/tenants/[tenantCode]/page.tsx
// description: '비인증 공개 테넌트 진입 포털(/tenants/[tenantCode]) — UTM·Referrer 유입 캡처 및 로그인 신원 연결 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 공개 테넌트 진입 포털의 데이터·유입 수집 부수효과를 usePublicTenantPortal로 위임하고
//   페이지를 선언적 브랜딩·진입 카드 렌더링에 집중시킨다.
// [동작] usePublicTenantPortal 결과를 받아 브랜드 강조색·유입 귀속 배지·콘솔 로그인 이동 링크를 표시한다.
// [확인] Playwright 유입 E2E(labs-ux-and-seo.spec.ts) 및 npm --prefix frontend run verify로 검증한다.
// [한계] 공개 포털에는 테넌트 표시명·강조색·진입 안내만 표시하며 내부 정산 수치는 로그인 후 콘솔에서만 조회한다.

"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { ArrowRight, BookCheck, Compass, ShieldCheck } from "lucide-react";
import type { BrandAccentToken, PublicTenantPortalView } from "@/api/client";
import { usePublicTenantPortal } from "@/components/tenants/use-public-tenant-portal";
import { cn } from "@/lib/format";
import type { ExtractedAcquisitionAttributes } from "@/lib/ux-telemetry/acquisition";

const ACCENT_STYLE_BY_TOKEN: Record<BrandAccentToken, { badge: string; button: string; border: string }> = {
  indigo: {
    badge: "bg-indigo-100 text-indigo-800 border-indigo-200",
    button: "bg-indigo-600 hover:bg-indigo-700 text-white",
    border: "border-indigo-200",
  },
  emerald: {
    badge: "bg-emerald-100 text-emerald-800 border-emerald-200",
    button: "bg-emerald-600 hover:bg-emerald-700 text-white",
    border: "border-emerald-200",
  },
  sky: {
    badge: "bg-sky-100 text-sky-800 border-sky-200",
    button: "bg-sky-600 hover:bg-sky-700 text-white",
    border: "border-sky-200",
  },
  amber: {
    badge: "bg-amber-100 text-amber-800 border-amber-200",
    button: "bg-amber-600 hover:bg-amber-700 text-white",
    border: "border-amber-200",
  },
  rose: {
    badge: "bg-rose-100 text-rose-800 border-rose-200",
    button: "bg-rose-600 hover:bg-rose-700 text-white",
    border: "border-rose-200",
  },
};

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

      {capturedAcquisition && (
        <div className="rounded-2xl border border-slate-200 bg-slate-50 px-4 py-3 text-xs text-slate-600 flex flex-wrap items-center gap-3 font-mono">
          <span className="inline-flex items-center gap-1 font-semibold text-slate-800">
            <Compass className="h-3.5 w-3.5 text-indigo-600" />
            유입 귀속 감지:
          </span>
          <span>source={capturedAcquisition.utmSource}</span>
          <span>medium={capturedAcquisition.utmMedium}</span>
          {capturedAcquisition.utmCampaign && <span>campaign={capturedAcquisition.utmCampaign}</span>}
          {capturedAcquisition.referrerHost && <span>referrer={capturedAcquisition.referrerHost}</span>}
        </div>
      )}

      <div className="flex flex-wrap items-center justify-between gap-4 pt-2 border-t border-slate-100">
        <div className="flex items-center gap-2 text-xs text-slate-500">
          <ShieldCheck className="h-4 w-4 text-emerald-600 shrink-0" />
          <span>제3자 쿠키 없이 세션 기반 유입 귀속만 기록합니다.</span>
        </div>
        <Link
          href="/"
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

export default function PublicTenantLandingPage() {
  const routeParams = useParams<{ tenantCode: string }>();
  const rawTenantCode = typeof routeParams.tenantCode === "string" ? routeParams.tenantCode : "";
  const { portalView, errorMessage, capturedAcquisition } = usePublicTenantPortal(rawTenantCode);
  const accentStyle = ACCENT_STYLE_BY_TOKEN[portalView?.brandAccentToken ?? "indigo"];

  return (
    <main className="min-h-screen bg-slate-50 flex items-center justify-center px-4 py-12">
      <div className={cn("w-full max-w-2xl rounded-3xl border bg-white p-8 shadow-sm space-y-6", accentStyle.border)}>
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
            <span className={cn("rounded-full border px-3 py-1 text-[11px] font-mono font-semibold", accentStyle.badge)}>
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
            buttonClass={accentStyle.button}
          />
        ) : (
          <div className="py-10 text-center text-xs text-slate-500">테넌트 포털 정보를 불러오는 중입니다...</div>
        )}
      </div>
    </main>
  );
}
