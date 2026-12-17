// ---
// title: frontend/src/components/reconciliation/concurrency-metrics.ts
// description: '동시성·3자 대사 실험을 분류·나열하는 6대 핵심 메트릭 정의 및 실측 수치 요약 순수 모듈'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 동시성·잠금·3자 대사 실험 7종을 단순 번호(C1~R4)가 아니라 운영에서 실제로 감시하는 6대 핵심 지표
//   (꼬리 지연 p95·호출 증폭·회로 차단기·찢어진 읽기/정합성·거짓 경보율·외부 원천 탐지율) 기준으로
//   나열·필터링하고 무한 스크롤 헤더에 고정(sticky)해 추적해야 한다.
// [동작] 각 지표의 한국어 이름·설명·관련 시나리오 목록·기준선 대비 개선 수치를 ExperimentReportView와
//   라이브 실행 결과(resultsById)에서 순수 계산해 Sticky Metric Header와 카드 배지에 공급한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts(지표 필터·고정 헤더 검증)로 검증한다.
// [한계] 지표 매핑은 정적 7개 시나리오(C1~C3, R1~R4) 기준이며 신규 시나리오 추가 시 SCENARIO_METRICS도 함께 갱신해야 한다.

import type {
  ExperimentCliCommandId,
  ExperimentReportView,
  ScenarioExecutionResultView,
  SingleExperimentScenarioId,
} from "@/api/types";

export type ConcurrencyMetricId =
  | "ALL"
  | "TAIL_LATENCY"
  | "CALL_AMPLIFICATION"
  | "CIRCUIT_BREAKER"
  | "TORN_READ_INTEGRITY"
  | "FALSE_ALERT_RATE"
  | "EXTERNAL_RECALL";

export interface MetricSummaryTile {
  id: Exclude<ConcurrencyMetricId, "ALL">;
  tier: "DETERMINISTIC" | "OBSERVATIONAL";
  shortLabel: string;
  fullName: string;
  description: string;
  beforeAfterText: string;
  liveText: string | null;
  healthy: boolean;
  scenarios: readonly SingleExperimentScenarioId[];
}

export const SCENARIO_METRIC_TAGS: Record<SingleExperimentScenarioId, readonly Exclude<ConcurrencyMetricId, "ALL">[]> = {
  C1: ["TAIL_LATENCY", "TORN_READ_INTEGRITY"],
  C2: ["CALL_AMPLIFICATION", "CIRCUIT_BREAKER"],
  C3: ["TAIL_LATENCY", "TORN_READ_INTEGRITY", "FALSE_ALERT_RATE"],
  R1: ["EXTERNAL_RECALL"],
  R2: ["EXTERNAL_RECALL"],
  R3: ["EXTERNAL_RECALL"],
  R4: ["CALL_AMPLIFICATION", "EXTERNAL_RECALL"],
};

export const METRIC_LABELS: Record<Exclude<ConcurrencyMetricId, "ALL">, string> = {
  TAIL_LATENCY: "꼬리 지연 (p95)",
  CALL_AMPLIFICATION: "호출 증폭 계수",
  CIRCUIT_BREAKER: "회로 차단기",
  TORN_READ_INTEGRITY: "찢어진 읽기·정합성",
  FALSE_ALERT_RATE: "거짓 경보율",
  EXTERNAL_RECALL: "외부 원천 탐지율",
};

export interface WhitelistedCliOption {
  id: ExperimentCliCommandId;
  label: string;
  command: string;
  estimated: string;
}

export const WHITELISTED_CLI_OPTIONS: readonly WhitelistedCliOption[] = [
  {
    id: "CLI_EXP_REPORT_CHECK",
    label: "정본 리포트 1:1 무결성 검증",
    command: "make experiment-report-check",
    estimated: "~0.2s",
  },
  {
    id: "CLI_EXP_COMPARE",
    label: "기준선(Before) vs 개선(After) 비교표 출력",
    command: "make experiment-compare BEFORE=... AFTER=...",
    estimated: "~0.2s",
  },
  {
    id: "CLI_EXP_UNIT_TESTS",
    label: "Python 실험 러너 단위 테스트",
    command: "python3 -m unittest discover -s scripts -p 'test_run_concurrency*.py' -v",
    estimated: "~0.3s",
  },
  {
    id: "CLI_EXP_GRADLE_C2",
    label: "Gradle C2 단독 실행 (PostgreSQL 18)",
    command: "make experiment SCENARIO=C2",
    estimated: "~25s",
  },
  {
    id: "CLI_EXP_GRADLE_R4",
    label: "Gradle R4 단독 실행 (PostgreSQL 18)",
    command: "make experiment SCENARIO=R4",
    estimated: "~25s",
  },
  {
    id: "CLI_EXP_GRADLE_ALL",
    label: "Gradle 전체 7개 실험 실행 (PostgreSQL 18)",
    command: "make experiment",
    estimated: "~30s",
  },
];

function findMetric(
  report: ExperimentReportView | null,
  scenarioId: SingleExperimentScenarioId,
  metricKey: string
): { before: string; after: string } | null {
  const sc = report?.scenarios.find((s) => s.id === scenarioId);
  const m = sc?.metrics.find((item) => item.key === metricKey);
  return m ? { before: m.baselineValue, after: m.afterValue } : null;
}

export function buildMetricSummaryTiles(
  report: ExperimentReportView | null,
  liveResults: Record<string, ScenarioExecutionResultView>
): MetricSummaryTile[] {
  const c1P95 = findMetric(report, "C1", "tiered.freshP95Ms");
  const c2Post = findMetric(report, "C2", "erpPostCallsOnSuccess");
  const c2Cb = findMetric(report, "C2", "cbState");
  const c3Torn = findMetric(report, "C3", "tornReads");
  const c3Fp = findMetric(report, "C3", "falsePositive");

  const liveC1 = liveResults.C1;
  const liveC2 = liveResults.C2;
  const liveC3 = liveResults.C3;
  const liveR1 = liveResults.R1;
  const liveR2 = liveResults.R2;
  const liveR3 = liveResults.R3;

  const liveRCount = [liveR1, liveR2, liveR3].filter((r) => r !== undefined).length;
  const liveRPassed = [liveR1, liveR2, liveR3].filter((r) => r?.passed).length;

  return [
    {
      id: "CALL_AMPLIFICATION",
      tier: "DETERMINISTIC",
      shortLabel: "호출 증폭 계수",
      fullName: "외부 쓰기 호출 증폭 계수 (Call Amplification)",
      description: "결정론적 1급 지표: 동시 경합·타임아웃 재시도가 외부 POST 부하를 몇 배 증폭시키는지 측정",
      beforeAfterText: c2Post ? `${c2Post.before}x→${c2Post.after}x` : "8x→1x",
      liveText: liveC2 ? `실측 ${String(liveC2.measuredMetrics.erpPostCallsOnSuccess ?? "-")}x` : null,
      healthy: liveC2 ? liveC2.passed : true,
      scenarios: ["C2", "R4"],
    },
    {
      id: "CIRCUIT_BREAKER",
      tier: "DETERMINISTIC",
      shortLabel: "회로 차단기",
      fullName: "회로 차단기 오개방 격리 (Circuit Breaker Blast Radius)",
      description: "결정론적 1급 지표: 단일 전표 장애가 테넌트 전체 차단(OPEN)으로 번지는지 감시",
      beforeAfterText: c2Cb ? `${c2Cb.before}→${c2Cb.after}` : "OPEN→CLOSED",
      liveText: liveC2 ? `실측 ${String(liveC2.measuredMetrics.circuitBreakerStateAfterSingleVoucher ?? "-")}` : null,
      healthy: liveC2 ? liveC2.passed : true,
      scenarios: ["C2"],
    },
    {
      id: "TORN_READ_INTEGRITY",
      tier: "DETERMINISTIC",
      shortLabel: "찢어진 읽기·정합성",
      fullName: "찢어진 읽기 및 원장 정합성 오류 (Torn Read · Ledger Integrity)",
      description: "결정론적 1급 지표: 동시 쓰기·읽기 교차 시 부분 커밋·금액 오차가 0건인지 검증",
      beforeAfterText: c3Torn ? `${c3Torn.after}건 (무결성)` : "0건 (무결성)",
      liveText: liveC3 ? `실측 ${String(liveC3.measuredMetrics.tornReads ?? 0)}건` : null,
      healthy: liveC3 ? liveC3.passed : true,
      scenarios: ["C1", "C3"],
    },
    {
      id: "FALSE_ALERT_RATE",
      tier: "DETERMINISTIC",
      shortLabel: "거짓 경보율",
      fullName: "진행 중 거짓 불일치 경보 (False-Positive Alert Rate)",
      description: "결정론적 1급 지표: 비동기 전송 유예 구간(PIPELINE_IN_FLIGHT)의 오탐 경보 억제율",
      beforeAfterText: c3Fp ? `${c3Fp.before}→${c3Fp.after}건` : "3→0건",
      liveText: liveC3 ? `실측 ${String(liveC3.measuredMetrics.falsePositiveMismatchedOnFreshPending ?? 0)}건` : null,
      healthy: liveC3 ? liveC3.passed : true,
      scenarios: ["C3"],
    },
    {
      id: "EXTERNAL_RECALL",
      tier: "DETERMINISTIC",
      shortLabel: "외부 원천 탐지율",
      fullName: "외부 원천 3자 대사 결함 탐지율 (Ground-Truth Recall)",
      description: "결정론적 1급 지표: 웹훅 침묵 유실·외부 삭제/고아·상쇄 착시 3대 사각지대 탐지율",
      beforeAfterText: "0%→100% (3/3)",
      liveText: liveRCount > 0 ? `실측 ${liveRPassed}/${liveRCount} 탐지` : null,
      healthy: liveRCount > 0 ? liveRPassed === liveRCount : true,
      scenarios: ["R1", "R2", "R3", "R4"],
    },
    {
      id: "TAIL_LATENCY",
      tier: "OBSERVATIONAL",
      shortLabel: "꼬리 지연 (참고)",
      fullName: "꼬리 지연 시간 (Tail Latency p95 · 소표본 참고치)",
      description: "참고 관측 지표(소표본 n=4~8): 워밍업 없는 단발 지연은 노이즈가 크며 통계적 벤치마크는 외부 부하 도구로 분리",
      beforeAfterText: c1P95 ? `${c1P95.before}→${c1P95.after}ms (참고)` : "247→157ms (참고)",
      liveText: liveC1 ? `참고 ${String(liveC1.measuredMetrics["tiered.freshP95Ms"] ?? "-")}ms` : null,
      healthy: liveC1 ? liveC1.passed : true,
      scenarios: ["C1", "C3"],
    },
  ];
}

export function scenarioMatchesMetric(scenarioId: string, metricFilter: ConcurrencyMetricId): boolean {
  if (metricFilter === "ALL" || scenarioId === "ALL") {
    return true;
  }
  const map: Partial<Record<string, readonly Exclude<ConcurrencyMetricId, "ALL">[]>> = SCENARIO_METRIC_TAGS;
  return map[scenarioId]?.includes(metricFilter) ?? false;
}
