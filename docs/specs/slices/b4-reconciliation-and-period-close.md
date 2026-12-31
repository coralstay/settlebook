---
title: 'B4. 2계층 3자 대사 · 회계 기간 이중 승인 마감 · 수동 조정'
description: 'REPEATABLE READ 4축 내부 대사 + 외부 정본 키 차집합 대사(MATCHED ⇔ P = L)'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# B4. 2계층 3자 대사 · 회계 기간 이중 승인 마감 · 수동 조정

<!-- [왜] 총액 합계만 비교하면 +5,000원 누락과 -5,000원 과다 계상이 상쇄되어 0원 일치로 오판하는 R3 착시가 발생하며, 마감된 기간의 소급 변조를 차단해야 한다. -->
<!-- [동작] 플랫폼 주문·복식부기 원장·외부 회계 전표·일별 투영 4축을 REPEATABLE READ 스냅샷으로 비교하고, D+1 외부 정본 키 차집합으로 합계 상쇄 착시까지 검출한 뒤 2인 교차 승인으로 회계 기간을 마감한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*DifferentialPostgreSqlReconciliationTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 외부 정본 대사는 배달사/ERP 정산 파일 도착 시점(D+1) 이후 확정되며 실시간 1계층 대사는 5분 진행 중 유예를 둔다. -->

> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: 플랫폼 주문·복식부기 원장·외부 회계 전표·일별 투영 4축을 REPEATABLE READ 스냅샷으로 비교하고, D+1 외부 정본 키 차집합으로 합계 상쇄 착시까지 검출한 뒤 2인 교차 승인으로 회계 기간을 마감한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  Snap["REPEATABLE READ 스냅샷"] --> T1["1계층 4축 대사 (주문·원장·전표·투영)"]
  Ext["외부 정본 (P)"] --> T2["2계층 키 차집합 대사 (P = L)"]
  T1 --> Close["AccountingPeriodService (2인 교차 승인 마감)"]
  T2 --> Close
  Close -->|"마감 후 보정"| Adj["ManualAdjustmentService (ADJUSTMENT 분개)"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 총액 합계만 비교하면 +5,000원 누락과 -5,000원 과다 계상이 상쇄되어 0원 일치로 오판하는 R3 착시가 발생하며, 마감된 기간의 소급 변조를 차단해야 한다.
- **동작 순서**:
  1. ReconciliationService가 REPEATABLE READ 스냅샷 안에서 5분 유예 경계를 적용해 내부 4축(주문·원장·전표·투영) 대사를 수행한다.
  2. ExternalReconciliationEvaluator가 외부 정본 집합 P와 내부 원장 집합 L의 키 단위 대칭 차집합을 계산해 웹훅 무음 유실(R1)·ERP 고아/삭제(R2)·합계 상쇄 오류(R3)를 검출한다.
  3. AccountingPeriodService가 AccountingPeriodRules로 마감일 단조 전진·재개방 후퇴·2인 교차 승인(Maker-Checker) 자격을 검증해 accounting_periods를 잠근다.
  4. 마감 기간 정정은 원장 수정 대신 ManualAdjustmentService의 10조 원 상한 검증을 거친 명시적 ADJUSTMENT 분개로만 허용한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드
- **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** (`EXTERNAL_ERP_SIMULATOR`) — Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기

### 핵심 코드 파일 (실행·의존 순서)

- [`ReconciliationController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/ReconciliationController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/ReconciliationController.java`)
- [`ReconciliationService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java`)
- [`ExternalReconciliationEvaluator.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java`)
- [`ReconciliationAggregationRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java`)
- [`AccountingController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java`)
- [`AccountingPeriodService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java`)
- [`AccountingPeriodRules.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/domain/AccountingPeriodRules.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/accounting/domain/AccountingPeriodRules.java`)
- [`ManualAdjustmentService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/ManualAdjustmentService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/ManualAdjustmentService.java`)
- [`OrderRefundReconciliationPeriodProtocol.tla`](../../../formal/tla/OrderRefundReconciliationPeriodProtocol.tla) (`formal/tla/OrderRefundReconciliationPeriodProtocol.tla`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/reconciliations`, `/api/v1/reconciliations/external-history`, `/api/v1/reconciliations/run`, `/api/v1/reconciliations/verify-external`, `/api/v1/accounting/adjustments`, `/api/v1/accounting/periods`, `/api/v1/accounting/periods/close`, `/api/v1/accounting/periods/reopen` |
| **PostgreSQL 18 테이블** | `reconciliation_runs`, `external_reconciliation_diffs`, `accounting_periods`, `daily_store_settlements` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/reconciliation` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `Z3:accounting_period_close_reopen_monotonicity`
  - `TLA+:PubSubOutboxVoucherProtocol.ClosedPeriodProtectsMutation`
  - `TLA+:OrderRefundReconciliationPeriodProtocol.TwoPersonApprovalEnforced`
  - `TLA+:OrderRefundReconciliationPeriodProtocol.MatchedIffExactExternalEquality`
  - `TLA+:OrderRefundReconciliationPeriodProtocol.ClosedPeriodImmutability`
  - `jqwik:SetTheoreticMatchedIffExactMapEquality`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'
  ./backend/gradlew -p backend :settlebook-api:test --tests '*DifferentialPostgreSqlReconciliationTest*'
  ```
- **연계 정본 문서**:
  - [`docs/adr/0004-two-tier-external-ground-truth-reconciliation.md`](../../../docs/adr/0004-two-tier-external-ground-truth-reconciliation.md)
  - [`docs/specs/ZERO_ONE_KRW_PROOF.md`](../../../docs/specs/ZERO_ONE_KRW_PROOF.md)
- **1차 참고 도서 · 기준 원전**:
  - 데이터 분석을 위한 SQL 레시피 — 20강 여러 개의 데이터셋 비교하기(데이터 차이 추출)
  - On Double-Entry Bookkeeping: A Mathematical Treatment (2014) — 원장 균형과 보정 전표
  - 데이터 중심 애플리케이션 설계 (DDIA) — Ch.7 스냅샷 격리(REPEATABLE READ)

## 6. 적용 경계 및 한계

- 외부 정본 대사는 배달사/ERP 정산 파일 도착 시점(D+1) 이후 확정되며 실시간 1계층 대사는 5분 진행 중 유예를 둔다.
