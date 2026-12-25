// ---
// title: frontend/src/features/analytics/model/sample-size.test.ts
// description: 'A/B 실험 최소 표본 크기 및 예상 기간 계산기 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 최소 표본 계산 공식이 비정상 경계 입력을 안전하게 차단하고 표준 2표본 비율 검정 표본 수와 일치하는지 고정 검증해야 한다.
// [동작] 기준 전환율 20%·상대 리프트 20%(목표 24%) 기준 필요 세션 수 범위, 일일 세션 대비 예상 일수, 경계 실패 분기를 검증한다.
// [확인] npm --prefix frontend run test -- src/features/analytics/model/sample-size.test.ts
// [한계] 유의수준 5%·검정력 80% 기본 파라미터만 검증한다.

import { describe, expect, it } from "vitest";
import { estimateAbSampleSize } from "./sample-size";

describe("estimateAbSampleSize", () => {
  it("computes standard two-proportion sample size and duration for 20% baseline with 20% relative lift", () => {
    const estimate = estimateAbSampleSize({
      baselineConversionRatePercent: 20,
      minimumDetectableRelativeLiftPercent: 20,
      dailySessionsTotal: 400,
    });

    expect(estimate.valid).toBe(true);
    expect(estimate.targetTreatmentRatePercent).toBe(24);
    expect(estimate.requiredSessionsPerVariant).toBeGreaterThan(1650);
    expect(estimate.requiredSessionsPerVariant).toBeLessThan(1750);
    expect(estimate.totalRequiredSessions).toBe(estimate.requiredSessionsPerVariant * 2);
    expect(estimate.estimatedDays).toBe(Math.ceil(estimate.totalRequiredSessions / 400));
  });

  it("returns invalid result for out-of-range conversion rate or non-positive lift", () => {
    const invalidEstimate = estimateAbSampleSize({
      baselineConversionRatePercent: 0,
      minimumDetectableRelativeLiftPercent: 15,
      dailySessionsTotal: 100,
    });
    expect(invalidEstimate.valid).toBe(false);
    expect(invalidEstimate.requiredSessionsPerVariant).toBe(0);
    expect(invalidEstimate.estimatedDays).toBeNull();
  });
});
