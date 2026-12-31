---
title: 'B1. 배달 웹훅 수집 · 순수 정산 엔진 · 불변 복식부기 원장'
description: 'HMAC-SHA256 멱등 수집 → Pub/Sub 내구 버퍼 → 정수 원화 차대변 균형 분개'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# B1. 배달 웹훅 수집 · 순수 정산 엔진 · 불변 복식부기 원장

<!-- [왜] 배달 플랫폼 재전송으로 인한 중복 적재, 부동소수점 반올림 1원 오차, DB·WAS 장애 시 웹훅 유실을 원천 차단해야 한다. -->
<!-- [동작] 배달 플랫폼 3사 주문·취소 웹훅을 상수 시간 서명 검증과 복합 유니크 키로 중복 차단하고, 순수 함수형 정산 엔진이 계산한 차대변 균형 분개를 PostgreSQL 18 월별 파티션 원장과 일별 정산 투영·아웃박스에 단일 트랜잭션으로 기록한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*SettlementEnginePropertyJqwikTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*OutageResilienceAndPubSubRawBufferIntegrationTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 상용 배달사 비공개 계약 인증 대신 external-simulator 컨테이너로 3사 전문을 재현한다. -->

> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: 배달 플랫폼 3사 주문·취소 웹훅을 상수 시간 서명 검증과 복합 유니크 키로 중복 차단하고, 순수 함수형 정산 엔진이 계산한 차대변 균형 분개를 PostgreSQL 18 월별 파티션 원장과 일별 정산 투영·아웃박스에 단일 트랜잭션으로 기록한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  Platform["배달 플랫폼 3사 (ROLE_WEBHOOK)"] -->|"HMAC-SHA256"| Edge["DeliveryWebhookController"]
  Edge -->|"원시 바이트 선적재"| PubSub["Google Cloud Pub/Sub"]
  PubSub -->|"ROLE_PUBSUB_PUSH"| Consumer["BufferedWebhookConsumerService"]
  Consumer -->|"정규화 · 멱등 선차단"| Engine["SettlementCalculationEngine (MoneyKrw)"]
  Engine -->|"FORCE RLS 단일 트랜잭션"| Pg["PostgreSQL 18 (ledger + projection + outbox)"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 배달 플랫폼 재전송으로 인한 중복 적재, 부동소수점 반올림 1원 오차, DB·WAS 장애 시 웹훅 유실을 원천 차단해야 한다.
- **동작 순서**:
  1. WebhookSignatureVerificationFilter가 HMAC-SHA256 서명·5분 재전송 창·IP 속도 제한을 통과한 요청에 ROLE_WEBHOOK 권한을 부여한다.
  2. Pub/Sub 원시 버퍼 활성 시 엣지 원문 바이트를 토픽에 먼저 적재(202 Accepted)하고 BufferedWebhookConsumerService가 /internal/pubsub/webhooks/raw로 드레인한다.
  3. 플랫폼별 정규화기(배민·쿠팡이츠·요기요)가 NormalizedDeliveryCommand로 변환하고 복합 유니크 키로 멱등 선차단한다.
  4. SettlementCalculationEngine이 정수 원화(MoneyKrw)와 만분율(BasisPoints)로 수수료·쿠폰·누진 로열티·부가가치세를 계산하고 SUM(DEBIT) == SUM(CREDIT)을 검증한다.
  5. TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 원장·일별 정산 투영·트랜잭션 아웃박스를 원자 커밋한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)** (`ROLE_WEBHOOK`) — HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한
- **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** (`ROLE_PUBSUB_PUSH`) — Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)
- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드
- **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** (`EXTERNAL_ERP_SIMULATOR`) — Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기

### 핵심 코드 파일 (실행·의존 순서)

- [`DeliveryWebhookController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/DeliveryWebhookController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/DeliveryWebhookController.java`)
- [`PubSubWebhookPushController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java`)
- [`BufferedWebhookConsumerService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java`)
- [`DeliveryEventIngestionService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java`)
- [`SettlementCalculationEngine.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java`)
- [`TieredProgressiveRoyaltyStrategy.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java`)
- [`MoneyKrw.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/webhooks/{platform}/events`, `/internal/pubsub/webhooks/raw` |
| **PostgreSQL 18 테이블** | `raw_delivery_events`, `normalized_orders`, `ledger_entries`, `ledger_lines`, `daily_store_settlements` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/`, `/ledgers`, `/labs/simulator` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `Z3:royalty_tier_monotonicity_and_disjointness`
  - `Z3:coupon_split_exact_10000_bps`
  - `TLA+:PubSubOutboxVoucherProtocol.NoWebhookLoss`
  - `ArchUnit:PureCoreZeroIoAndNoFloatingPointMoney`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*SettlementEnginePropertyJqwikTest*'
  ./backend/gradlew -p backend :settlebook-api:test --tests '*OutageResilienceAndPubSubRawBufferIntegrationTest*'
  ```
- **연계 정본 문서**:
  - [`docs/adr/0001-architecture-and-tech-stack.md`](../../../docs/adr/0001-architecture-and-tech-stack.md)
  - [`docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md`](../../../docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)
  - [`docs/anatomy/01_core_pure_domain_and_ddd.md`](../../../docs/anatomy/01_core_pure_domain_and_ddd.md)
- **1차 참고 도서 · 기준 원전**:
  - On Double-Entry Bookkeeping: A Mathematical Treatment (2014) — 차대변 군 구조·역분개 불변식
  - 데이터 중심 애플리케이션 설계 (DDIA) — 멱등성·트랜잭션 아웃박스·파생 데이터
  - Design Patterns for Cloud Native Applications — Ch.5 이벤트 주도 아키텍처(5.1.1 딱 한 번만 처리 · 5.5.7 Google Cloud Pub/Sub)

## 6. 적용 경계 및 한계

- 상용 배달사 비공개 계약 인증 대신 external-simulator 컨테이너로 3사 전문을 재현한다.
