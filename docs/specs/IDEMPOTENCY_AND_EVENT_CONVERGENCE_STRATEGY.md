---
title: Settlebook 멱등성 · 중복 제거 · 역순 이벤트 수렴 전략 명세서 (Strategy 03)
description: '배달 웹훅·부분 환불·외부 ERP 전표 발행의 복합 멱등 키, 페이로드/영업일 불일치 409 차단, 역순 취소 수렴 및 Read-Before-Retry 계약 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# 멱등성 · 중복 제거 · 역순 이벤트 수렴 전략 명세서 (Strategy 03)

<!-- [왜] 배달 플랫폼 웹훅은 네트워크 재전송으로 중복 도착하거나 취소 이벤트가 완료 이벤트보다 먼저 도착(Out-of-Order)할 수 있고, 외부 회계 ERP 타임아웃은 반영 여부가 불명확한 모호한 실패를 만든다. -->
<!-- [동작] 원시 이벤트·주문·원장·부분 환불·전표 각 계층의 복합 유니크 멱등 키, 페이로드·영업일 충돌 시 409 거부, Pub/Sub 버퍼의 역순 취소 RETRYABLE_TRANSIENT 수렴 및 외부 ERP Read-Before-Retry 계약을 정의한다. -->
<!-- [확인] Strategy020304SecurityConcurrencyRegressionIntegrationTest, DeterministicFaultAndConcurrencySimulationTest, ZeroOneKrwSetTheoreticProofTest, formal/tla/PubSubOutboxVoucherProtocol.tla 및 OrderRefundReconciliationPeriodProtocol.tla로 검증한다. -->
<!-- [한계] 직접 동기 HTTP 웹훅 경로에서 원 주문 도착 전 취소가 유입되면 HTTP 409를 반환하며, 자동 재시도 수렴은 Google Cloud Pub/Sub 원시 버퍼 경로(최대 5회 백오프 재전달 후 DLT 격리)를 통해 수행한다. -->

> 상위 색인: [`docs/specs/README.md`](README.md) · 관련 결정 기록: [`ADR-0003`](../adr/0003-http-rfc-and-rest-api-design.md) · [`ADR-0004`](../adr/0004-two-tier-external-ground-truth-reconciliation.md) · [`ADR-0014`](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **중복 재전송과 변조 재사용 위험**: 동일 `externalEventId` 또는 동일 `(platformCode, externalOrderId)`로 금액·매장이 다른 페이로드가 재유입될 때 단순히 `DUPLICATE_IGNORED`로 삼키면 매출 누락이나 변조 공격을 은폐한다.
2. **역순(Out-of-Order) 취소 도착**: 네트워크 지연으로 `ORDER_CANCELLED`가 `ORDER_COMPLETED`보다 먼저 도착할 때, 이를 영구 독성 메시지(`POISON_DEAD_LETTER`)로 오분류하면 정상 취소 이벤트가 정산 원장에 반영되지 못한다.
3. **부분 환불 멱등 키 충돌**: 동일 `idempotencyKey`로 자정 경계 재시도(`±1일` 동일 금액)는 원본 영업일을 유지하며 멱등 흡수하되, 금액 불일치 또는 1일을 초과하는 타 영업일 재사용은 `409 Conflict`로 차단해야 한다.

---

## 2. 어떻게 동작하는가 (How · 계층별 멱등·수렴 규약)

| 계층 | 멱등 키 (DB 유일 제약) | 동일 페이로드 재전송 | 불일치 페이로드 / 영업일 재사용 |
| :--- | :--- | :--- | :--- |
| **원시 웹훅 (`raw_delivery_events`)** | `(tenant_id, platform_code, external_event_id, business_date)` | `DUPLICATE_IGNORED` (`HTTP 202`) | `WebhookIntakeGuard` 9필드 지문 대조 불일치 -> `409 Conflict` |
| **정규화 주문 (`normalized_orders`)** | `(tenant_id, platform_code, external_order_id)` | 동일 `storeId·gross·deliveryFee·netPayment`이면 `DUPLICATE_IGNORED` | 상이 `externalEventId`라도 금액·매장 불일치 시 `CompletedOrderIngestionHandler`가 `409 Conflict` 차단 |
| **부분 환불 (`ledger_entries`)** | `PREF:{orderId}:{idempotencyKey}` | 동일 금액 재시도(자정 교차 `±1일` 포함)는 기존 `businessDate`로 `duplicateIgnored=true` 반환 | `refundAmountKrw` 불일치 또는 `businessDate` 1일 초과 괴리 -> `409 Conflict` |
| **수동 조정 (`ledger_entries`)** | `ADJ:{tenantId}:{storeId}:{idempotencyKey}` | 기존 조정 결과 반환 | `storeId`·`businessDate`·`amountKrw`·계정과목 불일치 -> `409 Conflict` |
| **외부 회계 전표 (`accounting_vouchers`)** | `(tenant_id, idempotency_key)` | `Read-Before-Retry` 선행 `GET` 조회로 기존 전표 번호 채택 | 외부 삭제·고아·상쇄 착시 -> 2계층 3자 대사 `DISCREPANCY_DETECTED` |

### 역순 `ORDER_CANCELLED` 수렴 흐름

1. `CancelledOrderIngestionHandler`가 원본 주문 미존재를 감지하면 `IllegalStateException("Original order not found for cancellation: ...")`로 트랜잭션을 완전 롤백해 `raw_delivery_events`와 `externalEventId`를 소진하지 않는다.
2. `BufferedWebhookConsumerService`는 해당 예외를 `POISON_DEAD_LETTER`가 아닌 `RETRYABLE_TRANSIENT` (`outcome="retryable_out_of_order"`)로 분류해 Pub/Sub에 NACK을 반환한다.
3. 지수 백오프 재전달 창 안에서 `ORDER_COMPLETED`가 커밋되면 후속 재전달된 `ORDER_CANCELLED`가 즉시 `ACCEPTED` (`REVERSED`)로 수렴한다. 최대 재전달 횟수(5회) 초과 시에만 Dead-Letter Topic으로 격리된다.

---

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- `Strategy020304SecurityConcurrencyRegressionIntegrationTest`: 역순 취소의 `RETRYABLE_TRANSIENT` 분류 후 `ORDER_COMPLETED` 적재 뒤 `ACCEPTED` 수렴, 상이 `externalEventId`의 금액 변조 `409`, 부분 환불 `businessDate` 불일치 `409`를 검증한다.
- `formal/tla/PubSubOutboxVoucherProtocol.tla` 및 `OrderRefundReconciliationPeriodProtocol.tla`: `168,132` 상태 전수 탐색에서 중복 전표·이중 환불·원장 불균형 위반 `0건`.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **적용 경계**: 별도의 영구 보류 테이블(Holding Queue Table) 대신 이미 구축된 Google Cloud Pub/Sub 내구 버퍼(월 10 GiB 무료, 7일 보존, 5회 재전달 + DLT)를 수렴 매체로 재사용해 스키마 복잡도와 추가 비용(`$0`)을 억제한다.
- **한계**: `ORDER_COMPLETED`가 5회 재전달 백오프 창 이후에 도착하는 극단적 역순 케이스는 Dead-Letter Topic에서 운영자가 재전송(Replay)해야 한다.
