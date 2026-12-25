// ---
// title: frontend/src/app/tenants/[tenantCode]/page.tsx
// description: '비인증 공개 테넌트 진입 포털(/tenants/[tenantCode]) 라우트 진입점'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] Next.js 동적 라우트 페이지를 얇은 파라미터 전달 진입점으로 유지하고 포털 UI는 tenants 피처로 위임한다.
// [동작] useParams에서 tenantCode를 추출해 @/features/tenants의 PublicTenantPortalCard에 전달한다.
// [확인] src/app/tenants/[tenantCode]/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 공개 포털에는 테넌트 표시명·강조색·진입 안내만 표시한다.

"use client";

import { useParams } from "next/navigation";
import { PublicTenantPortalCard } from "@/features/tenants";

export default function PublicTenantLandingPage() {
  const routeParams = useParams<{ tenantCode: string }>();
  const rawTenantCode = typeof routeParams.tenantCode === "string" ? routeParams.tenantCode : "";
  return <PublicTenantPortalCard rawTenantCode={rawTenantCode} />;
}
