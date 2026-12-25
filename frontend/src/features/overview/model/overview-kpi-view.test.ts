// ---
// title: frontend/src/features/overview/model/overview-kpi-view.test.ts
// description: '대시보드 대사 카드 및 회로 차단기 카드 널 안전 뷰 모델 매퍼 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 대사 결과와 회로 차단기 상태가 null·MATCHED·MISMATCHED·OPEN·CLOSED일 때의 표시 모델을 독립 검증한다.
// [동작] buildReconCardView와 buildBreakerCardView의 경계 입력별 출력을 단언한다.
// [확인] npm --prefix frontend run test -- src/features/overview/model/overview-kpi-view.test.ts
// [한계] 통화 포맷 세부 규칙은 src/lib/format.test.ts에서 별도 검증한다.

import { describe, expect, it } from "vitest";
import type { CircuitBreakerStatus, ReconciliationRunView } from "@/api/client";
import { buildBreakerCardView, buildReconCardView } from "./overview-kpi-view";

describe("overview-kpi-view", () => {
  it("handles null, MATCHED, and MISMATCHED reconciliation snapshots", () => {
    expect(buildReconCardView(null)).toEqual({
      isMismatched: false,
      isMatched: false,
      headline: "실행 이력 없음",
      statusBadge: null,
      subtitle: "3자 대사 탭에서 실행 가능",
    });

    const matchedRun = {
      status: "MATCHED",
      discrepancyKrw: 0,
      businessDate: "2026-12-25",
    } as ReconciliationRunView;
    expect(buildReconCardView(matchedRun)).toEqual({
      isMismatched: false,
      isMatched: true,
      headline: "0원",
      statusBadge: "MATCHED",
      subtitle: "기준 영업일 2026-12-25",
    });

    const mismatchedRun = {
      status: "MISMATCHED",
      discrepancyKrw: 3500,
      businessDate: "2026-12-25",
    } as ReconciliationRunView;
    const mismatchedView = buildReconCardView(mismatchedRun);
    expect(mismatchedView.isMismatched).toBe(true);
    expect(mismatchedView.headline).toBe("3,500원");
  });

  it("handles null, CLOSED, and OPEN circuit breaker snapshots", () => {
    expect(buildBreakerCardView(null)).toEqual({
      isClosed: false,
      stateLabel: "LOADING",
      callsSummary: "성공 0 · 실패 0 · 차단 0",
    });

    const openStatus = {
      state: "OPEN",
      successfulCalls: 10,
      failedCalls: 5,
      notPermittedCalls: 2,
    } as CircuitBreakerStatus;
    expect(buildBreakerCardView(openStatus)).toEqual({
      isClosed: false,
      stateLabel: "OPEN",
      callsSummary: "성공 10 · 실패 5 · 차단 2",
    });

    const closedStatus = { ...openStatus, state: "CLOSED" } as CircuitBreakerStatus;
    expect(buildBreakerCardView(closedStatus).isClosed).toBe(true);
  });
});
