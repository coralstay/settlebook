---
title: 'R2. PostgreSQL 18 27개 테이블 · 월별 파티셔닝 · 행 수준 보안 · JPA/jOOQ 경계'
description: 'Flyway V1~V24 스키마, FORCE RLS, 불변 트리거, JPA 쓰기 대 jOOQ 키셋 읽기 분리'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# R2. PostgreSQL 18 27개 테이블 · 월별 파티셔닝 · 행 수준 보안 · JPA/jOOQ 경계

<!-- [왜] 27개 테이블과 24개 마이그레이션을 파일마다 쫓아가면 어느 테이블이 파티셔닝·불변·RLS 대상인지 놓치기 쉽고, JPA N+1이나 OFFSET 스캔이 재유입될 위험이 크다. -->
<!-- [동작] Flyway V1~V24가 정의하는 27개 논리 테이블(및 3개 _default 파티션)의 도메인 소속, 월별 RANGE 파티셔닝, 비슈퍼유저 FORCE RLS, 불변 원장·차대변 지연 균형 트리거, JPA 쓰기/jOOQ 읽기 경계를 한곳에 정리한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*M4ReconciliationAndQueryOptimizationTest*' 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 24만 행 5단계 변인 소거 실측(ADR-0002)은 로컬 단일 PostgreSQL 18 핫 캐시 기준이며 수천만 행 콜드 디스크 환경은 별도 측정이 필요하다. -->

> 관점: **2. 런타임 · 데이터베이스 · 통계 쿼리 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: Flyway V1~V24가 정의하는 27개 논리 테이블(및 3개 _default 파티션)의 도메인 소속, 월별 RANGE 파티셔닝, 비슈퍼유저 FORCE RLS, 불변 원장·차대변 지연 균형 트리거, JPA 쓰기/jOOQ 읽기 경계를 한곳에 정리한다.

## 1. 흐름 도식

```mermaid
erDiagram
  TENANTS ||--o{ STORES : owns
  TENANTS ||--o{ NORMALIZED_ORDERS : scopes
  NORMALIZED_ORDERS ||--o{ LEDGER_ENTRIES : posts
  LEDGER_ENTRIES ||--|{ LEDGER_LINES : balances
  LEDGER_ENTRIES ||--o{ ACCOUNTING_VOUCHERS : dispatches
  STORES ||--o{ DAILY_STORE_SETTLEMENTS : aggregates
  TENANTS ||--o{ ACCOUNTING_PERIODS : closes
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 27개 테이블과 24개 마이그레이션을 파일마다 쫓아가면 어느 테이블이 파티셔닝·불변·RLS 대상인지 놓치기 쉽고, JPA N+1이나 OFFSET 스캔이 재유입될 위험이 크다.
- **동작 순서**:
  1. V1~V24 스키마를 5개 도메인 그룹(테넌트/인증 5, 정산/원장/환불 7, 아웃박스/전표/대사 6, UX/A·B 실험 5, 보안 감사/캐시 에포크 4)으로 관리한다.
  2. raw_delivery_events·ledger_entries·ledger_lines는 business_date 월별 RANGE 파티셔닝 + V9 자동 사전 생성 + V22 DEFAULT 파티션 오염 차단 트리거를 적용한다.
  3. settlebook_app 비슈퍼유저(NOBYPASSRLS)와 FORCE ROW LEVEL SECURITY + fail-closed current_app_tenant_id()로 WHERE 절 누락 시에도 타 테넌트 접근을 0건으로 막는다.
  4. ArchUnit 규칙으로 단건 상태 변경·@Version 쓰기는 JPA, 대용량 키셋 원장 조회(S0 26.534ms -> S4 0.115ms)·대사·배치 선점은 타입 안전 jOOQ로 분리한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드
- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환

### 핵심 코드 파일 (실행·의존 순서)

- [`V1__init_settlement_ledger.sql`](../../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) (`backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql`)
- [`V5__security_rls_child_partitions_and_immutability.sql`](../../../backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql) (`backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql`)
- [`V9__partition_auto_ensure_security_definer.sql`](../../../backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql) (`backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql`)
- [`V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql`](../../../backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql) (`backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql`)
- [`SettlementReportController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java`)
- [`LedgerQueryRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java`)
- [`SettlementReportRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/reports/stores`, `/api/v1/reports/daily-settlements`, `/api/v1/reports/daily-settlements/export.csv`, `/api/v1/reports/ledgers`, `/api/v1/reports/ledgers/export.csv` |
| **PostgreSQL 18 테이블** | `tenants`, `raw_delivery_events`, `normalized_orders`, `ledger_entries`, `ledger_lines`, `accounting_vouchers`, `daily_store_settlements` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/ledgers` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `ArchUnit:JpaWriteAndJooqReadCqrsBoundary`
  - `sql-guard:S05_NonDestructiveDdl_and_S06_FlywayFuture`
  - `sync_use_cases:100PercentFlywayTableCoverage`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*'
  ./backend/gradlew -p backend :settlebook-api:test --tests '*M4ReconciliationAndQueryOptimizationTest*'
  ```
- **연계 정본 문서**:
  - [`docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md`](../../../docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md)
  - [`docs/anatomy/02_persistence_jpa_jooq_and_schema.md`](../../../docs/anatomy/02_persistence_jpa_jooq_and_schema.md)
- **1차 참고 도서 · 기준 원전**:
  - 친절한 SQL 튜닝 · 오라클 성능 고도화 원리와 해법 — 복합 인덱스·월별 파티션 프루닝·키셋 탐색
  - SQL 안티패턴 — 불변 원장·정수 화폐·다중 테넌트 스키마 설계
  - Design Patterns for Cloud Native Applications — 4.6.2 명령과 조회 책임 분리(CQRS)

## 6. 적용 경계 및 한계

- 24만 행 5단계 변인 소거 실측(ADR-0002)은 로컬 단일 PostgreSQL 18 핫 캐시 기준이며 수천만 행 콜드 디스크 환경은 별도 측정이 필요하다.
