// ---
// title: frontend/src/features/tenants/hooks/use-public-tenant-portal.ts
// description: '비인증 공개 테넌트 포털 메타데이터 조회 및 UTM·Referrer 유입 귀속 기록 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] tenants/[tenantCode]/page.tsx에서 공개 포털 조회와 유입 텔레메트리 부수효과를 분리해
//   페이지 컴포넌트의 순환 복잡도와 책임을 최소화한다.
// [동작] 테넌트 코드로 공개 메타데이터를 로드하고, 최초 로드 시 세션 방문자 ID와 UTM·Referrer를
//   백엔드 공개 유입 수집 API로 비동기 기록한다.
// [확인] e2e/labs-ux-and-seo.spec.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 유입 수집 실패는 공개 포털 탐색을 차단하지 않기 위해 무시한다.

"use client";

import { useEffect, useRef, useState } from "react";
import { apiClient, type PublicTenantPortalView } from "@/api/client";
import { buildPublicPortalVisitKey } from "@/features/tenants/model/public-portal-view";
import {
  extractAcquisitionFromLocation,
  getOrCreateAnonymousVisitorId,
  type ExtractedAcquisitionAttributes,
} from "@/lib/ux-telemetry/acquisition";
import { classifyViewportBucket } from "@/lib/ux-telemetry/tracker";

export function usePublicTenantPortal(rawTenantCode: string) {
  const [portalView, setPortalView] = useState<PublicTenantPortalView | null>(null);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [capturedAcquisition, setCapturedAcquisition] =
    useState<ExtractedAcquisitionAttributes | null>(null);
  const recordedVisitRef = useRef<string | null>(null);
  const requestSequenceRef = useRef(0);

  useEffect(() => {
    if (!rawTenantCode) {
      return;
    }
    const requestSequence = requestSequenceRef.current + 1;
    requestSequenceRef.current = requestSequence;
    const abortController = new AbortController();
    apiClient
      .getPublicTenantPortal(rawTenantCode, abortController.signal)
      .then((loadedPortal) => {
        if (!abortController.signal.aborted && requestSequence === requestSequenceRef.current) {
          setPortalView(loadedPortal);
          setErrorMessage(null);
        }
      })
      .catch(() => {
        if (!abortController.signal.aborted && requestSequence === requestSequenceRef.current) {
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
    const visitKey = buildPublicPortalVisitKey(
      portalView.tenantCode,
      window.location.pathname,
      window.location.search
    );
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
    let cancelled = false;
    queueMicrotask(() => {
      if (!cancelled) {
        setCapturedAcquisition(extracted);
      }
    });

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
    return () => {
      cancelled = true;
    };
  }, [portalView]);

  return { portalView, errorMessage, capturedAcquisition };
}
