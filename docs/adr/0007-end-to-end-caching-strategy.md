---
title: ADR-0007 전 계층 6계층 캐싱 전략·Key-Only 풀링·1초 읽기 Fail-Fast 결정
description: '금융·정산 금액 API의 브라우저·CDN·L4 캐싱 금지 경계, 허용 4종 L4a Caffeine + L4b Valkey Key-Only 풀링, 1,000ms 읽기 Fail-Fast 및 ArchUnit 규칙 44·45 강제를 기록하는 아키텍처 결정 문서'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-24'
updated_date: '2026-12-25'
---

# ADR-0007: 전 계층 6계층 캐싱 전략 · Key-Only 풀링 · 1초 읽기 Fail-Fast 결정

- **상태**: 채택 (`Accepted`)
- **일자**: 2026-12-24
- **상세 명세서**: [Settlebook 전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서](../CACHING_STRATEGY.md)
- **관련 구현 및 검증**:
  - [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java)
  - [NamespaceEpochTracker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/NamespaceEpochTracker.java)
  - [CloudCdnTagPurgeAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/CloudCdnTagPurgeAdapter.java)
  - [CacheHitRatioHealthEvaluator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheHitRatioHealthEvaluator.java)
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
5. **실제 Cloud CDN `Cache-Tag` 무효화 · 배포 1회 사후 워밍 · 고객별 새로고침 Pull-Depth · 적중률 5분 윈도 관리**:
   - 주기적 CDN Cron 푸시 대신 `CloudCdnTagPurgeAdapter`(Compute Engine `invalidateCache`, 최대 10태그 배치, Fail-Open) + 배포 1회 사후 워밍(`warmup_public_cdn_endpoints.py`) + 옵션형 `infra/terraform/cdn.tf`(`enable_frontend_cdn = false`, `include_query_string = false`)을 적용한다.
   - 고객 수동 새로고침은 열린 금융만 `L6` 직행(`SnapshotRefreshControl` 3초 쿨다운 + 순수 커널 `InFlightReadCoalescer` 무저장 인플라이트 병합), 마감 월·규칙·설정은 `L4a/L4b` 유지, CDN은 고객 관통 금지로 고정한다.
   - `SlidingWindowCacheTracker` + `CacheHitRatioHealthEvaluator` + Caffeine `RemovalCause`(`EXPIRED`/`SIZE`/`EXPLICIT`) 3분해로 최근 5분 윈도 적중률(최소 50건 게이트)과 저하 원인을 자동 판정해 `$0` Cloud Monitoring 로그 경보와 `/labs/caching` UI에 노출한다.

---

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- **정적 게이트**: Checkstyle 0건, ArchUnit 54규칙 통과(규칙 #44·#45 포함), `DtoContractGuardTest` 1:1 계약, `OpenApiContractSnapshotTest`, 라이선스 `deny=0`.
- **Testcontainers 통합 검증**: `CachingStrategyIntegrationTest`에서 PostgreSQL 18 + `valkey/valkey:8-alpine`을 실구동해 2인스턴스 Key-Only 무효화·Lazy Pull·MGET·Valkey 중지 폴백·`pg_sleep(2)` 1초 차단·`afterCommit` 롤백 안전성·마감/재개방 전환 검증.
- **실스택 및 k6 용량 실측 (2026-12-25)**: `scripts/verify_caching_strategy_live.py --require-valkey` `8/8 PASS`, `scripts/warmup_public_cdn_endpoints.py` `3/3 PASS`, `loadtest/k6/caching-and-coalescing-capacity.js`(`HikariCP pool=4` + Valkey 8 + PostgreSQL 18)에서 L4 캐시 읽기 피크 `1,000 req/s` (`p95 2.02 ms`), 열린 금융 동시 병합 피크 `400 req/s` (`p95 4.04 ms`, `146`건 병합), 24회 실시간 무효화 스탬피드 파동 `200 req/s` (`p95 2.59 ms`, 미스 `16`건), 공개 오리진 `250 req/s` (`p95 13.79 ms`) 실측.
- **스탬피드 스케일아웃 순서 불변식**: 콜드 파드 스탬피드 증폭(빈 L4a 힙 + DB 커넥션 풀 초과)을 차단하기 위해 API 인스턴스 `>= 3`대 수평 증설 전에 공유 `L4b` Valkey를 선행 활성화하고, 이후 `max_instances × pool + 2 <= DB max_connections` 범위 내 수평 확장·`Cloud CDN` 오프로드·`Read Replica` 라우팅 순으로 확장한다([CACHING_STRATEGY.md 제4장](../CACHING_STRATEGY.md#4-스탬피드cache-stampede-시-스케일아웃-전략-및-적용-한계-limit--scale-out)).

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **감수하는 대가**: `Caffeine 3.3.1`과 `Lettuce 7.8.0` 의존성 2종이 추가되고, Tier 0 다중 인스턴스 간 V21 에포크 유예 창(`2초`) 동안 허용 4종 설정에 최대 2초의 최종 일관성(Eventual Consistency) 지연이 존재한다.
- **적용 경계**: 열린 금액·원장은 항상 L6 PostgreSQL을 직접 조회하므로 캐시 일관성 지연이 0초이며, Tier 0 Cloud Run `min_instances=0` 콜드 스타트(`11~18s`)는 Tier 1 `min_instances >= 2` 전환으로 해소한다.
