---
title: Settlebook 동시성 및 3자 대사 실측 리포트
description: '동시성 호출 증폭·진행 중 오탐 경보·3자 대사 4대 사각지대의 기준선(Before) 대비 개선 후(After) 실측 비교 및 구조적 한계 보고서'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-17'
updated_date: '2026-12-17'
---

# Settlebook 동시성 · 3자 대사 실측 리포트

> 이 문서는 `docs/reports/experiments/baseline.json`과 `docs/reports/experiments/after.json`의 실측 JSON 스냅샷만 기계적으로 파싱해 `scripts/run_concurrency_reconciliation_experiment.py --generate-report`로 생성합니다. 웹 콘솔(`/experiments`) 역시 동일한 정본 JSON을 읽어 표시하며 실시간 재실행을 제공합니다.

## 1. 재현 가능한 실행 명령어

```bash
# 전체 7개 실험(C1~C3, R1~R4) 재현 실행 및 표 출력
make experiment

# 단일 시나리오만 선택 실행 (C1, C2, C3, R1, R2, R3, R4)
make experiment SCENARIO=C2
make experiment SCENARIO=R4

# 커밋된 기준선(Before) 대비 개선 후(After) 비교표 출력
make experiment-compare BEFORE=docs/reports/experiments/baseline.json AFTER=docs/reports/experiments/after.json

# 마크다운 리포트와 백엔드 웹 콘솔 정본 JSON 동기화 검증
make experiment-report-check
```

## 2. 기준선(Before) 대비 개선 후(After) 전체 지표 비교

| 실험 지표 | 기준선 (Before) | 개선 후 (After) | 변화 |
| :--- | ---: | ---: | :--- |
| `expC1_webhookContention.flatRate.dupP50Ms` | `68` | `92` | `+24` |
| `expC1_webhookContention.flatRate.dupP95Ms` | `78` | `122` | `+44` |
| `expC1_webhookContention.flatRate.errors` | `0` | `0` | `0` |
| `expC1_webhookContention.flatRate.freshP50Ms` | `179` | `279` | `+100` |
| `expC1_webhookContention.flatRate.freshP95Ms` | `239` | `319` | `+80` |
| `expC1_webhookContention.flatRate.orderCount` | `5` | `5` | `0` |
| `expC1_webhookContention.flatRate.royaltyFeeKrw` | `3000` | `3000` | `0` |
| `expC1_webhookContention.flatRate.wallMs` | `326` | `387` | `+61` |
| `expC1_webhookContention.tieredProgressive.dupP50Ms` | `21` | `12` | `-9` |
| `expC1_webhookContention.tieredProgressive.dupP95Ms` | `32` | `23` | `-9` |
| `expC1_webhookContention.tieredProgressive.errors` | `0` | `0` | `0` |
| `expC1_webhookContention.tieredProgressive.freshP50Ms` | `112` | `93` | `-19` |
| `expC1_webhookContention.tieredProgressive.freshP95Ms` | `247` | `157` | `-90` |
| `expC1_webhookContention.tieredProgressive.orderCount` | `5` | `5` | `0` |
| `expC1_webhookContention.tieredProgressive.royaltyFeeKrw` | `4400` | `4400` | `0` |
| `expC1_webhookContention.tieredProgressive.wallMs` | `249` | `158` | `-91` |
| `expC2_singleVoucherAmplification.circuitBreakerFailedCallsFromSingleVoucher` | `4` | `1` | `-3` |
| `expC2_singleVoucherAmplification.circuitBreakerStateAfterSingleVoucher` | `OPEN` | `CLOSED` | `OPEN -> CLOSED` |
| `expC2_singleVoucherAmplification.concurrentCallers` | `8` | `8` | `0` |
| `expC2_singleVoucherAmplification.erpPostCallsOn503` | `8` | `1` | `-7` |
| `expC2_singleVoucherAmplification.erpPostCallsOnSuccess` | `8` | `1` | `-7` |
| `expC3_liveReconciliationInFlight.falsePositiveMismatchedOnFreshPending` | `3` | `0` | `-3` |
| `expC3_liveReconciliationInFlight.inFlightClassified` | `0` | `4` | `+4` |
| `expC3_liveReconciliationInFlight.lockConflicts409` | `0` | `0` | `0` |
| `expC3_liveReconciliationInFlight.p50LatencyMs` | `22` | `15` | `-7` |
| `expC3_liveReconciliationInFlight.p95LatencyMs` | `239` | `131` | `-108` |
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

## 3. 시나리오별 설계 의도 및 검증 요약

| 시나리오 | 문제 상황 | 적용 장치 | 판정 기준 |
| :--- | :--- | :--- | :--- |
| `C1` 웹훅 중복 폭주 + 누진 수수료 경합 | 중복 재전송 12스레드 + 신규 주문 4스레드 동시 유입 시 행 잠금 경합 | 중복 이벤트 선제거 후 누진 요율만 `FOR NO KEY UPDATE` 획득, 정액제는 무잠금 경로 | 오류 `0`건, 주문 `5`건, 로열티 `3,000`/`4,400 KRW` 정확 |
| `C2` 단일 전표 8스레드 동시 전송 증폭 | 같은 전표 1건에 8스레드가 동시 전송하면 외부 호출 8배 증폭 및 회로 차단기 오개방 | `VoucherDispatchService` 단일 비행 병합(`Single-Flight`) | 정상·503 모두 외부 `POST` `8 -> 1`회, 회로 차단기 `OPEN -> CLOSED` |
| `C3` 활성 트래픽 중 실시간 3자 대사 | 비동기 전송 진행 중(`PENDING`) 전표로 인한 거짓 불일치 경보 | `REPEATABLE READ` + 자문 락 + 5분 유예 구간(`PIPELINE_IN_FLIGHT`, `alertable=false`) | 찢어진 읽기 `0`건, 거짓 불일치 경보 `3 -> 0`건 |
| `R1` 배달 플랫폼 웹훅 침묵 유실 | 플랫폼 정산서 5건 중 1건 미도달 시 1계층 내부 대사는 `MATCHED (0 KRW)` 오판 | 2계층 외부 원천 대사(`POST /api/v1/reconciliations/verify-external`) 키 차집합 | `missingInSettlebookOrders`에 누락 주문 1건 정확 탐지 |
| `R2` 외부 회계 수동 삭제 + 시점 복구 고아 전표 | 내부 `SENT` 레코드와 실제 외부 회계 원장 불일치 | 외부 `GET /erp/v1/vouchers` 원천 대조 + `ISO-8601` 날짜 파라미터 고정 | `missingInExternalErpVouchers` 1건·`orphanInExternalErpVouchers` 1건 동시 탐지 |
| `R3` 합계 0원 상쇄 불일치(`+22,000/-22,000`) | 금액 합계만 대조하면 누락 1건과 초과 1건이 상쇄되어 `0 KRW` 은폐 | 주문 키 단위 양방향 차집합 비교 | `missingOrdersCount=1`, `extraOrdersCount=1` 동시 탐지 |
| `R4` 외부 커밋 후 504 시간 초과 재시도 | 외부 저장 성공 뒤 응답 시간 초과 시 블라인드 재전송으로 중복 `POST` 발생 | 재시도 전 선조회(`Read-Before-Retry`, `GET ?idempotencyKey=...`) | `GET` 선조회 `0 -> 1`회, 누적 `POST` `2 -> 1`회로 회수 |

## 4. 해결되지 않는 구조적 한계와 트레이드오프

동시성 문제에는 일관성·처리량·지연 시간·단순성을 동시에 만족하는 은탄환이 없으며, 아래 네 가지 경계는 의도적으로 인지·격리해야 합니다.

1. **단일 자바 가상 머신 프로세스 메모리 경계**: `Single-Flight (단일 비행 병합)`은 동일 인스턴스 내부 스레드만 합칩니다. 수평 확장된 다중 인스턴스 간 동시 실행은 데이터베이스 행 수준 잠금과 외부 전사적 자원 관리 시스템의 멱등성 키에 의존합니다.
2. **순차 의존 계산의 본질적 직렬화 비용**: 누진 로열티(`TIERED_PROGRESSIVE`)는 직전 누적 매출액에 의존하므로 동일 테넌트·동일 월 신규 주문이 몰릴 때 직렬화 대기 자체를 없앨 수 없습니다.
3. **네트워크 분할과 두 장군 문제 (`Two Generals' Problem`)**: `Read-Before-Retry (재시도 전 선조회)`는 커밋 후 시간 초과 중복 전송을 크게 줄이지만, 선조회(`GET`)와 실제 전송(`POST`) 사이의 네트워크 분할 경합을 이론적으로 `0`으로 만들지는 못합니다.
4. **독립 시스템 간 2단계 커밋 불가**: 배달 플랫폼·Settlebook·외부 회계 시스템은 독립 저장소이므로 실시간 원자적 일관성 대신 불변 복식부기 원장 + 멱등성 키 + 2계층 외부 원천 사후 차집합 대사 및 보정으로 복구 시간을 최소화합니다.
5. **소표본 지연 노이즈와 인프로세스 관찰자 효과 (방법론적 경계)**: `C1`(신규 4건)·`C3`(스냅샷 8건)의 `p50`/`p95` 밀리초 수치는 워밍업 없는 소표본 참고치이므로 성능 벤치마크 근거로 단정하지 않고 결정론적 불변식(호출 횟수·차단기 상태·찢어진 읽기·거짓 경보·외부 탐지)을 1급 판정 기준으로 삼습니다. 통계적 꼬리 지연 검증은 외부 독립 부하 생성기(워밍업·다회 반복·신뢰구간·Prometheus 수집)로 별도 분리합니다.
