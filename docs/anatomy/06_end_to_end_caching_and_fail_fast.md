---
title: 06. 전 계층(L1~L6) 캐싱 전략 · Key-Only 풀링 · 1초 읽기 Fail-Fast
description: '금융 no-store 경계, V21 8바이트 에포크, Caffeine L4a + Valkey 8 Key-Only 풀링 L4b, 1,000 ms 읽기 Fail-Fast, ArchUnit 44·45 규칙 및 /labs/caching 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-25'
---

# 06. 전 계층(L1~L6) 캐싱 전략 · Key-Only 풀링 · 1초 읽기 Fail-Fast

> 금융·정산 API의 보안 경계(`Cache-Control: no-store, private` + `CDN-Cache-Control: no-store`)를 유지하면서 저변동 설정 3종과 불변 마감 월 요약을 최선 `ms` 단위·최악 Warm `<= 2,000 ms`로 서빙하는 6계층 캐싱 구조를 역추적한다.

---

## 6계층 캐싱 경계와 실측 기준선

- **금융 금액 전면 차단(ArchUnit 규칙 #44)**: `OrderService`, `DeliveryEventIngestionService`, `ReconciliationService`, `AccountingPeriodService`, `VoucherDispatchService`, `SettlementReportService`의 L4 캐시 의존을 빌드 타임에 차단한다.
- **L4 허용 4개 네임스페이스**: `tenant_ui_profile`(60s), `ab_rollout_override`(15s), `rule_version_snapshot`(120s), `closed_month_summary`(300s · 마감 완료 월 한정).
- **실스택 8항목 프로브(`verify_caching_strategy_live.py --require-valkey`)**: `8/8 PASS`, 20스레드 스탬피드 `databaseLoaderCalls=1` (`best 11.29 ms` / `p95 11.72 ms` / `worst 11.74 ms`), Key-Only 무효화 `0B` (`best 0.03 ms`), PostgreSQL 18 Shared Buffer 적중률 `99.88%`, Warm 최악 `<= 225 ms`.

---

## 의존성 역추적 순서 (1단계 -> 5단계)

### 1단계: 참고 명세와 1차 근거

| 순서 | 문서 | 핵심 내용 |
| :--- | :--- | :--- |
| 1-1 | [CACHING_STRATEGY.md](../CACHING_STRATEGY.md) | L1~L6 계층도, Stripe·PayPal·Coinbase·Wise 헤더 실측, `V1~V10` 검증 매트릭스, Tier 0 -> Tier 1 임계치 |
| 1-2 | [ADR-0007](../adr/0007-end-to-end-caching-strategy.md) | 금융 `no-store`, Key-Only 풀링, `1,000 ms` 읽기 Fail-Fast, ArchUnit 규칙 #44·#45 결정 기록 |
| 1-3 | [references/docs/caching-strategy/README.md](../../references/docs/caching-strategy/README.md) | 금융 API·Valkey·CDN·HTTP 캐싱 1차 공식 문서 45건 색인 |

### 2단계: 데이터베이스 스키마 및 1초 읽기 Fail-Fast

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [V21__cache_version_epochs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V21__cache_version_epochs.sql) | Tier 0 서버리스 `$0` 공유 일관성을 위한 8바이트 에포크 테이블 + `FORCE RLS` |
| 2-2 | [TenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) | 읽기 전용 `SET LOCAL statement_timeout = '1000ms'` Fail-Fast, 대량 CSV 전용 `executeAsTenantStreamingReadOnly`, `queryCurrentDatabaseBufferStats` |

### 3단계: 순수 캐시 키 정책 · Key-Only 무효화 프로토콜 · 2계층 L4 인프라 (`caching/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [CacheNamespace.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheNamespace.java) · [CacheKeyPolicy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java) | 허용 4종 네임스페이스 열거형, 다중 테넌트 Fail-Closed 키 정규화(`sb:v1:{ns}:{tenantId}:{key}`) |
| 3-2 | [CacheInvalidationSignal.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheInvalidationSignal.java) · [CacheLookupResult.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheLookupResult.java) | 페이로드 `0B` 키 무효화 신호 및 히트 계층(`L4A`/`L4B`/`L6`/`L4B_FALLBACK_L6`) 추적 결과 |
| 3-3 | [SharedKeyValueCachePort.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/SharedKeyValueCachePort.java) · [ValkeySharedKeyValueCacheAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) · [CdnTagPurgePort.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CdnTagPurgePort.java) | Valkey 8 Lettuce RESP3(`50 ms` 타임아웃, `NOLOOP` Pub/Sub, `MGET`, Resilience4j Fail-Open) 및 CDN `Cache-Tag` 무효화 포트 |
| 3-4 | [CacheVersionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/CacheVersionRepository.java) · [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) · [CachingConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/CachingConfig.java) | Caffeine 3.3.1 `±15%` TTL 지터, 2초 Negative Cache, Single-Flight 스탬피드 가드, `TransactionSynchronization.afterCommit` 무효화 |

### 4단계: 서비스·컨트롤러 경계 연결 (열린 금액 우회 · 마감 월 무효화 · HTTP/CDN 헤더)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 4-1 | [SecurityConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) · [AccountingPeriodChangedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/AccountingPeriodChangedEvent.java) | 기본 `Cache-Control: no-store, private` · `CDN-Cache-Control: no-store` 강제 및 회계기간 마감·재개방 도메인 이벤트 |
| 4-2 | [ClosedMonthSummaryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ClosedMonthSummaryService.java) · [SettlementReportController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java) | `to <= closedThroughDate` 확인 시에만 L4 적재, 미마감 구간은 `open-financial-no-cache` 바이패스 |
| 4-3 | [TenantRuleService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/application/TenantRuleService.java) · [TenantRuleController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java) · [PublicAcquisitionController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java) · [JwksController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/api/JwksController.java) | 불변 규칙 스냅샷 L4 캐싱, 공개 포털 `CDN-Cache-Control` + `Cache-Tag`, JWKS 강한 `ETag 304` |

### 5단계: 캐싱 실험실 API · 프론트엔드 `/labs/caching` · 실스택 프로브

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 5-1 | [CachingLabViews.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabViews.java) · [CachingLabService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java) · [CachingLabController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java) | 스탬피드 20스레드 재현, Key-Only 무효화 실측, PostgreSQL Shared Buffer 적중률 조회 API |
| 5-2 | [caching-strategy-catalog.ts](../../frontend/src/features/caching-lab/model/caching-strategy-catalog.ts) · [use-caching-lab.ts](../../frontend/src/features/caching-lab/hooks/use-caching-lab.ts) · [caching-lab-console.tsx](../../frontend/src/features/caching-lab/components/caching-lab-console.tsx) · [labs/caching/page.tsx](../../frontend/src/app/labs/caching/page.tsx) | 6계층 정책 카탈로그, 스탬피드·Key-Only 실측 실행 콘솔 |
| 5-3 | [verify_caching_strategy_live.py](../../scripts/verify_caching_strategy_live.py) | 실기동 스택(PostgreSQL 18 + Valkey 8 + API + Web) 8항목 실측 검증 스크립트 |

---

## 통과 확인 명령

```bash
./backend/gradlew -p backend :settlebook-api:test \
  --tests "*CacheKeyPolicyTest*" \
  --tests "*CachingStrategyIntegrationTest*" \
  --tests "*ArchitectureBoundaryTest*" \
  --tests "*WebMvcSliceTest*"

python3 scripts/verify_caching_strategy_live.py \
  --api-url http://127.0.0.1:18080 \
  --web-url http://127.0.0.1:13000 \
  --require-valkey
```

- **확인 기준**: Valkey Testcontainers 통합 테스트, ArchUnit 규칙 #44·#45, 실스택 프로브 `8/8 PASS`.
- **다음 장**: [07. k6 실부하 테스트 · 스케일아웃 지표 · 0원 Terraform 인프라](07_loadtest_scaleout_and_terraform.md)
