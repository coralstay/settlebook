// ---
// title: frontend/src/components/reconciliation/concurrency-metrics.ts
// description: '동시성·락·3자 대사 실험을 트레이드오프 4축(일관성·처리량·지연 시간·단순성)으로 분류·요약하는 순수 모듈'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 동시성 제어에는 은탄환이 없으므로 6개 이상의 산발 지표 대신 트레이드오프 4축(일관성·처리량·지연 시간·단순성)
//   기준으로 모든 락 전략과 실험 결과를 일관되게 비교·필터링해야 무엇을 얻고 무엇을 내주었는지 즉시 판정할 수 있다.
// [동작] ExperimentReportView와 라이브 gRPC 실행 결과(resultsById)에서 4축 고정 헤더 타일, 4대 락·격리 지점
//   트레이드오프 요약표, 시나리오별 얻는 축(↑)·내주는 축(↓) 메타데이터를 순수 계산한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts(4축 고정 헤더·필터·무한 스크롤)로 검증한다.
// [한계] 로컬 소표본 지연(n=4~8)은 참고치로 표기하며, 신규 실험 시나리오 추가 시 SCENARIO_AXIS_TAGS도 함께 갱신해야 한다.

import type {
  ExperimentCliCommandId,
  ExperimentReportView,
  ScenarioExecutionResultView,
  SingleExperimentScenarioId,
} from "@/api/types";

export type TradeoffAxisId = "ALL" | "CONSISTENCY" | "THROUGHPUT" | "LATENCY" | "SIMPLICITY";

export interface AxisSummaryTile {
  id: Exclude<TradeoffAxisId, "ALL">;
  order: 1 | 2 | 3 | 4;
  shortLabel: string;
  fullName: string;
  verdictBadge: string;
  badgeTone: "DETERMINISTIC" | "OBSERVATIONAL" | "TRADEOFF";
  description: string;
  beforeAfterText: string;
  liveText: string | null;
  healthy: boolean;
  scenarios: readonly SingleExperimentScenarioId[];
}

export interface ScenarioTradeoffProfile {
  lockMechanism: string;
  gains: readonly Exclude<TradeoffAxisId, "ALL">[];
  tradeoffs: readonly Exclude<TradeoffAxisId, "ALL">[];
  costNote: string;
}

export interface FourAxisMatrixRow {
  id: string;
  lockPoint: string;
  scenarios: string;
  consistency: string;
  throughput: string;
  latency: string;
  simplicity: string;
}

export const AXIS_LABELS: Record<Exclude<TradeoffAxisId, "ALL">, string> = {
  CONSISTENCY: "일관성",
  THROUGHPUT: "처리량",
  LATENCY: "지연 시간",
  SIMPLICITY: "단순성",
};

export const SCENARIO_AXIS_TAGS: Record<
  SingleExperimentScenarioId,
  readonly Exclude<TradeoffAxisId, "ALL">[]
> = {
  C1: ["CONSISTENCY", "THROUGHPUT", "LATENCY", "SIMPLICITY"],
  C2: ["THROUGHPUT", "SIMPLICITY"],
  C3: ["CONSISTENCY", "LATENCY", "SIMPLICITY"],
  R1: ["CONSISTENCY"],
  R2: ["CONSISTENCY"],
  R3: ["CONSISTENCY"],
  R4: ["THROUGHPUT", "SIMPLICITY"],
};

export const SCENARIO_TRADEOFF_PROFILES: Record<SingleExperimentScenarioId, ScenarioTradeoffProfile> = {
  C1: {
    lockMechanism: "중복 선차단(ON CONFLICT) + 누진제 FOR NO KEY UPDATE + 정액제 무잠금 분기",
    gains: ["CONSISTENCY", "THROUGHPUT", "LATENCY"],
    tradeoffs: ["SIMPLICITY"],
    costNote: "규칙 유형별 분기가 늘어나며, 누진제 동일 매장 신규 주문의 순차 직렬화 대기는 구조적으로 남습니다.",
  },
  C2: {
    lockMechanism: "단일 자바 가상 머신 Single-Flight (단일 비행 병합) + 3단계 FOR UPDATE",
    gains: ["THROUGHPUT", "LATENCY"],
    tradeoffs: ["SIMPLICITY"],
    costNote: "인메모리 병합은 단일 인스턴스 한정이며 다중 파드 경합은 외부 멱등성 키와 3단계 FOR UPDATE에 의존합니다.",
  },
  C3: {
    lockMechanism: "REPEATABLE READ 스냅샷 + pg_try_advisory_xact_lock + 5분 유예 구간",
    gains: ["CONSISTENCY", "LATENCY"],
    tradeoffs: ["THROUGHPUT", "SIMPLICITY"],
    costNote: "동일 고객사·영업일 중복 대사는 즉시 409 거절되며, 스냅샷 고정 시점과 유예 구간을 운영에서 관리해야 합니다.",
  },
  R1: {
    lockMechanism: "2계층 외부 원천 대사 (주문 키 차집합)",
    gains: ["CONSISTENCY"],
    tradeoffs: ["LATENCY", "SIMPLICITY"],
    costNote: "배달 플랫폼 정산서 키 목록 입력과 사후 차집합 대조 단계가 추가됩니다.",
  },
  R2: {
    lockMechanism: "트랜잭션 외부 GET /erp/v1/vouchers 원천 키 대조",
    gains: ["CONSISTENCY"],
    tradeoffs: ["LATENCY", "SIMPLICITY"],
    costNote: "외부 회계 시스템 조회 네트워크 왕복이 추가되지만 DB 커넥션 풀(HikariCP)은 점유하지 않습니다.",
  },
  R3: {
    lockMechanism: "주문 키 양방향 차집합 (합계 0원 상쇄 차단)",
    gains: ["CONSISTENCY"],
    tradeoffs: ["SIMPLICITY"],
    costNote: "합계 숫자 1개 비교 대신 키 집합 비교 로직과 누락·초과 버킷 관리가 필요합니다.",
  },
  R4: {
    lockMechanism: "재시도 전 선조회 (Read-Before-Retry · GET ?idempotencyKey=...)",
    gains: ["CONSISTENCY", "THROUGHPUT"],
    tradeoffs: ["LATENCY", "SIMPLICITY"],
    costNote: "재시도마다 사전 GET 왕복 1회가 추가되며 GET~POST 사이 두 장군 문제 경계는 외부 멱등 키로 방어합니다.",
  },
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
    label: "4축 기준선(Before) vs 개선(After) 비교표 출력",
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
    label: "Gradle 전체 실험 실행 (PostgreSQL 18)",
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

export function buildAxisSummaryTiles(
  report: ExperimentReportView | null,
  liveResults: Record<string, ScenarioExecutionResultView>
): AxisSummaryTile[] {
  const c1P95 = findMetric(report, "C1", "tiered.freshP95Ms");
  const c2Post = findMetric(report, "C2", "erpPostCallsOnSuccess");
  const c2Cb = findMetric(report, "C2", "cbState");
  const c3Torn = findMetric(report, "C3", "tornReads");
  const c3Fp = findMetric(report, "C3", "falsePositive");

  const liveC1 = liveResults.C1;
  const liveC2 = liveResults.C2;
  const liveC3 = liveResults.C3;
  const liveR = [liveResults.R1, liveResults.R2, liveResults.R3].filter((r) => r !== undefined);
  const liveRPassed = liveR.filter((r) => r.passed).length;

  const consistencyHealthy =
    (liveC1 ? liveC1.passed : true) &&
    (liveC3 ? liveC3.passed : true) &&
    (liveR.length > 0 ? liveRPassed === liveR.length : true);

  const throughputHealthy =
    (liveC1 ? liveC1.passed : true) &&
    (liveC2 ? liveC2.passed : true) &&
    (liveResults.R4 ? liveResults.R4.passed : true);

  const latencyHealthy = (liveC1 ? liveC1.passed : true) && (liveC3 ? liveC3.passed : true);

  return [
    {
      id: "CONSISTENCY",
      order: 1,
      shortLabel: "1. 일관성 (Consistency)",
      fullName: "1축 · 일관성 (정합성 위반 0건 · 외부 사각지대 탐지)",
      verdictBadge: "필수 불변식",
      badgeTone: "DETERMINISTIC",
      description: "누진 로열티 쓰기 스큐·찢어진 읽기 0건과 외부 원천 3대 사각지대(유실·삭제/고아·상쇄) 100% 탐지",
      beforeAfterText: `오류 ${c3Torn?.after ?? "0"}건 · 탐지 0→3/3`,
      liveText:
        liveR.length > 0
          ? `실측 외부탐지 ${liveRPassed}/${liveR.length} · 찢어진읽기 ${String(liveC3?.measuredMetrics.tornReads ?? 0)}건`
          : liveC3
            ? `실측 찢어진읽기 ${String(liveC3.measuredMetrics.tornReads ?? 0)}건`
            : null,
      healthy: consistencyHealthy,
      scenarios: ["C1", "C3", "R1", "R2", "R3"],
    },
    {
      id: "THROUGHPUT",
      order: 2,
      shortLabel: "2. 처리량 (Throughput)",
      fullName: "2축 · 처리량 (중복 차단 · 호출 증폭 억제 · 차단기 격리)",
      verdictBadge: "경합·증폭",
      badgeTone: "DETERMINISTIC",
      description: "중복 웹훅 선차단·정액제 무잠금 분리와 단일 비행 병합으로 불필요한 잠금 대기와 외부 호출 증폭 제거",
      beforeAfterText: c2Post
        ? `POST ${c2Post.before}x→${c2Post.after}x · ${c2Cb?.after ?? "CLOSED"}`
        : "POST 8x→1x · CLOSED",
      liveText: liveC2
        ? `실측 POST ${String(liveC2.measuredMetrics.erpPostCallsOnSuccess ?? "-")}x · ${String(liveC2.measuredMetrics.circuitBreakerStateAfterSingleVoucher ?? "-")}`
        : null,
      healthy: throughputHealthy,
      scenarios: ["C1", "C2", "R4"],
    },
    {
      id: "LATENCY",
      order: 3,
      shortLabel: "3. 지연 시간 (Latency)",
      fullName: "3축 · 지연 시간 (잠금 꼬리 지연 참고치 · 진행 중 오탐 경보)",
      verdictBadge: "대기·참고치",
      badgeTone: "OBSERVATIONAL",
      description: "소표본 p95 지연은 참고 관측치로 분리하고, 비동기 전파 지연 구간의 거짓 경보 억제(3→0건)를 확정 검증",
      beforeAfterText: `거짓경보 ${c3Fp ? `${c3Fp.before}→${c3Fp.after}` : "3→0"}건 · p95 ${c1P95?.after ?? "157"}ms(참고)`,
      liveText: liveC3
        ? `실측 거짓경보 ${String(liveC3.measuredMetrics.falsePositiveMismatchedOnFreshPending ?? 0)}건`
        : liveC1
          ? `참고 p95 ${String(liveC1.measuredMetrics["tiered.freshP95Ms"] ?? "-")}ms`
          : null,
      healthy: latencyHealthy,
      scenarios: ["C1", "C3"],
    },
    {
      id: "SIMPLICITY",
      order: 4,
      shortLabel: "4. 단순성 (Simplicity)",
      fullName: "4축 · 단순성 (락 계층 수 · 분산 경계 · 운영 대가)",
      verdictBadge: "대가·경계",
      badgeTone: "TRADEOFF",
      description: "별도 분산 락 서버(Redis 등) 없이 PostgreSQL 락 + 단일 자바 가상 머신 메모리 병합으로 유지보수 복잡도를 제한",
      beforeAfterText: "DB 락 + 단일 JVM · 외부 락 0개",
      liveText: "다중 파드 경합은 DB FOR UPDATE + 외부 멱등 키에 위임",
      healthy: true,
      scenarios: ["C1", "C2", "C3", "R4"],
    },
  ];
}

export function buildFourAxisMatrixRows(report: ExperimentReportView | null): FourAxisMatrixRow[] {
  const c1P95 = findMetric(report, "C1", "tiered.freshP95Ms");
  const c2Post = findMetric(report, "C2", "erpPostCallsOnSuccess");
  const c2Cb = findMetric(report, "C2", "cbState");
  const c3Fp = findMetric(report, "C3", "falsePositive");
  const c3Torn = findMetric(report, "C3", "tornReads");
  const r4Post = findMetric(report, "R4", "totalErpPostCalls");
  const r4Get = findMetric(report, "R4", "totalErpGetProbes");

  return [
    {
      id: "store-write-lock",
      lockPoint: "매장 정산 쓰기 락 (ON CONFLICT + FOR NO KEY UPDATE)",
      scenarios: "C1",
      consistency: "오류 0건 · 누진 로열티 4,400원 정확 (쓰기 스큐 0)",
      throughput: "중복 웹훅 잠금 전 차단 · 정액제 무잠금 병렬화",
      latency: c1P95 ? `누진 p95 ${c1P95.before}→${c1P95.after}ms (소표본 참고)` : "누진 p95 247→157ms (참고)",
      simplicity: "규칙 분기 1개 추가 · 누진제 동일 매장 직렬화 잔존",
    },
    {
      id: "voucher-dispatch-lock",
      lockPoint: "전표 외부 전송 락 (Single-Flight + 선조회 + FOR UPDATE)",
      scenarios: "C2 · R4",
      consistency: `504 재시도 중복 POST ${r4Post ? `${r4Post.before}→${r4Post.after}` : "2→1"}회 (GET 선조회 ${r4Get?.after ?? "1"}회)`,
      throughput: `동시 8스레드 POST ${c2Post ? `${c2Post.before}→${c2Post.after}` : "8→1"}회 · 차단기 ${c2Cb ? `${c2Cb.before}→${c2Cb.after}` : "OPEN→CLOSED"}`,
      latency: "외부 HTTP 중 DB 커넥션 미점유 · 재시도 시 GET 1회 추가",
      simplicity: "단일 JVM 메모리 한정 (다중 파드 시 DB 락·외부 멱등 키 위임)",
    },
    {
      id: "reconciliation-isolation",
      lockPoint: "3자 대사 읽기 격리 (REPEATABLE READ + 자문 락 + 5분 유예)",
      scenarios: "C3",
      consistency: `찢어진 읽기 ${c3Torn?.after ?? "0"}건 · 단일 시점 스냅샷 보장`,
      throughput: "쓰기 트래픽 비차단 · 동일 고객사·일자 중복 대사 409 거절",
      latency: `진행 중 거짓 경보 ${c3Fp ? `${c3Fp.before}→${c3Fp.after}` : "3→0"}건 억제`,
      simplicity: "스냅샷 고정 시점(set_config) 및 5분 유예 구간 운영 관리",
    },
    {
      id: "external-ground-truth",
      lockPoint: "2계층 외부 원천 3자 대사 (키 단위 양방향 차집합)",
      scenarios: "R1 · R2 · R3",
      consistency: "침묵 유실·외부 삭제/고아·합계 0원 상쇄 0/3 → 3/3 탐지",
      throughput: "배치·온디맨드 실행 (주문 수집 트랜잭션과 완전 분리)",
      latency: "트랜잭션 밖 외부 GET 조회 왕복 추가 (DB 락 무관)",
      simplicity: "분산 2단계 커밋 없이 사후 탐지·보정으로 복잡도 상한 고정",
    },
  ];
}

export function scenarioMatchesAxis(scenarioId: string, axisFilter: TradeoffAxisId): boolean {
  if (axisFilter === "ALL" || scenarioId === "ALL") {
    return true;
  }
  const map: Partial<Record<string, readonly Exclude<TradeoffAxisId, "ALL">[]>> = SCENARIO_AXIS_TAGS;
  return map[scenarioId]?.includes(axisFilter) ?? false;
}
