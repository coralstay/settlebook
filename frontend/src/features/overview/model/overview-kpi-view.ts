// ---
// title: frontend/src/features/overview/model/overview-kpi-view.ts
// description: '대시보드 KPI 카드의 대사 결과·회로 차단기 널 안전 표현 상태를 계산하는 순수 뷰 모델 매퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] OverviewKpiCards 컴포넌트 내부에 산재한 옵셔널 체이닝·널 병합 분기를 순수 뷰 모델 함수로 한 번에
//   투영해 JSX 프레젠테이션 컴포넌트의 순환 복잡도를 4 이하로 낮춘다.
// [동작] ReconciliationRunView와 CircuitBreakerStatus의 널 가능성을 단일 판별로 해소해 표시 문자열과
//   상태 배지 스타일 플래그를 반환한다.
// [확인] src/features/overview/components/overview-components.test.tsx로 검증한다.
// [한계] 통화 포맷은 KRW 원화 기준(formatKrw)으로 고정된다.

import type { CircuitBreakerStatus, ReconciliationRunView } from "@/api/client";
import { formatKrw } from "@/lib/format";

export interface ReconCardViewModel {
  readonly isMismatched: boolean;
  readonly isMatched: boolean;
  readonly headline: string;
  readonly statusBadge: string | null;
  readonly subtitle: string;
}

export interface BreakerCardViewModel {
  readonly isClosed: boolean;
  readonly stateLabel: string;
  readonly callsSummary: string;
}

export function buildReconCardView(latestRecon: ReconciliationRunView | null): ReconCardViewModel {
  if (latestRecon === null) {
    return {
      isMismatched: false,
      isMatched: false,
      headline: "실행 이력 없음",
      statusBadge: null,
      subtitle: "3자 대사 탭에서 실행 가능",
    };
  }
  return {
    isMismatched: latestRecon.status === "MISMATCHED",
    isMatched: latestRecon.status === "MATCHED",
    headline: formatKrw(latestRecon.discrepancyKrw),
    statusBadge: latestRecon.status,
    subtitle: `기준 영업일 ${latestRecon.businessDate}`,
  };
}

export function buildBreakerCardView(circuitBreaker: CircuitBreakerStatus | null): BreakerCardViewModel {
  if (circuitBreaker === null) {
    return {
      isClosed: false,
      stateLabel: "LOADING",
      callsSummary: "성공 0 · 실패 0 · 차단 0",
    };
  }
  return {
    isClosed: circuitBreaker.state === "CLOSED",
    stateLabel: circuitBreaker.state,
    callsSummary: `성공 ${circuitBreaker.successfulCalls} · 실패 ${circuitBreaker.failedCalls} · 차단 ${circuitBreaker.notPermittedCalls}`,
  };
}
