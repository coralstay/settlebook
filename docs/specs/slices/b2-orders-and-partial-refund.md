---
title: 'B2. 주문 조회 · 부가가치세 비례 부분 환불 · 취소'
description: '누적 비례 안분(Cumulative Proration) 1원 잔차 소거 및 독립 환불 원장'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# B2. 주문 조회 · 부가가치세 비례 부분 환불 · 취소

<!-- [왜] 건별 개별 반올림을 반복하면 다회 부분 환불 합계와 원래 부가가치세 사이에 1원~N원 잔차 오차가 누적되고 동시 환불 경합 시 초과 환불이 발생할 수 있다. -->
<!-- [동작] 정규화된 주문을 키셋·필터로 조회하고, 다회 부분 환불이나 전체 취소 시 상품 우선·배달비 후순위 규칙과 누적 부가가치세 비례 안분으로 전액 환불 시 1원 잔차 없이 역분개를 생성한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 월말 주문의 익월 취소 시 누진 로열티 소급 재산정은 별도 수동 조정 전표로 처리한다. -->

> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: 정규화된 주문을 키셋·필터로 조회하고, 다회 부분 환불이나 전체 취소 시 상품 우선·배달비 후순위 규칙과 누적 부가가치세 비례 안분으로 전액 환불 시 1원 잔차 없이 역분개를 생성한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  Admin["TENANT_ADMIN"] -->|"POST partial-refund + Idempotency-Key"| Ctrl["OrderController"]
  Ctrl --> Svc["OrderPartialRefundService (행 잠금)"]
  Svc --> Calc["PartialRefundCalculator (누적 비례 안분)"]
  Calc -->|"0원 잔차 역분개"| Pg["order_refund_events + ledger_entries/lines"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 건별 개별 반올림을 반복하면 다회 부분 환불 합계와 원래 부가가치세 사이에 1원~N원 잔차 오차가 누적되고 동시 환불 경합 시 초과 환불이 발생할 수 있다.
- **동작 순서**:
  1. OrderController가 FINANACE_VIEWER 이상에게 주문 목록·상세를 제공하고, TENANT_ADMIN 이상에게 POST /api/v1/orders/{orderId}/partial-refund를 허용한다.
  2. OrderPartialRefundService가 주문 행 잠금과 멱등 키를 획득한 뒤 누적 기환불액과 요청액을 검증한다.
  3. PartialRefundCalculator가 누적 비례 차감(Cumulative Proration)으로 상품·배달비·공급가액·부가가치세를 정수 계산해 전액 환불 시 원래 세액과 정확히 일치시킨다.
  4. order_refund_events 또는 order_cancellation_events와 대응 역분개 원장·아웃박스를 원자 기록한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드
- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환

### 핵심 코드 파일 (실행·의존 순서)

- [`OrderController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/api/OrderController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/api/OrderController.java`)
- [`OrderPartialRefundService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java`)
- [`PartialRefundCalculator.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java`)
- [`OrderQueryRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java`)
- [`OrderRefundQueryRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundQueryRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundQueryRepository.java`)
- [`ZeroOneKrwSetTheoreticProofTest.java`](../../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java) (`backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java`)
- [`OrderRefundReconciliationPeriodProtocol.tla`](../../../formal/tla/OrderRefundReconciliationPeriodProtocol.tla) (`formal/tla/OrderRefundReconciliationPeriodProtocol.tla`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/orders`, `/api/v1/orders/{orderId}`, `/api/v1/orders/{orderId}/partial-refund` |
| **PostgreSQL 18 테이블** | `normalized_orders`, `order_refund_events`, `order_cancellation_events`, `ledger_entries`, `ledger_lines` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/orders` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `jqwik:CumulativePartialRefundZeroResidual`
  - `jqwik:ActionChainPartialRefundConservation`
  - `TLA+:OrderRefundReconciliationPeriodProtocol.NoOverRefund`
  - `TLA+:OrderRefundReconciliationPeriodProtocol.CancelledOrderZeroNet`
  - `Z3:rbac_finance_viewer_write_blocked`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'
  ./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*'
  ```
- **연계 정본 문서**:
  - [`docs/specs/ZERO_ONE_KRW_PROOF.md`](../../../docs/specs/ZERO_ONE_KRW_PROOF.md)
  - [`docs/adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md`](../../../docs/adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md)
- **1차 참고 도서 · 기준 원전**:
  - 부가가치세법 · 기업회계기준 전문 — 과세·면세 안분 및 매출 에누리·환입 기준
  - 재경관리사 재무 · 세무회계 — 반품·취소 역분개 계정과목

## 6. 적용 경계 및 한계

- 월말 주문의 익월 취소 시 누진 로열티 소급 재산정은 별도 수동 조정 전표로 처리한다.
