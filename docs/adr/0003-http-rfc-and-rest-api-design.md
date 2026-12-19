---
title: ADR-0003 HTTP/1.1·HTTP/2·HTTP/3 표준 RFC 및 REST API 설계 명세
description: 'RFC 9110~9114·RFC 9000·RFC 9457·RFC 7838·RFC 8288·RFC 7519·RFC 6750 및 Roy Fielding(2000) 박사논문 기반 Settlebook HTTP API 설계 결정 기록'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-14'
updated_date: '2026-12-19'
---

# ADR-0003: HTTP/1.1 · HTTP/2 · HTTP/3 표준 RFC 및 REST API 설계 명세

- **상태**: 확정 (`Accepted`)
- **일자**: `2026-12-14`
- **수집된 표준 원문 스냅샷 (`references/docs/http-rest-rfc/`)**:
  - `RFC 9110` HTTP 시맨틱([스냅샷](../../references/docs/http-rest-rfc/rfc9110-http-semantics.md))
  - `RFC 9111` HTTP 캐싱([스냅샷](../../references/docs/http-rest-rfc/rfc9111-http-caching.md))
  - `RFC 9112` HTTP/1.1([스냅샷](../../references/docs/http-rest-rfc/rfc9112-http-1-1.md))
  - `RFC 9113` HTTP/2([스냅샷](../../references/docs/http-rest-rfc/rfc9113-http-2.md))
  - `RFC 9114` HTTP/3([스냅샷](../../references/docs/http-rest-rfc/rfc9114-http-3.md))
  - `RFC 9000` QUIC 전송 프로토콜([스냅샷](../../references/docs/http-rest-rfc/rfc9000-quic-transport.md))
  - `RFC 9457` HTTP API 문제 상세(`application/problem+json`)([스냅샷](../../references/docs/http-rest-rfc/rfc9457-problem-details.md))
  - `RFC 7838` HTTP 대체 서비스(`Alt-Svc`)([스냅샷](../../references/docs/http-rest-rfc/rfc7838-http-alt-svc.md))
  - `RFC 8288` 웹 링크(`Link` 헤더)([스냅샷](../../references/docs/http-rest-rfc/rfc8288-web-linking.md))
  - `RFC 7519` 제이슨 웹 토큰([스냅샷](../../references/docs/http-rest-rfc/rfc7519-jwt.md)) 및 `RFC 6750` OAuth 2.0 베어러 토큰([스냅샷](../../references/docs/http-rest-rfc/rfc6750-oauth2-bearer.md))
  - `IETF HTTPAPI` `Idempotency-Key` 헤더 초안([스냅샷](../../references/docs/http-rest-rfc/ietf-idempotency-key-header.md))
  - Roy T. Fielding (2000), *Architectural Styles and the Design of Network-based Software Architectures* — [Chapter 5: REST](../../references/docs/http-rest-rfc/fielding-2000-rest-ch5.md) · [Chapter 6: Evaluation](../../references/docs/http-rest-rfc/fielding-2000-evaluation-ch6.md)
- **참조 보유 도서 (`references/oss/linked/` 로컬 연계 및 [curated-book-list.md](../../references/books/curated-book-list.md))**:
  - 제임스 고프·대니얼 브라이언트·매튜 어번, 『**모던 API 아키텍처 설계 전략** (*Mastering API Architecture*, O'Reilly)』
  - 레오나르드 리처드슨·마이크 애먼슨·샘 루비, 『**RESTful Web API** (*RESTful Web APIs*, O'Reilly)』
  - 데이비드 고울리·브라이언 토티, 『**HTTP 완벽 가이드** (*HTTP: The Definitive Guide*, O'Reilly)』

---

## 1. 왜 필요한가 (`Why` · 문제와 배경)

정산·회계 API는 (1) 외부 배달 플랫폼의 재시도·중복 웹훅 유입, (2) 운영 콘솔의 대시보드 동시 다중 조회(`/stores`, `/daily-settlements`, `/ledgers`, `/reconciliations`, `/vouchers`), (3) 모바일·불안정 네트워크 환경의 관리 접속, (4) 재무 감사 및 외부 파트너 연동이라는 복합 요구를 동시에 만족해야 합니다.

임의 관례("성공도 실패도 200 OK", "무캐시·비표준 오류 JSON", "HTTP/1.1 단일 홉 가정")로 설계하면 중복 결산, 캐시 오작동(민감 재무 데이터 공유 프록시 저장), 네트워크 `Head-of-Line (선두 차단)` 지연, 그리고 클라이언트 통합 비용 급증이 발생합니다. 따라서 `IETF` 최신 HTTP 표준군(`RFC 9110~9114`, `RFC 9000`, `RFC 9457`)과 Roy Fielding의 `Representational State Transfer (표현 상태 전이)` 제약 조건을 근거로 전송 계층과 자원 계약을 일관되게 설계합니다.

---

## 2. 전송 계층 설계: HTTP/1.1 · HTTP/2 · HTTP/3 비교 및 구간별 적용 (`How`)

### 2.1 프로토콜 세대별 특성 비교

| 항목 | `HTTP/1.1` (`RFC 9112`) | `HTTP/2` (`RFC 9113`) | `HTTP/3` (`RFC 9114` + `RFC 9000 QUIC`) |
| :--- | :--- | :--- | :--- |
| **전송 프로토콜** | `TCP` (텍스트 기반 메시지) | `TCP` (이진 프레임) | `UDP` 위 `QUIC` (`TLS 1.3` 내장) |
| **다중화 및 선두 차단** | 연결당 순차 처리(응용 계층 `Head-of-Line` 차단, 도메인당 6개 병렬 TCP) | 단일 TCP 연결 내 다중 스트림 병렬화(응용 계층 차단 해소, 단 **TCP 패킷 손실 시 전송 계층 차단 잔존**) | 스트림별 독립 손실 복구로 **응용·전송 계층 `Head-of-Line` 차단 완전 해소** |
| **헤더 압축** | 비압축 평문 반복(매 요청 `Authorization`/`Cookie` 수백 바이트 중복) | `HPACK` (정적·동적 테이블, 연결 순서 의존) | `QPACK` (비순차 전달 안전 헤더 압축) |
| **연결 수립 지연** | `TCP`(1-RTT) + `TLS 1.3`(1-RTT) = `2-RTT` | `TCP`(1-RTT) + `TLS 1.3 ALPN h2`(1-RTT) = `2-RTT` | `QUIC + TLS 1.3` 결합 **`1-RTT`** (재접속 **`0-RTT`**) |
| **네트워크 전환** | IP 변경 시 TCP 재연결 필요 | IP 변경 시 TCP 재연결 필요 | `Connection ID` 기반 무중단 연결 마이그레이션(Wi-Fi↔5G) |
| **협상 메커니즘** | 기본 평문/TLS | `TLS ALPN(h2)` 또는 내부 `h2c` | `RFC 7838 Alt-Svc: h3=":443"` 광고 + `HTTPS` DNS 레코드 |
| **주요 보안 고려** | `Content-Length`/`Transfer-Encoding` 혼용 요청 밀수(`Request Smuggling`) 차단 필수 | `Rapid Reset`(`CVE-2023-44487`) 스트림 남용 방어 필요 | UDP 증폭 방어(초기 패킷 1200B 패딩·주소 검증), `0-RTT`는 **안전한 메서드(`GET`)에만 허용**(재전송 공격 방지) |

### 2.2 Settlebook 3구간 네트워크 홉별 전송 프로토콜 아키텍처

```mermaid
flowchart LR
    Client["브라우저 / 배달 플랫폼 웹훅"] -->|"구간 1 (공인 엣지)\nHTTP/1.1 · HTTP/2 · HTTP/3(TLS+Alt-Svc)"| LB["Google Cloud External Application Load Balancer\n+ Cloud Armor WAF"]
    LB -->|"구간 2 (VPC 내부)\nHTTP/2 (server.http2.enabled=true)\n및 HTTP/1.1 Keep-Alive"| Pod["GKE Autopilot\nsettlebook-api (Tomcat 11) / settlebook-web"]
    Pod -->|"구간 3 (내부 백엔드)\nHTTP/1.1 Keep-Alive (@HttpExchange)\n+ PostgreSQL 18 TLS Wire"| Back["external-simulator / Cloud SQL 18 / Pub/Sub gRPC(HTTP/2)"]
```

1. **구간 1 (클라이언트 ↔ Google Cloud External Application Load Balancer)**:
   - 영구 고정 공인 IPv4(`8.232.76.212`, `settlebook-ingress-ip`)와 도메인 **`https://settlebook.8-232-76-212.sslip.io`**, `Google` 관리형 `TLS 1.3` 인증서(`settlebook-managed-cert`), 현대 암호화 스위트 정책(`settlebook-tls-policy`, `TLS_1_2` 최소·`MODERN`), 그리고 `FrontendConfig` 기반 **`HTTP→HTTPS 301 영구 리다이렉트`** 를 적용했습니다.
   - `Google Cloud` 전역 부하 분산기(`TargetHttpsProxy`)가 엣지에서 **`HTTP/2` (`ALPN h2`)** 와 **`HTTP/3` (`QUIC`, `RFC 7838 Alt-Svc`)** 를 종단합니다.
   - **결정 근거**: 애플리케이션 서버(Tomcat)가 직접 UDP `QUIC` 소켓을 열지 않고 `Google Cloud` 엣지에 위임함으로써 `Rapid Reset` 및 UDP 증폭 공격을 `Cloud Armor` 계층에서 흡수합니다. 또한 대시보드 초기 로딩 시 6개 병렬 API 호출(`/stores`, `/daily-settlements`, `/ledgers`, `/reconciliations`, `/vouchers`, `/rules`)이 단일 `HTTP/2`·`HTTP/3` 연결로 다중화됩니다.
   - **`HTTP/3 0-RTT` 안전 경계 (`RFC 9114 §10.9`)**: `0-RTT` 조기 데이터는 재전송 공격에 취약하므로 비멱등 상태 변경 `POST`(`/api/v1/auth/login`, `/api/v1/rules`, `/webhooks/**`)에는 사용하지 않으며, 멱등·안전한 조회(`GET`)와 애플리케이션 멱등 키(`eventId`, `idempotencyKey`)로 이중 보호합니다.
2. **구간 2 (부하 분산기 ↔ GKE 파드)**:
   - `settlebook-api` `application.yaml`에 **`server.http2.enabled: true`** 및 **`server.compression.enabled: true`**(`application/json`, `application/problem+json`, `1KB` 이상)를 활성화했습니다.
   - VPC 내부 저지연 구간에서는 `HTTP/2` 및 지속 `HTTP/1.1 Keep-Alive` 커넥션 풀링으로 핸드셰이크 오버헤드를 최소화합니다.
3. **구간 3 (`settlebook-api` ↔ 내부 연동)**:
   - `Google Cloud Pub/Sub` 클라이언트는 `gRPC` over **`HTTP/2`** 스트리밍으로 영속 다중화합니다.
   - 외부 회계 ERP 호출(`AccountingErpClient` `@HttpExchange`)은 `HTTP/1.1` 커넥션 풀 + `3s/5s` 타임아웃 + `Resilience4j` 회로 차단기로 격리합니다.

---

## 3. REST 아키텍처 제약(Roy Fielding 2000) 및 RFC 시맨틱 매핑

Roy Fielding(2000) 박사논문 5장·6장의 6대 제약 조건과 `RFC 9110`/`9111`/`8288`/`9457`을 Settlebook API에 아래와 같이 적용했습니다.

| REST 제약 / RFC 규격 | 핵심 원칙 | Settlebook API 구체 구현 |
| :--- | :--- | :--- |
| **무상태성 (`Stateless`, Fielding §5.1.3)** | 서버가 세션 상태를 메모리에 보관하지 않고 매 요청에 인증·컨텍스트를 완결 | `SessionCreationPolicy.STATELESS`, `RFC 7519` `RS256` `JWT` + `RFC 6750` `Authorization: Bearer` 헤더로 매 요청 `tenant_id`·`role` 복원 |
| **자원 지향 URI (`Uniform Interface`, Fielding §5.1.5)** | 명사 복수형 계층 URI, 버전 접두사(`/api/v1/`), 동사 RPC 최소화 | `/api/v1/rules`, `/api/v1/reports/stores`, `/api/v1/reports/daily-settlements`, `/api/v1/reports/ledgers`, `/api/v1/vouchers`, `/api/v1/reconciliations` |
| **안전성·멱등성 (`RFC 9110 §9.2.1 · §9.2.2`)** | `GET`은 안전·멱등이나 `POST`는 프로토콜 계층에서 항상 **비안전 · 비멱등**이며, 중복 억제는 애플리케이션 계층에서 별도 보장 | 모든 `POST`는 `HTTP/3 0-RTT`·중개자 자동 재시도 대상에서 제외. 웹훅 `POST /webhooks/{platform}/events`는 `(tenant_id, platform_code, external_event_id, business_date)` 복합 유니크 제약 `ON CONFLICT DO NOTHING`으로, 전표 전송·재처리는 `idempotencyKey`(`IETF Idempotency-Key` 의미론)로 애플리케이션 계층 중복 안전성 강제 |
| **표준 상태 코드 (`RFC 9110 §15`)** | 의미에 맞는 정확한 상태 코드 반환 | 생성 `201 Created` + `Location` + `ETag`, 비동기 수집 `202 Accepted`, 로그아웃 `204 No Content`, 미변경 `304 Not Modified`, 검증 오류 `400`, 인증 실패 `401`, 권한 부족 `403`, 미존재 `404`, 도메인 충돌 `409`, 본문 초과 `413`, 속도 제한 `429`, 회로 차단·외부 장애 `503` |
| **조건부 요청 및 캐시 제어 (`RFC 9111` · `RFC 9110 §13`)** | 불변/버전 자원은 `ETag` 재검증, 민감 인증·원장 응답은 공유 캐시 저장 금지 | `GET /api/v1/rules`에 `Cache-Control: private, no-cache` + 강한 `ETag("rules-{tenantId}-v{n}")` + `If-None-Match` → **`304 Not Modified`** 구현. `POST /api/v1/auth/{login,refresh}`에 `Cache-Control: no-store`·`Pragma: no-cache`, `GET /api/v1/reports/ledgers`에 `Cache-Control: no-store, private` 적용 |
| **하이퍼미디어 링크 (`RFC 8288 Web Linking`)** | 페이지네이션 다음 탐색 경로를 표준 `Link` 헤더로 제공 | `GET /api/v1/reports/ledgers` 키셋 페이지네이션 응답에 `Link: </api/v1/reports/ledgers?limit=...&cursorDate=...&cursorId=...>; rel="next"` 헤더 자동 부착 |
| **표준 오류 계약 (`RFC 9457 Problem Details`)** | 모든 오류를 `application/problem+json` + `type` URI·`title`·`status`·`detail`로 통일 | `GlobalExceptionHandler`가 8개 예외 유형별로 고유 `https://settlebook.dev/problems/{slug}` `type` URI를 부여하고 내부 스택·클래스명을 차단 |

---

## 4. API 설계 도서 핵심 원칙 적용 매핑 (`모던 API 아키텍처 설계 전략` · `RESTful Web API`)

| 도서 및 장(Chapter) | 핵심 설계 원칙 | Settlebook 실제 반영 내역 |
| :--- | :--- | :--- |
| **모던 API 아키텍처 설계 전략 0장·1장** | `C4` 다이어그램 + `ADR` 기반 의사결정, 리처드슨 성숙도 모델(Level 2→3), 컬렉션 페이징·필터링·표준 오류, `OpenAPI` 명세, `HTTP/2` 성능 이점 | `docs/adr/0001~0003` 문서화, 리처드슨 Level 2 자원·동사 + `Link`/`Location` 부분 Level 3 하이브리드, `springdoc-openapi 3` 16개 경로 자동 생성, `server.http2.enabled=true` |
| **모던 API 아키텍처 설계 전략 2장** | 테스트 피라미드 + **`Testcontainers` 통합 검증** + 종단 간 자동화 | 순수 함수형 엔진 단위 테스트 + `Testcontainers` (`PostgreSQL 18` + `Pub/Sub Emulator`) 통합 테스트 42건 + 실운영 공인 HTTPS 종단 간 검증 |
| **모던 API 아키텍처 설계 전략 3장·4장** | API 게이트웨이(인그레스 경로 라우팅·남용 방어·관측) vs 서비스 메시 도입 여부 체크리스트 | `GCE Ingress + Cloud Armor WAF`로 단일 진입점·경로 라우팅·속도 제한 통합. 서비스 수가 3개(`api`·`web`·`simulator`)이므로 4장 체크리스트에 따라 사이드카 메시 오버헤드를 의도적으로 배제하고 `Resilience4j` + `Workload Identity`로 경량 구현 |
| **모던 API 아키텍처 설계 전략 5장·6장** | 배포와 릴리스 분리, 관측 가능성 3대 축, 응답 캐싱·헤더 전파, **`OWASP` + `STRIDE` 6단계 위협 모델링** | `Cloud Build` + `Cloud Deploy` 파이프라인, `Managed Prometheus` + `ECS` JSON 로그(`traceId`/`tenantId` MDC), [owasp-audit-report.md](../security/owasp-audit-report.md) STRIDE 위협 모델링 |
| **모던 API 아키텍처 설계 전략 7장·8장·9장·10장** | **키와 사용자 인증 분리**, **적합성 함수(Fitness Functions)**, **제로 트러스트(Zero Trust)**, 비동기 통신 & `HTTP/3` | 사용자 `OAuth 2.0 RS256 JWT` vs 시스템 간 `HMAC-SHA256`·`Workload Identity Federation` 이중 체인 분리, **`ArchUnit` 12개 적합성 함수** 빌드 강제, `PostgreSQL` 비슈퍼유저 `RLS` + `Cloud SQL TLS` 제로 트러스트, `Outbox + Pub/Sub` 비동기 및 `HTTP/3` 엣지 지원 |
| **RESTful Web API 3장·4장·6장·11장** | 리소스·표현·HTTP 프로토콜 의미 체계, **`Link` 헤더(`RFC 8288`)**, 컬렉션 패턴, 조건부 GET(`ETag`/`304`), **업데이트 손실(Lost Update) 방지** | `GET /api/v1/rules` 강한 `ETag` + `If-None-Match` → `304 Not Modified`, `GET /api/v1/reports/ledgers` `Link: rel="next"` 키셋 컬렉션, 정산 규칙 수정 금지(불변 버전 추가) 및 주문 취소 `FOR UPDATE` 행 잠금으로 업데이트 손실 원천 차단 |

---

## 5. Settlebook 전체 REST API 계약 매트릭스 (16개 엔드포인트)

> **`RFC 9110 §9.2.1`(안전 메서드) · `§9.2.2`(멱등 메서드) 분류 원칙 (`SB-01` 정정)**: HTTP `POST` 메서드는 서버 구현이 영속 상태를 변경하지 않더라도(예: `POST /api/v1/rules/preview`) HTTP 프로토콜 규격상 **안전하지도 멱등하지도 않은(Neither Safe nor Idempotent)** 메서드입니다. 따라서 중개자·프록시·`HTTP/3 0-RTT`는 어떤 `POST` 요청도 자동 재시도하거나 캐시해서는 안 되며, 아래 표에서는 `RFC 9110` 프로토콜 계층 분류와 애플리케이션 계층 보장(복합 유니크 제약, `idempotencyKey`, 무부작용 계산)을 엄격히 분리해 표기합니다.

| 메서드 | 경로 | 프로토콜 분류 (`RFC 9110 §9.2`) | 애플리케이션 계층 보장 | 인증 (`RFC 6750` / HMAC) | 성공 코드 | 핵심 HTTP 표준 헤더 |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/auth/login` | 비안전 / 비멱등 | 신규 세션·토큰 발급 | 공개(이메일·비밀번호) | `200 OK` | `Cache-Control: no-store`, `Pragma: no-cache`, `Set-Cookie (HttpOnly; SameSite=Strict)` |
| `POST` | `/api/v1/auth/refresh` | 비안전 / 비멱등 | 리프레시 토큰 회전(재사용 시 가족 폐기) | `HttpOnly` 리프레시 쿠키 | `200 OK` | `Cache-Control: no-store`, 회전된 `Set-Cookie` |
| `POST` | `/api/v1/auth/logout` | 비안전 / 비멱등 | 앱 계층 반복 호출 시 동일 `204` 수렴(쿠키 만료) | `HttpOnly` 리프레시 쿠키 | `204 No Content` | `Set-Cookie (Max-Age=0)` |
| `GET` | `/api/v1/rules` | **안전 / 멱등** | 읽기 전용 조회 | `Bearer JWT` (전 역할) | `200 OK` / `304 Not Modified` | `Cache-Control: no-cache, private`, `ETag`, `If-None-Match` |
| `GET` | `/api/v1/rules/effective` | **안전 / 멱등** | 읽기 전용 조회 | `Bearer JWT` (전 역할) | `200 OK` | `X-Content-Type-Options: nosniff` |
| `POST` | `/api/v1/rules` | 비안전 / 비멱등 | 불변 정산 규칙 신규 버전 추가 | `Bearer JWT` (`ADMIN`) | **`201 Created`** | `Location: /api/v1/rules?version={v}`, `ETag` |
| `POST` | `/api/v1/rules/preview` | 비안전 / 비멱등 | 앱 계층 영속 상태 미변경 시뮬레이션(JSON 본문 전달용 `POST`, 프로토콜 캐시·자동 재시도 비대상) | `Bearer JWT` (전 역할) | `200 OK` | 계산 시뮬레이션 전용(영속화 없음) |
| `POST` | `/webhooks/{platform}/events` | 비안전 / 비멱등 | 앱 계층 복합 유니크 제약(`ON CONFLICT DO NOTHING`)으로 중복 억제 | `HMAC-SHA256` + 5분 창 | **`202 Accepted`** | `256 KiB` 초과 `413`, `CSP: default-src 'none'` |
| `GET` | `/api/v1/reports/stores` | **안전 / 멱등** | 읽기 전용 조회 | `Bearer JWT` (전 역할) | `200 OK` | `PostgreSQL` 행 수준 보안 자동 격리 |
| `GET` | `/api/v1/reports/daily-settlements` | **안전 / 멱등** | 읽기 전용 조회 | `Bearer JWT` (전 역할) | `200 OK` | 최대 500행 상한 + `gzip` 압축 대상 |
| `GET` | `/api/v1/reports/ledgers` | **안전 / 멱등** | 읽기 전용 조회 | `Bearer JWT` (전 역할) | `200 OK` | `Cache-Control: no-store, private`, **`Link: <...>; rel="next"` (`RFC 8288`)** |
| `POST` | `/api/v1/reconciliations/run` | 비안전 / 비멱등 | 앱 계층 동일 영업일 재실행 허용(감사 스냅샷 신규 기록) | `Bearer JWT` (`ADMIN`) | `200 OK` | 3자 차액 대사 스냅샷 기록 |
| `GET` | `/api/v1/reconciliations` | **안전 / 멱등** | 읽기 전용 조회 | `Bearer JWT` (전 역할) | `200 OK` | 최근 100건 감사 이력 |
| `GET` | `/api/v1/vouchers` | **안전 / 멱등** | 읽기 전용 조회 | `Bearer JWT` (전 역할) | `200 OK` | 상태·영업일 필터 조회 |
| `POST` | `/api/v1/vouchers/{voucherId}/replay` | 비안전 / 비멱등 | 앱 계층 `idempotencyKey` + 선조회로 중복 기표 억제 | `Bearer JWT` (`ADMIN`) | `200 OK` | `idempotencyKey` 기반 중복 기표 방지 |
| `POST` | `/api/v1/vouchers/replay-failed` | 비안전 / 비멱등 | 앱 계층 `idempotencyKey` 기반 `FAILED`/`DEAD_LETTER` 일괄 재처리 | `Bearer JWT` (`ADMIN`) | `200 OK` | `FAILED`/`DEAD_LETTER` 일괄 재처리 |
| `GET` | `/api/v1/vouchers/circuit-breaker` | **안전 / 멱등** | 읽기 전용 조회 | `Bearer JWT` (전 역할) | `200 OK` | `Resilience4j` 실시간 텔레메트리 |

---

## 6. 무엇으로 확인하는가 (`Verify`)

1. **자동화 통합 테스트 (`M2SecurityAndRulesIntegrationTest`, `M4ReconciliationAndQueryOptimizationTest`)**:
   - `POST /api/v1/auth/login` 응답에 `Cache-Control: no-store` 존재 검증
   - `POST /api/v1/rules` 응답의 `201 Created`, `Location`, `ETag` 헤더 및 `GET /api/v1/rules`에 동일 `If-None-Match` 재요청 시 **`304 Not Modified`** 반환 검증
   - `GET /api/v1/reports/ledgers` 다중 페이지 조회 시 **`RFC 8288` `Link: <...>; rel="next"`** 및 `Cache-Control: no-store, private` 헤더 존재 검증
   - 오류 응답의 `RFC 9457` `application/problem+json` 및 고유 `type` URI(`https://settlebook.dev/problems/...`) 검증
2. **실운영 `Google Cloud Platform` HTTPS 검증 (`https://settlebook.8-232-76-212.sslip.io`)**:
   - `HTTP→HTTPS 301` 리다이렉트, `TLSv1.3` 관리형 인증서 체인(`Google Trust Services WR3`, 만료 `2027-01-27`), `HTTP/2 (ALPN h2)` 및 `HTTP/3 (Alt-Svc: h3=":443")`, 양단 `HSTS`(`max-age=31536000; includeSubDomains`), `Secure; HttpOnly; SameSite=Strict` 쿠키, `GET /api/v1/rules` `ETag` + `If-None-Match` → `304 Not Modified`, `OpenAPI 3` 16개 경로, `k6` 실운영 `HTTPS` 실측(`295` 요청, `590/590` 체크 `100%`, 실패율 `0.00%`, `p(95) 57.51 ms`) 통과

---

## 7. 경계 및 대가 (`Limit & Trade-off`)

- **와일드카드 IP 도메인(`sslip.io`) vs 자체 보유 커스텀 도메인**: 데모 배포에서는 도메인 구매 없이 즉시 공개 신뢰 `TLS 1.3` 인증서와 `HTTP/2`·`HTTP/3`를 검증하기 위해 고정 공인 IP 기반 `settlebook.8-232-76-212.sslip.io`를 사용합니다. 정식 상용 출시 시 회사 도메인(`api.settlebook.co.kr`)의 `A` 레코드를 동일 고정 IP(`8.232.76.212`)에 연결하고 `values-prod.yaml`의 `ingress.host`만 교체하면 무중단으로 전환됩니다.
- **완전한 `HATEOAS` vs 실용적 `JSON + RFC 8288`**: Roy Fielding과 『RESTful Web API』의 원론적 하이퍼미디어(`HAL`/`Collection+JSON`)를 모든 응답 본문에 강제하면 TypeScript 프론트엔드와 외부 ERP 연동 복잡도가 과도하게 증가하므로, `OpenAPI 3` 정적 계약과 핵심 탐색 헤더(`Location`, `ETag`, `Link: rel="next"`, `RFC 9457 Problem Details`)를 결합하는 실용적 하이브리드 경계를 선택했습니다.
- **표준 `Idempotency-Key` 요청 헤더 미수용**: 현재 멱등성은 페이로드 내 도메인 키(`eventId`, `ledgerEntryId`)로 강제합니다. 향후 결제성 `POST` 엔드포인트(`/api/v1/rules` 등)에 `IETF Idempotency-Key` HTTP 요청 헤더 캐시 계층을 추가할 수 있습니다.
