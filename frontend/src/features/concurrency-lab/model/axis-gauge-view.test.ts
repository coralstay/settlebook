// ---
// title: frontend/src/features/concurrency-lab/model/axis-gauge-view.test.ts
// description: '동시성 4축 고정 게이지 헤더 뷰 모델 매퍼(buildAxisGaugeView) 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 대기 상태(null)·통과 상태(PASS)·위반 상태(FAIL) 3가지 게이지 표시 모델 변환을 UI 없이 검증한다.
// [동작] null 결과, 정합 통과 결과, 정합 위반 결과 입력에 대한 배지·요약·실패 플래그를 단언한다.
// [확인] npm --prefix frontend run test -- src/features/concurrency-lab/model/axis-gauge-view.test.ts
// [한계] 실제 색상 토큰 렌더링은 AxisGaugeHeader 컴포넌트 테스트가 담당한다.

import { describe, expect, it } from "vitest";
import type { ConcurrencyLabVariantResultView } from "@/api/client";
import { buildAxisGaugeView } from "./axis-gauge-view";

function sampleResult(passed: boolean, violations: number): ConcurrencyLabVariantResultView {
  return {
    experimentId: "EXP1",
    variant: "B",
    variantTitle: "B안 · 비관적 잠금",
    controlStrategy: "SELECT FOR UPDATE",
    weightFocus: "일관성 우선",
    durationMs: 120,
    axes: {
      consistencyPassed: passed,
      consistencyViolations: violations,
      consistencySummary: passed ? "정합 일치" : "중복 차감 발생",
      throughputOpsPerSec: 185,
      throughputSummary: "초당 185건",
      latencyP50Ms: 12,
      latencyP95Ms: 28,
      latencySummary: "p95 28ms",
      simplicityGrade: "MEDIUM",
      simplicitySummary: "트랜잭션 락",
    },
    rawMetrics: {},
    observations: [],
  };
}

describe("buildAxisGaugeView", () => {
  it("returns standby placeholders when focusedResult is null", () => {
    const view = buildAxisGaugeView("C", null);
    expect(view.variantTitle).toBe("C안");
    expect(view.consistencyFailed).toBe(false);
    expect(view.consistencyBadge).toBe("대기");
    expect(view.throughputBadge).toBe("-");
  });

  it("formats PASS and FAIL badges with violation count and throughput/latency units", () => {
    const passView = buildAxisGaugeView("B", sampleResult(true, 0));
    expect(passView.consistencyFailed).toBe(false);
    expect(passView.consistencyBadge).toBe("PASS · 0위반");
    expect(passView.throughputBadge).toBe("185건/초");
    expect(passView.latencyBadge).toBe("p95 28ms");

    const failView = buildAxisGaugeView("B", sampleResult(false, 4));
    expect(failView.consistencyFailed).toBe(true);
    expect(failView.consistencyBadge).toBe("FAIL · 4위반");
  });
});
