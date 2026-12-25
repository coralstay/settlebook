// ---
// title: frontend/src/features/concurrency-lab/model/axis-gauge-view.ts
// description: '동시성 4축 고정 게이지 헤더의 널 안전 표시 모델을 계산하는 순수 뷰 모델 매퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] AxisGaugeHeader 컴포넌트 내부의 반복된 널 체크·옵셔널 체이닝(CC 20)을 순수 함수 1개로 투영해
//   고정 헤더 프레젠테이션 컴포넌트의 순환 복잡도를 4 이하로 낮춘다.
// [동작] focusedResult가 null이면 대기 문구와 대시를, 존재하면 4축 요약·배지 문자열을 계산한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 지표 단위는 건/초, ms, 한국어 단순성 등급 문자열로 고정된다.

import type {
  ConcurrencyLabVariantResultView,
  SingleConcurrencyLabVariantId,
} from "@/api/client";
import { simplicityGradeLabel } from "@/features/concurrency-lab/model/concurrency-lab-catalog";

export interface AxisGaugeViewModel {
  readonly variantTitle: string;
  readonly consistencyFailed: boolean;
  readonly consistencyBadge: string;
  readonly consistencySummary: string;
  readonly throughputBadge: string;
  readonly throughputSummary: string;
  readonly latencyBadge: string;
  readonly latencySummary: string;
  readonly simplicityBadge: string;
  readonly simplicitySummary: string;
}

export function buildAxisGaugeView(
  focusedVariant: SingleConcurrencyLabVariantId,
  focusedResult: ConcurrencyLabVariantResultView | null
): AxisGaugeViewModel {
  if (focusedResult === null) {
    return {
      variantTitle: `${focusedVariant}안`,
      consistencyFailed: false,
      consistencyBadge: "대기",
      consistencySummary: "실험을 실행하거나 기준 결과를 확인하세요.",
      throughputBadge: "-",
      throughputSummary: "-",
      latencyBadge: "-",
      latencySummary: "-",
      simplicityBadge: "-",
      simplicitySummary: "-",
    };
  }
  const { axes } = focusedResult;
  return {
    variantTitle: focusedResult.variantTitle,
    consistencyFailed: !axes.consistencyPassed,
    consistencyBadge: axes.consistencyPassed
      ? "PASS · 0위반"
      : `FAIL · ${axes.consistencyViolations}위반`,
    consistencySummary: axes.consistencySummary,
    throughputBadge: `${axes.throughputOpsPerSec}건/초`,
    throughputSummary: axes.throughputSummary,
    latencyBadge: `p95 ${axes.latencyP95Ms}ms`,
    latencySummary: axes.latencySummary,
    simplicityBadge: simplicityGradeLabel(axes.simplicityGrade),
    simplicitySummary: axes.simplicitySummary,
  };
}
