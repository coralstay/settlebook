// ---
// title: frontend/src/lib/brand-accent-palette.ts
// description: '테넌트 UI 프로필과 공개 포털이 공유하는 허용 브랜드 강조색 5종 단일 정본 팔레트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 관리자 UI 프로필 설정 탭과 비인증 공개 테넌트 포털에 중복 정의되어 있던 5종 강조색 토큰
//   (indigo/emerald/sky/amber/rose)의 스타일 매핑을 단일 정본으로 통합한다.
// [동작] BRAND_ACCENT_PALETTE 옵션 목록과 토큰별 badge/button/border/dotClass 조회 맵을 제공한다.
// [확인] src/app/admin/page.test.tsx 및 src/app/tenants/[tenantCode]/page.test.tsx로 검증한다.
// [한계] 백엔드 TenantUiProfileEntity가 허용하는 5개 토큰 범위 안에서만 스타일을 제공한다.

import type { BrandAccentToken } from "@/api/types";

export interface BrandAccentOption {
  readonly token: BrandAccentToken;
  readonly label: string;
  readonly dotClass: string;
  readonly badgeClass: string;
  readonly buttonClass: string;
  readonly borderClass: string;
}

export const BRAND_ACCENT_STYLE_BY_TOKEN: Readonly<Record<BrandAccentToken, BrandAccentOption>> = {
  indigo: {
    token: "indigo",
    label: "Indigo (기본)",
    dotClass: "bg-indigo-600",
    badgeClass: "bg-indigo-100 text-indigo-800 border-indigo-200",
    buttonClass: "bg-indigo-600 hover:bg-indigo-700 text-white",
    borderClass: "border-indigo-200",
  },
  emerald: {
    token: "emerald",
    label: "Emerald",
    dotClass: "bg-emerald-600",
    badgeClass: "bg-emerald-100 text-emerald-800 border-emerald-200",
    buttonClass: "bg-emerald-600 hover:bg-emerald-700 text-white",
    borderClass: "border-emerald-200",
  },
  sky: {
    token: "sky",
    label: "Sky",
    dotClass: "bg-sky-600",
    badgeClass: "bg-sky-100 text-sky-800 border-sky-200",
    buttonClass: "bg-sky-600 hover:bg-sky-700 text-white",
    borderClass: "border-sky-200",
  },
  amber: {
    token: "amber",
    label: "Amber",
    dotClass: "bg-amber-600",
    badgeClass: "bg-amber-100 text-amber-800 border-amber-200",
    buttonClass: "bg-amber-600 hover:bg-amber-700 text-white",
    borderClass: "border-amber-200",
  },
  rose: {
    token: "rose",
    label: "Rose",
    dotClass: "bg-rose-600",
    badgeClass: "bg-rose-100 text-rose-800 border-rose-200",
    buttonClass: "bg-rose-600 hover:bg-rose-700 text-white",
    borderClass: "border-rose-200",
  },
};

export const BRAND_ACCENT_OPTIONS: readonly BrandAccentOption[] = [
  BRAND_ACCENT_STYLE_BY_TOKEN.indigo,
  BRAND_ACCENT_STYLE_BY_TOKEN.emerald,
  BRAND_ACCENT_STYLE_BY_TOKEN.sky,
  BRAND_ACCENT_STYLE_BY_TOKEN.amber,
  BRAND_ACCENT_STYLE_BY_TOKEN.rose,
];
