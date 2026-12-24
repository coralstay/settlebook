# HTTP · REST 유용한 실무 패턴 및 SEO/GEO 공식 레퍼런스 허브 (`references/docs/http-rest-useful-patterns/`, 27건 + 상호 참조 4건)

Post/Redirect/Get(`303 See Other`), 조건부 요청 낙관적 동시성 제어(`If-Match`/`ETag`), `PATCH` 표준, 비동기 장기 작업(`202`/`Prefer`), API 폐기 생명주기(`Deprecation`/`Sunset`), 속도 제한(`RateLimit`), Google AIP·Zalando 엔터프라이즈 REST 가이드라인, 그리고 **Google Search Central 공식 Search Engine Optimization(검색 엔진 최적화) 리다이렉트·상태 코드·정본화·크롤 예산 명세**를 모은 디렉터리입니다.

> 모든 문서는 `references/manifest.json` 기준으로 `python3 references/sync_references.py --docs --only-missing`을 통해 `HTTP 200` 수집 및 `SHA-256` 봉인되었습니다.

---

## 1. HTTP 리다이렉션 · Post/Redirect/Get (PRG) · 조건부 요청 (`5건`)

- [mdn-http-redirections.md](mdn-http-redirections.md) — MDN Web Docs: HTTP 리다이렉션 총정리 (`301`/`302`/`303`/`307`/`308`, PRG, 리다이렉트 루프 방지)
- [mdn-http-status-303-prg.md](mdn-http-status-303-prg.md) — MDN Web Docs: `HTTP 303 See Other` (Post/Redirect/Get 중복 제출 방지 정본)
- [mdn-http-status-307.md](mdn-http-status-307.md) — MDN Web Docs: `HTTP 307 Temporary Redirect` (메서드 보존 임시 리다이렉트)
- [mdn-http-status-308.md](mdn-http-status-308.md) — MDN Web Docs: `HTTP 308 Permanent Redirect` (메서드 보존 영구 리다이렉트)
- [mdn-conditional-requests.md](mdn-conditional-requests.md) — MDN Web Docs: HTTP 조건부 요청 (`If-Match` 분실 갱신 방지 낙관적 잠금, `If-None-Match` 검증)

## 2. IETF HTTP / REST API 패턴 RFC 및 초안 (`8건` + 기존 원문 `4건`)

- [rfc6585-additional-status-codes.md](rfc6585-additional-status-codes.md) — `RFC 6585`: `428 Precondition Required`, `429 Too Many Requests`
- [rfc5789-http-patch.md](rfc5789-http-patch.md) — `RFC 5789`: `HTTP PATCH` 부분 수정 메서드
- [rfc6902-json-patch.md](rfc6902-json-patch.md) — `RFC 6902`: JSON Patch (`application/json-patch+json`)
- [rfc7396-json-merge-patch.md](rfc7396-json-merge-patch.md) — `RFC 7396`: JSON Merge Patch (`application/merge-patch+json`)
- [rfc7240-prefer-header.md](rfc7240-prefer-header.md) — `RFC 7240`: `Prefer` 헤더 (`respond-async`, `return=representation`/`minimal`)
- [rfc8594-sunset-header.md](rfc8594-sunset-header.md) — `RFC 8594`: `Sunset` 응답 헤더 (API 종료 예고)
- [rfc9745-deprecation-header.md](rfc9745-deprecation-header.md) — `RFC 9745`: `Deprecation` 응답 헤더 (API 폐기 예고)
- [ietf-ratelimit-headers.md](ietf-ratelimit-headers.md) — IETF HTTPAPI: `RateLimit` · `RateLimit-Policy` 응답 헤더 표준
- *(상호 참조 — 기존 수집 완료)*
  - [rfc9110-http-semantics.md](../http-rest-rfc/rfc9110-http-semantics.md) — `RFC 9110` HTTP 메서드·상태 코드·조건부 요청·콘텐츠 협상
  - [rfc9457-problem-details.md](../http-rest-rfc/rfc9457-problem-details.md) — `RFC 9457` `application/problem+json` 표준 오류 형식
  - [rfc8288-web-linking.md](../http-rest-rfc/rfc8288-web-linking.md) — `RFC 8288` `Link` 헤더 하이퍼미디어 페이지네이션
  - [ietf-idempotency-key-header.md](../http-rest-rfc/ietf-idempotency-key-header.md) — IETF `Idempotency-Key` 멱등성 요청 헤더

## 3. 산업계 엔터프라이즈 REST API 설계 패턴 (Google AIP · Zalando) (`6건`)

- [google-aip-151-long-running-ops.md](google-aip-151-long-running-ops.md) — Google `AIP-151`: 장기 실행 비동기 작업(`202` / Operation 폴링 패턴)
- [google-aip-154-etag-freshness.md](google-aip-154-etag-freshness.md) — Google `AIP-154`: `ETag` 기반 자원 신선도·낙관적 동시성 검증
- [google-aip-155-idempotency.md](google-aip-155-idempotency.md) — Google `AIP-155`: 요청 식별자(`request_id`) 기반 멱등성 설계
- [google-aip-158-pagination.md](google-aip-158-pagination.md) — Google `AIP-158`: 커서·페이지 토큰 기반 페이지네이션 패턴
- [google-aip-193-errors.md](google-aip-193-errors.md) — Google `AIP-193`: HTTP·gRPC 표준 오류 모델
- [zalando-restful-api-guidelines.md](zalando-restful-api-guidelines.md) — Zalando RESTful API and Event Guidelines (전반적 엔터프라이즈 REST·이벤트 규칙)

## 4. 검색 엔진 최적화(SEO) · 생성형 엔진 최적화(GEO) 크롤러·HTTP 동작 공식 명세 (`8건`)

- [google-seo-redirects.md](google-seo-redirects.md) — Google Search Central: 리다이렉트(`301`/`308` 영구 vs `302`/`307` 임시)와 Google 검색 처리
- [google-seo-http-status-codes.md](google-seo-http-status-codes.md) — Google Search Central: HTTP 상태 코드(`2xx`/`3xx`/`404`/`410`/`429`/`503`)별 Googlebot 동작
- [google-seo-canonicalization.md](google-seo-canonicalization.md) — Google Search Central: 중복 URL 정본화(`rel="canonical"` vs 리다이렉트 vs 사이트맵)
- [google-seo-crawl-budget.md](google-seo-crawl-budget.md) — Google Search Central: 크롤 예산 관리(`304 Not Modified`, 캐싱, 리다이렉트 체인 축소)
- [google-seo-robots-meta-tag.md](google-seo-robots-meta-tag.md) — Google Search Central: `robots` 메타 태그 · `X-Robots-Tag` HTTP 헤더 명세
- [rfc9309-robots-exclusion-protocol.md](rfc9309-robots-exclusion-protocol.md) — `RFC 9309`: Robots Exclusion Protocol (`robots.txt` 공식 IETF 표준)
- [sitemaps-protocol-0-9.md](sitemaps-protocol-0-9.md) — Sitemaps.org: `sitemap.xml` 프로토콜 `0.9` 공식 명세
- [llmstxt-specification.md](llmstxt-specification.md) — `llmstxt.org`: `/llms.txt` 생성형 엔진 최적화(GEO) 표준 제안

---

## 관련 레퍼런스 디렉터리

- 브라우저~PostgreSQL 6계층 캐싱 전략 전용 원문 허브: [../caching-strategy/README.md](../caching-strategy/README.md)
