---
title: Settlebook 전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서
description: '브라우저(L1)·CDN(L2)·Next.js(L3)·Caffeine(L4a)·Valkey Lua O(1) 세대 풀링(L4b)·PostgreSQL 18(L6) 6계층 캐싱 흐름도, k6 실부하 수용량, 10항목 검증 매트릭스 및 스탬피드 스케일아웃 전략 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-24'
updated_date: '2027-01-02'
---

# Settlebook 전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서

<!-- [왜] 배달 정산·복식부기 원장 시스템에서 금액·개인정보의 브라우저·공유 캐시 유출 위험을 차단하면서, 저변동 설정과 불변 마감 월 요약의 응답 지연을 최선 ms 단위·최악 Warm 2,000 ms 이내로 유지하고 스탬피드 시 콜드 파드 증폭 없이 안전하게 스케일아웃할 단일 정본이 필요하다. -->
<!-- [동작] L1~L6 6계층 흐름도, 고객 수동 새로고침 Pull-Depth 및 Valkey Lua O(1) 세대 무효화 흐름도, CD 정적 번들 선행 업로드·1회 워밍 흐름도, 5분 슬라이딩 윈도 적중률 거버넌스, 2026-12-25 k6 실부하 수용량, 그리고 5단계 스탬피드 스케일아웃 전략을 기록한다. -->
<!-- [확인] Backend CachingStrategyIntegrationTest(PostgreSQL 18 + Valkey 8), ArchUnit 54규칙(+ 시뮬레이터 8규칙), Playwright E2E 47건, verify_caching_strategy_live.py 8/8, warmup_public_cdn_endpoints.py 3/3 및 loadtest/k6/caching-and-coalescing-capacity.js 4종 실측으로 검증한다. -->
<!-- [한계] 로컬 k6 실측은 단일 머신 Docker PostgreSQL 18·Valkey 8·HikariCP pool=4 기준이며, 원격 Cloud SQL db-f1-micro 및 Tier 1 상용 HA·Cloud CDN 앞단 실부하는 별도 상용 부하 검증 대상이다. -->

- **관련 아키텍처 결정 기록**: [ADR-0007: 전 계층 6계층 캐싱 전략 및 Key-Only 풀링 경계](../adr/0007-end-to-end-caching-strategy.md)
- **용량 한계 · 서비스 수준 계약 정본**: [Settlebook SLA·SLO 및 용량 한계 명세서](../reference/SLA_SLO_CONTRACT.md)
- **엔지니어링 실험실 화면**: `/labs/caching` ([CachingLabConsole](../../frontend/src/features/caching-lab/components/caching-lab-console.tsx))
- **k6 캐싱·병합·스탬피드 부하 스크립트**: [caching-and-coalescing-capacity.js](../../loadtest/k6/caching-and-coalescing-capacity.js)
- **1차 공식 참고 문헌**: [`references/docs/caching-strategy/`](../../references/docs/caching-strategy/README.md) (45건 스냅샷), [`references/docs/http-rest-useful-patterns/`](../../references/docs/http-rest-useful-patterns/README.md) (27건 스냅샷)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **금융·정산 데이터의 보안 경계**: 주문 금액, 복식부기 원장, 미마감 일별 정산, 대사 결과는 공용 단말기·프랜차이즈 점포 브라우저 디스크 캐시나 Content Delivery Network (콘텐츠 전송 네트워크)·프록시 공유 캐시에 1바이트라도 남으면 교차 사용자 노출과 구버전 잔액 오판을 유발한다.
2. **동시성·지연의 상충**: 반대로 모든 설정 조회(테넌트 사용자 인터페이스 프로필, OpenFeature A/B 롤아웃 비율, 불변 정산 규칙 스냅샷, 이미 회계 마감된 과거 월 요약)까지 매 요청마다 데이터베이스로 보내면 HikariCP 커넥션 풀(Tier 0 `pool=4`)이 낭비되고, 캐시 만료 시점의 동시 요청 폭주(Cache Stampede)나 느린 읽기 쿼리가 전체 응답 시간을 끌어올린다.
3. **페이로드 Push 복제와 와일드카드 잔류 키의 한계**: 다중 인스턴스 환경에서 쓰기 시 전체 JSON 본문을 브로드캐스트(Push)하면 네트워크 순서 역전으로 구버전이 신버전을 덮어쓰고, 와일드카드 무효화 시 `KEYS`/`SCAN`을 쓰면 Valkey 단일 스레드가 멈춘다. 또한 스탬피드 상황에서 무작정 API 인스턴스만 늘리면 빈 L4a 힙을 가진 신규 파드가 데이터베이스 커넥션 폭주를 오히려 증폭시킨다.

---

## 2. 어떻게 동작하는가 (How · 6계층 캐싱 아키텍처 및 4대 핵심 흐름도)

### 2-1. 흐름도 A — End-to-End 6계층 및 단일 캐시 권위 계층(A안) 계층도

```mermaid
flowchart TD
    Client["L1: Browser HTTP Cache / Memory — Static hashed immutable 0~5ms · Financial/Auth no-store, private"]
    CDN["L2: Cloud CDN Edge (RFC 9213) — Public only (/tenants/*, /llms*.txt, /.well-known/jwks.json) · Auth/Financial CDN no-store"]
    Next["L3: Next.js 16 Standalone Proxy (proxy.ts / runtime-proxy.ts) — Per-request CSP nonce · /api & /.well-known/jwks.json passthrough · legacy 307 no-store"]
    Coalescer["Kernel InFlightReadCoalescer (0ms zero-storage, 1,200ms follower cap) — All 4 Open Financial Read Services"]
    L4Mode{"Single-Tier Cache Authority (Option A)"}
    L4a["Tier 0 (provider=none): SINGLE_TIER_LOCAL_CAFFEINE — 32 MiB byte-weight cap · 512 KiB single-entry bypass · V21 8B Epoch"]
    L4b["Tier 1/2 (provider=valkey): SINGLE_TIER_CENTRAL_VALKEY — Central Valkey ONLY (0B local heap · Single-RTT MGET · 0ms stale · Lua Cond Put · Private-CA TLS · Cluster · 150ms Fail-Open CB)"]
    L6["L6: PostgreSQL 18 Authoritative Store (SSOT) — Shared Buffers >=99% · Monthly RANGE Partitions · RLS · 1,000ms read timeout -> 503 Retry-After: 2"]

    Client -->|"Static / Public"| CDN
    Client -->|"Auth / Financial (no-store)"| Next
    CDN -->|"Origin Pull on Miss"| Next
    Next -->|"Allowed 4 Namespaces (1,200ms Single-Flight)"| L4Mode
    Next -->|"Open Financial (ArchUnit #44 Bypass)"| Coalescer
    Coalescer -->|"1 In-Flight Read / 0ms Retention"| L6
    L4Mode -->|"Tier 0"| L4a
    L4Mode -->|"Tier 1"| L4b
    L4a -->|"Miss"| L6
    L4b -->|"Miss or 50ms Fail-Open"| L6
    L6 -.->|"afterCommit Direct DEL / Lua O(1) Gen (0B)"| L4b
    L6 -.->|"afterCommit Local Evict + V21 Epoch"| L4a
    L6 -.->|"afterCommit Cache-Tag Purge (0B, 10-tag batch)"| CDN
```

### 2-2. 계층별 허용 범위 · 지연 예산 (`ms` 최선 / `<= 2,000 ms` Warm 최악)

| 계층 | 담당 기술 · 구현체 | 금융 · 정산 데이터 정책 | 최선 목표 (Best-Case) | 최악 Warm 상한 (Worst-Case) | 무효화 · 일관성 메커니즘 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **L1 브라우저** | HTTP Cache · Next.js 해시 번들 | 인증·금액 **전면 금지 (`no-store, private`)** | `0 ~ 5 ms` (정적 번들) | 디스크 저장 `0 bytes` | 정적 자산 `immutable` 해시, 레거시 경로 `307 no-store`, 새로고침 3초 쿨다운 |
| **L2 CDN · 엣지** | `RFC 9213 CDN-Cache-Control` · `Cache-Tag` · `CloudCdnTagPurgeAdapter` | 공개 비민감 자원만 허용 · 인증·금액 **`CDN-Cache-Control: no-store`** | `10 ~ 30 ms` (공개 엣지) | 인증·금액 엣지 저장 `0 bytes` | `Cache-Tag` 키만 무효화(`0B`, 10개 배치) -> 다음 요청 Origin Pull 1회 |
| **L3 Next.js 16** | `proxy.ts`, `runtime-proxy.ts`, Route Handler | 동적 페이지·`/api`·`/sim` **프록시 캐시 금지** | `1 ~ 5 ms` (패스스루) | 요청별 CSP nonce 발급 | `/.well-known/jwks.json` 프록시, `/llms*.txt` `CDN-Cache-Control` + `Cache-Tag` |
| **L4 단일 권위 계층 (Tier 0 로컬)** | `Caffeine 3.3.1` (`SINGLE_TIER_LOCAL_CAFFEINE`) | **허용 4종만 적재** · 열린 금액 **ArchUnit #44 차단** | `0.1 ~ 2 ms` (E2E `0.5 ~ 7 ms`) | `32 MiB` 바이트 상한 · `512 KiB` 단건 우회 · `1,200 ms` 팔로워 상한 | `±15%` TTL 지터, `2초` Negative Cache, V21 8B 에포크, `afterCommit` 삭제 |
| **L4 단일 권위 계층 (Tier 1/2 중앙)** | `Lettuce 7.8.0` (`Valkey 8`, `SINGLE_TIER_CENTRAL_VALKEY`) | 허용 4종만 적재 (`{tenantId}` 해시 슬롯 태그, 커스텀 A/B 레지스트리 포함) · **로컬 L4a 0B 우회** | `0.88 ms` (`p50`, `1,000 req/s` 실측) | `150 ms` 타임아웃 + `ReentrantLock.tryLock` 락 호송 차단 + Fail-Open -> L6 · `1,200 ms` 팔로워 상한 | 동일 슬롯 `MGET` 단일 왕복 세대+값 조회, 조건부 Lua `putIfGenerationMatches`로 재기동 `0->1` 오염 차단, Fail-Open 바닥값 복구, 손상 JSON 자가 복구, 사설 CA PEM TLS 및 Tier 2 Cluster 지원 |
| **L6 데이터베이스** | `PostgreSQL 18` Shared Buffers · 월별 파티션 · RLS | **열린 금액·원장 단일 진실 원천 (SSOT)** | `2 ~ 20 ms` (E2E `2 ~ 40 ms`) | HikariCP `connection-timeout 1,000 ms` + 읽기 `1,000 ms` `statement_timeout` -> `503 Retry-After: 2` (`<= 2,000 ms`) | MVCC, 키셋 인덱스, 4개 열린 금융 서비스 통합 `InFlightReadCoalescer`(0ms 저장·1,200ms 팔로워 상한), CSV 전용 스트리밍 읽기(`15,000 ms`) |

> **Tier 0 콜드 스타트 경계**: Cloud Run `min_instances=0` 환경의 스케일-투-제로 콜드 스타트(`11 ~ 18초`)는 `$0~$10/월` 비용 가드레일 경계로 분리한다. Warm `<= 2,000 ms` 계약을 모든 요청에 강제하려면 Tier 1 전환(`min_instances >= 2`)을 적용한다.

### 2-3. L4 캐시 허용 4종 vs 전면 금지 대상

| 분류 | 대상 네임스페이스 / 서비스 | TTL · 바이트 상한 · 5분 적중률 목표(SLO) | 키 형식 / 차단 근거 |
| :--- | :--- | :--- | :--- |
| **허용 (저변동 설정)** | `tenant_ui_profile` (`TenantUiProfileService`) | `300s ±15%`, `4 MiB`, 목표 `>= 85%` (경고 `< 70%`) | `sb:v1:tenant_ui_profile:{tenantId}:profile` + CDN 태그 `tenant-portal-{code}` |
| **허용 (저변동 설정)** | `ab_rollout_override` (`ExperimentRolloutControlService`, `TenantExperimentRegistryService`) | `30s ±15%`, `4 MiB`, 목표 `>= 75%` (경고 `< 55%`) | `sb:v1:ab_rollout_override:{tenantId}:{experimentKey\|active-experiments}` (독립 JVM 캐시 제거·통합) |
| **허용 (불변 스냅샷)** | `rule_version_snapshot` (`TenantRuleService`) | `300s ±15%`, `8 MiB`, 목표 `>= 90%` (경고 `< 75%`) | `sb:v1:rule_version_snapshot:{tenantId}:versions-top100` (신규 버전 커밋 시 무효화) |
| **허용 (불변 마감 월)** | `closed_month_summary` (`ClosedMonthSummaryService`) | `900s ±15%`, `16 MiB`, 목표 `>= 85%` (경고 `< 65%`) | **고정 달력 월 키 `month:{YYYY-MM}` (연간 최대 12키/테넌트)** · 요청 월 말일이 `closedThroughDate` 이하로 완전 마감된 경우만 적재 후 메모리 필터링(부분 마감 월은 우회) · 재개방 시 Lua O(1) 세대 즉시 무효화 |
| **전면 금지 (열린 금융)** | `OrderService`, `DeliveryEventIngestionService`, `ReconciliationService`, `AccountingPeriodService`, `VoucherDispatchService`, `SettlementReportService` | **캐시 금지 (0s, 적중률 측정 제외)** | **ArchUnit 규칙 #44** + 전역 `InFlightReadCoalescer`(`0 ms` 무저장·`1,200 ms` 팔로워 타임아웃) + `open-financial-no-cache` |

### 2-4. 실제 글로벌 재무 API 실측 및 표준 근거

2026-12-24 직접 HTTP 헤더 프로브 결과와 공식 금융 표준 문서는 모두 금융·결제·계좌 응답에 `no-store`를 적용하고 있음을 확인한다.

| 제공자 · 표준 | 측정 엔드포인트 / 규격 조항 | 실측 헤더 · 규범 | 로컬 1차 근거 |
| :--- | :--- | :--- | :--- |
| **Stripe** (직접 실측) | `GET https://api.stripe.com/v1/balance` | `Cache-Control: no-cache, no-store`, `Vary: Origin` | [stripe-blog-ledger.md](../../references/docs/caching-strategy/stripe-blog-ledger.md), [stripe-idempotent-requests.md](../../references/docs/caching-strategy/stripe-idempotent-requests.md) |
| **PayPal** (직접 실측) | `POST https://api-m.paypal.com/v1/oauth2/token` | `Cache-Control: max-age=0, no-cache, no-store, must-revalidate` | [rfc6749-oauth2-no-store.md](../../references/docs/caching-strategy/rfc6749-oauth2-no-store.md) |
| **Coinbase** (직접 실측) | `GET https://api.coinbase.com/v2/accounts` | `Cache-Control: no-store` | [owasp-wstg-browser-cache.md](../../references/docs/caching-strategy/owasp-wstg-browser-cache.md) |
| **Wise** (직접 실측) | `GET https://api.transferwise.com/v1/profiles` | `Cache-Control: private, no-cache, no-store, max-age=0`, `Pragma: no-cache` | [rfc9111-http-caching.md](../../references/docs/http-rest-rfc/rfc9111-http-caching.md) |
| **OpenID FAPI 2.0 · UK Open Banking** | FAPI 2.0 Security Profile / UK OB v3.1.10 | Bearer 금융 API `no-store` 의무 · 100건 조회 평균 TTLB `<= 750 ms` 권고 | [fapi-2-0-security-profile.md](../../references/docs/caching-strategy/fapi-2-0-security-profile.md), [openbanking-uk-rw-profile.md](../../references/docs/caching-strategy/openbanking-uk-rw-profile.md) |
| **Square Books · Valkey · 3-CDN** | Immutable Double-Entry / Client-Side Tracking / Cache-Tag | 마감 기간 스냅샷 분리 · Key-Only 무효화(0B) 후 Lazy Pull | [square-books-ledger.md](../../references/docs/caching-strategy/square-books-ledger.md), [valkey-client-side-caching.md](../../references/docs/caching-strategy/valkey-client-side-caching.md), [gcp-cloud-cdn-invalidation.md](../../references/docs/caching-strategy/gcp-cloud-cdn-invalidation.md) |

### 2-5. 흐름도 B — 로그인 경로 분리 · 정적 번들 선행 업로드 · 1회 Cloud CDN 무효화 및 워밍 (2안 + 3안)

- **전용 `/login` 라우트 분리 및 Nonce CSP 정합**: `frontend/src/app/login/page.tsx`를 독립 진입점으로 분리하고 `ConsoleShell` 인증 크롬과 대시보드(`Recharts`)를 `next/dynamic`으로 동적 코드 분할한다. `frontend/next.config.ts`와 `frontend/src/proxy.ts`·`csp.ts`가 `NEXT_PUBLIC_CDN_ASSET_PREFIX`를 `script-src`/`style-src`/`img-src`/`font-src`에 정합시킨다(`dev` 프리뷰 빌드에는 CDN 접두사를 주입하지 않아 프로덕션 버킷 미업로드로 인한 404를 방지).
- **배포 순서 (분할 청크 404 원천 차단 & 비치명 워밍)**:

```mermaid
flowchart LR
    Build["1. Docker Build (prod only: --build-arg NEXT_PUBLIC_CDN_ASSET_PREFIX)"]
    Gate["2. Trivy CVE Gate + CycloneDX SBOM + License + SLSA Provenance"]
    Sync["3. Pre-Rollout Static Sync (sync_frontend_cdn_assets.py -> gs://bucket/_next/static immutable)"]
    Rollout["4. Cloud Run Rollout (deploy-cloudrun.yml Canary/Blue-Green or rollout-control.yml Promote/Cutover)"]
    Purge["5. Non-Fatal 1-Shot Tag Purge (public-seo, public-geo, public-jwks --async)"]
    Warmup["6. Non-Fatal 1-Shot Warmup (warmup_public_cdn_endpoints.py: /api/v1/public/tenants/*, /.well-known/jwks.json, /llms.txt)"]

    Build --> Gate --> Sync --> Rollout --> Purge --> Warmup
```

- **인프라 선언 (`infra/terraform/cdn.tf`)**: `enable_frontend_cdn = false` 기본값으로 Tier 0 `$0`을 유지하며, Tier 1 활성화 시 `cache_mode = "USE_ORIGIN_HEADERS"`, `cache_key_policy.include_query_string = false`(`utm_*` 쿼리 파편화 차단), GCS `.woff2` Cross-Origin Resource Sharing, 선택적 HTTPS Load Balancer + 현대 TLS 정책, 최소 권한 `roles/storage.objectUser` 및 `compute.urlMaps.invalidateCache`를 구성한다.

### 2-6. 흐름도 C — 고객별 수동 새로고침 Pull-Depth 및 Valkey Lua O(1) 세대 무효화 흐름

1. **고객별 수동 새로고침 Pull-Depth (주기적 백그라운드 퍼올림 0건)**:
   - **열린 금융 데이터(`/orders`, `/ledgers`, `/reconciliation`, `/vouchers`, `/` 미마감 정산)**: 수동 새로고침 시 항상 `L6` PostgreSQL 18까지 직행한다. 프론트 `SnapshotRefreshControl`(동기 Ref 클릭 뮤텍스 + 로딩 완료 후 3초 쿨다운)과 `SettlementReportService`의 순수 커널 `InFlightReadCoalescer`(완료 전 맵 선제거로 응답 후 저장 `0 ms`) 및 `1,000 ms` `statement_timeout`으로 연타·동시 스탬피드를 흡수한다.
   - **불변 마감 월 · 정산 규칙 · 테넌트 설정**: `L4a -> L4b -> L6` 순차 조회를 유지하며 고객 새로고침으로 L6를 강제 관통하지 않는다.
   - **L1/L2 CDN 공개 자원**: 고객 새로고침 관통 금지(Cache-Busting DoS 차단), 오직 관리자 변경 `afterCommit` 태그 무효화 + 배포 1회 업로드·1회 워밍으로만 갱신한다.

```mermaid
flowchart TD
    Click["Operator Clicks Manual Refresh"]
    Guard["SnapshotRefreshControl: Sync Ref Mutex + 3s Post-Load Cooldown"]
    Branch{"Requested Data Classification"}
    OpenPath["Open Financial (no-store, ArchUnit #44)"]
    Coalesce["InFlightReadCoalescer (tenantId + normalized query, removed BEFORE complete -> 0ms storage)"]
    ClosedPath["Closed Month / Rule / Config (Allowed 4 Namespaces)"]
    L4aCheck{"L4a Caffeine Hit + Epoch Match?"}
    L4bCheck{"L4b Valkey Hit (@g{epoch})?"}
    DBRead["L6 PostgreSQL 18 Read-Only Txn (SET LOCAL statement_timeout=1000ms)"]
    WritePath["Domain Mutation Commit (Rule Publish / Period Close or Reopen)"]
    AfterCommit["TransactionSynchronization.afterCommit (Rollback-Safe)"]
    LuaGen["Valkey Atomic Lua EVAL: next = max(current + 1, floor) on sb:v1:gen:{ns}:{tenantId}"]
    PubSub["Key-Only Pub/Sub (0B payload, NOLOOP) -> Peer L4a Evict & Monotonic Epoch Update"]

    Click --> Guard --> Branch
    Branch -->|"Unclosed / Ledger / Orders / Recon"| OpenPath --> Coalesce --> DBRead
    Branch -->|"Closed Month / Rule / Profile / AB"| ClosedPath --> L4aCheck
    L4aCheck -->|"Miss (Single-Flight)"| L4bCheck
    L4bCheck -->|"Miss or Fail-Open"| DBRead
    WritePath --> AfterCommit --> LuaGen --> PubSub
```

### 2-7. 흐름도 D — 단일 제어점 3대 핵심 지표 (`cache_fallthrough_ratio` · `db_saturation` · `shed_rate`) 경보 · UI 단순화

복잡한 다계층·인스턴스별 분산 지표와 네임스페이스별 개별 경보를 제거하고, **경보 제어(Cloud Monitoring)와 `/labs/caching` 기본 화면 모두 3대 핵심 지표로 단순화**했다. 네임스페이스 4종 상세 통계와 제거 원인(`EXPIRED`/`SIZE`/`EXPLICIT`)은 기본 화면을 가리지 않도록 접힘 진단 드릴다운(`<details>`)으로만 제공한다.

| 제어 지표 | 측정식 · Micrometer 원본 메트릭 | 정상 목표 | 경고 / 비상 임계치 | 대응 조치 |
| :--- | :--- | :---: | :---: | :--- |
| **1. `cache_fallthrough_ratio`** | `settlebook.cache.fallthrough.total / settlebook.cache.requests.total` (플릿 합산 가능, 5분 창) | `<= 15.0%` | 경고 `> 25%` / 비상 `> 50%` (Valkey 장애 시 `100%`) | Valkey 상태·`maxmemory-policy`·`EXPIRED/SIZE/EXPLICIT` 원인 드릴다운 |
| **2. `db_saturation`** | `activeBackends / max_connections` (`pg_stat_database` + Cloud SQL `num_backends`) | `<= 60.0%` | 경고 `> 70%` / 치명 `> 80%` (`> 20/25`) | `max_instances × pool` 예산 검증, `PgBouncer`·`Read Replica` 승격 |
| **3. `shed_rate`** | `settlebook.api.shed.total (503 Retry-After + 429)` / 전체 HTTP 요청 | `0.0%` | 경고 `> 0.5%` / 비상 `> 2.0%` | `1,000 ms` 쿼리 플랜·`1,200 ms` 팔로워 타임아웃·429 버킷 점검 |

```mermaid
flowchart LR
    SingleTier["Single-Tier Cache (Central Valkey OR Local Caffeine 32MiB)"]
    M1["1. cache_fallthrough_ratio (L6 DB Loads / Cacheable Reads)"]
    M2["2. db_saturation (activeBackends / maxConnections)"]
    M3["3. shed_rate ((HTTP 503 Retry-After + HTTP 429) / Total Requests)"]
    Alert["Cloud Monitoring ($0): settlebook_cache_hit_ratio_degraded + cloudsql_disk_and_connections + api_severe_errors"]
    Drill["/labs/caching Diagnostic Drill-Down (5-min Sliding Window + EXPIRED/SIZE/EXPLICIT)"]

    SingleTier --> M1 --> Alert
    SingleTier --> M2 --> Alert
    SingleTier --> M3 --> Alert
    Alert -.->|"Root-Cause Inspection"| Drill
```

---

## 3. 무엇으로 확인하는가 (Verify · 10항목 검증 · 2026-12-25 실스택 및 k6 용량 실측)

### 3-1. 설계 ↔ 구현 10항목 검증 매트릭스 (`V1 ~ V10`)

| ID | 설계 불변식 | 자동 · 실스택 검증 수단 | 판정 기준 및 결과 (2026-12-25) |
| :---: | :--- | :--- | :--- |
| **V1** | 인증·금액 API `Cache-Control: no-store, private` + `CDN-Cache-Control: no-store` | `WebMvcSliceTest`, `CachingStrategyIntegrationTest`, `verify_caching_strategy_live.py` (`L1`) | **PASS** — 로그인·원장(`118.22 ms`)·일별 정산(`36.68 ms`) 모두 `no-store, private` + `CDN-Cache-Control: no-store` + `open-financial-no-cache` |
| **V2** | 공개 자원 `CDN-Cache-Control` + `Cache-Tag` + JWKS 강한 `ETag 304` + 웹 프록시 워밍 | `CachingStrategyIntegrationTest`, `labs-ux-and-seo.spec.ts`, `verify_caching_strategy_live.py` (`L3`, `L8`), `warmup_public_cdn_endpoints.py` | **PASS** — JWKS `5.44 ms` + `304`, 공개 포털 `18.63 ms` + `tenant-portal-chicken-king, public-seo`, `/llms.txt` `12.78 ms`, `settlebook-web` 경유 3종 워밍 **`3/3 PASS`** |
| **V3** | 열린 금액 L4 차단 vs 마감 월 불변 스냅샷 L4a 히트 + 재개방 즉시 무효화 | `ArchitectureBoundaryTest` (규칙 #44·#45·#54), `CachingStrategyIntegrationTest` | **PASS** — 미마감 `BYPASS_OPEN_FINANCIAL`, 마감 후 공백 패딩 `platformCode` 정규화 + `settlebook-l4a; hit`, 재개방 즉시 `BYPASS_OPEN_FINANCIAL` 복귀 |
| **V4** | Valkey 8 2인스턴스+콜드노드 Key-Only(`0B`) + Lua `EVAL` O(1) 세대 와일드카드 무효화 + `MGET` | `CachingStrategyIntegrationTest` (`valkey/valkey:8-alpine` Testcontainers) | **PASS** — Node A 무효화(`payloadBytes=0`) -> Node B Pub/Sub 수신·L4a 삭제 -> 콜드 Node C까지 `@g1` 세대 키로 스테일 L4b 우회·`MGET` 통과 |
| **V5** | 20스레드 동시 캐시 미스 폭주(Stampede) 단일 비행(Single-Flight) | `CacheKeyPolicyTest`, `CachingStrategyIntegrationTest`, 실스택 `L5` | **PASS** — 동시 20요청 중 `databaseLoaderCalls=1`, `l4aHitCount=19`, `best 12.81 ms`, `p95 13.22 ms`, `worst 13.23 ms <= 2,000 ms` |
| **V6** | Valkey 장애 시 `50 ms` 차단 + Resilience4j Fail-Open -> L6 자동 폴백 | `CachingStrategyIntegrationTest` (Valkey 컨테이너 강제 중지 후 조회) | **PASS** — 예외 미전파, `hitLayer=L4B_FALLBACK_L6`, 정상 데이터 반환 |
| **V7** | 읽기 전용 트랜잭션 `1,000 ms` `statement_timeout` Fail-Fast (`503 Retry-After: 2`) | `CachingStrategyIntegrationTest` (PostgreSQL 18 `SELECT pg_sleep(2)`) | **PASS** — `800 ~ 1,850 ms` 내 `QueryTimeoutException` -> `HTTP 503` + `Retry-After: 2` (단일 비행 예외 언래핑 보존) |
| **V8** | `TransactionSynchronization.afterCommit` 롤백 보호 + V21 8B 에포크 | `CachingStrategyIntegrationTest` (강제 롤백 vs 정상 커밋 비교) | **PASS** — 롤백 시 V21 에포크 `0` 증가, 커밋 시 `+1` 원자 증가 및 무효화 |
| **V9** | 테넌트 공개 포털 수정 시 Cloud CDN `Cache-Tag` Key-Only(`0B`) 무효화 + 비-`SUPER_ADMIN` 마스킹 | `CachingStrategyIntegrationTest`, `CloudCdnTagPurgeAdapterTest` | **PASS** — 10태그 배치 분할·Fail-Open 검증, 비-`SUPER_ADMIN` 텔레메트리에서 타 테넌트 UUID·`tenant-portal-*` 노출 `0건` |
| **V10** | 다중 테넌트 Fail-Closed 키 격리 + 16스레드 열린 정산 병합 + 실스택 프로브 | `InFlightReadCoalescerTest`, `CacheHitRatioHealthEvaluatorTest`, `verify_caching_strategy_live.py` | **PASS** — 실스택 **`8/8 PASS`**, 16스레드 동시 열린 정산 새로고침 **`15/16` 병합**(`allNoStore=True`), `PG 18 buffer hit 99.82%`, `Valkey 8 HEALTHY`, `307 no-store` |

### 3-2. 2026-12-25 무캐시 전체 검증 요약 (PR `#89`, `6acff57`)

- **백엔드 무캐시 전체 검증** (`./backend/gradlew -p backend check pitest exportRuntimeLicenses :settlebook-api:bootJar :external-simulator:bootJar --rerun-tasks --no-build-cache`): 종료 코드 `0` (`32/32` 태스크, ArchUnit `54`규칙 + 시뮬레이터 `8`규칙, `DtoContractGuardTest` 1:1 계약, `OpenApiContractSnapshotTest`, PITest `82%` [`833/1017`], 라인 커버리지 `94%`, 라이선스 `deny=0`).
- **프론트엔드 및 End-to-End (종단간) 검증** (`npm --prefix frontend run verify && npx playwright test`): 종료 코드 `0` (`ESLint --max-warnings 0`, `tsc --noEmit`, Vitest `56/56` 파일 `347/347` 테스트, 라인 커버리지 `85.45%`, Playwright `47/47` 통과 — 6개 정산 화면 3초 쿨다운 및 `/labs/caching` `KEY_ONLY_PULL_CYCLE` OpenAPI 검증 포함).
- **인프라·보안·다회 적대적 감사**: Terraform `fmt/validate/test` (`11/11`), `tflint`, `checkov` (`0` 실패), `trivy config` (`enable_frontend_cdn=true/false` CRITICAL/HIGH `0건`), `actionlint`, Python `138/138`, 4회 서브에이전트 적대적 감사 P0/P1 잔여 `0건`, GitHub Continuous Integration `9/9` 통과.

### 3-3. PR `#89` 반영 후 k6 실부하 수용량 실측 결과 (2026-12-25, `HikariCP pool=4` + Valkey 8 + PostgreSQL 18)

Tier 0 Cloud Run 단일 복제본과 동일한 데이터베이스 커넥션 풀(`HIKARI_MAX_POOL_SIZE=4`) + Valkey 8 + PostgreSQL 18 실스택에서 [caching-and-coalescing-capacity.js](../../loadtest/k6/caching-and-coalescing-capacity.js)를 실행한 실측 결과다(단일 IP 속도 제한기의 인위적 컷오프를 제거해 엔진 자체 한계를 측정하기 위해 로컬 실행 시 `SETTLEBOOK_RATE_LIMIT_ENABLED=false` 적용).

| k6 시나리오 | 대상 경로 및 조건 (`pool=4`, Valkey 8) | 완료 요청 / 실패율 | 실측 피크 / 평균 처리율 | 응답 지연 (`p50 / p95 / p99 / max`) | 캐시 · 병합 · DB 백엔드 관찰 |
| :--- | :--- | :---: | :---: | :---: | :--- |
| **S1: `l4_cached_read_ramp`** | `GET /api/v1/rules` 50% + 마감 월 `daily-settlements` 50% (`100 -> 1,000 req/s`, 40s) | `20,498`건 / **`0.00%`** (드롭 `0`) | **`1,000 req/s`** / `506.3 req/s` | **`0.52 / 2.02 / 3.70 / 36.73 ms`** | L4a Hit `20,498/20,498` (`100%`), `pgActiveBackends=2`, `HEALTHY (99.99%)` |
| **S2: `open_financial_coalescing_storm`** | 열린 미마감 `daily-settlements` (`no-store`, `50 -> 400 req/s`, 40s) | `8,249`건 / **`0.00%`** (드롭 `0`) | **`400 req/s`** / `205.3 req/s` | **`2.25 / 4.04 / 7.18 / 28.02 ms`** | `100% open-financial-no-cache`, `InFlightReadCoalescer` `146`건 병합, `pgActiveBackends=2` (`PG buffer hit 99.87%`) |
| **S3: `stampede_invalidation_wave`** | `200 req/s` 연속 읽기 + 3초 주기 규칙 발행·회계기간 마감/재개방 파동 (30s) | 읽기 `6,000/6,000` `200` (드롭 `0`) | **`200 req/s`** 지속 + 무효화 쓰기 `24`회 | **`0.83 / 2.59 / 6.26 / 30.86 ms`** | 24회 실시간 무효화(규칙+Valkey Lua 세대) 중 L4 미스 단 `16`건, Single-Flight `29`건(`rule 7` + `closed 22`)·열린 병합 `16`건, `pgActiveBackends=4` |
| **S4: `public_cdn_origin_ramp`** | `settlebook-web` standalone 경유 공개 3종(`tenants`, `jwks.json`, `llms.txt`, `40 -> 250 req/s`, 30s) | `3,749`건 / **`0.00%`** (드롭 `0`) | **`250 req/s`** / `124.9 req/s` | **`2.18 / 13.79 / 64.72 / 215.77 ms`** | Cloud CDN 없이 오리진 단독 250 req/s 무오류 처리 (`100% CDN-Cache-Control: public`) |

- **운영 Tier 0 실수용량 해석 ([SLA_SLO_CONTRACT.md](../reference/SLA_SLO_CONTRACT.md) 정합)**:
  - **로컬 단일 JVM + `pool=4` 엔진 한계**: 캐시 읽기 `>= 1,000 req/s`, 동일 조건 열린 정산 병합 `>= 400 req/s`, 무효화 스탬피드 파동 `>= 200 req/s`, 공개 오리진 `>= 250 req/s`, 순수 정액제 웹훅 쓰기 `~84 req/s` (`p95 1,896 ms`, `pool=4` 이전 실측).
  - **Tier 0 운영 배포(`$10/월` 가드레일) 실질 상한**: 운영 시 `ApiRateLimitFilter`가 단일 발신 IP를 웹훅 `10 req/s` (`600/min`, 버스트 `120`)·조회 `20 req/s` (`1,200/min`, 버스트 `200`)로 제한하고, `db-f1-micro` 공유 vCPU/`614 MiB RAM`이 순수 쓰기 및 고유 키 열린 조회의 1차 상한(`10~25 req/s`, 일간 약 `5만~10만` 주문)을 결정한다.
  - **미실측 경계**: 원격 Google Cloud Platform `db-f1-micro` 라이브 실부하 및 Tier 1(`db-custom-2-8192` + Memorystore for Valkey + Cloud CDN 앞단) 장기 실부하는 아직 **미실측**이며 상용 전환 전 1시간 Soak Test로 확정한다.

### 3-4. Cycle 1 비정상 경로 파괴·견고화 전후 k6 실측 대조 (2026-12-26, `SINGLE_TIER_CENTRAL_VALKEY` · `pool=4` · `connection-timeout=1,000 ms`)

무문맥 블라인드 파괴 감사와 실부하에서 드러난 `50 ms` GC 멈춤 회로 차단기 오발(`22,657`건), `CannotCreateTransactionException` 미포착 `HTTP 500`(`209`건), `inline-flush=true` `13.69s` 꼬리 지연, `ClosedMonthSummaryService` 500행 절단·동시 재개방 경합을 Cycle 1에서 해소하고 동일 스택(`PostgreSQL 18` + `Valkey 8` + `pool=4`)으로 재측정했다.

| k6 시나리오 | 핵심 지표 | 개선 전 (`8ba6d19`) | 개선 후 (Cycle 1) | 변화량 |
| :--- | :--- | :---: | :---: | :---: |
| **`l4_valkey_only_read_ramp`** (`1,000 req/s`, 중앙 Valkey 단독) | `p50 / p95 / max` | `2.05 / 10.26 / 231.48 ms` | **`0.88 / 4.38 / 171.62 ms`** | **`-57.1%` / `-57.3%` / `-25.9%`** |
| **`l4_valkey_only_read_ramp`** | `valkeyCache` CB-OPEN L6 폴백 | **`22,657`건** | **`0`건** | **`-100.0%` (오발 0건)** |
| **`open_financial_coalescing_storm`** (`400 req/s`, `no-store`) | `p50 / p95 / p99` | `2.96 / 11.36 / 74.38 ms` | **`1.98 / 3.78 / 11.44 ms`** | **`-33.1%` / `-66.7%` / `-84.6%`** |
| **`stampede_invalidation_wave_valkey`** (`200 req/s` + 24회 무효화) | `p50 / p95 / p99` | `1.99 / 4.61 / 14.57 ms` | **`1.32 / 2.66 / 10.72 ms`** | **`-33.7%` / `-42.3%` / `-26.4%`** |
| **`flat_ramp`** (`pool=4`, `200 RPS`, `inline-flush=true`) | 미처리 `HTTP 500` / 정상 차단 `503` | **`209`건 `500` / `0`건 `503`** | **`0`건 `500` / `770`건 `503`** | **`HTTP 500` `-100%` (0건)** |
| **`flat_ramp`** | `2xx` 커밋 / `p95 / p99 / max` | `2,543`건 / `4,417 / 6,422 / 13,691 ms` | **`2,704`건 / `1,945 / 2,062 / 5,809 ms`** | **`p95 -56.0%`, `p99 -67.9%`, `max -57.6%`** |

---

## 4. 스탬피드(Cache Stampede) 시 스케일아웃 전략 및 적용 한계 (Limit & Scale-Out)

### 4-1. 왜 스탬피드 중 단순 API 수평 오토스케일이 장애를 악화시키는가 (Why · Cold-Pod Amplification)

스탬피드(핫 키 동시 만료, 광역 무효화, 또는 수백 명 운영자의 동시 새로고침)가 발생했을 때 `Cloud Run` API 인스턴스 수만 `2 -> 20`대로 늘리면 다음 역효과(**Cold-Pod Stampede Amplification · 콜드 파드 스탬피드 증폭**)가 발생한다.

1. **빈 L4a Caffeine 힙 증폭**: 새로 뜬 18개 인스턴스는 모두 로컬 L4a가 비어 있어, `L4b` 공유 캐시(Valkey)가 없으면 인스턴스마다 독립적으로 L6 PostgreSQL에 Single-Flight 로더를 1회씩 날린다(DB 부하 `2회 -> 20회`로 10배 폭증).
2. **DB 커넥션 풀 초과 붕괴**: `20개 인스턴스 × HikariCP pool=4 = 80 커넥션`이 `db-f1-micro`(`max_connections=25`)를 초과해 정상 트래픽까지 연쇄 `connection-timeout` 및 `HTTP 503`에 빠진다.
3. **콜드 스타트 대기열 누적**: `min_instances=0` 환경에서는 신규 파드 기동(`11~18초`) 동안 요청이 앞단에 쌓였다가 한꺼번에 쏟아져 2차 스탬피드를 만든다.

### 4-2. 어떻게 대응·확장하는가 (How · 5단계 정량 스탬피드 방어 및 스케일아웃 사다리)

```mermaid
flowchart TD
    Spike["Traffic / Invalidation Stampede Detected"]
    S0["Stage 0 (In-Process Absorption): Single-Flight + InFlightReadCoalescer + +/-15% Jitter + 2s Negative Cache + 3s Client Cooldown + 1000ms Timeout"]
    CheckL4b{"API Instances >= 3 OR L4a Miss > 25% OR Cold-Pod Amplification?"}
    S1["Stage 1 (Shared L4b FIRST): Enable Memorystore for Valkey (SETTLEBOOK_CACHE_L2_PROVIDER=valkey) -> New Pods Warm in 1~3ms Without Touching L6"]
    CheckPublic{"Public /tenants/* or /llms*.txt > 100 req/s?"}
    S3["Stage 3 (Edge Offload): Enable Cloud CDN (enable_frontend_cdn=true, USE_ORIGIN_HEADERS, include_query_string=false, serve_while_stale=300s)"]
    CheckApi{"API CPU p95 > 70% OR Pinned at max_instances for 5m?"}
    S2["Stage 2 (Bounded API Scale-Out): Set min_instances>=2, keep api_max_concurrency=16, scale max_instances within (max_inst * pool + 2 <= DB max_conn); add PgBouncer if > 70%"]
    CheckDb{"Uncacheable Open-Financial Fan-Out: DB CPU > 70% OR num_backends > 72% OR 503 rate > 0.5%?"}
    S4["Stage 4 (L6 Scale-Up + Read Replica): Upgrade db-custom-2-8192 REGIONAL HA + Route executeAsTenantReadOnly to Read Replica"]
    S5["Stage 5 (Survival Floor — Load Shedding): ApiRateLimitFilter 429 + 1000ms 503 Retry-After: 2 + Shed Non-Essential Telemetry/Labs First (Preserve 0 KRW Ledger)"]

    Spike --> S0
    S0 --> CheckL4b
    CheckL4b -->|"Yes"| S1 --> CheckApi
    CheckL4b -->|"No"| CheckPublic
    CheckPublic -->|"Yes"| S3 --> CheckApi
    CheckPublic -->|"No"| CheckApi
    CheckApi -->|"Yes"| S2 --> CheckDb
    CheckApi -->|"No"| CheckDb
    CheckDb -->|"Yes"| S4 --> S5
    CheckDb -->|"No"| S5
```

| 단계 | 선행 조건 · 발동 임계치 (5분 지속) | 실행 조치 (`Terraform` · 환경변수 · 아키텍처) | 방어하는 스탬피드 유형 | 감수하는 대가 · 경계 (`Limit & Trade-off`) |
| :--- | :--- | :--- | :--- | :--- |
| **0단계: 인프로세스 선흡수** | 상시 적용 (Tier 0 `$0` 기본) | `TwoTierCacheService` Single-Flight, `InFlightReadCoalescer`(0ms 저장), `±15%` 지터, `2s` Negative Cache, 프론트 3초 쿨다운, `1,000 ms` `statement_timeout` | 단일 인스턴스 내 핫 키 만료 · 동일 테넌트 동시 새로고침 (`1,000 req/s` 캐시 / `400 req/s` 병합 실측) | 다중 인스턴스 간 중복 미스 및 서로 다른 키 팬아웃은 1·4단계 필요 |
| **1단계: 공유 L4b Valkey 선행 투입 (API 증설 전 필수)** | 상시 API 인스턴스 `>= 3`대 계획 **또는** L4a 미스율 `> 25%` 지속 **또는** `settlebook_cache_hit_ratio_degraded` 발화 | `SETTLEBOOK_CACHE_L2_PROVIDER=valkey` + Memorystore for Valkey VPC 연결 (**API 수평 증설보다 반드시 선행**) | **콜드 파드 스탬피드 증폭 차단** (신규 파드가 L6 대신 L4b에서 `1~3 ms` 풀링) · 다중 노드 O(1) Lua 세대 일관성 | Memorystore 고정 월 비용 발생 (장애 시 `50 ms` 타임아웃 + Fail-Open L6) |
| **2단계: 커넥션 예산 연동 API 수평 스케일아웃** | `cloudrun_scaleout_pressure` 경보 (API CPU `p95 > 70%` 또는 `max_instances` 5분 고정) 또는 `hikaricp_connections_pending > 0` (2분) | `min_instances >= 2` (콜드 스타트 11~18s 대기열 차단), `api_max_concurrency = 16` 유지, `max_instances × HIKARI_MAX_POOL_SIZE + 2 <= DB max_connections` 범위 내 증설; `> 70%` 도달 시 트랜잭션 모드 `PgBouncer` 투입 | CPU 포화 및 동시 요청 대기열 스탬피드 | `min>=2` 상시 과금; `PgBouncer` 도입 시 운영 컴포넌트 1종 추가(`SET LOCAL` RLS·권고 잠금은 트랜잭션 풀링 완전 호환) |
| **3단계: Cloud CDN 엣지 오프로드** | 공개 유입(`/tenants/*`, `/llms*.txt`, `/.well-known/jwks.json`) `> 100 req/s` 또는 글로벌 엣지 `< 30 ms` 요구 | `enable_frontend_cdn = true`, `frontend_cdn_host` 지정 (`USE_ORIGIN_HEADERS`, `include_query_string = false`, `serve_while_stale = 300s`, `CloudCdnTagPurgeAdapter` 활성화) | 공개 포털·SEO 바이럴 스파이크 및 `utm_*` 쿼리 파편화 스탬피드 (POP당 오리진 필 1회 압축) | 외부 Application Load Balancer 고정 비용 + Cloud CDN 송신비; 인증·금융 응답은 `CDN-Cache-Control: no-store`로 영구 비대상 |
| **4단계: L6 DB 수직 승격 + Read Replica 라우팅** | 서로 다른 테넌트·날짜의 열린 금융 조회 팬아웃으로 Cloud SQL CPU `> 70%` **또는** `num_backends > 72%` **또는** `HTTP 503 Retry-After: 2` 비율 `> 0.5%` | `db-f1-micro` -> `db-custom-2-8192` REGIONAL HA 승격 + `TenantTransactionExecutor.executeAsTenantReadOnly`를 **Cloud SQL Read Replica**로 라우팅 | 캐싱·병합이 원천 불가능한 고카디널리티 열린 금융 조회 스탬피드 | 상용 HA·복제본 월 비용 + 수십 ms~초 단위 복제 지연(쓰기 직후 즉시 일관성이 필요한 경로는 주 DB 유지) |
| **5단계: 부하 차단 생존선 (Load Shedding)** | 0~4단계 상한 초과 비상 과부하 | `ApiRateLimitFilter` (`HTTP 429 Retry-After`), `1,000 ms` 읽기 Fail-Fast (`HTTP 503 Retry-After: 2`), 비핵심 경로(`/api/v1/analytics/events`, `/api/v1/labs/*`) 우선 차단 | 극단적 DDoS·장애 연쇄 붕괴 시 핵심 정산 원장 쓰기 및 `0 KRW` 무결성 방어 | 초과 요청은 빠른 실패(Fail-Fast)로 거절되며 클라이언트는 `Retry-After` 기반 지수 백오프로 재시도 |

### 4-3. 스탬피드 스케일아웃 검증 지표 (`Verify`) 및 의도적 비적용 경계 (`Limit`)

1. **판정 지표 (`Verify`)**:
   - **스탬피드 증폭률**: `databaseLoaderCalls / totalMisses` (단일 인스턴스 목표 `<= 1 / 동시 미스 스레드 수`, `S3` 24회 무효화 파동 실측 미스 `16건 / 6,000 읽기 = 0.27%`).
   - **병합·건강 계측**: `settlebook.cache.stampede.coalesced.total`, `openFinancialCoalescedReads`, 5분 슬라이딩 윈도 `healthStatus`, `settlebook_cache_hit_ratio_degraded` 로그 경보, `cloudrun_scaleout_pressure` 경보, `HTTP 503 Retry-After: 2` 비율.
2. **의도적 비적용 경계 (`Limit`)**:
   - 열린 정산·원장·주문·실시간 대사 금액은 스탬피드 상황에서도 L1~L4에 임시 캐싱하지 않으며(`0 KRW` 회계 무결성 최우선), Tier 2 읽기 전용 풀(`READ_POOL_INSTANCE`) 도입 시에도 쓰기 후 읽기 일관성이 필요한 열린 금융 경로는 주 DB 리더에 고정한다.
   - Tier 0(`$0~$10/월`)에서는 0단계(인프로세스 흡수)와 5단계(429/503 생존선)로 안전 차단만 수행하며, 1~4단계(Memorystore for Valkey·`min>=2`·Cloud CDN + Cloud Armor·Cloud SQL HA/Enterprise Plus Read Pool)는 `infra/terraform/environments/tier1-standard-ha.tfvars.example` · `tier2-enterprise-plus.tfvars.example` 및 `scripts/infra/evaluate_capacity_tier.py`의 비용 기반 양방향 판정(상향 5분 지속 / 하향 24시간~7일 히스테리시스 + `db_disk_size_gb_override` 디스크 보존)을 거쳐 GitOps PR 승인으로 전환한다.
   - Cloud SQL Enterprise Plus 자동 읽기 풀 오토스케일링 블록(`read_pool_auto_scale_config`)은 현재 고정된 `hashicorp/google ~> 6.12` (`v6.50.0`)에 미포함이므로, 현 시점에서는 `db_read_pool_node_count_override` (`2..20`노드)와 `evaluate_capacity_tier.py` 24시간 히스테리시스로 수평 확장·축소를 제어한다.

---

## 5. 단일 캐시 권위 계층(A안) 운영 시 어려움과 단점 (Operational Difficulties & Trade-offs)

L4a(로컬 힙) + L4b(Valkey) + Pub/Sub + 2초 유예 창의 교차 불일치를 제거하고 **Tier 1에서는 중앙 Valkey 단독(`SINGLE_TIER_CENTRAL_VALKEY`), Tier 0에서는 로컬 Caffeine 단독(`SINGLE_TIER_LOCAL_CAFFEINE`)**으로 단일화(A안)하면 운영 모델은 단순해지지만, 실제 상용 운영에서는 아래 5가지 어려움과 대가를 반드시 감수하고 관리해야 한다.

| 항목 | 운영 시 어려움 · 단점 | 발생 메커니즘 | Settlebook 방어선 및 남은 한계 |
| :--- | :--- | :--- | :--- |
| **1. Valkey 장애 시 DB 직격 충격 (완충층 부재)** | 중앙 Valkey가 다운되거나 Standard HA 장애 조치(`10~30초`)가 벌어지면 로컬 L4a 힙 완충 없이 **캐시 가능 트래픽 100%가 즉시 L6 PostgreSQL로 관통**한다(`cache_fallthrough_ratio -> 100%`). | 단일 캐시 장애점(Single Point of Cache Failure) 구조이므로 Valkey 단절 시 곧바로 Fail-Open 경로가 열린다. | JVM별 Single-Flight(`1,200 ms` 팔로워 상한), Valkey `50 ms` 회로 차단기, PostgreSQL `1,000 ms` `statement_timeout` (`503 Retry-After: 2`)으로 DB 붕괴를 막지만, **장애 조치 수십 초 동안 503 부하 차단율이 상승**한다. |
| **2. 매 캐시 히트마다 네트워크 왕복 + 직렬화 비용** | JVM 메모리 참조(`0.1 ms`) 대신 매 히트마다 VPC 네트워크 왕복 + RESP3 파싱 + JSON 역직렬화(`1~3 ms`)가 발생한다. | L4a 로컬 힙을 의도적으로 비우기 때문에 핫 키 1개에 극단적 트래픽(`> 30,000~50,000 req/s`)이 몰리면 단일 Valkey 샤드·네트워크 대역폭이 병목이 된다. | Settlebook 허용 4종은 페이지당 1~2회 읽히는 저변동 설정·마감 월이므로 `1~3 ms`는 `2,000 ms` Warm 예산 대비 미미하나, 초고빈도 루프 내 반복 호출 시 애플리케이션 측 배치·요청 스코프 공유가 필요하다. |
| **3. Valkey 운영 결합도와 고정 비용 하한 상승** | Valkey가 "있으면 좋은 L4b 가속기"에서 **Tier 1 핵심 핫패스 의존성**으로 격상되므로 단일 노드 Basic 대신 **Memorystore Standard HA(복제·자동 페일오버)**가 사실상 필수다. | `maxmemory-policy`를 잘못 설정(`allkeys-lru`)하면 `sb:v1:gen:*` 세대 카운터가 축출되어 구버전 키로 회귀할 위험이 생긴다. | 반드시 `volatile-lru`(TTL이 있는 데이터 키만 축출하고 영구 세대 키는 보존) 정책과 메모리 사용률(`<= 70%`) 감시가 필요하며, Memorystore HA 월 고정 비용이 발생한다. |
| **4. Tier 0 vs Tier 1 동작 비대칭(Parity Gap)** | Tier 0(`provider=none`)은 로컬 Caffeine(`32 MiB` 상한·V21 2초 유예 창)으로, Tier 1(`provider=valkey`)은 중앙 Valkey 단독(`0 ms` 스테일·로컬 힙 `0B`)으로 동작한다. | 개발·스테이징이 Tier 0만 검증하면 Tier 1 전용 직렬화 오류·Valkey 네트워크 타임아웃·`512 KiB` 우회 동작을 놓칠 수 있다. | `CachingStrategyIntegrationTest`와 `verify_caching_strategy_live.py`가 **두 모드(`none` 및 `--require-valkey`)를 모두 필수 검증**하도록 고정했다. |
| **5. 3대 지표 집약의 진단 해상도 대가** | 알림을 `cache_fallthrough_ratio`, `db_saturation`, `shed_rate` 3개로 줄여 오경보와 인스턴스별 `LOW_VOLUME` 사각지대는 없앴지만, **원인 분해는 1차 경보만으로 보이지 않는다**. | `cache_fallthrough_ratio` 급등 원인이 TTL 만료인지, 용량 축출인지, 잦은 무효화인지, Valkey 연결 실패인지는 후속 드릴다운이 필요하다. | 1차 경보는 3대 지표로 단순하게 울리고, 원인 판별은 `/labs/caching` 네임스페이스별 `EXPIRED/SIZE/EXPLICIT` 카드와 Valkey Fail-Open 로그로 2단계 드릴다운한다. |
