---
title: 'B3. 트랜잭션 아웃박스 · 외부 회계 전표 발행 · 회복 탄력성'
description: 'FOR UPDATE SKIP LOCKED + 단일 비행 수렴 + Read-Before-Retry + 회로 차단기'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# B3. 트랜잭션 아웃박스 · 외부 회계 전표 발행 · 회복 탄력성

<!-- [왜] 외부 회계 ERP 지연이 DB 커넥션 풀을 잠그거나, 504 타임아웃 후 맹목 재시도가 이중 전표를 발행하는 사고를 구조적으로 방지해야 한다. -->
<!-- [동작] 원장과 함께 커밋된 outbox_events를 트랜잭션 밖에서 Pub/Sub 및 외부 회계 ERP로 발행하고, 504 모호한 타임아웃 시 재시도 전 외부 선조회(GET)와 회로 차단기 유예로 중복 전표와 재시도 예산 소진을 차단한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*VoucherDispatchSafeguardTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*' 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 단일 비행 락은 단일 JVM 범위이며, 다중 인스턴스 중복 방지는 DB SKIP LOCKED와 외부 ERP idempotencyKey·Read-Before-Retry에 의존한다. -->

> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: 원장과 함께 커밋된 outbox_events를 트랜잭션 밖에서 Pub/Sub 및 외부 회계 ERP로 발행하고, 504 모호한 타임아웃 시 재시도 전 외부 선조회(GET)와 회로 차단기 유예로 중복 전표와 재시도 예산 소진을 차단한다.

## 1. 흐름 도식

```mermaid
sequenceDiagram
  participant Outbox as OutboxRelayWorker
  participant Dispatch as VoucherDispatchService
  participant ERP as external-simulator ERP
  Outbox->>Dispatch: claimPendingBatch (SKIP LOCKED, TX 밖 발행)
  Dispatch->>ERP: Read-Before-Retry GET /erp/vouchers?key=...
  alt 미발행
    Dispatch->>ERP: POST /erp/vouchers (Idempotency-Key)
  end
  ERP-->>Dispatch: 200 SENT or 503/504
  Dispatch->>Outbox: SENT 확정 또는 예산 비소모 유예(Defer)
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 외부 회계 ERP 지연이 DB 커넥션 풀을 잠그거나, 504 타임아웃 후 맹목 재시도가 이중 전표를 발행하는 사고를 구조적으로 방지해야 한다.
- **동작 순서**:
  1. OutboxRelayWorker가 짧은 RLS 트랜잭션에서 FOR UPDATE SKIP LOCKED로 PENDING 배치를 90초 임대 선점한 뒤 트랜잭션 밖에서 발행한다.
  2. VoucherDispatchService가 동일 전표 동시 호출을 단일 비행(CompletableFuture)으로 수렴해 외부 POST 폭주를 1회로 압축한다.
  3. ErpVoucherGateway가 재시도 전 GET 선조회(Read-Before-Retry)로 이미 반영된 전표를 탐지해 중복 POST를 차단한다.
  4. Resilience4j 회로 차단기 OPEN·벌크헤드 포화 시 recordTransientDeferral/deferWithoutBudgetBurn으로 재시도 횟수를 소모하지 않고 DeferredVoucherRecoveryWorker가 HALF_OPEN 헬스 프로브 후 자동 복구한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** (`ROLE_PUBSUB_PUSH`) — Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)
- **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** (`EXTERNAL_ERP_SIMULATOR`) — Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기
- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드

### 핵심 코드 파일 (실행·의존 순서)

- [`VoucherController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/api/VoucherController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/api/VoucherController.java`)
- [`OutboxRelayWorker.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java`)
- [`OutboxMessage.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java`)
- [`VoucherDispatchService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java`)
- [`AccountingVoucher.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/domain/AccountingVoucher.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/domain/AccountingVoucher.java`)
- [`ErpVoucherGateway.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java`)
- [`OutboxMessageRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/vouchers`, `/api/v1/vouchers/circuit-breaker`, `/api/v1/vouchers/generate-daily-batch`, `/api/v1/vouchers/replay-failed`, `/api/v1/vouchers/{voucherId}/replay` |
| **PostgreSQL 18 테이블** | `outbox_events`, `accounting_vouchers`, `voucher_ledger_links` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/vouchers`, `/labs/simulator` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `jqwik:ActionChainVoucherAndOutboxStateMachine`
  - `testcontainers:OutageResilienceAndPubSubRawBuffer`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*VoucherDispatchSafeguardTest*'
  ./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*'
  ```
- **연계 정본 문서**:
  - [`docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md`](../../../docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md)
  - [`docs/runbooks/incident-response.md`](../../../docs/runbooks/incident-response.md)
- **1차 참고 도서 · 기준 원전**:
  - Cloud Native (보리스 숄 외) — 6.2 회복력 확인(재시도·서킷 브레이커·벌크헤드)
  - Design Patterns for Cloud Native Applications — Ch.3 탄력적 연결성 · Ch.5 스토어 앤 포워드 패턴

## 6. 적용 경계 및 한계

- 단일 비행 락은 단일 JVM 범위이며, 다중 인스턴스 중복 방지는 DB SKIP LOCKED와 외부 ERP idempotencyKey·Read-Before-Retry에 의존한다.
