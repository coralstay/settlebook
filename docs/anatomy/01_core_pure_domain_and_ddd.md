---
title: 01. 백엔드 순수 코어와 도메인 주도 설계
description: '외부 프레임워크 의존성 0개인 순수 함수형 코어(kernel·settlement·PartialRefundCalculator·ExternalReconciliationEvaluator·AbExperimentStatistics)와 속성·변이 테스트 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-27'
---

# 01. 백엔드 순수 코어와 도메인 주도 설계 (Domain-Driven Design)

> Spring Framework, Jakarta Persistence API (자바 영속성 API), 데이터베이스에 전혀 의존하지 않는 함수형 코어(Functional Core)를 값 객체·전략 패턴·복식부기 계산기·변이 테스트 순서로 역추적한다.

---

## 해부 목표와 검증 기준

- 원화 금액(`long`)과 만분율(`BasisPoints`)을 원시 타입 대신 값 객체(Value Object)로 분리해 부동소수점 오차와 음수·오버플로 경로를 컴파일·실행 경계에서 차단한다.
- 복식부기 차변 합계 = 대변 합계, 누적 비례 부분 환불 잔차(Penny Allocation) 0원 보존, 2표본 비율 Z-검정·피어슨 카이제곱(Pearson Chi-Square) 표본 비율 불일치(Sample Ratio Mismatch) 함수를 순수 함수로 확인한다.
- 속성 기반 테스트(`jqwik`)와 변이 테스트(`PITest`)로 경계값 반증을 수행한다.

---

## 의존성 역추적 순서 (1단계 -> 4단계)

### 1단계: 공유 커널 값 객체와 불변식 가드 (`kernel/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 1-1 | [MoneyKrw.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java) | 부동소수점 금지, `Math.addExact` · `Math.subtractExact` 기반 오버플로 차단 |
| 1-2 | [BasisPoints.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/BasisPoints.java) | 수수료율 `0~10,000 bp` (`0.00%~100.00%`) 정수 경계 검증 |
| 1-3 | [EntrySide.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/EntrySide.java) · [EntryType.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/EntryType.java) | `DEBIT`/`CREDIT` 및 `ORDER_SETTLEMENT`, `PARTIAL_REFUND`, `MANUAL_ADJUSTMENT` 상태 열거형 |
| 1-4 | [OrderStatus.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/OrderStatus.java) · [VoucherStatus.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/VoucherStatus.java) · [ReconciliationStatus.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/ReconciliationStatus.java) | 허용 상태 집합을 문자열이 아닌 열거형 타입으로 고정 |
| 1-5 | [ContractGuards.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/ContractGuards.java) | 계약 경계 검증(`requireAllowed`, `requireBusinessTimestampWindow`, 길이·범위 검사) |
| 1-6 | [CsvCellSanitizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/CsvCellSanitizer.java) | 쉼표 구분 값(CSV) 수식 주입(`=`, `+`, `-`, `@`, `\t`, `\r`, 유니코드 선행 공백 포함) 중화 |
| 1-7 | [PasswordPolicyValidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/PasswordPolicyValidator.java) | 한국인터넷진흥원(KISA) 비밀번호 규칙(길이·문자 조합) 검증 |

### 2단계: 정산 규칙 전략 패턴 (`settlement/domain/rule/`)

규칙 JSON 구조가 늘어나도 조건 분기가 비대해지지 않도록 전략(Strategy) 인터페이스와 불변 레지스트리(Registry)로 분리한다.

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [RoundingStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/RoundingStrategy.java) | 원화 절사·절상·반올림 전략 인터페이스 |
| 2-2 | [FloorKrwRoundingStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/FloorKrwRoundingStrategy.java) · [CeilKrwRoundingStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/CeilKrwRoundingStrategy.java) · [HalfUpRoundingStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/HalfUpRoundingStrategy.java) | `RoundingMode` 기반 정수 나눗셈, 음수 입력 차단 |
| 2-3 | [RoundingStrategyRegistry.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/RoundingStrategyRegistry.java) | 불변 `Map` 조회, 미등록 정책 즉시 예외 |
| 2-4 | [RoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/RoyaltyStrategy.java) · [FlatRateRoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/FlatRateRoyaltyStrategy.java) · [FixedPerOrderRoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/FixedPerOrderRoyaltyStrategy.java) · [TieredProgressiveRoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java) | 정률·건당 정액·누진 구간 로열티 계산 분리 |
| 2-5 | [RoyaltyStrategyRegistry.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/RoyaltyStrategyRegistry.java) · [SettlementRuleSpec.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java) | 계정과목 코드(`accounts`), 배달비·프로모션 부담 비율, 부가가치세(VAT) 구조 검증 |

### 3단계: 복식부기 정산 엔진과 부분 환불·외부 대사·A/B 통계 계산기

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [SettlementOrderInput.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementOrderInput.java) · [SettlementCalculationResult.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationResult.java) | 불변 `record` 입출력 계약 |
| 3-2 | [SettlementCalculationEngine.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java) | 주문 1건 -> 차변/대변 분개 라인 생성, `sum(DEBIT) == sum(CREDIT)` 사후 불변식 검증, 배달비 미지급(`deliveryFeePayable`) 분리 |
| 3-3 | [PartialRefundCalculator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java) | 누적 다중 부분 환불 시 누적 비례 차감(Cumulative Proration) 적용으로 마지막 1원까지 잔차 0원 보존 |
| 3-4 | [ExternalReconciliationEvaluator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java) | 외부 정산 명세서와 내부 원장 2계층 대사(플랫폼 축·외부 ERP 축·원인 코드 분류 헬퍼 분해로 순환 복잡도 6 이하 유지) |
| 3-5 | [AbExperimentStatistics.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) | 2표본 비율 Z-검정, Abramowitz-Stegun 정규 누적분포 근사, 95% 신뢰구간(`[-100, 100]` 클램프), 피어슨 카이제곱 표본 비율 불일치 검정 |

### 4단계: 단위·속성 기반·변이 테스트로 순수 코어 반증하기

| 순서 | 테스트 파일 | 검증 대상 |
| :--- | :--- | :--- |
| 4-1 | [SettlementCalculationEngineTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngineTest.java) · [SettlementCalculationEngineEdgeCaseTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngineEdgeCaseTest.java) | 정상 주문·취소·배달비 부담·할인 경계값 |
| 4-2 | [SettlementPropertyBasedTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementPropertyBasedTest.java) | 무작위 금액·수수료율 조합에서도 차대변 합계 불변 및 취소 상쇄(0원) 증명 |
| 4-3 | [PartialRefundCalculatorTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/order/domain/PartialRefundCalculatorTest.java) | 3회 분할 환불(예: `10,000원 -> 3,333 + 3,333 + 3,334`) 잔차 0원 보존 |
| 4-4 | [ExternalReconciliationEvaluatorUnitTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluatorUnitTest.java) | 외부 정산서 누락·과다·수수료 차이 분류 |
| 4-5 | [AbExperimentStatisticsTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/analytics/application/AbExperimentStatisticsTest.java) | 표본 부족(`INSUFFICIENT_SAMPLE`), 통계적 유의(`SIGNIFICANT`), 비유한 경계값 차단 |
| 4-6 | [SettlementEnginePropertyJqwikTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java) · [PitestBoundaryMutantKillTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/PitestBoundaryMutantKillTest.java) | `jqwik` 2,000건 속성 기반 검증(100% 쿠폰·음수 미수금 `2590`·비균등 다회 환불 포함) 및 PITest 경계·산술 변이체 표적 사멸(`94.21%`) |
| 4-7 | [FinancialStateMachineActionChainTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/FinancialStateMachineActionChainTest.java) · [SettlementMetamorphicVerificationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java) | `jqwik ActionChain` 4종 상태 머신 참조 모델 대조 및 6대 메타모픽 관계(MR-1~6) 검증 |
| 4-8 | [DifferentialSettlementOracleTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialSettlementOracleTest.java) · [DifferentialPostgreSqlReconciliationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialPostgreSqlReconciliationTest.java) · [IncrementalProjectionAndDeltaParityIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/IncrementalProjectionAndDeltaParityIntegrationTest.java) | 독립 BigDecimal·집합 오라클 3종 차분 대조(3,000+건), 월별 파티션 경계(`2026_11->2026_12`) PG 18 SQL 집계 차분 대조, 15단계 증분 델타·스크래치 10컬럼 동치 및 k-분할 vs 일괄 환불 쌍둥이 0원 동치 검증 |

---

## 통과 확인 명령 및 1줄 파괴 실험

```bash
./backend/gradlew -p backend :settlebook-api:test \
  --tests "com.settlebook.api.settlement.domain.engine.*" \
  --tests "com.settlebook.api.order.domain.PartialRefundCalculatorTest" \
  --tests "com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluatorUnitTest" \
  --tests "com.settlebook.api.analytics.application.AbExperimentStatisticsTest"
./backend/gradlew -p backend :settlebook-api:pitest
```

- **1줄 파괴 반증**: `PartialRefundCalculator.java`에서 누적 비례 차감 대신 단건 비율 반올림으로 바꾸면 `PartialRefundCalculatorTest`의 3회 분할 환불(`10,000원`) 합계가 `9,999원`으로 어긋나 즉시 실패한다.
- **확인 기준**: 단위·속성·상태 머신·메타모픽 테스트 실패 0건, PITest 변이 사멸률 `90%` 이상 강제 (`Cycle 5` 기준선 `94.21%`, `993/1,054` 사멸, 미커버 `2`건).
- **다음 장**: [02. JPA 쓰기와 jOOQ 읽기 분리 · V1~V21 스키마 · 행 수준 보안](02_persistence_jpa_jooq_and_schema.md)
