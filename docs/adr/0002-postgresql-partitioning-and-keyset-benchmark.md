---
title: ADR-0002 PostgreSQL 파티셔닝 및 키셋 벤치마크
description: 'PostgreSQL 18 월별 범위 파티셔닝·복합 인덱스·키셋 페이지네이션 24만 행 결합 실측 기록 및 3중 교란·판본 이력 공개'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2026-12-19'
---

# ADR-0002: `PostgreSQL 18` 월별 범위 파티셔닝 · 복합 인덱스 · 키셋 페이지네이션 실측 기록

<!-- [왜] 비파티션 깊은 OFFSET 원장 조회의 힙 스캔·정렬 비용 문제를 해결한 구조를 기록하되, 3중 변수 교란·단발 측정 한계와 PostgreSQL 17.12에서 18.7로의 판본 이력을 투명하게 공개한다. -->
<!-- [동작] 24만 행 합성 원장에 월별 RANGE 파티셔닝·복합 인덱스·키셋 탐색을 적용한 재현 테스트 구조와 2026-12-13(PostgreSQL 17.12)·2026-12-15(PostgreSQL 18.7) EXPLAIN (ANALYZE, BUFFERS) 실측치를 기록한다. -->
<!-- [확인] M4ReconciliationAndQueryOptimizationTest 실행 및 커밋된 원시 JUnit XML(TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml)로 파티션 프루닝과 블록 절감 방향을 검증한다. -->
<!-- [한계] 파티셔닝·복합 인덱스·키셋 3변수를 분리 소거(ablation)하지 않은 N=1 단발 측정이며 UNLOGGED/비RLS 기준선과 비교했으므로, 배수 수치를 단일 기법의 독립 성능 근거로 귀속할 수 없다. -->

- **상태**: 실측 검증 완료 (`Verified`, 2026-12-19 적대적 감사 `SB-01` 방법론·판본 정정 반영)
- **일자**: 2026-12-13 (개정 2026-12-19)
- **현행 런타임 판본**: `PostgreSQL 18` (`docker-compose.yml` · `TestcontainersConfiguration.java` `postgres:18-alpine`, 커밋된 원시 테스트 로그 기준 `PostgreSQL 18.7`, 운영 `Cloud SQL PostgreSQL 18`)
- **재현 테스트**: [M4ReconciliationAndQueryOptimizationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/M4ReconciliationAndQueryOptimizationTest.java)
- **커밋된 원시 실행 로그**: [TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml](../reports/raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml)

## 1. 문제와 배경 (Why)
다점포 배달 원장(`ledger_entries`, `ledger_lines`)이 수십만~수천만 행으로 누적될 때, 단일 비파티션 테이블에서 복합 인덱스 없이 깊은 `OFFSET` 페이지네이션으로 월별 원장을 조회하면 전체 테이블 스캔과 메모리 정렬·앞부분 행 버리기가 발생해 응답 시간이 선형으로 악화됩니다.

## 2. 적용 구조 (How)
1. **영업일 기준 월별 범위 파티셔닝**: `ledger_entries`, `ledger_lines`, `raw_delivery_events`를 `PARTITION BY RANGE (business_date)`로 분할해 조회 기간 외 파티션을 실행 계획 단계에서 제거(Partition Pruning)합니다.
2. **복합 인덱스 설계**: `idx_ledger_entries_tenant_date_id (tenant_id, business_date DESC, id DESC)`로 행 수준 보안 조건(`tenant_id = current_app_tenant_id()`)과 기간 필터, 정렬 순서를 단일 인덱스 스캔으로 처리합니다.
3. **키셋 페이지네이션(Keyset / Seek Pagination)**: `OFFSET N` 대신 `(business_date, id) < (:cursorDate, :cursorId)` 행 값 비교를 적용하고, 페이지 항목의 분개 행(`ledger_lines`)은 단일 `IN` 배치 질의로 일괄 적재해 `N+1` 질의를 원천 차단합니다.

## 3. 실측 결과 (240,000건 합성 원장, 12개월 분산 · 3중 결합 처치 단발 측정)

> **방법론 및 판본 공개 (`SB-01`)**: 아래 비교는 기준선(`bench_ledger_unpartitioned`: 비파티션 + 복합 인덱스 없음 + `OFFSET 15000` + `UNLOGGED` + 비RLS)과 최종 적용 구조(`ledger_entries`: 월별 `RANGE` 파티셔닝 + 복합 인덱스 + 키셋 탐색 + `LOGGED` + 행 수준 보안)를 **단발 1회(`N=1`)** 실행으로 한꺼번에 비교한 **3중 교란(3-Way Confounded)** 측정치입니다. 파티셔닝·복합 인덱스·키셋 페이지네이션 각각의 단일 변수 소거 실험(single-variable ablation)을 수행하지 않았으므로, 아래 배수(`170.5배` / 과거 `148.6배`)를 어느 한 기법 단독 효과로 분리 귀속할 수 없습니다. 또한 초기 2026-12-13 기록은 저장소 판본 상향 이전의 `PostgreSQL 17.12` 환경 측정치이며, 현행 저장소(`postgres:18-alpine`)에서 재실행해 커밋된 원시 JUnit XML 기준 판본은 `PostgreSQL 18.7`입니다.

- **데이터셋**: 2026년 1월~12월 균등 분산 총 `240,000`행 (`월별 약 20,000행`)
- **대상 질의**: 2026년 12월 기간 중 `15,000`번째 이후 20건 조회 (`ANALYZE` 완료 후 `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` 단발 1회 실측)

### 3.1 현행 런타임 실측 (`PostgreSQL 18.7` · `postgres:18-alpine`, 2026-12-15 원시 JUnit XML 기록)

| 지표 | 기준선 (비파티션 + 복합 인덱스 없음 + 깊은 `OFFSET 15000`, `UNLOGGED`) | 결합 적용 (월별 `RANGE` 파티션 프루닝 + 복합 인덱스 + 키셋 탐색 + 행 수준 보안) | 결합 변화 (단일 변수 미분리) |
| :--- | ---: | ---: | ---: |
| **실행 시간 (`Execution Time`)** | `24.723 ms` | `0.145 ms` | **`170.5배` 단축** *(3변수 결합·N=1)* |
| **공유 버퍼 블록 수 (`Shared Hit + Read Blocks`)** | `20,674 blocks` (약 `161.5 MiB`) | `69 blocks` (약 `552 KiB`) | **`299.6배` (`99.67%`) 절감** |
| **스캔 대상 파티션** | 전체 12개월 힙 스캔 | `ledger_entries_2026_12` 단일 파티션만 스캔 | 11개 파티션 프루닝 확인 |

### 3.2 과거 판본 이력 (`PostgreSQL 17.12`, 2026-12-13 최초 M4 기록 · 판본 상향 전 보존)

| 지표 | 기준선 (비파티션 + 복합 인덱스 없음 + 깊은 `OFFSET 15000`) | 결합 적용 (월별 `RANGE` 파티션 프루닝 + 복합 인덱스 + 키셋 탐색 + 행 수준 보안) | 결합 변화 (단일 변수 미분리) |
| :--- | ---: | ---: | ---: |
| **실행 시간 (`Execution Time`)** | `34.182 ms` | `0.230 ms` | **`148.6배` 단축** *(3변수 결합·N=1)* |
| **공유 버퍼 블록 수 (`Shared Hit + Read Blocks`)** | `20,788 blocks` (약 `162 MiB`) | `69 blocks` (약 `552 KiB`) | **`301.3배` (`99.67%`) 절감** |
| **스캔 대상 파티션** | 전체 12개월 힙 스캔 | `ledger_entries_2026_12` 단일 파티션만 스캔 | 11개 파티션 프루닝 확인 |

## 4. 경계 및 대가 (Limit & Trade-off)
- **3중 변수 교란 및 단발 측정 한계**: 파티셔닝·복합 인덱스·키셋 페이지네이션의 개별 기여도를 정량 분리하려면 `(비파티션+복합인덱스+OFFSET)` → `(비파티션+복합인덱스+키셋)` → `(파티션+복합인덱스+OFFSET)` → `(파티션+복합인덱스+키셋)` 4단계 요인 실험과 워밍업·다회 반복·신뢰구간 계측이 별도로 필요합니다. 본 테스트의 단언(`assertThat`)은 11개 파티션 프루닝 여부와 결합 적용 후 블록 수·실행 시간 감소 방향 확인에 한정됩니다.
- **비대칭 테이블 조건**: 기준선 테이블은 `UNLOGGED`이며 행 수준 보안이 비활성화된 반면, `ledger_entries`는 `LOGGED` 파티션 테이블이며 행 수준 보안이 활성화되어 있습니다.
- 키셋 페이지네이션은 임의 페이지 번호 직접 점프(`100페이지로 이동`)를 지원하지 않고 이전/다음 커서 탐색에 최적화됩니다.
- 파티션 테이블의 기본 키·고유 제약에는 파티션 키(`business_date`)가 반드시 포함되어야 하며, 신규 월 진입 전 `ensure_monthly_partitions(DATE)`로 다음 월 파티션을 사전 생성해야 합니다.
