// ---
// title: frontend/src/features/tenants/model/public-portal-view.ts
// description: '공개 테넌트 포털 강조색 스타일 해석·방문 중복 방지 키·유입 귀속 배지 포맷 순수 모델'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 파일 수가 적은 tenants 기능에도 components/hooks/model 세그먼트를 균일 적용해
//   강조색 스타일 선택과 유입 귀속 표시 모델을 리액트 컴포넌트/훅에서 분리한다.
// [동작] resolvePublicPortalAccentStyle, buildPublicPortalVisitKey, formatAcquisitionTags 순수 함수를 제공한다.
// [확인] src/features/tenants/model/public-portal-view.test.ts 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 공개 포털 메타데이터 조회와 유입 API 전송은 usePublicTenantPortal 훅이 담당한다.

import type { PublicTenantPortalView } from "@/api/types";
import { BRAND_ACCENT_STYLE_BY_TOKEN, type BrandAccentOption } from "@/lib/brand-accent-palette";
import type { ExtractedAcquisitionAttributes } from "@/lib/ux-telemetry/acquisition";

export function resolvePublicPortalAccentStyle(portalView: PublicTenantPortalView | null): BrandAccentOption {
  return BRAND_ACCENT_STYLE_BY_TOKEN[portalView?.brandAccentToken ?? "indigo"];
}

export function buildPublicPortalVisitKey(tenantCode: string, pathname: string, search: string): string {
  return `${tenantCode}:${pathname}${search}`;
}

export function formatAcquisitionTags(acquisition: ExtractedAcquisitionAttributes): readonly string[] {
  const tags = [`source=${acquisition.utmSource}`, `medium=${acquisition.utmMedium}`];
  if (acquisition.utmCampaign) {
    tags.push(`campaign=${acquisition.utmCampaign}`);
  }
  if (acquisition.referrerHost) {
    tags.push(`referrer=${acquisition.referrerHost}`);
  }
  return tags;
}
