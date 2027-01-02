---
title: Settlebook 동시성 및 3자 대사 실측 리포트
description: '트레이드오프 4축(일관성·처리량·지연 시간·단순성) 기준 동시성 제어·3자 대사 기준선(Before) 대비 개선 후(After) 실측 비교 보고서'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-17'
updated_date: '2027-01-02'
---

# Settlebook 동시성 · 3자 대사 실측 리포트 (트레이드오프 4축 기준)

> 이 문서는 `docs/reports/experiments/baseline.json`과 `docs/reports/experiments/after.json`의 실측 JSON 스냅샷만 기계적으로 파싱해 `scripts/verification/run_concurrency_reconciliation_experiment.py --generate-report`로 생성합니다. 웹 콘솔(`/reconciliation` 실험 탭) 역시 동일한 정본 JSON을 읽어 트레이드오프 4축 기준으로 표시합니다.

## 1. 트레이드오프 4축 요약표 (일관성 · 처리량 · 지연 시간 · 단순성)

| 락 · 격리 지점 (시나리오) | 1. 일관성 (`Consistency`) | 2. 처리량 (`Throughput`) | 3. 지연 시간 (`Latency`) | 4. 단순성 (`Simplicity` · 대가) |
| :--- | :--- | :--- | :--- | :--- |
| 매장 정산 쓰기 락 (`C1`) | 오류 누진 `0`·정액 `0`건 · 로열티 누진 `4400` / 정액 `3000 KRW` (쓰기 스큐 `0`) | 중복 선차단 + 정액제 무잠금·월매출 조회 생략 (동일 워밍업 `W=2·R=5` 대조에서 정액제 완료 `57ms` vs 누진제 `110ms`) | 동일 워밍업 대조 정액 vs 누진: `freshP50` `47` vs `82ms`, `freshP95` `57` vs `202ms`, `wall` `57` vs `110ms`; 구 콜드 기준선(`N=1`) 대비 정액 5지표 5/5 단축 (`dupP50` `68 -> 13`, `dupP95` `78 -> 25`, `freshP50` `179 -> 47`, `freshP95` `239 -> 57`, `wall` `326 -> 57ms`) | 규칙 분기 추가 · 누진제 동일 매장 직렬화 잔존 · 구 기준선은 콜드 `N=1` 조건이므로 동등 조건 대조는 동일 워밍업 정액 vs 누진 기준 |
| 전표 외부 전송 락 (`C2 · R4`) | 504 재시도 중복 `POST` `2 -> 1`회 (`GET` `1`회) | 8스레드 `POST` `8 -> 1`회 · 차단기 `OPEN -> CLOSED` | 외부 `HTTP` 중 DB 커넥션 미점유 · 재시도 시 `GET` 1회 추가 | 단일 JVM 메모리 한정 (다중 파드 시 DB 락·외부 멱등 키 위임) |
| 3자 대사 읽기 격리 (`C3`) | 찢어진 읽기 `0`건 · 단일 시점 스냅샷 보장 | 쓰기 비차단 · 중복 대사 즉시 `409` 거절 | 진행 중 거짓 경보 `3 -> 0`건 억제 | 스냅샷 고정 시점(`set_config`) 및 5분 유예 운영 관리 |
| 2계층 외부 원천 대사 (`R1~R3`) | 유실·삭제/고아·상쇄 `0/3 -> 3/3` 탐지 | 주문 수집 트랜잭션과 분리 실행 | 트랜잭션 밖 외부 `GET` 조회 왕복 추가 | 2단계 커밋 대신 사후 키 차집합 대사로 복잡도 상한 고정 |

## 2. 재현 가능한 실행 명령어

```bash
# 전체 실험(C1~C3, R1~R4) 재현 실행 및 표 출력
make experiment

# 단일 시나리오만 선택 실행 (C1, C2, C3, R1, R2, R3, R4)
make experiment SCENARIO=C2
make experiment SCENARIO=R4

# 커밋된 기준선(Before) 대비 개선 후(After) 4축 및 원시 지표 비교표 출력
make experiment-compare BEFORE=docs/reports/experiments/baseline.json AFTER=docs/reports/experiments/after.json

# 마크다운 리포트와 백엔드 웹 콘솔 정본 JSON 동기화 검증
make experiment-report-check
```

## 3. 기준선(Before) 대비 개선 후(After) 세부 실측 지표

| 실험 지표 | 기준선 (Before) | 개선 후 (After) | 변화 |
| :--- | ---: | ---: | :--- |
| `expC1_webhookContention.flatRate.dupP50Ms` | `68` | `13` | `-55` |
| `expC1_webhookContention.flatRate.dupP95Ms` | `78` | `25` | `-53` |
| `expC1_webhookContention.flatRate.dupSamples` | `-` | `60` | `- -> 60` |
| `expC1_webhookContention.flatRate.errors` | `0` | `0` | `0` |
| `expC1_webhookContention.flatRate.freshP50Ms` | `179` | `47` | `-132` |
| `expC1_webhookContention.flatRate.freshP95Ms` | `239` | `57` | `-182` |
| `expC1_webhookContention.flatRate.freshSamples` | `-` | `20` | `- -> 20` |
| `expC1_webhookContention.flatRate.measuredRounds` | `-` | `5` | `- -> 5` |
| `expC1_webhookContention.flatRate.orderCount` | `5` | `5` | `0` |
| `expC1_webhookContention.flatRate.royaltyFeeKrw` | `3000` | `3000` | `0` |
| `expC1_webhookContention.flatRate.wallMs` | `326` | `57` | `-269` |
| `expC1_webhookContention.flatRate.warmupRounds` | `-` | `2` | `- -> 2` |
| `expC1_webhookContention.tieredProgressive.dupP50Ms` | `21` | `21` | `0` |
| `expC1_webhookContention.tieredProgressive.dupP95Ms` | `32` | `44` | `+12` |
| `expC1_webhookContention.tieredProgressive.dupSamples` | `-` | `60` | `- -> 60` |
| `expC1_webhookContention.tieredProgressive.errors` | `0` | `0` | `0` |
| `expC1_webhookContention.tieredProgressive.freshP50Ms` | `112` | `82` | `-30` |
| `expC1_webhookContention.tieredProgressive.freshP95Ms` | `247` | `202` | `-45` |
| `expC1_webhookContention.tieredProgressive.freshSamples` | `-` | `20` | `- -> 20` |
| `expC1_webhookContention.tieredProgressive.measuredRounds` | `-` | `5` | `- -> 5` |
| `expC1_webhookContention.tieredProgressive.orderCount` | `5` | `5` | `0` |
| `expC1_webhookContention.tieredProgressive.royaltyFeeKrw` | `4400` | `4400` | `0` |
| `expC1_webhookContention.tieredProgressive.wallMs` | `249` | `110` | `-139` |
| `expC1_webhookContention.tieredProgressive.warmupRounds` | `-` | `2` | `- -> 2` |
| `expC2_singleVoucherAmplification.circuitBreakerFailedCallsFromSingleVoucher` | `4` | `1` | `-3` |
| `expC2_singleVoucherAmplification.circuitBreakerStateAfterSingleVoucher` | `OPEN` | `CLOSED` | `OPEN -> CLOSED` |
| `expC2_singleVoucherAmplification.concurrentCallers` | `8` | `8` | `0` |
| `expC2_singleVoucherAmplification.erpPostCallsOn503` | `8` | `1` | `-7` |
| `expC2_singleVoucherAmplification.erpPostCallsOnSuccess` | `8` | `1` | `-7` |
| `expC3_liveReconciliationInFlight.falsePositiveMismatchedOnFreshPending` | `3` | `0` | `-3` |
| `expC3_liveReconciliationInFlight.inFlightClassified` | `0` | `2` | `+2` |
| `expC3_liveReconciliationInFlight.lockConflicts409` | `0` | `0` | `0` |
| `expC3_liveReconciliationInFlight.p50LatencyMs` | `22` | `17` | `-5` |
| `expC3_liveReconciliationInFlight.p95LatencyMs` | `239` | `214` | `-25` |
| `expC3_liveReconciliationInFlight.tornReads` | `0` | `0` | `0` |
| `expC3_liveReconciliationInFlight.totalSnapshots` | `8` | `8` | `0` |
| `expR1_to_R4_reconciliationFaults.R1_silentWebhookDrop_1of5Missing.detectedByInternalTier1` | `False` | `False` | `유지` |
| `expR1_to_R4_reconciliationFaults.R1_silentWebhookDrop_1of5Missing.detectedByTier2External` | `-` | `True` | `- -> True` |
| `expR1_to_R4_reconciliationFaults.R1_silentWebhookDrop_1of5Missing.internalDiscrepancyKrw` | `0` | `0` | `0` |
| `expR1_to_R4_reconciliationFaults.R1_silentWebhookDrop_1of5Missing.internalStatus` | `MATCHED` | `MATCHED` | `유지` |
| `expR1_to_R4_reconciliationFaults.R1_silentWebhookDrop_1of5Missing.missingOrdersCount` | `-` | `1` | `- -> 1` |
| `expR1_to_R4_reconciliationFaults.R1_silentWebhookDrop_1of5Missing.tier2Status` | `-` | `MISMATCHED` | `- -> MISMATCHED` |
| `expR1_to_R4_reconciliationFaults.R2_erpManualDeleteAndOrphan.detectedByInternalTier1` | `False` | `False` | `유지` |
| `expR1_to_R4_reconciliationFaults.R2_erpManualDeleteAndOrphan.detectedByTier2External` | `-` | `True` | `- -> True` |
| `expR1_to_R4_reconciliationFaults.R2_erpManualDeleteAndOrphan.internalDiscrepancyKrw` | `0` | `0` | `0` |
| `expR1_to_R4_reconciliationFaults.R2_erpManualDeleteAndOrphan.internalStatus` | `MATCHED` | `MATCHED` | `유지` |
| `expR1_to_R4_reconciliationFaults.R2_erpManualDeleteAndOrphan.missingInErpCount` | `-` | `1` | `- -> 1` |
| `expR1_to_R4_reconciliationFaults.R2_erpManualDeleteAndOrphan.orphanInErpCount` | `-` | `1` | `- -> 1` |
| `expR1_to_R4_reconciliationFaults.R2_erpManualDeleteAndOrphan.tier2Status` | `-` | `MISMATCHED` | `- -> MISMATCHED` |
| `expR1_to_R4_reconciliationFaults.R3_offsettingSumZeroKeyDivergence.detectedByInternalTier1` | `False` | `False` | `유지` |
| `expR1_to_R4_reconciliationFaults.R3_offsettingSumZeroKeyDivergence.detectedByTier2External` | `-` | `True` | `- -> True` |
| `expR1_to_R4_reconciliationFaults.R3_offsettingSumZeroKeyDivergence.extraOrdersCount` | `-` | `1` | `- -> 1` |
| `expR1_to_R4_reconciliationFaults.R3_offsettingSumZeroKeyDivergence.internalDiscrepancyKrw` | `0` | `0` | `0` |
| `expR1_to_R4_reconciliationFaults.R3_offsettingSumZeroKeyDivergence.internalStatus` | `MATCHED` | `MATCHED` | `유지` |
| `expR1_to_R4_reconciliationFaults.R3_offsettingSumZeroKeyDivergence.missingOrdersCount` | `-` | `1` | `- -> 1` |
| `expR1_to_R4_reconciliationFaults.R3_offsettingSumZeroKeyDivergence.tier2Status` | `-` | `MISMATCHED` | `- -> MISMATCHED` |
| `expR1_to_R4_reconciliationFaults.R4_commitThenTimeoutRetry.firstAttemptStatus` | `FAILED` | `FAILED` | `유지` |
| `expR1_to_R4_reconciliationFaults.R4_commitThenTimeoutRetry.retryAttemptStatus` | `SENT` | `SENT` | `유지` |
| `expR1_to_R4_reconciliationFaults.R4_commitThenTimeoutRetry.totalErpGetProbes` | `0` | `1` | `+1` |
| `expR1_to_R4_reconciliationFaults.R4_commitThenTimeoutRetry.totalErpPostCalls` | `2` | `1` | `-1` |

## 4. 해결되지 않는 구조적 한계와 트레이드오프

동시성 문제에는 일관성·처리량·지연 시간·단순성을 동시에 만족하는 은탄환이 없으며, 아래 다섯 가지 경계는 의도적으로 인지·격리해야 합니다.

1. **단일 자바 가상 머신 프로세스 메모리 경계**: `Single-Flight (단일 비행 병합)`은 동일 인스턴스 내부 스레드만 합칩니다. 수평 확장된 다중 인스턴스 간 동시 실행은 데이터베이스 행 수준 잠금과 외부 전사적 자원 관리 시스템의 멱등성 키에 의존합니다.
2. **순차 의존 계산의 본질적 직렬화 비용**: 누진 로열티(`TIERED_PROGRESSIVE`)는 직전 누적 매출액에 의존하므로 동일 테넌트·동일 월 신규 주문이 몰릴 때 직렬화 대기 자체를 없앨 수 없습니다.
3. **네트워크 분할과 두 장군 문제 (`Two Generals' Problem`)**: `Read-Before-Retry (재시도 전 선조회)`는 커밋 후 시간 초과 중복 전송을 크게 줄이지만, 선조회(`GET`)와 실제 전송(`POST`) 사이의 네트워크 분할 경합을 이론적으로 `0`으로 만들지는 못합니다.
4. **독립 시스템 간 2단계 커밋 불가**: 배달 플랫폼·Settlebook·외부 회계 시스템은 독립 저장소이므로 실시간 원자적 일관성 대신 불변 복식부기 원장 + 멱등성 키 + 2계층 외부 원천 사후 차집합 대사 및 보정으로 복구 시간을 최소화합니다.
5. **인프로세스 관찰자 효과 및 기준선 조건 차이 (방법론적 경계)**: 현행 `after.json`의 `C1`은 JVM·HikariCP·PostgreSQL 콜드 스타트와 실행 순서 편향을 제거하기 위해 워밍업 `2`회 후 정액제·누진제를 교차 순서로 `5`회 반복(신규 `20`건·중복 `60`건 표본)했고, 정액제 경로에서 불필요한 월 누적 매출 `SUM` 조회를 제거했습니다. 반면 과거 커밋된 `baseline.json`은 워밍업 없는 콜드 `N=1` 조건으로 기록되었으므로, 정액제 무잠금 경로의 공정한 지연 대조는 동일 워밍업 실행 내부의 `flatRate` 대 `tieredProgressive` 비교를 기준으로 삼습니다. 결정론적 불변식(오류 `0`건·로열티 합계·호출 횟수·차단기 상태·찢어진 읽기·거짓 경보·외부 탐지)을 1급 판정 기준으로 유지하며, 운영 네트워크 꼬리 지연 검증은 외부 독립 부하 생성기(k6·Prometheus)로 분리합니다.
