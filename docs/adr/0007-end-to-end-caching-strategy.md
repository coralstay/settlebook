---
title: ADR-0007 전 계층 6계층 캐싱 전략·Key-Only 풀링·1초 읽기 Fail-Fast 결정
description: '금융·정산 금액 API의 브라우저·CDN·L4 캐싱 금지 경계, 허용 4종 L4a Caffeine + L4b Valkey Key-Only 풀링, 1,000ms 읽기 Fail-Fast 및 ArchUnit 규칙 44·45 강제를 기록하는 아키텍처 결정 문서'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-24'
updated_date: '2027-01-02'
---

# ADR-0007: 전 계층 6계층 캐싱 전략 · Key-Only 풀링 · 1초 읽기 Fail-Fast 결정

- **상태**: 채택 (`Accepted`)
- **일자**: 2026-12-24
- **상세 명세서**: [Settlebook 전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서](../specs/CACHING_STRATEGY.md)
- **관련 구현 및 검증**:
  - [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java)
  - [NamespaceEpochTracker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/NamespaceEpochTracker.java)
  - [CloudCdnTagPurgeAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/CloudCdnTagPurgeAdapter.java)
  - [CacheHitRatioHealthEvaluator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheHitRatioHealthEvaluator.java)
  - [CoalescedReadTimeoutException.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/CoalescedReadTimeoutException.java)
  - [InFlightReadCoalescer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/InFlightReadCoalescer.java)
  - [ValkeySharedKeyValueCacheAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java)
  - [V21__cache_version_epochs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V21__cache_version_epochs.sql)
  - [ClosedMonthSummaryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ClosedMonthSummaryService.java)
  - [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java)
  - [CachingStrategyIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/CachingStrategyIntegrationTest.java)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **금융 응답의 공유·디스크 캐시 노출 차단**: 정산 금액·복식부기 원장·주문·대사 결과는 공용 점포 PC 브라우저 디스크나 CDN 공유 캐시에 남으면 교차 사용자 정보 유출과 구버전 금액 표시 위험이 생긴다. Stripe, PayPal, Coinbase, Wise 직접 실측과 RFC 6749 §5.1, OpenID FAPI 2.0, UK Open Banking v3.1.10은 모두 금융 API에 `no-store`를 요구한다.
2. **저변동 설정·불변 마감 월의 반복 DB 왕복 해소**: 테넌트 UI 프로필, A/B 롤아웃 비율, 버전 정산 규칙, 이미 마감된 회계 월 요약은 변경 빈도가 극도로 낮아 L4 캐시와 단일 비행(Single-Flight)으로 HikariCP 커넥션 고갈과 캐시 스탬피드를 예방해야 한다.
3. **최악 응답 지연 상한(`<= 2,000 ms`)의 물리적 강제**: Warm 인스턴스에서 느린 읽기 쿼리가 커넥션을 점유해 15초 이상 지연을 유발하지 않도록 대화형 읽기 전용 트랜잭션에 1초 차단 상한이 필요하다.

---

## 2. 어떻게 동작하는가 (How · 채택 결정)

1. **보안 기본값 Fail-Closed (`no-store, private` + `CDN-Cache-Control: no-store`)**:
   - `SecurityConfig.defaultPrivateNoStoreWriter()`가 명시적 공개 캐시 선언이 없는 모든 API 응답에 `Cache-Control: no-store, private`와 `CDN-Cache-Control: no-store`를 기본 주입한다.
   - 공개 비민감 경로(`/api/v1/public/tenants/{tenantCode}`, `/.well-known/jwks.json`, `/llms.txt`, `/llms-full.txt`)만 `RFC 9213 CDN-Cache-Control`과 `Cache-Tag`, `RFC 5861 stale-while-revalidate`를 선언한다.
2. **L4 허용 4종 + 열린 금융 ArchUnit 영구 차단 (규칙 #44·#45)**:
   - `TwoTierCacheService`는 `TENANT_UI_PROFILE`, `AB_ROLLOUT_OVERRIDE`, `RULE_VERSION_SNAPSHOT`, `CLOSED_MONTH_SUMMARY` 4종만 허용한다.
   - `OrderService`, `DeliveryEventIngestionService`, `ReconciliationService`, `AccountingPeriodService`, `VoucherDispatchService`, `SettlementReportService`의 캐시 의존은 ArchUnit 규칙 #44로 빌드 실패 처리한다.
   - `ClosedMonthSummaryService`는 `to <= closedThroughDate`인 마감 구간만 캐시하고, `AccountingPeriodChangedEvent` 수신 시 `afterCommit`으로 즉시 무효화한다.
3. **Key-Only 무효화 + Lazy Pull (`0 bytes` 페이로드) + O(1) 세대 와일드카드 무효화**:
   - 쓰기 커밋 시 본문 페이로드를 브로드캐스트하지 않고 `TransactionSynchronization.afterCommit()`에서 `payloadBytes=0` 키 신호만 발행한다(Tier 1: Valkey 8 Pub/Sub `NOLOOP` + `NamespaceEpochTracker` O(1) 세대 카운터(`@g{epoch}`) + `MGET` 배치 + `50 ms` 타임아웃·Resilience4j Fail-Open; Tier 0: V21 `cache_versions` 8바이트 에포크; CDN: `CdnTagPurgePort` `Cache-Tag` 무효화).
4. **대화형 읽기 `1,000 ms` Fail-Fast (`503 Retry-After: 2`)**:
   - `TenantTransactionExecutor.executeAsTenantReadOnly()`는 `SET LOCAL statement_timeout = '1000ms'`를 적용해 초과 시 `QueryTimeoutException` -> `HTTP 503 Retry-After: 2`로 빠르게 반환한다. 대량 CSV 내보내기는 `executeAsTenantStreamingReadOnly()`(`15,000 ms`)로 분리한다.
5. **단일 캐시 권위 계층(A안) · 4종 취약점 보강 · 3대 지표 제어판 (2026-12-25 개정)**:
   - **단일 장애·제어점(Single-Tier Cache Authority)**: `settlebook.cache.l2.provider=valkey` 활성화 시 로컬 L4a Caffeine·Pub/Sub 무효화 버스·2초 에포크 유예 창을 완전히 우회하고 **중앙 Valkey 단독(`SINGLE_TIER_CENTRAL_VALKEY`)**으로 동작하며, 단건·와일드카드 무효화 모두 원자 Lua `EVAL` 세대 증가를 적용하고 `TenantExperimentRegistryService`의 독립 2초 `ConcurrentHashMap`까지 `TwoTierCacheService`(`AB_ROLLOUT_OVERRIDE`)로 통합해 동시 읽기-쓰기 경합 포함 교차 노드 스테일 창 `0 ms`와 로컬 캐시 힙 `0 bytes`를 강제한다. `provider=none`(Tier 0)에서는 **로컬 Caffeine 단독(`SINGLE_TIER_LOCAL_CAFFEINE`)**으로 동작한다.
   - **HikariCP Warm 2초 상한 정렬**: `application.yaml`과 `application-serverless.yaml`의 `connection-timeout`을 `1,000 ms`(`HIKARI_CONNECTION_TIMEOUT_MS`)로 단축해 `커넥션 대기 1,000 ms + 읽기 statement_timeout 1,000 ms <= 2,000 ms` Warm 상한을 풀 포화 상황에서도 강제한다(`CannotGetJdbcConnectionException` -> `HTTP 503 Retry-After: 2`).
   - **4종 취약점 보강**: (1) `CaffeineLocalCacheStore`의 엔트리 개수 상한을 바이트 가중치 상한(`maximumWeight` 총 `32 MiB`, 단건 `512 KiB` 초과 적재 우회)으로 교체, (2) `ClosedMonthSummaryService`를 임의 날짜·필터 조합 키에서 **완전 마감 달력 월 고정 키(`month:YYYY-MM`, 연 최대 12키/테넌트)** + 메모리 필터링으로 정규화(부분 마감 월은 우회), (3) `InFlightReadCoalescer` 및 `TwoTierCacheService` 단일 비행 팔로워에 **`1,200 ms` 제한 시간(`CoalescedReadTimeoutException` -> `HTTP 503 Retry-After: 2`)**을 부여하고 4개 열린 금융 조회 서비스(`SettlementReportService`, `OrderService`, `ReconciliationService`, `VoucherDispatchService`) 전역에 통합 적용, (4) 운영 제어를 **`cache_fallthrough_ratio`, `db_saturation`, `shed_rate`** 3대 지표로 일원화.
   - **실제 Cloud CDN `Cache-Tag` 무효화 · 배포 1회 사후 워밍**: `CloudCdnTagPurgeAdapter`(Compute Engine `invalidateCache`, 최대 10태그 배치, Fail-Open) + 배포 1회 사후 워밍(`warmup_public_cdn_endpoints.py`) + 옵션형 `infra/terraform/cdn.tf`(`enable_frontend_cdn = false`, `include_query_string = false`)을 유지한다.

---

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- **정적 게이트**: Checkstyle 0건, ArchUnit 54규칙 통과(규칙 #44·#45 포함), `DtoContractGuardTest` 1:1 계약, `OpenApiContractSnapshotTest`, 라이선스 `deny=0`.
- **Testcontainers 통합 검증**: `CachingStrategyIntegrationTest`에서 PostgreSQL 18 + `valkey/valkey:8-alpine`을 실구동해 2인스턴스 Key-Only 무효화·Lazy Pull·MGET·Valkey 중지 폴백·`pg_sleep(2)` 1초 차단·`afterCommit` 롤백 안전성·마감/재개방 전환 검증.
- **실스택 및 k6 용량 실측 (2026-12-25)**: `scripts/ops/verify_caching_strategy_live.py --require-valkey` `8/8 PASS`, `scripts/ops/warmup_public_cdn_endpoints.py` `3/3 PASS`, `loadtest/k6/caching-and-coalescing-capacity.js`(`HikariCP pool=4` + Valkey 8 + PostgreSQL 18)에서 L4 캐시 읽기 피크 `1,000 req/s` (`p95 2.02 ms`), 열린 금융 동시 병합 피크 `400 req/s` (`p95 4.04 ms`, `146`건 병합), 24회 실시간 무효화 스탬피드 파동 `200 req/s` (`p95 2.59 ms`, 미스 `16`건), 공개 오리진 `250 req/s` (`p95 13.79 ms`) 실측.
- **스탬피드 스케일아웃 순서 불변식**: 콜드 파드 스탬피드 증폭(빈 L4a 힙 + DB 커넥션 풀 초과)을 차단하기 위해 API 인스턴스 `>= 3`대 수평 증설 전에 공유 `L4b` Valkey를 선행 활성화하고, 이후 `max_instances × pool + 2 <= DB max_connections` 범위 내 수평 확장·`Cloud CDN` 오프로드·`Read Replica` 라우팅 순으로 확장한다([CACHING_STRATEGY.md 제4장](../specs/CACHING_STRATEGY.md#4-스탬피드cache-stampede-시-스케일아웃-전략-및-적용-한계-limit--scale-out)).

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **단일 캐시 권위 계층(A안)의 운영 대가**:
  1. **Valkey 장애 시 L6 직격 충격**: Tier 1 중앙 Valkey 장애·페일오버(`10~30초`) 동안 로컬 L4a 완충 없이 `cache_fallthrough_ratio`가 `100%`로 치솟으며, Single-Flight + `50 ms` 회로 차단기 + `1,000 ms` `statement_timeout`(`503 Retry-After: 2`)으로 DB를 방어하는 대신 일시적 `503` 차단율이 상승한다.
  2. **히트당 네트워크 왕복·직렬화 비용**: JVM 힙 조회(`0.1 ms`) 대신 매 히트마다 `1~3 ms` VPC 왕복과 JSON 역직렬화가 발생하며, 단일 핫 키 극한 부하(`> 30,000~50,000 req/s`)에서는 Valkey 샤드·NIC가 병목이 된다.
  3. **Valkey HA 비용과 `volatile-lru` 운영 제약**: Memorystore Standard HA 고정 비용이 발생하며, `sb:v1:gen:*` 세대 키가 축출되지 않도록 `maxmemory-policy=volatile-lru` 운영 규칙을 지켜야 한다.
  4. **Tier 0 vs Tier 1 동작 비대칭**: Tier 0(`none`)은 로컬 Caffeine + V21 2초 유예 창, Tier 1(`valkey`)은 중앙 Valkey 단독(`0 ms` 스테일)으로 동작하므로 테스트 파이프라인에서 양 모드를 모두 검증해야 한다.
  5. **3대 지표 집약의 해상도 대가**: 1차 경보는 `cache_fallthrough_ratio`, `db_saturation`, `shed_rate` 3종으로 단순화하되, 상세 원인(`EXPIRED`/`SIZE`/`EXPLICIT`)은 `/labs/caching`에서 2단계 드릴다운한다.
- **적용 경계**: 열린 금액·원장은 항상 L6 PostgreSQL을 직접 조회하므로 캐시 일관성 지연이 0초이며, Tier 0 Cloud Run `min_instances=0` 콜드 스타트(`11~18s`)는 Tier 1 `min_instances >= 2` 전환으로 해소한다.
