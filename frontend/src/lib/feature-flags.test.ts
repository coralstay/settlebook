// ---
// title: frontend/src/lib/feature-flags.test.ts
// description: '기본 기능 플래그 맵과 비운영 환경 판정 유틸리티 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 운영 기본값에서 개발 전용 베타 플래그가 비활성화되고 prod/production과 dev/staging 환경이
//   정확히 구분되는지 빠르게 회귀 검증한다.
// [동작] DEFAULT_SETTLEBOOK_FEATURES 불변 기본값과 isNonProductionEnvironment 경계 입력을 단언한다.
// [확인] npm --prefix frontend run test -- src/lib/feature-flags.test.ts로 검증한다.
// [한계] 서버 측 @RequiresFeature 403 강제는 백엔드 FeatureFlagServiceTest가 검증한다.

import { describe, expect, it } from "vitest";
import { DEFAULT_SETTLEBOOK_FEATURES, isNonProductionEnvironment } from "@/lib/feature-flags";

describe("feature-flags helpers", () => {
  it("disables dev_beta_analytics by default while enabling core settlement modules", () => {
    expect(DEFAULT_SETTLEBOOK_FEATURES.dashboard_overview).toBe(true);
    expect(DEFAULT_SETTLEBOOK_FEATURES.ledger_explorer).toBe(true);
    expect(DEFAULT_SETTLEBOOK_FEATURES.rule_studio).toBe(true);
    expect(DEFAULT_SETTLEBOOK_FEATURES.reconciliation_audit).toBe(true);
    expect(DEFAULT_SETTLEBOOK_FEATURES.voucher_dispatch).toBe(true);
    expect(DEFAULT_SETTLEBOOK_FEATURES.chaos_simulator).toBe(true);
    expect(DEFAULT_SETTLEBOOK_FEATURES.dev_beta_analytics).toBe(false);
  });

  it("classifies production vs non-production environment labels accurately", () => {
    expect(isNonProductionEnvironment("prod")).toBe(false);
    expect(isNonProductionEnvironment("PRODUCTION")).toBe(false);
    expect(isNonProductionEnvironment(" prod ")).toBe(false);
    expect(isNonProductionEnvironment(null)).toBe(false);
    expect(isNonProductionEnvironment(undefined)).toBe(false);
    expect(isNonProductionEnvironment("")).toBe(false);
    expect(isNonProductionEnvironment("dev")).toBe(true);
    expect(isNonProductionEnvironment("staging")).toBe(true);
    expect(isNonProductionEnvironment("local")).toBe(true);
  });
});
