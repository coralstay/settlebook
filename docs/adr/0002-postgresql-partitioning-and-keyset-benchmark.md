---
title: ADR-0002 PostgreSQL 파티셔닝 및 키셋 벤치마크
description: 'PostgreSQL 18 24만 행 대칭 LOGGED 테이블 5단계 단일 변인 소거·반복 실측 기록 및 과거 판본 이력'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2026-12-19'
---

# ADR-0002: `PostgreSQL 18` 월별 범위 파티셔닝 · 복합 인덱스 · 키셋 페이지네이션 실측 기록

<!-- [왜] 비파티션 깊은 OFFSET 원장 조회의 힙 스캔·정렬 비용 문제를 해결한 구조를 기록하고, 5단계 단일 변인 소거(ablation)·반복 실측으로 복합 인덱스·키셋 탐색·파티셔닝의 개별 기여도와 한계를 투명하게 분리 공개한다. -->
<!-- [동작] 24만 행 대칭 LOGGED 합성 원장에 대해 S0(비파티션·무인덱스·OFFSET)부터 S4(파티션·복합인덱스·키셋·행 수준 보안)까지 각 3회 워밍업 + 15회 반복 EXPLAIN (ANALYZE, BUFFERS) 실측치와 과거 단발 이력을 기록한다. -->
<!-- [확인] M4ReconciliationAndQueryOptimizationTest 실행 및 JUnit XML 로그로 11개 파티션 프루닝, 단계별 공유 버퍼 절감, 중앙값 실행 시간 단축을 검증한다. -->
<!-- [한계] 로컬 단일 Testcontainers PostgreSQL 18 핫 캐시 환경 실측치이며, S3·S4는 운영과 동일하게 행 수준 보안(RLS)을 활성화해 비RLS 기준선(S0~S2) 대비 보수적 조건에서 측정했다. -->

- **상태**: 5단계 변인 분리·반복 실측 완료 (`Verified`, 2026-12-19 대칭 `LOGGED` 워밍업 3회 + 15회 반복 소거 실험 반영)
- **일자**: 2026-12-13 (개정 2026-12-19)
- **현행 런타임 판본**: `PostgreSQL 18` (`docker-compose.yml` · `TestcontainersConfiguration.java` `postgres:18-alpine`, 원시 테스트 로그 기준 `PostgreSQL 18.7`, 운영 `Cloud SQL PostgreSQL 18`)
- **재현 테스트**: [M4ReconciliationAndQueryOptimizationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/M4ReconciliationAndQueryOptimizationTest.java)
- **커밋된 원시 실행 로그**: [TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml](../reports/raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml)

## 1. 문제와 배경 (Why)
다점포 배달 원장(`ledger_entries`, `ledger_lines`)이 수십만~수천만 행으로 누적될 때, 단일 비파티션 테이블에서 복합 인덱스 없이 깊은 `OFFSET` 페이지네이션으로 월별 원장을 조회하면 전체 테이블 스캔과 메모리 정렬·앞부분 행 버리기가 발생해 응답 시간이 선형으로 악화됩니다.

## 2. 적용 구조 (How)
1. **영업일 기준 월별 범위 파티셔닝**: `ledger_entries`, `ledger_lines`, `raw_delivery_events`를 `PARTITION BY RANGE (business_date)`로 분할해 조회 기간 외 파티션을 실행 계획 단계에서 제거(Partition Pruning)하고, 월별 인덱스 크기 상한과 `DROP TABLE` 기반 `O(1)` 보존 만료를 확보합니다.
2. **복합 인덱스 설계**: `idx_ledger_entries_tenant_date_id (tenant_id, business_date DESC, id DESC)`로 행 수준 보안 조건(`tenant_id = current_app_tenant_id()`)과 기간 필터, 정렬 순서를 단일 인덱스 스캔으로 처리합니다.
3. **키셋 페이지네이션(Keyset / Seek Pagination)**: `OFFSET N` 대신 `(business_date, id) < (:cursorDate, :cursorId)` 행 값 비교를 적용하고, 페이지 항목의 분개 행(`ledger_lines`)은 단일 `IN` 배치 질의로 일괄 적재해 `N+1` 질의를 원천 차단합니다.

## 3. 실측 결과 (240,000건 대칭 `LOGGED` 합성 원장 · 5단계 단일 변인 소거 · 워밍업 3회 + 15회 반복)

- **데이터셋**: 2026년 1월~12월 균등 분산 총 `240,000`행 (`월별 약 20,000행`), 기준선(`bench_ledger_unpartitioned`)과 운영 파티션 테이블(`ledger_entries`) 모두 대칭 `LOGGED` 테이블로 생성 후 `ANALYZE` 수행
- **대상 질의**: 2026년 12월 기간 중 `15,000`번째 이후 20건 조회 (`EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)`, 단계별 워밍업 `3`회 폐기 후 `15`회 반복 측정)

### 3.1 5단계 단일 변인 소거 실측 (`PostgreSQL 18.7` · `postgres:18-alpine`, 2026-12-19)

| 단계 | 구성 (`LOGGED` 240,000행) | 중앙값 (`p50`) | `p95` | 평균 ± 표준편차 | 공유 버퍼 블록 (`Hit + Read`) | 스캔 파티션 |
| :--- | :--- | ---: | ---: | ---: | ---: | :--- |
| **`S0`** | 비파티션 · 복합 인덱스 없음 · `OFFSET 15000` | `26.534 ms` | `56.225 ms` | `29.490 ± 11.105 ms` | `20,674 blocks` | 비파티션 전체 힙 스캔 |
| **`S1`** | 비파티션 · **+복합 인덱스** · `OFFSET 15000` | `5.538 ms` | `8.251 ms` | `5.548 ± 1.110 ms` | `30,260 blocks` | 비파티션 인덱스+힙 15,020건 |
| **`S2`** | 비파티션 · +복합 인덱스 · **+키셋 탐색** | `0.039 ms` | `0.247 ms` | `0.066 ± 0.057 ms` | `46 blocks` | 비파티션 인덱스 탐색 20건 |
| **`S3`** | **월별 `RANGE` 파티션** · +복합 인덱스 · `OFFSET 15000` · 행 수준 보안 | `10.040 ms` | `18.364 ms` | `9.996 ± 3.531 ms` | `45,426 blocks` | `ledger_entries_2026_12` 단독 |
| **`S4`** | **월별 `RANGE` 파티션** · +복합 인덱스 · **+키셋 탐색** · 행 수준 보안 (운영) | `0.115 ms` | `0.717 ms` | `0.156 ± 0.155 ms` | `69 blocks` | `ledger_entries_2026_12` 단독 |

### 3.2 기법별 단일 변인 기여도 분해

| 분리 비교 | 분리된 변수 | 중앙값 실행 시간 변화 | 공유 버퍼 블록 변화 | 해석 |
| :--- | :--- | :--- | :--- | :--- |
| **`S0 → S1`** | 복합 인덱스 단독 | `26.534 → 5.538 ms` (**`4.8배`** 단축) | `20,674 → 30,260` (`+46.4%`) | 전체 힙 스캔·정렬을 제거해 실행 시간은 단축되나, `OFFSET 15000`이 무작위 `UUID` 15,020건을 힙에서 개별 조회하므로 공유 버퍼 히트 횟수는 오히려 증가 |
| **`S1 → S2`** | 키셋 탐색 단독 (비파티션) | `5.538 → 0.039 ms` (**`142.0배`** 단축) | `30,260 → 46` (**`-99.85%`**) | 깊은 `OFFSET` 스킵 비용을 제거하는 **지연·버퍼 절감의 지배적 요인** |
| **`S3 → S4`** | 키셋 탐색 단독 (파티션+행 수준 보안) | `10.040 → 0.115 ms` (**`87.3배`** 단축) | `45,426 → 69` (**`-99.85%`**) | 파티션+행 수준 보안 환경에서도 키셋 탐색이 버퍼 `99.85%`와 지연을 압도적으로 절감 |
| **`S2 → S4`** | 월별 파티션 프루닝 + 행 수준 보안 | `0.039 → 0.115 ms` (`+0.076 ms`) | `46 → 69` (`+23 blocks`) | 24만 행 핫 캐시에서는 행 수준 보안 평가·파티션 라우팅 오버헤드로 단일 페이지 지연은 비RLS 비파티션보다 약간 높음. 파티셔닝의 주효과는 11/12 파티션 프루닝, 월별 인덱스 크기 상한, `DROP TABLE` 기반 `O(1)` 보존 만료 |
| **`S0 → S4`** | 전체 결합 적용 | `26.534 → 0.115 ms` (**`230.7배`** 단축) | `20,674 → 69` (**`299.6배` · `-99.67%`**) | 복합 인덱스(`4.8배`) + 키셋 탐색(`87~142배`) + 파티션 프루닝(11/12 제외)의 결합 결과 |

### 3.3 과거 단발(`N=1` · `UNLOGGED` 기준선) 측정 이력 보존

| 측정 일자 · 판본 | 기준선 (`UNLOGGED` · 비파티션 · 무인덱스 · `OFFSET 15000`) | 결합 적용 (`S4` 상당) | 비고 |
| :--- | :--- | :--- | :--- |
| `2026-12-15` · `PostgreSQL 18.7` | `24.723 ms` · `20,674 blocks` | `0.145 ms` · `69 blocks` (`170.5배`) | 3중 교란 단발(`N=1`), 위 3.1 5단계 소거 실측으로 대체 |
| `2026-12-13` · `PostgreSQL 17.12` | `34.182 ms` · `20,788 blocks` | `0.230 ms` · `69 blocks` (`148.6배`) | 최초 M4 판본 상향 전 단발 기록 |

## 4. 경계 및 대가 (Limit & Trade-off)
- **핫 캐시 및 행 수준 보안 비대칭 경계**: 본 실측은 로컬 단일 `Testcontainers PostgreSQL 18` 핫 캐시(메모리 적중) 기준입니다. 또한 `S0~S2`는 비RLS `LOGGED` 테이블이고 `S3~S4`는 운영과 동일한 행 수준 보안(`current_app_tenant_id()`)이 활성화된 `ledger_entries`이므로 `S3·S4` 수치는 보수적으로 측정되었습니다. 수천만 행 규모의 콜드 디스크(캐시 초과) 환경에서 파티션별 인덱스 적재 이점은 별도 대규모 디스크 벤치마크로 검증해야 합니다.
- 키셋 페이지네이션은 임의 페이지 번호 직접 점프(`100페이지로 이동`)를 지원하지 않고 이전/다음 커서 탐색에 최적화됩니다.
- 파티션 테이블의 기본 키·고유 제약에는 파티션 키(`business_date`)가 반드시 포함되어야 하며, 신규 월 진입 전 `ensure_monthly_partitions(DATE)`로 다음 월 파티션을 사전 생성해야 합니다.
