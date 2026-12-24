// ---
// title: frontend/src/components/providers/feature-gate.tsx
// description: '서버 /api/v1/capabilities 응답 기반으로 환경·역할·테넌트별 UI 기능 노출을 제어하는 FeatureGate 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] 단일 수동 배포 프론트엔드에서 외부 운영 화면과 개발 화면, 그리고 테넌트·유저별 맞춤 화면을
//   안전하게 분리하기 위해 서버 capabilities 맵을 기준으로 선언적 게이트 컴포넌트를 제공한다.
// [동작] useAuth()의 hasFeature() 또는 직접 전달된 features 맵으로 자식 컴포넌트 렌더링 여부를 결정한다.
// [확인] frontend/src/components/feature-gate.test.tsx 및 Next.js 프로덕션 빌드로 검증한다.
// [한계] UI 숨김은 사용자 경험 분기용이며 실제 API 차단은 백엔드 @RequiresFeature 인터셉터가 강제한다.

"use client";

import type { ReactNode } from "react";
import type { SettlebookFeatureKey } from "@/api/types";

export const DEFAULT_SETTLEBOOK_FEATURES: Readonly<Record<SettlebookFeatureKey, boolean>> = {
  dashboard_overview: true,
  ledger_explorer: true,
  rule_studio: true,
  reconciliation_audit: true,
  voucher_dispatch: true,
  chaos_simulator: true,
  dev_beta_analytics: false,
};

export function isNonProductionEnvironment(environment: string | null | undefined): boolean {
  if (!environment) return false;
  const normalized = environment.trim().toLowerCase();
  return normalized !== "prod" && normalized !== "production";
}

export interface FeatureGateProps {
  features: Readonly<Record<string, boolean>>;
  feature: SettlebookFeatureKey;
  fallback?: ReactNode;
  children: ReactNode;
}

export function FeatureGate({ features, feature, fallback = null, children }: FeatureGateProps) {
  if (!features[feature]) {
    return <>{fallback}</>;
  }
  return <>{children}</>;
}
