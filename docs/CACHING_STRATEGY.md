---
title: Settlebook 전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서
description: '브라우저(L1)·CDN(L2)·Next.js(L3)·Caffeine(L4a)·Valkey Key-Only 풀링(L4b)·PostgreSQL 18(L6) 6계층 캐싱 설계, 글로벌 금융 API 근거, ms/2초 지연 예산, 10항목 검증 매트릭스 및 스케일아웃 임계치 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-24'
updated_date: '2026-12-25'
---

# Settlebook 전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서

<!-- [왜] 배달 정산·복식부기 원장 시스템에서 금액·개인정보의 브라우저·공유 캐시 유출 위험을 차단하면서, 저변동 설정과 불변 마감 월 요약의 응답 지연을 최선 ms 단위·최악 Warm 2,000 ms 이내로 유지할 6계층 캐싱 단일 정본이 필요하다. -->
<!-- [동작] 6계층 캐싱 계층도, 글로벌 재무 API 직접 실측 헤더 근거, Key-Only 무효화+Lazy Pull 프로토콜, 설계↔구현 10항목 검증 매트릭스와 실스택 측정값, Tier 0→Tier 1 스케일아웃 임계치를 기록한다. -->
<!-- [확인] Backend CachingStrategyIntegrationTest(PostgreSQL 18 + Valkey 8), ArchUnit 54규칙, Playwright E2E 및 scripts/verify_caching_strategy_live.py 실스택 8/8 통과로 검증한다. -->
<!-- [한계] Tier 0($0~$10/월) 운영 환경에서는 유료 Memorystore for Valkey와 Cloud CDN을 프로비저닝하지 않고, Testcontainers·로컬 실스택으로 실증한 어댑터와 정량 스케일아웃 기준을 유지한다. -->

- **관련 아키텍처 결정 기록**: [ADR-0007: 전 계층 6계층 캐싱 전략 및 Key-Only 풀링 경계](adr/0007-end-to-end-caching-strategy.md)
- **엔지니어링 실험실 화면**: `/labs/caching` ([CachingLabConsole](../frontend/src/features/caching-lab/components/caching-lab-console.tsx))
- **1차 공식 참고 문헌**: [`references/docs/caching-strategy/`](../references/docs/caching-strategy/README.md) (45건 스냅샷), [`references/docs/http-rest-useful-patterns/`](../references/docs/http-rest-useful-patterns/README.md) (27건 스냅샷)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **금융·정산 데이터의 보안 경계**: 주문 금액, 복식부기 원장, 미마감 일별 정산, 대사 결과는 공용 단말기·프랜차이즈 점포 브라우저 디스크 캐시나 CDN·프록시 공유 캐시에 1바이트라도 남으면 교차 사용자 노출과 구버전 잔액 오판을 유발한다.
2. **동시성·지연의 상충**: 반대로 모든 설정 조회(테넌트 UI 프로필, OpenFeature A/B 롤아웃 비율, 불변 정산 규칙 스냅샷, 이미 회계 마감된 과거 월 요약)까지 매 요청마다 데이터베이스로 보내면 HikariCP 커넥션 풀(Tier 0 `pool=4`)이 낭비되고, 캐시 만료 시점의 동시 요청 폭주(Cache Stampede)나 느린 읽기 쿼리가 전체 응답 시간을 끌어올린다.
3. **페이로드 Push 복제의 한계**: 다중 인스턴스 환경에서 쓰기 시 전체 JSON 본문을 브로드캐스트(Push)하면 네트워크 순서 역전으로 구버전이 신버전을 덮어쓰고, 트래픽이 없는 콜드 테넌트 데이터까지 모든 노드의 힙 메모리를 점유한다.

---

## 2. 어떻게 동작하는가 (How · 6계층 캐싱 아키텍처 및 원리)

### 2-1. End-to-End 6계층 캐싱 계층도

```mermaid
flowchart TD
    Client["L1: Browser HTTP Cache & Memory<br/>Static hashed bundles: immutable (0~5ms)<br/>Financial/Auth APIs: Cache-Control: no-store, private"]
    CDN["L2: CDN / Edge Cache (RFC 9213)<br/>Public only (/tenants/*, /llms*.txt, jwks.json)<br/>CDN-Cache-Control + Cache-Tag Key-Only Purge (0B)<br/>Auth/Financial APIs: CDN-Cache-Control: no-store"]
    Next["L3: Next.js 16 Standalone Proxy & Route Handlers<br/>Per-request CSP nonce, /api & /sim passthrough<br/>Legacy /concurrency-lab & /simulator -> 307 no-store"]
    L4a["L4a: JVM Local Cache (Caffeine 3.3.1 W-TinyLFU)<br/>Allowed 4 namespaces only: +/-15% Jitter, 2s Negative Cache<br/>Single-Flight Stampede Guard (0.1~2ms internal)"]
    L4b["L4b: Shared Cache & Key-Only Invalidation<br/>Tier 1: Valkey 8 (Lettuce RESP3, 50ms timeout, Fail-Open CB, MGET)<br/>Tier 0: V21 cache_versions 8-byte Epoch ($0 serverless)"]
    L6["L6: PostgreSQL 18 Authoritative Store (SSOT)<br/>Shared Buffers (>=99% hit), Monthly RANGE Partitions, RLS<br/>SET LOCAL statement_timeout='1000ms' -> HTTP 503 Retry-After: 2"]

    Client -->|"Static / Public"| CDN
    Client -->|"Auth / Financial (no-store)"| Next
    CDN -->|"Origin Pull on Miss"| Next
    Next -->|"Allowed 4 Namespaces"| L4a
    Next -->|"Open Financial (ArchUnit #44 Bypass)"| L6
    L4a -->|"L4a Miss (Single-Flight)"| L4b
    L4b -->|"L4b Miss / Outage Fail-Open"| L6
    L6 -.->|"afterCommit Key-Only Signal (0B)"| L4b
    L4b -.->|"NOLOOP Pub/Sub Evict Key"| L4a
    L6 -.->|"afterCommit Cache-Tag Purge (0B)"| CDN
```

### 2-2. 계층별 허용 범위 · 지연 예산 (`ms` 최선 / `<= 2,000 ms` Warm 최악)

| 계층 | 담당 기술 · 구현체 | 금융 · 정산 데이터 정책 | 최선 목표 (Best-Case) | 최악 Warm 상한 (Worst-Case) | 무효화 · 일관성 메커니즘 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **L1 브라우저** | HTTP Cache · Next.js 해시 번들 | 인증·금액 **전면 금지 (`no-store, private`)** | `0 ~ 5 ms` (정적 번들) | 디스크 저장 `0 bytes` | 정적 자산 `immutable` 해시, 레거시 경로 `307 no-store` |
| **L2 CDN · 엣지** | `RFC 9213 CDN-Cache-Control` · `Cache-Tag` · `CdnTagPurgePort` | 공개 비민감 자원만 허용 · 인증·금액 **`CDN-Cache-Control: no-store`** | `10 ~ 30 ms` (공개 엣지) | 인증·금액 엣지 저장 `0 bytes` | `Cache-Tag` 키만 무효화(`0B`) -> 다음 요청 Origin Pull 1회 |
| **L3 Next.js 16** | `proxy.ts`, `runtime-proxy.ts`, Route Handler | 동적 페이지·`/api`·`/sim` **프록시 캐시 금지** | `1 ~ 5 ms` (패스스루) | 요청별 CSP nonce 발급 | `/llms.txt`·`/llms-full.txt`만 `CDN-Cache-Control` + `Cache-Tag` |
| **L4a JVM 로컬** | `Caffeine 3.3.1` (`TwoTierCacheService`) | **허용 4종만 적재** · 열린 금액 **ArchUnit #44 차단** | `0.1 ~ 2 ms` (E2E `15 ~ 50 ms`) | Single-Flight 1회 DB 풀링 | `±15%` TTL 지터, `2초` Negative Cache, `afterCommit` 삭제 |
| **L4b 분산 공유** | `Lettuce 7.8.0` (`Valkey 8`) / Tier 0 `V21 cache_versions` | 허용 4종만 적재 (`sb:v1:{ns}:{tenantId}:{key}`) | `1 ~ 3 ms` (Valkey) / 8B Epoch | `50 ms` 타임아웃 + Fail-Open -> L6 | Key-Only Pub/Sub (`0B`, `NOLOOP`) + O(1) 세대(`@g{epoch}`) 와일드카드 무효화 -> 수신측 L4a 삭제 후 Lazy Pull, `MGET` 배치 |
| **L6 데이터베이스** | `PostgreSQL 18` Shared Buffers · 월별 파티션 · RLS | **열린 금액·원장 단일 진실 원천 (SSOT)** | `2 ~ 20 ms` (E2E `30 ~ 120 ms`) | 읽기 `1,000 ms` `statement_timeout` -> `503 Retry-After: 2` (`<= 2,000 ms`) | MVCC, 키셋 인덱스, 대량 CSV 전용 스트리밍 읽기(`15,000 ms`) 분리 |

> **Tier 0 콜드 스타트 경계**: Cloud Run `min_instances=0` 환경의 스케일-투-제로 콜드 스타트(`11 ~ 18초`)는 `$0~$10/월` 비용 가드레일 경계로 분리한다. Warm `<= 2,000 ms` 계약을 모든 요청에 강제하려면 Tier 1 전환(`min_instances >= 2`)을 적용한다.

### 2-3. L4 캐시 허용 4종 vs 전면 금지 대상

| 분류 | 대상 네임스페이스 / 서비스 | TTL · 용량 · 5분 적중률 목표(SLO) | 키 형식 / 차단 근거 |
| :--- | :--- | :--- | :--- |
| **허용 (저변동 설정)** | `tenant_ui_profile` (`TenantUiProfileService`) | `300s ±15%`, 2,000건, 목표 `>= 85%` (경고 `< 70%`) | `sb:v1:tenant_ui_profile:{tenantId}:profile` + CDN 태그 `tenant-portal-{code}` |
| **허용 (저변동 설정)** | `ab_rollout_override` (`ExperimentRolloutControlService`) | `30s ±15%`, 2,000건, 목표 `>= 75%` (경고 `< 55%`) | `sb:v1:ab_rollout_override:{tenantId}:{experimentKey}` |
| **허용 (불변 스냅샷)** | `rule_version_snapshot` (`TenantRuleService`) | `300s ±15%`, 2,000건, 목표 `>= 90%` (경고 `< 75%`) | `sb:v1:rule_version_snapshot:{tenantId}:versions-top100` (신규 버전 커밋 시 무효화) |
| **허용 (불변 마감 월)** | `closed_month_summary` (`ClosedMonthSummaryService`) | `900s ±15%`, 4,000건, 목표 `>= 85%` (경고 `< 65%`) | `to <= closedThroughDate` 확인 시만 적재; 기간 마감·재개방 `AccountingPeriodChangedEvent` 수신 시 `afterCommit` 무효화 |
| **전면 금지 (열린 금융)** | `OrderService`, `DeliveryEventIngestionService`, `ReconciliationService`, `AccountingPeriodService`, `VoucherDispatchService`, `SettlementReportService` | **캐시 금지 (0s, 적중률 측정 제외)** | **ArchUnit 규칙 #44** 빌드 차단 + `Cache-Status: settlebook-policy; fwd=bypass; detail="open-financial-no-cache"` |

### 2-4. 실제 글로벌 재무 API 실측 및 표준 근거

2026-12-24 직접 HTTP 헤더 프로브 결과와 공식 금융 표준 문서는 모두 금융·결제·계좌 응답에 `no-store`를 적용하고 있음을 확인한다.

| 제공자 · 표준 | 측정 엔드포인트 / 규격 조항 | 실측 헤더 · 규범 | 로컬 1차 근거 |
| :--- | :--- | :--- | :--- |
| **Stripe** (직접 실측) | `GET https://api.stripe.com/v1/balance` | `Cache-Control: no-cache, no-store`, `Vary: Origin` | [stripe-blog-ledger.md](../references/docs/caching-strategy/stripe-blog-ledger.md), [stripe-idempotent-requests.md](../references/docs/caching-strategy/stripe-idempotent-requests.md) |
| **PayPal** (직접 실측) | `POST https://api-m.paypal.com/v1/oauth2/token` | `Cache-Control: max-age=0, no-cache, no-store, must-revalidate` | [rfc6749-oauth2-no-store.md](../references/docs/caching-strategy/rfc6749-oauth2-no-store.md) |
| **Coinbase** (직접 실측) | `GET https://api.coinbase.com/v2/accounts` | `Cache-Control: no-store` | [owasp-wstg-browser-cache.md](../references/docs/caching-strategy/owasp-wstg-browser-cache.md) |
| **Wise** (직접 실측) | `GET https://api.transferwise.com/v1/profiles` | `Cache-Control: private, no-cache, no-store, max-age=0`, `Pragma: no-cache` | [rfc9111-http-caching.md](../references/docs/http-rest-rfc/rfc9111-http-caching.md) |
| **OpenID FAPI 2.0 · UK Open Banking** | FAPI 2.0 Security Profile / UK OB v3.1.10 | Bearer 금융 API `no-store` 의무 · 100건 조회 평균 TTLB `<= 750 ms` 권고 | [fapi-2-0-security-profile.md](../references/docs/caching-strategy/fapi-2-0-security-profile.md), [openbanking-uk-rw-profile.md](../references/docs/caching-strategy/openbanking-uk-rw-profile.md) |
| **Square Books · Valkey · 3-CDN** | Immutable Double-Entry / Client-Side Tracking / Cache-Tag | 마감 기간 스냅샷 분리 · Key-Only 무효화(0B) 후 Lazy Pull | [square-books-ledger.md](../references/docs/caching-strategy/square-books-ledger.md), [valkey-client-side-caching.md](../references/docs/caching-strategy/valkey-client-side-caching.md), [gcp-cloud-cdn-invalidation.md](../references/docs/caching-strategy/gcp-cloud-cdn-invalidation.md) |

### 2-5. 로그인 경로 분리 · 동적 코드 분할 · 정적 번들 CDN 오프로드 (3안)

- **전용 `/login` 라우트 분리**: `frontend/src/app/login/page.tsx`를 독립 엔트리포인트로 분리하고 `ConsoleShell`의 인증 크롬(`AuthenticatedConsoleChrome`·`AccountSecurityModal`)과 대시보드(`OverviewConsole`·`Recharts`)를 `next/dynamic`으로 동적 코드 분할해 미인증 로그인 시 운영 콘솔 JavaScript 청크가 내려가지 않도록 격리한다.
- **`NEXT_PUBLIC_CDN_ASSET_PREFIX` 및 Nonce CSP 정합**: `frontend/next.config.ts`가 `resolveCdnAssetPrefix()`로 `assetPrefix`를 설정하고 `frontend/src/proxy.ts`·`frontend/src/lib/csp.ts`가 동일 CDN 출처를 `script-src`·`style-src`·`img-src`·`font-src`에 자동 정합시키며 `script-src`의 `'nonce-...' 'strict-dynamic'` 강도를 유지한다.
- **Cloud Storage + Cloud CDN 정적 동기화 · 실제 태그 무효화 · 1회 사후 워밍 (2안)**:
  - `scripts/sync_frontend_cdn_assets.py`로 `frontend/.next/static/*` 해시 자산을 `gs://<bucket>/_next/static`에 `Cache-Control: public,max-age=31536000,immutable`로 동기화한다.
  - `CloudCdnTagPurgeAdapter`가 `settlebook.cache.cdn.provider=cloud_cdn` 시 Compute Engine `invalidateCache` REST API(`cacheTags`, 요청당 최대 10개 배치 분할, Fail-Open)로 실제 Cloud CDN 태그를 무효화한다(Tier 0 기본값은 `recording`).
  - `deploy-cloudrun.yml`은 배포 전 불변 정적 번들 선행 업로드(`sync_frontend_cdn_assets.py`)를 완료한 뒤, 배포/승격 직후(`deploy-cloudrun.yml` · `rollout-control.yml`) 1회만 `public-seo,public-geo,public-jwks` 태그 무효화와 `scripts/warmup_public_cdn_endpoints.py` 사후 워밍(공개 3종, `continue-on-error: true`)을 수행하며 주기적 Cron 워밍은 사용하지 않는다.
  - `infra/terraform/cdn.tf`(`enable_frontend_cdn = false` 기본 `$0`)는 `cache_mode = "USE_ORIGIN_HEADERS"`, `cache_key_policy.include_query_string = false`(`utm_*` 쿼리 파편화 차단), 최소 권한 `compute.urlMaps.invalidateCache` 역할을 선언한다.

### 2-6. 고객별 수동 새로고침 Pull-Depth 정책 및 캐시 적중률 관리 체계

1. **고객별 수동 새로고침 Pull-Depth (주기적 백그라운드 퍼올림 0건)**:
   - **열린 금융 데이터(`/orders`, `/ledgers`, `/reconciliation`, `/vouchers`, `/` 미마감 정산)**: 수동 새로고침 클릭 시 항상 `L6` PostgreSQL 18까지 직행한다. 연타·동시 DB 스탬피드는 프론트 `SnapshotRefreshControl` 3초 쿨다운 + `SettlementReportService`의 순수 커널 `InFlightReadCoalescer`(응답 후 저장 `0ms` 무저장 인플라이트 병합) + `1,000 ms` `statement_timeout`으로 방어한다.
   - **불변 마감 월 · 정산 규칙 · 테넌트 설정**: `L4a -> L4b -> L6` 순차 조회를 유지하며 고객 새로고침으로 L6를 강제 관통하지 않는다(`afterCommit` Key-Only 무효화로 신선도 보장).
   - **L1/L2 CDN 공개 자원**: 고객 새로고침 관통 금지(Cache-Busting DoS 차단), 오직 관리자 변경 `afterCommit` 태그 무효화 + 배포 1회 업로드·1회 워밍으로만 갱신한다.
2. **캐시 적중률 슬라이딩 윈도 · 제거 원인 3분해 · 건강 판정**:
   - 누적 적중률 착시를 차단하기 위해 `SlidingWindowCacheTracker`가 네임스페이스별 최근 5분(1분 버킷 5개)의 히트·미스·제거 원인(`EXPIRED`, `SIZE`, `EXPLICIT`)을 분리 집계한다.
   - `CacheHitRatioHealthEvaluator`가 최소 표본 50건 미만 시 `LOW_VOLUME`으로 오경보를 억제하고, 경고 하한 미만 시 `DEGRADED_CAPACITY_THRASH` / `DEGRADED_INVALIDATION_CHURN` / `DEGRADED_TTL_EXPIRY` / `DEGRADED_COLD_OR_HIGH_CARDINALITY`를 결정론적으로 진단하며, `TwoTierCacheService`가 분당 1회 구조화 `WARN` 로그(`"Cache hit ratio degraded"`)를 남겨 `$0` Cloud Monitoring 로그 경보(`settlebook_cache_hit_ratio_degraded`)로 연동한다.

---

## 3. 무엇으로 확인하는가 (Verify · 10항목 검증 매트릭스 및 실스택 실측 결과)

### 3-1. 설계 ↔ 구현 10항목 검증 매트릭스 (`V1 ~ V10`)

| ID | 설계 불변식 | 자동 · 실스택 검증 수단 | 판정 기준 및 결과 (2026-12-24) |
| :---: | :--- | :--- | :--- |
| **V1** | 인증·금액 API `Cache-Control: no-store, private` + `CDN-Cache-Control: no-store` | `WebMvcSliceTest`, `CachingStrategyIntegrationTest`, `verify_caching_strategy_live.py` (`L1`) | **PASS** — 로그인·원장(`224.67 ms`)·일별 정산(`35.40 ms`) 모두 `no-store, private` + `CDN-Cache-Control: no-store` + `open-financial-no-cache` |
| **V2** | 공개 자원 `CDN-Cache-Control` + `Cache-Tag` + JWKS 강한 `ETag 304` | `CachingStrategyIntegrationTest`, `labs-ux-and-seo.spec.ts`, `verify_caching_strategy_live.py` (`L3`, `L8`) | **PASS** — JWKS `4.00 ms` + `304`, `/api/v1/public/tenants/CHICKEN_KING` `13.46 ms` + `tenant-portal-chicken-king, public-seo`, `/llms.txt` `3.31 ms` + `public-seo, public-geo` |
| **V3** | 열린 금액 L4 차단 vs 마감 월 불변 스냅샷 L4a 히트 + 재개방 즉시 무효화 | `ArchitectureBoundaryTest` (규칙 #44·#45), `CachingStrategyIntegrationTest` | **PASS** — 미마감 `BYPASS_OPEN_FINANCIAL`, 마감 후 `settlebook-l4a; hit`, 재개방 직후 `BYPASS_OPEN_FINANCIAL` 복귀 |
| **V4** | Valkey 8 2인스턴스 Key-Only 무효화(`0B`, `NOLOOP`) + Lazy Pull + `MGET` | `CachingStrategyIntegrationTest` (`valkey/valkey:8-alpine` Testcontainers) | **PASS** — Node A 무효화(`payloadBytes=0`) -> Node B Pub/Sub 수신·L4a 삭제 -> 다음 읽기 L6 Lazy Pull 1회 갱신, `MGET` 배치 통과 |
| **V5** | 20스레드 동시 캐시 미스 폭주(Stampede) 단일 비행(Single-Flight) | `CacheKeyPolicyTest`, `CachingStrategyIntegrationTest`, 실스택 `L5` | **PASS** — 동시 20요청 중 `databaseLoaderCalls=1`, `l4aHitCount=19`, `best 11.29 ms`, `p95 11.72 ms`, `worst 11.74 ms <= 2,000 ms` |
| **V6** | Valkey 장애 시 `50 ms` 차단 + Resilience4j Fail-Open -> L6 자동 폴백 | `CachingStrategyIntegrationTest` (Valkey 컨테이너 강제 중지 후 조회) | **PASS** — 예외 미전파, `hitLayer=L4B_FALLBACK_L6`, 정상 데이터 반환 |
| **V7** | 읽기 전용 트랜잭션 `1,000 ms` `statement_timeout` Fail-Fast (`503 Retry-After: 2`) | `CachingStrategyIntegrationTest` (PostgreSQL 18 `SELECT pg_sleep(2)`) | **PASS** — `800 ~ 1,850 ms` 내 `QueryTimeoutException` 발생 -> `GlobalExceptionHandler` `HTTP 503` + `Retry-After: 2` 매핑 |
| **V8** | `TransactionSynchronization.afterCommit` 롤백 보호 + V21 8B 에포크 | `CachingStrategyIntegrationTest` (강제 롤백 vs 정상 커밋 비교) | **PASS** — 롤백 시 V21 에포크 `0` 증가, 커밋 시 `+1` 원자 증가 및 무효화 |
| **V9** | 테넌트 공개 포털 수정 시 CDN `Cache-Tag` Key-Only(`0B`) 무효화 발행 | `CachingStrategyIntegrationTest` (`PUT /api/v1/admin/ui-profile`) | **PASS** — `CdnTagPurgePort`에 `tenant-portal-{code}` 태그와 `payloadBytes=0` 기록 확인 |
| **V10** | 다중 테넌트 Fail-Closed 키 격리 + 레거시 `307 no-store` + 실스택 프로브 | `CacheKeyPolicyTest`, `platform.spec.ts`, `verify_caching_strategy_live.py` (`L2`, `L4`, `L6`, `L7`, `L8`) | **PASS** — 실스택 `8/8 PASS` (`Rules L6 19.80 ms -> L4a 6.93 ms / 내부 1.78 ms`, `Key-Only Pull best 0.03 ms / 0B`, `PG 18 buffer hit 99.88%`, `Valkey 8 HEALTHY`, `307 no-store`) |

### 3-2. 2026-12-24 무캐시 전체 검증 및 실스택 요약

- **백엔드 무캐시 전체 검증** (`./backend/gradlew -p backend check pitest exportRuntimeLicenses :settlebook-api:bootJar --rerun-tasks --no-build-cache`): 종료 코드 `0` (`520+` 테스트, ArchUnit `52`규칙, `DtoContractGuardTest` 1:1 계약, `OpenApiContractSnapshotTest`, PITest `793/954` 83% 변이 살해, 라이선스 `deny=0, unknown=0`).
- **프론트엔드 무캐시 전체 검증** (`npm --prefix frontend run verify && npm --prefix frontend run test:e2e`): 종료 코드 `0` (`ESLint --max-warnings 0`, `tsc --noEmit`, Vitest `50`파일 `330/330`, Playwright `42/42` — 132개 라우트 전이 및 `/labs/caching` 포함).
- **실스택 8항목 실측** (`PostgreSQL 18` + `Valkey 8` + `settlebook-api` + `settlebook-web` standalone + `scripts/verify_caching_strategy_live.py --require-valkey`): **`8/8 PASS`**, 모든 Warm 응답 `<= 225 ms` (최악 상한 `2,000 ms` 대비 여유 `> 8.8x`), `pg_stat_database` Shared Buffer 적중률 `99.88%`.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Tier 0 -> Tier 1 Scale-Out)

1. **의도적 비적용 경계**:
   - 열린 정산·원장·주문·실시간 대사 금액은 응답 속도보다 회계 무결성이 우선이므로 어떤 계층에도 캐싱하지 않는다.
   - Tier 0(`$0~$10/월`)에서는 유료 Memorystore for Valkey, Cloud CDN 외부 로드밸런서, Cloud SQL Read Replica를 프로비저닝하지 않는다.
   - `CdnTagPurgePort`는 Tier 0에서 감사 링 버퍼(`RecordingCdnTagPurgeAdapter`)를 기본 사용하고, Tier 1 전환 시 이미 구현된 `CloudCdnTagPurgeAdapter`(`SETTLEBOOK_CACHE_CDN_PROVIDER=cloud_cdn`)를 환경변수와 `enable_frontend_cdn=true`로 즉시 활성화한다.
2. **Tier 0 -> Tier 1 정량 스케일아웃 임계치**:

| 지표 · 병목 | Tier 0 현행 구성 | Tier 1 전환 임계치 | 전환 조치 |
| :--- | :--- | :--- | :--- |
| **Cloud Run 콜드 스타트** | `min_instances=0` (대기 `$0`, 콜드 `11~18s`) | 외부 고객 SLA 또는 전 구간 `<= 2s` 계약 시 | `min_instances >= 2` 활성화 |
| **다중 API 인스턴스 일관성** | L4a Caffeine + V21 8B Epoch (`$0`) | 상시 인스턴스 `>= 3`대 또는 L4a 미스율 `> 25%` 지속 | `SETTLEBOOK_CACHE_L2_PROVIDER=valkey` + Memorystore for Valkey 연결 |
| **공개 포털·SEO 트래픽** | Cloud Run 직접 서빙 + `Cache-Tag` 헤더 선반영 | 공개 유입 `> 100 RPS` 또는 글로벌 엣지 `< 30 ms` 요구 | Cloud CDN / Cloudflare 앞단 연결 + HTTP Tag Purge 어댑터 활성화 |
| **PostgreSQL 18 읽기 부하** | Shared Buffer 적중률 `>= 99%`, HikariCP `pool=4` | 적중률 `< 98%` 또는 읽기 p95 `> 400 ms` / pending `> 0` 지속 | Cloud SQL 메모리 증설 + Read Replica 분리 |
