// ---
// title: frontend/src/lib/feature-flags.ts
// description: '기본 기능 플래그 맵과 비운영 환경 판정 순수 헬퍼 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] /api/v1/capabilities 응답 수신 전 기본 기능 플래그 맵과 DEV PREVIEW 배지 판정 로직을
//   사용되지 않는 래퍼 컴포넌트 없이 공용 순수 유틸리티로 분리해 공유 계층의 응집도를 높인다.
// [동작] DEFAULT_SETTLEBOOK_FEATURES 기본 맵과 prod/production 이외 환경을 판정하는 isNonProductionEnvironment()를 제공한다.
// [확인] src/lib/feature-flags.test.ts 및 src/app/_components/console-shell.test.tsx로 검증한다.
// [한계] UI 분기용 기본값이며 실제 권한·기능 차단은 백엔드 @RequiresFeature 인터셉터가 강제한다.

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
  if (!environment) {
    return false;
  }
  const normalizedEnvironment = environment.trim().toLowerCase();
  return normalizedEnvironment !== "prod" && normalizedEnvironment !== "production";
}
