---
title: 06. 전 계층(L1~L6) 단일 권위 캐싱 · Key-Only 풀링 · 1초 읽기 Fail-Fast
description: '금융 no-store 경계, 단일 캐시 권위 계층(A안: 로컬 Caffeine OR 중앙 Valkey 8 단일 RTT MGET·사설 CA TLS·클러스터), 1,000 ms 읽기 Fail-Fast, ArchUnit 44·45 규칙 및 /labs/caching 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2027-01-02'
---

# 06. 전 계층(L1~L6) 단일 권위 캐싱 · Key-Only 풀링 · 1초 읽기 Fail-Fast

> 금융·정산 API의 보안 경계(`Cache-Control: no-store, private` + `CDN-Cache-Control: no-store`)를 유지하면서 저변동 설정 3종과 불변 마감 월 요약을 최선 `ms` 이하·최악 Warm `<= 2,000 ms`로 서빙하는 단일 캐시 권위 계층(A안) 6계층 구조를 역추적한다.

---

## 이 장을 이해하는 핵심 4원칙

1. **금융 금액 전면 차단(ArchUnit 규칙 #44)**: `OrderService`, `DeliveryEventIngestionService`, `ReconciliationService`, `AccountingPeriodService`, `VoucherDispatchService`, `SettlementReportService`의 L4 캐시 의존을 빌드 타임에 차단한다. 열린 금융 조회 스탬피드는 `0 ms` 무저장 `InFlightReadCoalescer`로만 병합한다.
2. **단일 캐시 권위 계층(Option A)**: L4a(로컬)와 L4b(분산) 이중 캐시 간 스테일 창·Pub/Sub 유실 불일치를 없애기 위해 Tier 0은 `SINGLE_TIER_LOCAL_CAFFEINE`(`32 MiB` + `V21` 8바이트 에포크), Tier 1/2는 `SINGLE_TIER_CENTRAL_VALKEY`(로컬 힙 `0B` · 중앙 Valkey 8 단독)로 단일화한다.
3. **단일 왕복(`MGET`) 조회와 재기동·장애 오염 봉쇄(Cycle 1 견고화)**: 같은 `{tenantId}` 클러스터 해시 슬롯에 묶인 세대 키와 데이터 키를 `MGET` 1회 왕복으로 동시 조회(`p50 0.88 ms` / `p95 4.38 ms` @ `1,000 req/s`, 회로 차단기 오발 `0건`)하고, `CentralValkeyGenerationCoordinator`가 Fail-Open 미전파 무효화 복구·Valkey 재기동 `0->1` 오염 차단(`putIfGenerationMatches` 조건부 Lua)·손상 JSON 자가 복구 퇴출을 담당한다.
4. **L4 허용 4개 네임스페이스와 3대 제어 지표**: `tenant_ui_profile`(300s), `ab_rollout_override`(30s), `rule_version_snapshot`(300s), `closed_month_summary`(900s · 단일 트랜잭션 마감 재검증 + `5,000`건 상한 우회)만 허용하고, 운영 경보와 `/labs/caching` UI는 `cache_fallthrough_ratio`, `db_saturation`, `shed_rate` 3대 지표로 단순화한다.

---

## 의존성 역추적 순서 (1단계 -> 5단계)

### 1단계: 참고 명세와 1차 근거

| 순서 | 문서 | 핵심 내용 |
| :--- | :--- | :--- |
| 1-1 | [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md) | L1~L6 계층도, Stripe·PayPal·Coinbase·Wise 헤더 실측, `V1~V10` 검증 매트릭스, Tier 0 -> Tier 1 임계치 |
| 1-2 | [ADR-0007](../adr/0007-end-to-end-caching-strategy.md) | 금융 `no-store`, Key-Only 풀링, `1,000 ms` 읽기 Fail-Fast, ArchUnit 규칙 #44·#45 결정 기록 |
| 1-3 | [references/docs/caching-strategy/README.md](../../references/docs/caching-strategy/README.md) | 금융 API·Valkey·CDN·HTTP 캐싱 1차 공식 문서 45건 색인 |

### 2단계: 데이터베이스 스키마 및 1초 읽기 Fail-Fast

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [V21__cache_version_epochs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V21__cache_version_epochs.sql) | Tier 0 서버리스 `$0` 공유 일관성을 위한 8바이트 에포크 테이블 + `FORCE RLS` |
| 2-2 | [TenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) · [JdbcTenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java) · [DatabaseSaturationDetector.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java) | `set_config` 단일 왕복 결합(`app.current_tenant_id` + `statement_timeout='1000ms'`), 실풀 고갈·잠금 타임아웃(`CannotCreateTransactionException`·SQLState `55P03`/`57014`) -> `HTTP 503 Retry-After: 2` 일관 분류 |

### 3단계: 순수 캐시 키 정책 · 단일 권위 L4 · Valkey 8 사설 CA TLS/클러스터 인프라 (`caching/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [CacheNamespace.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheNamespace.java) · [CacheKeyPolicy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java) | 허용 4종 네임스페이스 열거형, 다중 테넌트 Fail-Closed 키 정규화 및 `{tenantId}` Redis Cluster 해시 슬롯 태그 |
| 3-2 | [CacheInvalidationSignal.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheInvalidationSignal.java) · [CacheLookupResult.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheLookupResult.java) | 페이로드 `0B` 키 무효화 신호 및 히트 계층(`L4A`/`L4B`/`L6`/`L4B_FALLBACK_L6`) 추적 결과 |
| 3-3 | [SharedKeyValueCachePort.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/SharedKeyValueCachePort.java) · [ValkeyClientFactory.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java) · [ValkeySharedKeyValueCacheAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) · [CdnTagPurgePort.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CdnTagPurgePort.java) | Valkey 8 Lettuce RESP3(`150 ms` 커맨드 타임아웃, 사설 CA PEM 신뢰 저장소, Tier 2 `RedisClusterClient` 슬롯별 `MGET`, `ReentrantLock.tryLock` 락 호송 차단, 조건부 Lua `putIfGenerationMatches`) 및 CDN `Cache-Tag` 무효화 포트 |
| 3-4 | [CacheVersionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/CacheVersionRepository.java) · [CentralValkeyGenerationCoordinator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java) · [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) · [CachingConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/CachingConfig.java) | `MGET` 단일 왕복 세대+값 조회, Fail-Open 미전파 바닥값 복구, 재기동 `0->1` 오염 차단, 손상 JSON 자가 복구, Single-Flight 스탬피드 가드, `afterCommit` 무효화, 빈 URI Fail-Open |

### 4단계: 서비스·컨트롤러 경계 연결 (열린 금액 우회 · 마감 월 원자 검증 · HTTP/CDN 헤더)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 4-1 | [SecurityConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) · [AccountingPeriodChangedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/AccountingPeriodChangedEvent.java) | 기본 `Cache-Control: no-store, private` · `CDN-Cache-Control: no-store` 강제 및 회계기간 마감·재개방 도메인 이벤트 |
| 4-2 | [ClosedMonthSummaryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ClosedMonthSummaryService.java) · [SettlementReportRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) · [SettlementReportController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java) | 단일 트랜잭션 내 `closedThroughDate` 원자 재검증(동시 재개방 TOCTOU 차단), `5,000`건 상한 초과 시 캐시 우회(`500`건 절단 해소), `(business_date DESC, store_code ASC, platform_code ASC)` 결정적 정렬 |
| 4-3 | [TenantRuleService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/application/TenantRuleService.java) · [TenantRuleController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java) · [PublicAcquisitionController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java) · [JwksController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/api/JwksController.java) | 불변 규칙 스냅샷 L4 캐싱, 공개 포털 `CDN-Cache-Control` + `Cache-Tag`, JWKS 강한 `ETag 304` |

### 5단계: 캐싱 실험실 API · 프론트엔드 `/labs/caching` · 실스택 프로브

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 5-1 | [CachingLabViews.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabViews.java) · [CachingLabService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java) · [CachingLabController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java) | 스탬피드 20스레드 재현, Key-Only 무효화 실측, PostgreSQL Shared Buffer 적중률 조회 API |
| 5-2 | [caching-strategy-catalog.ts](../../frontend/src/features/caching-lab/model/caching-strategy-catalog.ts) · [use-caching-lab.ts](../../frontend/src/features/caching-lab/hooks/use-caching-lab.ts) · [caching-lab-console.tsx](../../frontend/src/features/caching-lab/components/caching-lab-console.tsx) · [labs/caching/page.tsx](../../frontend/src/app/labs/caching/page.tsx) | 6계층 정책 카탈로그, 스탬피드·Key-Only 실측 실행 콘솔 |
| 5-3 | [verify_caching_strategy_live.py](../../scripts/ops/verify_caching_strategy_live.py) | 실기동 스택(PostgreSQL 18 + Valkey 8 + API + Web) 8항목 실측 검증 스크립트 |

---

## 통과 확인 명령

```bash
./backend/gradlew -p backend :settlebook-api:test \
  --tests "*CacheKeyPolicyTest*" \
  --tests "*CachingStrategyIntegrationTest*" \
  --tests "*RuntimeResilienceAndValkeyHardeningIntegrationTest*" \
  --tests "*ArchitectureBoundaryTest*" \
  --tests "*WebMvcSliceTest*"

python3 scripts/ops/verify_caching_strategy_live.py \
  --api-url http://127.0.0.1:18080 \
  --web-url http://127.0.0.1:13000 \
  --require-valkey
```

- **확인 기준**: Valkey Testcontainers(단일 + 사설 CA TLS) 통합 테스트, ArchUnit 규칙 #44·#45·#54, 실스택 프로브 `8/8 PASS`.
- **다음 장**: [07. k6 실부하 테스트 · 스케일아웃 지표 · 0원 Terraform 인프라](07_loadtest_scaleout_and_terraform.md)
