// ---
// title: frontend/src/features/tenants/model/public-portal-view.test.ts
// description: 'tenants 공개 포털 순수 모델(resolvePublicPortalAccentStyle·buildPublicPortalVisitKey·formatAcquisitionTags) 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] tenants/model 계층의 강조색 기본값 폴백, 방문 중복 키 조합, 유입 귀속 태그 생성을 순수 단위 테스트로 고정한다.
// [동작] null/설정 포털 강조색 반환, 경로+쿼리 방문 키 생성, 선택 필드(utmCampaign/referrerHost) 포함·생략 케이스를 단언한다.
// [확인] npm --prefix frontend run test -- src/features/tenants/model/public-portal-view.test.ts
// [한계] 실제 공개 포털 렌더링과 API 호출은 tenants/[tenantCode]/page.test.tsx가 검증한다.

import { describe, expect, it } from "vitest";
import type { PublicTenantPortalView } from "@/api/types";
import { BRAND_ACCENT_STYLE_BY_TOKEN } from "@/lib/brand-accent-palette";
import {
  buildPublicPortalVisitKey,
  formatAcquisitionTags,
  resolvePublicPortalAccentStyle,
} from "@/features/tenants/model/public-portal-view";

describe("public-portal-view", () => {
  it("falls back to indigo accent when portal view is null and matches configured brand accent", () => {
    expect(resolvePublicPortalAccentStyle(null)).toEqual(BRAND_ACCENT_STYLE_BY_TOKEN.indigo);

    const emeraldPortal: PublicTenantPortalView = {
      tenantCode: "CHICKEN_KING",
      tenantName: "치킨킹",
      brandAccentToken: "emerald",
      landingHeadline: "치킨킹 정산 포털",
      landingSubheadline: "매출과 수수료를 투명하게 확인하세요.",
      active: true,
    };
    expect(resolvePublicPortalAccentStyle(emeraldPortal)).toEqual(BRAND_ACCENT_STYLE_BY_TOKEN.emerald);
  });

  it("builds deterministic visit key and formats optional acquisition attributes", () => {
    expect(buildPublicPortalVisitKey("CHICKEN_KING", "/tenants/chicken-king", "?utm_source=naver")).toBe(
      "CHICKEN_KING:/tenants/chicken-king?utm_source=naver"
    );

    expect(
      formatAcquisitionTags({
        landingRoute: "/tenants/chicken-king",
        utmSource: "naver",
        utmMedium: "cpc",
        utmCampaign: "winter_launch",
        utmContent: null,
        utmTerm: null,
        referrerHost: "search.naver.com",
      })
    ).toEqual(["source=naver", "medium=cpc", "campaign=winter_launch", "referrer=search.naver.com"]);

    expect(
      formatAcquisitionTags({
        landingRoute: "/tenants/chicken-king",
        utmSource: "direct",
        utmMedium: "none",
        utmCampaign: null,
        utmContent: null,
        utmTerm: null,
        referrerHost: null,
      })
    ).toEqual(["source=direct", "medium=none"]);
  });
});
