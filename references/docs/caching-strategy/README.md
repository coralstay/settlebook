# Settlebook 캐싱 전략 공식 레퍼런스 허브 (`references/docs/caching-strategy/`, 45건 + 상호 참조 5건)

브라우저 HTTP 캐시부터 Google Cloud Run·Next.js 16·React 19·Spring Boot 4.2·Spring Framework 7·Spring Security 7·Caffeine·Hibernate ORM 7·jOOQ·PostgreSQL JDBC·PostgreSQL 18까지 **Settlebook 전 기술 스택의 캐싱 전략 수립 및 검증만을 위한 공식 1차 원문**을 모은 디렉터리입니다.

> 모든 문서는 `references/manifest.json` 기준으로 `python3 references/sync_references.py --docs --only-missing`을 통해 `HTTP 200` 수집 및 `SHA-256` 봉인되었습니다.

---

## L1. 브라우저 · HTTP 캐싱 표준 · 보안 (`7건` + 기존 원문 `4건`)

- [rfc5861-http-stale-controls.md](rfc5861-http-stale-controls.md) — `RFC 5861`: `stale-while-revalidate`, `stale-if-error`
- [rfc8246-http-immutable.md](rfc8246-http-immutable.md) — `RFC 8246`: `Cache-Control: immutable` (해시 정적 애셋)
- [rfc9211-http-cache-status.md](rfc9211-http-cache-status.md) — `RFC 9211`: `Cache-Status` 캐시 계층 관측 헤더
- [rfc9213-targeted-cache-control.md](rfc9213-targeted-cache-control.md) — `RFC 9213`: `CDN-Cache-Control` 계층별 분리 제어
- [mdn-http-caching.md](mdn-http-caching.md) — MDN Web Docs: HTTP 캐싱 종합 가이드 (`private`/`shared`, 휴리스틱 캐시, `Vary`, `ETag`, `no-store` vs `no-cache`)
- [webdev-bfcache.md](webdev-bfcache.md) — web.dev: 브라우저 뒤로/앞으로 캐시(`bfcache`)와 `Cache-Control: no-store` 상호작용
- [owasp-wstg-browser-cache.md](owasp-wstg-browser-cache.md) — OWASP `WSTG-ATHN-06`: 브라우저 캐시 취약점 점검 기준
- *(상호 참조 — 기존 수집 완료)*
  - [rfc9110-http-semantics.md](../http-rest-rfc/rfc9110-http-semantics.md) — `RFC 9110` §15.1 휴리스틱 캐시 가능 상태 코드 목록, §15.4.8(`307`) vs §15.4.9(`308`)
  - [rfc9111-http-caching.md](../http-rest-rfc/rfc9111-http-caching.md) — `RFC 9111` §3 캐시 저장 조건, §4.2.2 휴리스틱 신선도, §5.2.2.5 `no-store`
  - [rfc7538-http-status-308.md](../http-rest-rfc/rfc7538-http-status-308.md) — `RFC 7538` §3 `308` 기본 캐시 가능성 및 배포 고려사항
  - [owasp-http-headers-cheat-sheet.md](../security-standards/owasp-http-headers-cheat-sheet.md) — OWASP HTTP 보안·캐시 헤더 치트시트

## L2~L3. 프론트엔드 (Next.js 16 · React 19) (`5건` + 기존 원문 `1건`)

- [nextjs-caching-layers.md](nextjs-caching-layers.md) — Next.js App Router 4계층 캐시 (Request Memoization, Data Cache, Full Route Cache, Router Cache)
- [nextjs-cache-components.md](nextjs-cache-components.md) — Next.js 16 캐싱 및 동적 렌더링 시작 가이드
- [nextjs-headers.md](nextjs-headers.md) — Next.js `next.config.js` `headers()` 캐시·보안 헤더 규칙
- [nextjs-proxy.md](nextjs-proxy.md) — Next.js 16 `proxy.ts` 런타임 헤더·비캐시 리다이렉트·Nonce CSP
- [react-cache.md](react-cache.md) — React 19 `cache` API (서버 단일 요청 메모이제이션)
- *(상호 참조)* [nextjs-redirects.md](../frontend/nextjs-redirects.md) — Next.js `redirects()` (`307` vs `308`)

## L2 / 인프라. Google Cloud Run · Cloud CDN · Key-Only Purge · Memorystore · Cloud SQL (`7건`)

- [gcp-cloud-cdn-caching.md](gcp-cloud-cdn-caching.md) — Google Cloud CDN 캐싱 모드·`private`/`no-store`·`Vary`·캐시 키 규칙
- [gcp-cloud-cdn-invalidation.md](gcp-cloud-cdn-invalidation.md) — Google Cloud CDN `Cache-Tag` 키 기반 무효화(Key-Only Purge)
- [fastly-surrogate-keys.md](fastly-surrogate-keys.md) — Fastly `Surrogate-Key` 태그 키 무효화 및 Origin Pull
- [cloudflare-purge-by-tags.md](cloudflare-purge-by-tags.md) — Cloudflare `Cache-Tag` 태그 키 무효화
- [gcp-cloud-run-tips.md](gcp-cloud-run-tips.md) — Google Cloud Run 무상태 컨테이너·스케일-투-제로와 인메모리 캐시 제약
- [gcp-memorystore-valkey-overview.md](gcp-memorystore-valkey-overview.md) — Google Cloud Memorystore for Valkey (스케일아웃 시 VPC 분산 캐시 후보)
- [gcp-cloud-sql-replicas.md](gcp-cloud-sql-replicas.md) — Google Cloud SQL for PostgreSQL 읽기 복제본과 복제 지연

## L4. 백엔드 애플리케이션 · 2계층 분산 캐시 (Spring · Caffeine · Valkey · Redis · Micrometer) (`11건`)

- [valkey-client-side-caching.md](valkey-client-side-caching.md) — Valkey `CLIENT TRACKING` 서버 지원 클라이언트 측 캐싱(Key-Only 무효화 + Pull)
- [redis-client-side-caching.md](redis-client-side-caching.md) — Redis `CLIENT TRACKING` (`NOLOOP` · Key-Only 무효화 프로토콜)

- [spring-framework-cache-abstraction.md](spring-framework-cache-abstraction.md) — Spring Framework 7 캐시 추상화 개요
- [spring-cache-annotations.md](spring-cache-annotations.md) — Spring Framework 7 선언적 캐시(`@Cacheable`, `@CacheEvict`, `sync=true`, 트랜잭션 연계)
- [spring-webmvc-http-caching.md](spring-webmvc-http-caching.md) — Spring WebMVC HTTP 캐싱(`CacheControl`, `ETag`, `304 Not Modified`)
- [spring-boot-caching.md](spring-boot-caching.md) — Spring Boot 4.2 캐시 자동 설정(Caffeine·Redis·메트릭)
- [spring-security-cache-headers.md](spring-security-cache-headers.md) — Spring Security 7 보안 응답 헤더 및 기본 캐시 제어
- [caffeine-readme.md](caffeine-readme.md) — Caffeine W-TinyLFU 고성능 JVM 인메모리 캐시 개요
- [caffeine-eviction.md](caffeine-eviction.md) — Caffeine 크기·시간(`TTL`/`TTI`)·참조 기반 축출 정책
- [caffeine-statistics.md](caffeine-statistics.md) — Caffeine 적중률·누락률·축출 건수 통계 수집
- [micrometer-cache-metrics.md](micrometer-cache-metrics.md) — Micrometer 캐시 계측 지표(`cache.gets`, `cache.puts`, `cache.evictions`)

## L5. 영속성 · ORM · 드라이버 (Hibernate ORM 7 · jOOQ · PostgreSQL JDBC) (`4건`)

- [hibernate-persistence-context.md](hibernate-persistence-context.md) — Hibernate ORM 1차 캐시(`PersistenceContext`)와 플러시 수명 주기
- [hibernate-second-level-cache.md](hibernate-second-level-cache.md) — Hibernate ORM 2차 캐시·쿼리 캐시 동시성 전략 및 다중 테넌트 주의점
- [jooq-fetching.md](jooq-fetching.md) — jOOQ 직접 SQL 페칭(읽기 전용 집계에서 ORM 1차 캐시 오버헤드 우회)
- [pgjdbc-server-prepare.md](pgjdbc-server-prepare.md) — PostgreSQL JDBC(`pgjdbc`) 서버 측 Prepared Statement 캐시(`prepareThreshold`)

## L6. 데이터베이스 (PostgreSQL 18) (`4건`)

- [postgresql-resource-config.md](postgresql-resource-config.md) — PostgreSQL 18 `shared_buffers`, `effective_cache_size`, `work_mem` 메모리·버퍼 캐시
- [postgresql-materialized-views.md](postgresql-materialized-views.md) — PostgreSQL 18 구체화 뷰(`REFRESH MATERIALIZED VIEW CONCURRENTLY`) 대 트랜잭션 요약 테이블
- [postgresql-pg-buffercache.md](postgresql-pg-buffercache.md) — PostgreSQL 18 `pg_buffercache` 공유 버퍼 캐시 점검 확장
- [postgresql-monitoring-stats.md](postgresql-monitoring-stats.md) — PostgreSQL 18 누적 통계 시스템(`pg_stat_database`·`pg_statio_user_tables` 버퍼 적중률)

## L7. 실제 글로벌 금융·결제 API 표준 및 원장 아키텍처 근거 (`7건`)

- [rfc6749-oauth2-no-store.md](rfc6749-oauth2-no-store.md) — `RFC 6749` §5.1 OAuth 2.0 토큰·민감 응답 `Cache-Control: no-store` 및 `Pragma: no-cache` 필수 의무
- [fapi-2-0-security-profile.md](fapi-2-0-security-profile.md) — OpenID Financial-grade API (`FAPI 2.0`) Final 금융 API 보안 프로파일
- [openbanking-uk-rw-profile.md](openbanking-uk-rw-profile.md) — UK Open Banking Read/Write Data API Profile `v3.1.10` (금융 API 표준·멱등성)
- [stripe-blog-ledger.md](stripe-blog-ledger.md) — Stripe Engineering *Ledger*: Append-Only 불변 금융 원장 및 정합성 시스템
- [square-books-ledger.md](square-books-ledger.md) — Square Engineering *Books*: 불변 복식부기 원장 및 트랜잭션 내부 잔액 요약 모델
- [stripe-idempotent-requests.md](stripe-idempotent-requests.md) — Stripe API 공식 멱등성 및 쓰기 일관성 명세
- [adyen-api-idempotency.md](adyen-api-idempotency.md) — Adyen API 공식 결제 멱등성 및 중복 차단 명세

---

## 관련 레퍼런스 디렉터리

- HTTP·REST 실무 패턴(PRG·조건부 요청·멱등성·비동기·페이지네이션·SEO 크롤러 동작): [../http-rest-useful-patterns/README.md](../http-rest-useful-patterns/README.md)
