---
title: 02. JPA 쓰기·jOOQ 읽기 분리 · V1~V24 스키마 · 행 수준 보안
description: 'Command-Query Responsibility Segregation(JPA 쓰기 + jOOQ 읽기), Flyway V1~V24, PostgreSQL 18 행 수준 보안·커버링 인덱스·DEFAULT 파티션 격리 및 54개 ArchUnit 경계 규칙 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2027-01-02'
---

# 02. JPA 쓰기와 jOOQ 읽기 분리 · V1~V24 스키마 · 행 수준 보안

> Command-Query Responsibility Segregation (명령-조회 책임 분리: JPA 쓰기 + jOOQ 읽기), PostgreSQL 18 다중 테넌트 행 수준 보안(Row-Level Security), Flyway V1~V24 스키마 진화 및 ArchUnit 경계 규칙을 역추적한다.

---

## 영속성 아키텍처 불변식 4원칙

1. **쓰기 경로(Command)**: Jakarta Persistence API (JPA) 애그리거트 루트(`domain/**`)를 통해 도메인 상태 전이 메서드와 `@Version` 낙관적 잠금(Optimistic Locking)으로 변경한다.
2. **읽기·집계 경로(Query)**: jOOQ 타입 안전 SQL(`DSLContext`)로 필요한 컬럼만 프로젝션하고, 월별 파티션 원장은 `OFFSET` 대신 키셋 페이지네이션(Keyset Pagination)으로 조회한다. `UxAnalyticsRepository`는 JVM 힙 `NOT IN` 목록 대신 단일 패스 커버링 인덱스(`V22`) + `REPEATABLE READ` 읽기 전용 트랜잭션으로 집계한다.
3. **추가 전용(Append-Only) 원장 보호**: `ledger_entries`, `ledger_lines`, `order_refund_events`, `order_cancellation_events`, `security_audit_logs`, `ux_telemetry_events`는 데이터베이스 트리거와 `@Immutable`로 `UPDATE`/`DELETE`를 차단한다.
4. **Cloud SQL `rolbypassrls = false` 및 Managed Connection Pooling(`6432`) 호환성**: 비슈퍼유저 운영 데이터베이스 계정에서도 마이그레이션 백필(`V12`·`V20`)과 `DEFAULT` 파티션 감시·격리(`V22`)가 통과하고, PgJDBC `StartupMessage options` 없이도 `database_flags`·역할 기본값·트랜잭션 로컬 `set_config`로 `statement_timeout`/`lock_timeout`을 강제한다.

---

## 의존성 역추적 순서 (1단계 -> 5단계)

### 1단계: Flyway 데이터베이스 스키마 진화 (`V1` -> `V22`)

| 마이그레이션 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| V1 ~ V2 | [V1__init_settlement_ledger.sql](../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) · [V2__enable_row_level_security.sql](../../backend/settlebook-api/src/main/resources/db/migration/V2__enable_row_level_security.sql) | 월별 레인지 파티션 원장, 멱등 유니크 키, `ENABLE` + `FORCE ROW LEVEL SECURITY` |
| V3 ~ V5 | [V3__auth_and_webhook_security.sql](../../backend/settlebook-api/src/main/resources/db/migration/V3__auth_and_webhook_security.sql) · [V4__production_resilience_indexes_and_default_partitions.sql](../../backend/settlebook-api/src/main/resources/db/migration/V4__production_resilience_indexes_and_default_partitions.sql) · [V5__security_rls_child_partitions_and_immutability.sql](../../backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql) | 자식 파티션 행 수준 보안 상속, 원장 `UPDATE/DELETE` 차단 트리거, 키셋 인덱스 |
| V6 ~ V9 | [V6__accounting_period_close_and_external_recon_diffs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V6__accounting_period_close_and_external_recon_diffs.sql) · [V7__daily_store_batch_vouchers.sql](../../backend/settlebook-api/src/main/resources/db/migration/V7__daily_store_batch_vouchers.sql) · [V8__p0_p1_immutability_and_dual_approval_hardening.sql](../../backend/settlebook-api/src/main/resources/db/migration/V8__p0_p1_immutability_and_dual_approval_hardening.sql) · [V9__partition_auto_ensure_security_definer.sql](../../backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql) | 회계기간 마감 이중 승인(Maker-Checker), 일별 매장 배치 전표, 자동 파티션 생성 |
| V10 ~ V11 | [V10__security_audit_logs_and_account_lockout.sql](../../backend/settlebook-api/src/main/resources/db/migration/V10__security_audit_logs_and_account_lockout.sql) · [V11__totp_mfa_and_session_metadata.sql](../../backend/settlebook-api/src/main/resources/db/migration/V11__totp_mfa_and_session_metadata.sql) | 보안 감사 로그 불변 테이블, 계정 잠금, 시간 기반 일회용 비밀번호(TOTP) 다중 인증 및 세션 메타데이터 |
| V12 | [V12__ddd_optimistic_locking_and_settlement_integrity.sql](../../backend/settlebook-api/src/main/resources/db/migration/V12__ddd_optimistic_locking_and_settlement_integrity.sql) | 가변 애그리거트 `version BIGINT` 낙관적 잠금, `order_refund_events` 멱등 환불 원장, `delivery_fee_payable_krw` 분리, 비슈퍼유저 행 수준 보안 백필 루프 |
| V13 ~ V16 | [V13__ux_analytics_and_ab_experiments.sql](../../backend/settlebook-api/src/main/resources/db/migration/V13__ux_analytics_and_ab_experiments.sql) · [V14__experiment_rollout_overrides.sql](../../backend/settlebook-api/src/main/resources/db/migration/V14__experiment_rollout_overrides.sql) · [V15__ux_telemetry_retention_policy.sql](../../backend/settlebook-api/src/main/resources/db/migration/V15__ux_telemetry_retention_policy.sql) · [V16__tenant_ab_experiments_registry.sql](../../backend/settlebook-api/src/main/resources/db/migration/V16__tenant_ab_experiments_registry.sql) | 추가 전용 UX 텔레메트리, 런타임 A/B 롤아웃 제어, 90일 보존 주기 정리, 테넌트별 실험 레지스트리 |
| V17 ~ V20 | [V17__acquisition_attribution_and_visitor_stitching.sql](../../backend/settlebook-api/src/main/resources/db/migration/V17__acquisition_attribution_and_visitor_stitching.sql) · [V18__experiment_exposure_and_payload_config.sql](../../backend/settlebook-api/src/main/resources/db/migration/V18__experiment_exposure_and_payload_config.sql) · [V19__tenant_ui_profiles_and_feature_entitlements.sql](../../backend/settlebook-api/src/main/resources/db/migration/V19__tenant_ui_profiles_and_feature_entitlements.sql) · [V20__order_cancellation_events.sql](../../backend/settlebook-api/src/main/resources/db/migration/V20__order_cancellation_events.sql) | 유입 터치·신원 연결, 2단계 노출 및 JSONB 슬롯 설정, 테넌트 UI 프로필, 불변 주문 취소 원천 테이블 |
| V21 | [V21__cache_version_epochs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V21__cache_version_epochs.sql) | Tier 0 서버리스 `$0` 일관성을 위한 8바이트 캐시 버전 에포크 테이블 + `FORCE RLS` |
| V22 | [V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql](../../backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql) | 스케일 복합·커버링 인덱스 4종, Cloud SQL `FORCE RLS` 호환 `DEFAULT` 파티션 오염 격리(`EXCEPTION WHEN check_violation`) 및 감시 함수(`count_default_partition_rows` · `is_app_role_overprivileged`), `settlebook_app` 최소 권한·역할 기본 타임아웃 |

### 2단계: 테넌트 트랜잭션 실행기와 JPA 애그리거트 기반 (`tenancy/`, `domain/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [TenantContext.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantContext.java) · [TenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) · [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) | 트랜잭션 진입 시 `SELECT set_config('app.current_tenant_id', ?, true)` 주입, `pg_advisory_xact_lock` 래퍼, `1,000 ms` 읽기 Fail-Fast 타임아웃 및 컨텍스트 간 테넌트 조회 포트 |
| 2-2 | [AssignedIdEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/AssignedIdEntity.java) | 애플리케이션 할당 UUID에서 `Persistable<ID>`로 불필요한 사전 `SELECT` 제거 (`isNew` 플래그 + `@PostLoad`/`@PostPersist`) |
| 2-3 | [NormalizedOrderEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/order/NormalizedOrderEntity.java) · [OrderRefundEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/order/OrderRefundEventEntity.java) · [OrderCancellationEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/order/OrderCancellationEventEntity.java) | `@Version` 낙관적 잠금, 누적 환불 상한 도메인 메서드, 불변 부분 환불·전액 취소 이력 |
| 2-4 | [LedgerEntryEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerEntryEntity.java) · [LedgerLineEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerLineEntity.java) | `@Immutable` 복합키(`LedgerEntryId`, `LedgerLineId`), 차대변 불변 원장 |
| 2-5 | [AccountingPeriodEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/settlement/AccountingPeriodEntity.java) · [AccountingVoucherEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/voucher/AccountingVoucherEntity.java) · [OutboxEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/outbox/OutboxEventEntity.java) | 상태 전이 메서드(`requestClose`, `approveClose`, `reopen`, `markSent`, `markFailed`)로 무효 전이 차단 |
| 2-6 | [GlobalExceptionHandler.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) | `OptimisticLockingFailureException` -> HTTP `409 Conflict` 및 읽기 타임아웃 -> HTTP `503 Retry-After: 2` RFC 9457 매핑 |

### 3단계: 웹훅 수집 -> 복식부기 전기 -> 아웃박스 -> 전표 발송 파이프라인

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [BaeminSimNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/BaeminSimNormalizer.java) · [CoupangEatsSimNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/CoupangEatsSimNormalizer.java) · [YogiyoSimNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/YogiyoSimNormalizer.java) | 3사 배달 플랫폼 페이로드 -> 공통 `NormalizedDeliveryCommand` 정규화 |
| 3-2 | [DeliveryEventIngestionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) · [DeliveryEventIngestionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/DeliveryEventIngestionRepository.java) · [LedgerPostingRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/LedgerPostingRepository.java) | 멱등키 중복 차단, 마감 기간 주문 차단, 단일 트랜잭션 내 원장+일별집계+아웃박스 원자 기록 |
| 3-3 | [OrderService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderService.java) · [OrderPartialRefundService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java) · [OrderQueryRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java) · [OrderRefundCommandRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundCommandRepository.java) | 부분 환불 멱등성(`order_refund_events`), 주문별 행 잠금 직렬화, 읽기/쓰기 리포지토리 분리 |
| 3-4 | [OutboxMessageRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java) · [OutboxRelayWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) | `FOR UPDATE SKIP LOCKED`로 다중 인스턴스 중복 발송 차단 |
| 3-5 | [VoucherDispatchService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) · [DailyStoreBatchVoucherService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/DailyStoreBatchVoucherService.java) · [VoucherCommandRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/VoucherCommandRepository.java) · [VoucherQueryRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/VoucherQueryRepository.java) | 일별 매장 배치 전표 멱등 키 생성 및 외부 회계 ERP 발송(`Read-Before-Retry` 프로브 포함) |

### 4단계: 3자 대사, 회계기간 이중 승인, jOOQ 조회 리포지토리

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 4-1 | [AccountingPeriodService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java) · [AccountingAdjustmentRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/infra/AccountingAdjustmentRepository.java) · [AccountingSettlementProjectionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/infra/AccountingSettlementProjectionRepository.java) | 마감 요청자 != 승인자(Maker-Checker), 재개방 감사 로그, 수기 조정 분개 + `daily_store_settlements` 투영 동기화 |
| 4-2 | [ReconciliationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) · [ReconciliationAggregationRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java) · [ReconciliationAuditRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAuditRepository.java) · [ExternalReconciliationSourceRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ExternalReconciliationSourceRepository.java) | 4축 3자 대사(플랫폼 vs 원장 vs 전표 vs 투영) 및 외부 정산서 2계층 차집합 대사 |
| 4-3 | [LedgerQueryRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java) · [SettlementReportRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) | 키셋 페이지네이션 원장·일별 정산 전용 jOOQ 조회 계층 |

### 5단계: 49개 ArchUnit 경계 규칙(DDD-1 4계층 · 모듈러 모놀리스)과 정합성 회귀 테스트

| 순서 | 테스트 / 결정 문서 | 검증 대상 |
| :--- | :--- | :--- |
| 5-1 | [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java) | DDD-1 4계층(`api/application/domain/infra`), 모듈러 모놀리스 4개 바운디드 컨텍스트 격리, 열린 금융 L4 캐시 차단(규칙 #44), 캐싱 리프 경계(규칙 #45) 포함 `49/49` 규칙 |
| 5-2 | [ModularMonolithDomainEventTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ModularMonolithDomainEventTest.java) | `UserAuthenticatedEvent` · `TenantOnboardedEvent` 순수 레코드 가드 및 커밋 후 발행 검증 |
| 5-3 | [SettlementIntegrityRegressionTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SettlementIntegrityRegressionTest.java) | 낙관적 잠금 `409 Conflict`, 분할 환불, 수동 조정 투영 동기화, 역순·교차월 누진 로열티, 지연 취소 파티션 라우팅 |
| 5-4 | [ADR-0001](../adr/0001-architecture-and-tech-stack.md) · [ADR-0005](../adr/0005-modular-monolith-and-experimentation-boundaries.md) · [ADR-0008](../adr/0008-ddd-and-bulletproof-react-structure.md) | DDD + JPA 쓰기 + jOOQ 읽기, 모듈러 모놀리스 4컨텍스트, DDD-1 4계층 결정 기록 |

---

## 통과 확인 명령

```bash
./backend/gradlew -p backend :settlebook-api:test \
  --tests "com.settlebook.api.ArchitectureBoundaryTest" \
  --tests "com.settlebook.api.ModularMonolithDomainEventTest" \
  --tests "com.settlebook.api.SettlementIntegrityRegressionTest" \
  --tests "com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest" \
  --tests "com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest"
```

- **확인 기준**: ArchUnit `49/49` 통과, `SettlementIntegrityRegressionTest` 전체 통과, `sql-guard` 파괴적 SQL 0건.
- **다음 장**: [03. 보안 · 규제 준수 · B2B 운영 · 유입 귀속 · A/B · UI 프로필 백엔드](03_security_compliance_ab_and_tenancy.md)
