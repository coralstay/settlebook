---
title: Settlebook 동시성 제어 · 전역 잠금 순서 · 트랜잭션 격리 전략 명세서 (Strategy 02)
description: '전역 단방향 잠금 계층(40P01 교착 원천 차단), HikariCP pool=4 REQUIRES_NEW 자기 교착 0건 증명 및 Java 25 가상 스레드 핀닝 0건 계약 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 동시성 제어 · 전역 잠금 순서 · 트랜잭션 격리 전략 명세서 (Strategy 02)

<!-- [왜] 복식부기 정산 원장, 누진 로열티, 부분 환불, 회계 마감, 테넌트 오프보딩, 비밀키 재암호화가 동시에 실행될 때 잠금 획득 순서가 역전되면 PostgreSQL 40P01 교착이 발생하고, pool=4 환경에서 REQUIRES_NEW 중첩은 커넥션 풀 자기 교착을 유발한다. -->
<!-- [동작] Settlebook 전 모듈의 PostgreSQL 자문 잠금·행 잠금(FOR NO KEY UPDATE / FOR UPDATE SKIP LOCKED)·트랜잭션 격리 수준(READ COMMITTED vs REPEATABLE READ)·타임아웃 예산을 단방향 전역 순서로 고정하고, SecretEnvelopeReencryptionService AB-BA 교착 수정과 결정적 ID tie-breaker를 적용한다. -->
<!-- [확인] Strategy020304SecurityConcurrencyRegressionIntegrationTest, ConcurrencyStressIntegrationTest, DeterministicFaultAndConcurrencySimulationTest 및 ChaosFailurePacketAndRulesetIntegrationTest로 검증한다. -->
<!-- [한계] 단일 데이터베이스 인스턴스 내 잠금 순서를 보장하며, 다중 인스턴스 간 비-DB 상태 직렬화는 Tier 1/2 Valkey 분산 잠금과 연계한다. -->

> 상위 색인: [`docs/specs/README.md`](README.md) · 전략 로드맵: [`docs/reference/SYSTEM_STRATEGIES_ROADMAP.md`](../reference/SYSTEM_STRATEGIES_ROADMAP.md) · 동시성 실측 리포트: [`docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md`](../reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **AB-BA 교착(`40P01`) 위험**: 서로 다른 유즈케이스가 같은 두 테이블(`users`와 `tenant_webhook_secrets`, 또는 `accounting_periods`와 `stores`)을 반대 순서로 잠그면 동시 실행 시 PostgreSQL `40P01` 교착이 발생한다. 실제로 다중 에이전트 감사에서 `TenantComplianceService`(`users -> tenant_webhook_secrets`)와 `SecretEnvelopeReencryptionService`(`tenant_webhook_secrets -> users`)의 역전 및 다중 행 `ORDER BY createdAt ASC` tie-breaker 누락을 확인해 즉시 수정했다.
2. **커넥션 풀 자기 교착(`pool=4` `REQUIRES_NEW`) 위험**: 서버리스 `Tier 0`(`HIKARI_MAX_POOL_SIZE=4`, `connection-timeout=1,000 ms`)에서는 단일 스레드가 외부 트랜잭션 커넥션을 점유한 채 `REQUIRES_NEW`로 두 번째 커넥션을 요청하면 동시 4요청만으로 전체 풀이 영구 교착한다.
3. **가상 스레드 캐리어 핀닝 위험**: Java 25 가상 스레드(`spring.threads.virtual.enabled=true`) 환경에서 I/O나 JDBC 호출을 `synchronized`로 감싸면 처리량이 급락한다.

---

## 2. 어떻게 동작하는가 (How · 전역 잠금 순서 및 격리 계약)

### 2-1. 단방향 전역 잠금 획득 순서 (Cycle-Free Lock Hierarchy)

모든 트랜잭션은 아래 계층의 **오름차순**으로만 잠금을 획득한다. 역순 획득은 금지한다.

| 계층 | 잠금 대상 · 키 | 잠금 유형 | 적용 서비스 |
| :---: | :--- | :--- | :--- |
| **L1 (테넌트 수명주기)** | `tenant-offboard:{tenantId}` | `pg_advisory_xact_lock` (X) | `TenantComplianceService`, `SecretEnvelopeReencryptionService` |
| **L2 (회계 기간 / 관리자)** | `accounting-period:{tenantId}` / `admin-users:{tenantId}` / `admin-stores:{tenantId}` | `S` (수집·환불·규칙·조정·배치) / `X` (마감·재개방·관리자 변경) | `AccountingPeriodService`, `DeliveryEventIngestionService`, `OrderPartialRefundService`, `TenantRuleService`, `AdminService`, `SecretEnvelopeReencryptionService` |
| **L3 (세션 / 점포 / 규칙)** | `user-sessions:{userId}` (`ORDER BY id ASC`) / `stores` / `tenant-rule-version:{tenantId}` | `S`/`X` 자문 락 또는 `FOR NO KEY UPDATE` | `AuthService`, `SessionTokenService`, `AccountSecurityService`, `DeliveryEventIngestionService`, `OrderPartialRefundService` |
| **L4 (사용자 / 비밀키 / 주문)** | `users` (`ORDER BY id ASC`) -> `tenant_webhook_secrets` (`ORDER BY created_at ASC, id ASC`) / `normalized_orders` | `FOR NO KEY UPDATE` (`@Lock(PESSIMISTIC_WRITE)`) | `TenantComplianceService`, `SecretEnvelopeReencryptionService`, `CancelledOrderIngestionHandler`, `OrderPartialRefundService` |
| **L5 (집계 / 아웃박스 / 전표)** | `daily_store_settlements` / `outbox_events` (`ORDER BY created_at ASC, id ASC`) / `accounting_vouchers` | `UPSERT` / `FOR UPDATE SKIP LOCKED` / `FOR NO KEY UPDATE` | `DeliveryEventIngestionRepository`, `OutboxMessageRepository`, `OutboxRelayWorker`, `VoucherDispatchService` |

### 2-2. 트랜잭션 격리 수준 및 타임아웃 예산

- **기본 쓰기 (`READ COMMITTED`)**: `JdbcTenantTransactionExecutor.executeAsTenant` — 행 잠금과 자문 락으로 누진 로열티·부분 환불·마감 쓰기 스큐를 직렬화한다.
- **대사·통계 스냅샷 (`REPEATABLE READ`)**: `ReconciliationService` 및 `UxAnalyticsRepository` — 단일 MVCC 스냅샷으로 4축 내부 대사와 A/B 세션 집계를 평가한다.
- **읽기 Fail-Fast (`1,000 ms`)**: `executeAsTenantReadOnly`는 트랜잭션 로컬 `statement_timeout=1,000 ms`를 강제하고 포화 시 `DatabaseSaturationDetector`가 `503 Retry-After: 2`로 즉시 응답한다.

### 2-3. `REQUIRES_NEW` 비중첩 및 가상 스레드 비핀닝 불변식

- `JdbcTenantTransactionExecutor`가 `PROPAGATION_REQUIRES_NEW`를 사용하므로, 동일 스레드 내 중첩 트랜잭션 호출을 전면 금지한다. `OutboxFlushRequestedEvent`는 트랜잭션 커밋 이후 발행하며, `SessionTokenService.refreshSession`은 `transactionTemplate` 종료 후 `RefreshTokenRevocationService.revokeFamilyImmediately`를 호출한다.
- `synchronized` 블록은 순수 메모리 연산(`ApiRateLimitFilter`, `SlidingWindowCacheTracker`, `CacheTelemetryRecorder`)에만 제한하며 I/O·JDBC 호출에는 `ReentrantLock` 또는 비차단 구조만 사용한다.
- **온라인 인덱스 마이그레이션 잠금 차단 경계 (`V23`)**: Flyway 기본 자문 락 트랜잭션 안에서 `CREATE INDEX CONCURRENTLY`를 실행하면 Flyway 자체 락 세션 스냅샷 대기 자기 교착이 발생하므로, 상용 무중단 인덱스 생성 절차는 별도 온라인 사전 실행 도구([`scripts/infra/apply_v23_indexes_online.py`](../../scripts/infra/apply_v23_indexes_online.py))로 분리한다. 해당 도구는 비분할 테이블(`normalized_orders`, `accounting_vouchers`) 3개 인덱스를 `CREATE INDEX CONCURRENTLY IF NOT EXISTS`로 쓰기 잠금 없이 생성하고, 분할 테이블(`ledger_entries`) 인덱스는 `CREATE INDEX ... ON ONLY` + 월별 자식 파티션별 `CREATE INDEX CONCURRENTLY` + `ALTER INDEX ... ATTACH PARTITION` 순서로 부착한다. 사전 실행이 끝나면 배포 시 `V23__query_plan_and_fk_indexes.sql`의 `to_regclass(...) IS NULL` 무잠금 가드가 0ms no-op으로 통과하며, 누락 시 안전망으로 `SET LOCAL lock_timeout = '3s'`를 강제한다.

---

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- `Strategy020304SecurityConcurrencyRegressionIntegrationTest`: `SecretEnvelopeReencryptionService`의 전체 비밀키(활성+이력, 폐기 키 격리)·`SUPER_ADMIN` TOTP 재암호화 감사 로그와 `CyclicBarrier` 실동시 경합(`reencryptTenantSecrets` vs `TenantComplianceService.offboardTenant`) 교착 `40P01` 0건 검증.
- `ConcurrencyStressIntegrationTest` · `DeterministicFaultAndConcurrencySimulationTest` · `ChaosFailurePacketAndRulesetIntegrationTest`: `CyclicBarrier` 기반 6~8스레드 동시 웹훅·부분 환불·규칙 전환·마지막 관리자 비활성화 경합에서 교착 `0건` 및 차대변 `0 KRW` 검증.
- `PoolSaturationAndForwardedIpIntegrationTest`: `pool=4` 포화 시 풀 자기 교착 `0건` 및 `503 Retry-After: 2` 검증.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **적용 경계**: 단일 PostgreSQL 18 프라이머리 인스턴스 내 트랜잭션 잠금 순서를 강제한다.
- **대가**: `TIERED_PROGRESSIVE` 누진 로열티 매장의 동시 주문은 `stores FOR NO KEY UPDATE`로 직렬화되어 정액제(`57 ms`) 대비 지연(`110 ms`)이 증가하지만, 1원 오차 없는 누진 구간 정확성을 우선한다.
