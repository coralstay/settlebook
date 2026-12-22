// ---
// title: frontend/src/app/tenants/[tenantCode]/page.tsx
// description: '비인증 공개 테넌트 진입 포털(/tenants/[tenantCode]) — UTM·Referrer 유입 캡처 및 로그인 신원 연결 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] B2B 고객사 온보딩 링크나 B2C·B2B2C 외부 캠페인 유입(UTM)을 테넌트 코드별 공개 경로(/tenants/[tenantCode])로
//   수신해 유입 귀속을 기록하고 로그인 직후 신원 연결(Identity Stitching)로 자연스럽게 이어줘야 한다.
//   또한 추후 서브도메인(Host 리라이트)으로 무중단 전환할 수 있는 양방향 문(Two-Way Door) 이음매 역할을 수행한다.
// [동작] GET /api/v1/public/tenants/{tenantCode}로 테넌트 공개 메타데이터를 조회하고, URL의 UTM 매개변수·
//   document.referrer 호스트·sessionStorage 익명 방문자 ID를 POST /api/v1/public/analytics/acquisition으로 기록한다.
// [확인] Playwright 유입 E2E(labs-ux-and-seo.spec.ts) 및 npm --prefix frontend run verify로 검증한다.
// [한계] 공개 포털에는 테넌트 표시명·강조색·진입 안내만 표시하며 내부 정산 수치는 로그인 후 콘솔에서만 조회한다.

"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { ArrowRight, BookCheck, Compass, ShieldCheck } from "lucide-react";
import { apiClient, type BrandAccentToken, type PublicTenantPortalView } from "@/api/client";
import {
  extractAcquisitionFromLocation,
  getOrCreateAnonymousVisitorId,
  type ExtractedAcquisitionAttributes,
} from "@/lib/ux-telemetry/acquisition";
import { classifyViewportBucket } from "@/lib/ux-telemetry/tracker";
import { cn } from "@/lib/format";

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

export default function PublicTenantLandingPage() {
  const routeParams = useParams<{ tenantCode: string }>();
  const rawTenantCode = typeof routeParams.tenantCode === "string" ? routeParams.tenantCode : "";

  const [portalView, setPortalView] = useState<PublicTenantPortalView | null>(null);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [capturedAcquisition, setCapturedAcquisition] = useState<ExtractedAcquisitionAttributes | null>(null);
  const recordedVisitRef = useRef<string | null>(null);

  useEffect(() => {
    if (!rawTenantCode) {
      return;
    }
    const abortController = new AbortController();
    apiClient
      .getPublicTenantPortal(rawTenantCode, abortController.signal)
      .then((loadedPortal) => {
        setPortalView(loadedPortal);
        setErrorMessage(null);
      })
      .catch(() => {
        if (!abortController.signal.aborted) {
          setPortalView(null);
          setErrorMessage("요청하신 테넌트 포털을 찾을 수 없거나 비활성 상태입니다.");
        }
      });
    return () => abortController.abort();
  }, [rawTenantCode]);

  useEffect(() => {
    if (!portalView || typeof window === "undefined") {
      return;
    }
    const visitKey = `${portalView.tenantCode}:${window.location.pathname}${window.location.search}`;
    if (recordedVisitRef.current === visitKey) {
      return;
    }
    recordedVisitRef.current = visitKey;

    const anonymousVisitorId = getOrCreateAnonymousVisitorId();
    const extracted = extractAcquisitionFromLocation(
      window.location.pathname,
      window.location.search,
      document.referrer,
      window.location.origin
    );
    queueMicrotask(() => setCapturedAcquisition(extracted));

    void apiClient
      .recordPublicAcquisition({
        tenantCode: portalView.tenantCode,
        anonymousVisitorId,
        landingRoute: extracted.landingRoute,
        utmSource: extracted.utmSource,
        utmMedium: extracted.utmMedium,
        utmCampaign: extracted.utmCampaign,
        utmContent: extracted.utmContent,
        utmTerm: extracted.utmTerm,
        referrerHost: extracted.referrerHost,
        viewportBucket: classifyViewportBucket(window.innerWidth),
      })
      .catch(() => {
        // Acquisition telemetry never blocks public portal navigation
      });
  }, [portalView]);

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
                  accentStyle.button
                )}
              >
                콘솔 로그인으로 이동
                <ArrowRight className="h-4 w-4" />
              </Link>
            </div>
          </>
        ) : (
          <div className="py-10 text-center text-xs text-slate-500">테넌트 포털 정보를 불러오는 중입니다...</div>
        )}
      </div>
    </main>
  );
}
