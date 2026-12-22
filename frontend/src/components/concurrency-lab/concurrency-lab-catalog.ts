// ---
// title: frontend/src/components/concurrency-lab/concurrency-lab-catalog.ts
// description: '동시성 제어 4축 실험실의 서두 이론 용어(ACID·아웃박스·CAP·PACELC), 1~3장 개념 모델(Flyway·jOOQ·JPA 정합, 플러시·락 타임라인, PostgreSQL 18 락 지도) 및 4장 실험 메타데이터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-21'
// ---
// [왜] 동시성 제어 4축 비교 실험실 화면에서 개념 설명 데이터와 UI 렌더링을 분리해 가독성을 높이고,
//   실제 코드·바이트코드 검증 근거(Flyway→jOOQ↔JPA, Hibernate 7.4 FOR NO KEY UPDATE, PostgreSQL 18 행 잠금 충돌)를 단일 위치에 고정한다.
// [동작] 최상단 이론·용어 소개 데이터(THEORETICAL_CONCEPTS), 1~3장 구조화 데이터와 EXP1·EXP2·EXP3 실험 설명, 단순성 등급 라벨 매핑 함수를 순수 상수·함수로 제공한다.
// [확인] src/app/concurrency-lab/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 실행 수치 자체는 정적 상수가 아니라 백엔드 HTTP REST(/api/v1/experiments/concurrency-lab/*) 응답을 그대로 렌더링한다.

import type { SimplicityGrade, SingleConcurrencyLabExperimentId, SingleConcurrencyLabVariantId } from "@/api/types";

export interface TheoreticalConceptItem {
  id: string;
  term: string;
  scopeBadge: string;
  summary: string;
}

export interface SchemaSyncStage {
  step: string;
  tool: string;
  role: string;
  detail: string;
  emphasis: string;
}

export interface FlushTimelineStep {
  step: string;
  call: string;
  sqlSent: string;
  lockState: string;
  note: string;
}

export interface PgRowLockRow {
  mode: string;
  tableLock: string;
  conflictsWith: string;
  fkKeyShareConflict: boolean;
  usage: string;
}

export interface ConcurrencyLabExperimentMeta {
  id: SingleConcurrencyLabExperimentId;
  shortTitle: string;
  title: string;
  reconciliationLink: string;
  workloadSummary: string;
  variants: Record<
    SingleConcurrencyLabVariantId,
    {
      label: string;
      focus: string;
      shortDesc: string;
    }
  >;
}

export const THEORETICAL_CONCEPTS: readonly TheoreticalConceptItem[] = [
  {
    id: "acid-mvcc",
    term: "ACID · 격리 수준 · 다중 버전 동시성 제어",
    scopeBadge: "단일 DB 내부 · 실험 1 · 3",
    summary:
      "원자성·일관성·격리성·지속성(Atomicity, Consistency, Isolation, Durability)과 Multi-Version Concurrency Control(다중 버전 동시성 제어)의 격리 수준(READ COMMITTED · REPEATABLE READ)·행 잠금으로 동일 PostgreSQL 내부의 쓰기 스큐(Write Skew)와 찢어진 읽기(Torn Read)를 제어합니다.",
  },
  {
    id: "outbox-boundary",
    term: "트랜잭션 경계 분리 · 트랜잭션 아웃박스 패턴",
    scopeBadge: "외부 연동 경계 · 실험 2",
    summary:
      "내부 원장 DB 쓰기와 외부 회계 전사적 자원 관리(Enterprise Resource Planning) HTTP 호출을 한 트랜잭션에 묶는 이중 쓰기(Dual Write)를 피하고, 로컬 트랜잭션에 아웃박스 기록 후 비동기 릴레이·멱등키(Idempotency Key) 기반 최소 1회 전달(At-Least-Once Delivery)로 경계를 분리합니다.",
  },
  {
    id: "cap-theorem",
    term: "CAP 정리 (일관성 · 가용성 · 네트워크 분할 감내)",
    scopeBadge: "분산 경계 · 실험 2 · 3자 대사",
    summary:
      "내부 원장·배달 플랫폼·결제대행사(Payment Gateway)·외부 회계가 네트워크로 나뉜 분산 환경에서 장애·분할(Partition) 시 즉각 일관성(Consistency)과 가용성(Availability)을 동시에 얻을 수 없습니다. 아웃박스 분리는 외부 장애 중에도 로컬 정산 입수 가용성(PA)을 지킵니다(단일 DB 내부 경합에는 직접 적용하지 않습니다).",
  },
  {
    id: "pacelc-theorem",
    term: "PACELC 정리 (평상시 지연 시간 vs 일관성)",
    scopeBadge: "트레이드오프 근간 · 실험 1·2·3",
    summary:
      "네트워크 분할 시(P)의 A/C 선택뿐 아니라 평상시(Else)에도 지연 시간(Latency)과 일관성(Consistency)은 맞교환 관계입니다. 외부 전송은 저지연·가용성 중심 PA/EL로, 내부 원장·대사 격리는 정합성 중심 EC 방향으로 무게중심을 비교합니다.",
  },
  {
    id: "eventual-reconciliation",
    term: "최종 일관성 (Eventual Consistency) · 3자 차액 대사",
    scopeBadge: "전역 정합성 마감 · 실험 3",
    summary:
      "외부 회계 경계에서 PA/EL(가용성·저지연)을 선택한 대가로 생길 수 있는 일시적 시차·침묵 유실·외부 삭제는 배달 주문 · Settlebook 원장 · 외부 전표의 3자 차액 대사(1계층 스냅샷 + 2계층 외부 원천 차집합)로 검출해 회계 정합성을 최종 마감합니다.",
  },
  {
    id: "four-axis-scorecard",
    term: "4축 트레이드오프 스코어카드",
    scopeBadge: "실측 판정 기준 · 전체",
    summary:
      "PACELC 정리의 핵심 두 축인 일관성(Consistency)과 지연 시간(Latency)에 운영 용량 지표인 처리량(Throughput)과 구현·유지보수 복잡도인 단순성(Simplicity)을 더해 A/B/C 전략의 대가를 숫자로 검증합니다.",
  },
];

export const SCHEMA_SYNC_STAGES: readonly SchemaSyncStage[] = [
  {
    step: "1. 단일 스키마 정본",
    tool: "Flyway (V1~V5 SQL)",
    role: "PostgreSQL 18 실제 스키마 생성",
    detail: "테이블·제약·외래 키·월별 범위 파티션·행 수준 보안 정책을 SQL 마이그레이션으로 먼저 확정합니다.",
    emphasis: "데이터베이스가 유일한 단일 정본(Single Source of Truth)",
  },
  {
    step: "2. DB 스키마 코드 추출",
    tool: "jOOQ (generateJooq)",
    role: "실제 DB 스키마를 자바 메타데이터로 복제",
    detail: "compileJava 직전 PostgreSQL 18에 Flyway를 돌린 뒤 실제 카탈로그를 긁어 Tables.* 클래스를 생성합니다.",
    emphasis: "jOOQ 쿼리 작성은 부수 효과이며, 본질은 실제 DB 스키마를 빌드 타임에 끌어오는 것",
  },
  {
    step: "3. 객체 스키마 정합 대조",
    tool: "Java Persistence API (Hibernate ddl-auto: validate)",
    role: "JPA 엔티티와 DB 정본 1:1 검증",
    detail: "기동·테스트 시 @Entity/@Column 정의를 Flyway 실제 스키마와 대조해 어긋나면 즉시 실패(Fail-Closed)합니다.",
    emphasis: "DB 스키마(Flyway→jOOQ) ↔ 자바 엔티티(JPA) 정합이 빌드·기동 단계에서 닫힘",
  },
];

export const JPA_FLUSH_TIMELINE: readonly FlushTimelineStep[] = [
  {
    step: "① em.persist() / save()",
    call: "영속성 컨텍스트 1차 캐시 적재",
    sqlSent: "쿼리 안 나감 (쓰기 지연)",
    lockState: "DB 락 0개",
    note: "Settlebook 엔티티는 애플리케이션 할당 UUID라 IDENTITY 즉시 INSERT가 발생하지 않습니다.",
  },
  {
    step: "② @Lock(PESSIMISTIC_WRITE)",
    call: "findForUpdateByTokenHash 등",
    sqlSent: "즉시 SELECT ... FOR NO KEY UPDATE",
    lockState: "행 락 즉시 획득",
    note: "Hibernate 7.4 PostgreSQLDialect 바이트코드 기준 기본 쓰기 락은 FOR NO KEY UPDATE입니다.",
  },
  {
    step: "③ flush() 발동 시점",
    call: "커밋 직전 · JPQL 직전 · saveAndFlush · @Modifying(flushAutomatically=true)",
    sqlSent: "비로소 INSERT → UPDATE → DELETE 전송",
    lockState: "행 락 획득 · 아직 해제 안 됨!",
    note: "ActionQueue 고정 순서로 나가며 order_updates=true가 PK 순 정렬로 교착을 줄입니다. flush()는 락을 풀지 않습니다.",
  },
  {
    step: "④ COMMIT / ROLLBACK",
    call: "TenantTransactionExecutor 종료",
    sqlSent: "트랜잭션 종료",
    lockState: "비로소 모든 DB 락 해제 + HikariCP 반환",
    note: "open-in-view=false이므로 트랜잭션 종료 즉시 EntityManager가 닫히고 커넥션이 풀로 돌아갑니다.",
  },
];

export const PG_ROW_LOCKS: readonly PgRowLockRow[] = [
  {
    mode: "FOR KEY SHARE",
    tableLock: "ROW SHARE",
    conflictsWith: "FOR UPDATE만 충돌",
    fkKeyShareConflict: false,
    usage: "자식 테이블 INSERT/UPDATE 시 부모 외래 키 참조 검증으로 자동 획득",
  },
  {
    mode: "FOR SHARE",
    tableLock: "ROW SHARE",
    conflictsWith: "FOR NO KEY UPDATE, FOR UPDATE",
    fkKeyShareConflict: false,
    usage: "읽은 행이 트랜잭션 종료 전 수정되지 않도록 공유 잠금 (Hibernate PESSIMISTIC_READ)",
  },
  {
    mode: "FOR NO KEY UPDATE",
    tableLock: "ROW SHARE",
    conflictsWith: "FOR SHARE, FOR NO KEY UPDATE, FOR UPDATE",
    fkKeyShareConflict: false,
    usage: "비키 컬럼 UPDATE · ON CONFLICT DO UPDATE · Settlebook 누진 매장 직렬화(외래 키 삽입 비차단)",
  },
  {
    mode: "FOR UPDATE",
    tableLock: "ROW SHARE",
    conflictsWith: "4가지 전부 (FOR KEY SHARE 포함!)",
    fkKeyShareConflict: true,
    usage: "행 삭제·키 변경·강한 배타 직렬화 (자식 외래 키 INSERT까지 막아 경합 확대)",
  },
];

export const CONCURRENCY_LAB_EXPERIMENTS_BY_ID: Record<SingleConcurrencyLabExperimentId, ConcurrencyLabExperimentMeta> = {
  EXP1: {
    id: "EXP1",
    shortTitle: "실험 1 · 매장 쓰기 경합 제어",
    title: "매장 누진 로열티 쓰기 경합 + 자식 외래 키 FOR KEY SHARE 충돌 비교",
    reconciliationLink: "원장 기장 단계에서 Write Skew가 발생하면 배달 플랫폼 주문 순액과 복식부기 원장이 처음부터 어긋납니다.",
    workloadSummary: "동일 매장에 누진제 신규 주문 4스레드 + 중복 웹훅 3스레드 + 자식 외래 키(FOR KEY SHARE) 삽입 3스레드 = 총 10스레드(HikariCP 풀 10 이내 순수 DB 락 경합)",
    variants: {
      A: { label: "A안 · 무잠금", focus: "단순성 · 처리량 우선", shortDesc: "명시적 행 잠금 없이 READ COMMITTED 병렬 계산" },
      B: { label: "B안 · FOR UPDATE", focus: "일관성 · 단순성 우선", shortDesc: "중복 제거 전 stores FOR UPDATE (외래 키 FOR KEY SHARE 충돌)" },
      C: { label: "C안 · 중복 선차단 + FOR NO KEY UPDATE", focus: "일관성 + 처리량 · 지연 균형", shortDesc: "ON CONFLICT 선제거 후 누진제만 FOR NO KEY UPDATE (외래 키 비충돌)" },
    },
  },
  EXP2: {
    id: "EXP2",
    shortTitle: "실험 2 · 플러시 · DB-IO 경계",
    title: "회계 전표 동시 전송 시 외부 입출력 위치와 단일 비행 병합 비교",
    reconciliationLink: "전표 전송에서 DB 락을 쥔 채 외부 호출하면 커넥션 풀이 마비되고, 병합 없이 재전송하면 회로 차단기가 열려 3자 대사에 미전송 차액이 쌓입니다.",
    workloadSummary: "외부 회계 시뮬레이터 50ms 지연 환경에서 동일 전표 1건에 6스레드 동시 전송 + 커밋 후 504 타임아웃 재시도",
    variants: {
      A: { label: "A안 · 무병합 직송", focus: "단순성 우선", shortDesc: "애플리케이션 락 없이 6스레드 전부 외부 HTTP POST" },
      B: { label: "B안 · 트랜잭션 안 외부 HTTP", focus: "일관성 · 단순성 (풀 고갈 위험)", shortDesc: "FOR UPDATE + HikariCP 커넥션을 쥔 채 외부 HTTP 실행" },
      C: { label: "C안 · DB-IO 분리 + Single-Flight", focus: "일관성 + 처리량 · 지연 균형", shortDesc: "트랜잭션 밖 Single-Flight·선조회(Read-Before-Retry) + 3단계 짧은 FOR UPDATE" },
    },
  },
  EXP3: {
    id: "EXP3",
    shortTitle: "실험 3 · 읽기 격리 · 3자 원천",
    title: "활성 쓰기 중 3자 차액 대사 격리 수준과 2계층 외부 원천 차집합 비교",
    reconciliationLink: "주문·전표가 계속 커밋되는 동안 3자 대사가 문장마다 다른 스냅샷을 보거나 내부 테이블만 대조하면 찢어진 읽기와 외부 침묵 유실이 발생합니다.",
    workloadSummary: "활성 쓰기(3번째 주문 커밋) 인터리빙 + 신선한 PENDING 전표 + 외부 3대 사각지대(침묵 유실·수동 삭제·고아·+22k/-22k 상쇄) 동시 주입",
    variants: {
      A: { label: "A안 · READ COMMITTED 무잠금", focus: "단순성 · 처리량 우선", shortDesc: "문장별 스냅샷 합계 대사 (Torn Read · 오탐 · 외부 미탐지)" },
      B: { label: "B안 · REPEATABLE READ 1계층", focus: "내부 스냅샷 일관성 · 지연 균형", shortDesc: "단일 스냅샷 + pg_try_advisory_xact_lock + 5분 유예 (외부 사각지대 0/3)" },
      C: { label: "C안 · 1+2계층 외부 원천 차집합", focus: "전역 3자 일관성 우선", shortDesc: "REPEATABLE READ 스냅샷 + 트랜잭션 밖 외부 GET + 키 양방향 차집합 (3/3 탐지)" },
    },
  },
};

export const CONCURRENCY_LAB_EXPERIMENTS: readonly ConcurrencyLabExperimentMeta[] = [
  CONCURRENCY_LAB_EXPERIMENTS_BY_ID.EXP1,
  CONCURRENCY_LAB_EXPERIMENTS_BY_ID.EXP2,
  CONCURRENCY_LAB_EXPERIMENTS_BY_ID.EXP3,
];

export function simplicityGradeLabel(grade: SimplicityGrade): string {
  switch (grade) {
    case "HIGH":
      return "높음 (단순)";
    case "MEDIUM":
      return "중간 (보통)";
    case "LOW":
      return "낮음 (복잡도 대가)";
  }
}
