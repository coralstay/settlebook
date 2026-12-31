---
title: ADR-0011 9계층·고급 반증 검증 체계 및 집합론적 1원 오차 불허 모델
description: '속성 기반(jqwik·fast-check)·변이(PITest >=90%)·상태 머신(ActionChain)·실 PostgreSQL 18 장애/동시성·메타모픽·독립 오라클 차분·15단계 증분 및 집합론적 대사(MATCHED ⇔ P = L) 검증 체계 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# ADR-0011: 9계층 · 고급 반증 검증 체계 및 집합론적 1원 오차 불허 모델

<!-- [왜] 예제 기반 단위 테스트와 일별 금액 합계(SUM) 비교만으로는 상쇄 착시(R3), 분할 환불 1원 잔차, 사서함 부활, 음수 반올림 비대칭, 수동 보정 투영 드리프트 같은 실제 정산 결함을 막을 수 없으므로, 반증 중심의 다층 검증 체계와 집합론적 함수 동일성 기준을 영구 게이트로 채택한다. -->
<!-- [동작] jqwik/fast-check 속성 검증, PITest 변이 임계치 90%(실측 94%+), ActionChain 상태 머신, 실 PostgreSQL 18 장애/동시성 주입, 메타모픽(MR-1~6), 독립 BigDecimal·SQL 오라클 차분, 15단계 증분 델타, 그리고 ZeroOneKrwSetTheoreticProofTest(MATCHED ⇔ P = L, 누적 정수 안분)를 CI에 편입한다. -->
<!-- [확인] ./backend/gradlew -p backend check pitest 및 npm --prefix frontend run verify로 전 계층 자동 실행·차단한다. -->
<!-- [한계] 기계 정리 증명(Coq/Lean)이 아니라 고정 시드 기반 실행형 반증 검증이며, 원화(KRW) 정수 단일 통화를 전제로 한다. -->

- **상태**: 채택 (`Accepted`)
- **일자**: 2027-01-01 (PR `#99` Cycle 5, PR `#100` Cycle 6, 7단계 1원 오차 증명)
- **관련 문서**:
  - [1원 오차 불허의 집합론적·정수 보존 증명 명세서](../specs/ZERO_ONE_KRW_PROOF.md)
  - [08. 적대적 파괴 검증 45선 해부도 (Cycle 5 · Cycle 6)](../anatomy/08_adversarial_falsification_experiments.md)
  - [ADR-0004: 2계층 외부 정본 3자 대사](0004-two-tier-external-ground-truth-reconciliation.md)

---

## 1. 왜 필요한가 (`Why`)

1. **예제 테스트의 사각지대**: 개발자가 상정한 몇 가지 정상 입력만 통과시켜서는 경계값 조합(100% 쿠폰, 음수 미수금, 월별 파티션 경계, 비균등 다회 분할 환불, 아웃박스 사서함 재전이)을 포착할 수 없다. 실제로 Cycle 5·6 고급 검증 도입 과정에서 **기존 테스트가 통과하던 운영 코드 결함 7건**(Outbox `DEAD_LETTER` 부활, `AbStatisticalHypothesisTester` 음수 반올림 비대칭, `validatePartialRefundDraft` `"1e21"`·비실존 달력 우회, `ExternalReconciliationEvaluator` 미단락·중복 덮어쓰기, `ManualAdjustmentProjectionDelta` `4090` 비대칭 드리프트, `buildDailyChartData` 연도 경계 X축 충돌)이 즉시 적출되었다.
2. **합계 일치(`SUM(P) == SUM(L)`)의 구조적 한계**: `+10,000원` 누락과 `+10,000원` 과기장이 동시에 발생하면 합계 차액은 `0원`이지만 장부는 두 건이 틀린다(R3 상쇄 착시). "1원의 오차도 허용하지 않는다"를 증명하려면 금액 합계가 아니라 **주문/전표 키 → 정수 원화 함수의 동일성($P = L$)**과 **누적 정수 안분 보존**을 직접 검증해야 한다.

---

## 2. 어떻게 동작하는가 (`How`)

| 검증 계층 | 구현 테스트 | 검증 불변식 |
| :--- | :--- | :--- |
| **집합론적 1원 오차 증명** | [ZeroOneKrwSetTheoreticProofTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java) | 상쇄 착시(`R3`) 구체 반례, 플랫폼·ERP 축 `MATCHED ⇔ P = L` (`jqwik` 속성당 1,000회·고정 시드 `20261228`), 상쇄 이동 항상 탐지, 7회 분할 환불 1원 잔차 반례(`911원` vs `910원`) |
| **속성 기반 테스팅 (PBT)** | [SettlementEnginePropertyJqwikTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java) · [property-invariants.test.ts](../../frontend/src/lib/property-invariants.test.ts) | `jqwik` + `fast-check`로 정산·환불·프록시·오류 파서 극단 입력 자동 생성 및 최소 반례 축소 |
| **변이 테스팅 (Mutation)** | [PitestBoundaryMutantKillTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/PitestBoundaryMutantKillTest.java) | 핵심 도메인·보안·통계·캐시·회계 마감 경계 변이체 사멸, `mutationThreshold` `80% -> 90%` 상향(실측 `94%+`) |
| **상태 머신 (`ActionChain`)** | [FinancialStateMachineActionChainTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/FinancialStateMachineActionChainTest.java) | Outbox·회계기간·주문/환불 임의 전이 시퀀스 vs 순수 참조 모델 동치 |
| **메타모픽 (`MR-1~6`)** | [SettlementMetamorphicVerificationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java) | 입력 변환(대조군/실험군 교환, 분할, 스케일) 간 출력 관계 불변 검증 |
| **독립 오라클 차분** | [DifferentialSettlementOracleTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialSettlementOracleTest.java) · [DifferentialPostgreSqlReconciliationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialPostgreSqlReconciliationTest.java) | 운영 헬퍼 0줄 공유 독립 `BigDecimal`·순수 자바 집합 오라클 대조 + PostgreSQL 18 `2026_11 -> 2026_12` 파티션 경계 SQL 집계 차분 |
| **15단계 증분 델타** | [IncrementalProjectionAndDeltaParityIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/IncrementalProjectionAndDeltaParityIntegrationTest.java) | 단계별 델타 `f(S_t) - f(S_{t-1})` == 전체 재계산 10컬럼 0원 동치 + k-분할 vs 일괄 환불 쌍둥이 동치 |
| **결정론적 장애·동시성** | [DeterministicFaultAndConcurrencySimulationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DeterministicFaultAndConcurrencySimulationTest.java) | 실 PostgreSQL 18 7테이블 원자 롤백, `CyclicBarrier` 8스레드 경합, ERP `[503, 504, 200]` `Read-Before-Retry`, Valkey 단절 Fail-Open |

---

## 3. 무엇으로 확인하는가 (`Verify`)

- `./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'` 통과.
- `./backend/gradlew -p backend check pitest` (`PITest >= 90%`, `Checkstyle CC<=7`, `ArchUnit 54규칙`) 및 `npm --prefix frontend run verify` (`fast-check` 포함) 통과.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (`Limit & Trade-off`)

- **대가**: 속성·차분·증분·실 PostgreSQL 18 Testcontainers와 PITest 90% 게이트가 추가되어 전체 백엔드 검증 시간이 수 분 증가한다. 모든 속성 테스트는 고정 시드(`FIXED_SEED`)와 격리된 `build/jqwik-database`를 사용해 비결정적 플레이크를 억제한다.
- **한계**: `EXPLAIN (ANALYZE, BUFFERS)` SQL 실행 계획 자동 회귀 차단과 다중 통화(외화) 소수점 정산은 현재 범위 밖이다.
