---
title: ADR-0002 PostgreSQL 파티셔닝 및 키셋 벤치마크
description: 'PostgreSQL 17 월별 범위 파티셔닝과 키셋 페이지네이션 24만 행 실측 비교 기록'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2026-12-13'
---

# ADR-0002: `PostgreSQL 17` 월별 범위 파티셔닝 및 키셋 페이지네이션 실측 벤치마크

- **상태**: 실측 검증 완료 (`Verified`)
- **일자**: 2026-12-13
- **재현 테스트**: [M4ReconciliationAndQueryOptimizationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/M4ReconciliationAndQueryOptimizationTest.java)

## 1. 문제와 배경 (Why)
다점포 배달 원장(`ledger_entries`, `ledger_lines`)이 수십만~수천만 행으로 누적될 때, 단일 비파티션 테이블에서 깊은 `OFFSET` 페이지네이션으로 월별 원장을 조회하면 전체 테이블 스캔과 메모리 정렬·앞부분 행 버리기가 발생해 응답 시간이 선형으로 악화됩니다.

## 2. 적용 구조 (How)
1. **영업일 기준 월별 범위 파티셔닝**: `ledger_entries`, `ledger_lines`, `raw_delivery_events`를 `PARTITION BY RANGE (business_date)`로 분할해 조회 기간 외 파티션을 실행 계획 단계에서 제거(Partition Pruning)합니다.
2. **복합 인덱스 설계**: `idx_ledger_entries_tenant_date_id (tenant_id, business_date DESC, id DESC)`로 행 수준 보안 조건(`tenant_id = current_app_tenant_id()`)과 기간 필터, 정렬 순서를 단일 인덱스 스캔으로 처리합니다.
3. **키셋 페이지네이션(Keyset / Seek Pagination)**: `OFFSET N` 대신 `(business_date, id) < (:cursorDate, :cursorId)` 행 값 비교를 적용하고, 페이지 항목의 분개 행(`ledger_lines`)은 단일 `IN` 배치 질의로 일괄 적재해 `N+1` 질의를 원천 차단합니다.

## 3. 실측 결과 (`PostgreSQL 17.12`, 240,000건 합성 원장, 12개월 분산)

- **데이터셋**: 2026년 1월~12월 균등 분산 총 `240,000`행 (`월별 약 20,000행`)
- **대상 질의**: 2026년 12월 기간 중 `15,000`번째 이후 20건 조회 (`ANALYZE` 완료 후 `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` 실측)

| 지표 | 개선 전 (비파티션 + 깊은 `OFFSET 15000`) | 개선 후 (월별 `RANGE` 파티션 프루닝 + 복합 인덱스 + 키셋 탐색 + 행 수준 보안) | 개선 폭 |
| :--- | ---: | ---: | ---: |
| **실행 시간 (`Execution Time`)** | `34.182 ms` | `0.230 ms` | **`148.6배` 단축** |
| **공유 버퍼 블록 수 (`Shared Hit + Read Blocks`)** | `20,788 blocks` (약 `162 MiB`) | `69 blocks` (약 `552 KiB`) | **`301.3배` (`99.67%`) 절감** |
| **스캔 대상 파티션** | 전체 12개월 힙 스캔 | `ledger_entries_2026_12` 단일 파티션만 스캔 | 11개 파티션 프루닝 확인 |

## 4. 경계 및 대가 (Limit & Trade-off)
- 키셋 페이지네이션은 임의 페이지 번호 직접 점프(`100페이지로 이동`)를 지원하지 않고 이전/다음 커서 탐색에 최적화됩니다.
- 파티션 테이블의 기본 키·고유 제약에는 파티션 키(`business_date`)가 반드시 포함되어야 하며, 신규 월 진입 전 `ensure_monthly_partitions(DATE)`로 다음 월 파티션을 사전 생성해야 합니다.
