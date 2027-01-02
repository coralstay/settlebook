---
title: 'R1. 기본 Spring Boot 요청 · 4단 보안 필터 체인 · 트랜잭션 수명주기'
description: 'HTTP 진입 → @Order(0)~(3) SecurityFilterChain → TenantTransactionExecutor → GlobalExceptionHandler'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# R1. 기본 Spring Boot 요청 · 4단 보안 필터 체인 · 트랜잭션 수명주기

<!-- [왜] 웹훅(HMAC), Pub/Sub 푸시(OIDC), OpenAPI 문서, 콘솔 API(RS256 JWT)가 단일 필터 체인에 섞이면 인증 우회나 보안 헤더 누락이 발생하므로 진입 수명주기를 1장으로 고정해야 한다. -->
<!-- [동작] 외부 HTTP 요청이 Spring Security 4개 필터 체인, 경로 정규화·속도 제한·실시간 JWT 검증 필터, 행 수준 보안 트랜잭션 실행기, 표준 Problem Details(RFC 9457) 예외 처리기를 통과하는 전 과정을 정리한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*M2SecurityAndRulesIntegrationTest*', python3 scripts/verification/verify_formal_invariants_z3.py --check 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] Spring MVC 서블릿 스택 + Java 25 가상 스레드 기준이며 WebFlux 반응형 파이프라인은 사용하지 않는다. -->

> 관점: **2. 런타임 · 데이터베이스 · 통계 쿼리 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: 외부 HTTP 요청이 Spring Security 4개 필터 체인, 경로 정규화·속도 제한·실시간 JWT 검증 필터, 행 수준 보안 트랜잭션 실행기, 표준 Problem Details(RFC 9457) 예외 처리기를 통과하는 전 과정을 정리한다.

## 1. 흐름 도식

```mermaid
flowchart TD
  Req["HTTP 요청"] --> C0{"Order(0) /internal/pubsub/**"}
  C0 -->|"아니오"| C1{"Order(1) /webhooks/**"}
  C1 -->|"아니오"| C2{"Order(2) /v3/api-docs/**"}
  C2 -->|"아니오"| C3["Order(3) /api/v1/** (RateLimit -> RS256 JWT -> JwtTenantContextFilter)"]
  C3 --> Pre["@PreAuthorize 역할 검사"]
  Pre --> Tx["TenantTransactionExecutor (set_config RLS + TX)"]
  Tx --> Resp["응답 + no-store/HSTS/COOP/CORP + RFC 9457 예외 매핑"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 웹훅(HMAC), Pub/Sub 푸시(OIDC), OpenAPI 문서, 콘솔 API(RS256 JWT)가 단일 필터 체인에 섞이면 인증 우회나 보안 헤더 누락이 발생하므로 진입 수명주기를 1장으로 고정해야 한다.
- **동작 순서**:
  1. Order(0) /internal/pubsub/** (PubSubPushAuthenticationFilter), Order(1) /webhooks/** (ApiRateLimitFilter + WebhookSignatureVerificationFilter), Order(2) /v3/api-docs/**, Order(3) /api/v1/** (RS256 JWT + JwtTenantContextFilter)가 경로별 무상태 인증을 강제한다.
  2. JwtTenantContextFilter와 AccessTokenPrincipalVerifier가 sid·pwd_ver·테넌트 활성 상태를 0ms 수준으로 재검증해 탈취·로그아웃 토큰을 즉시 차단한다.
  3. 컨트롤러가 @PreAuthorize 역할 검사를 통과한 뒤 응용 서비스로 위임하고, TenantTransactionExecutor가 트랜잭션마다 set_config('app.current_tenant_id', ?, true)를 주입한다.
  4. GlobalExceptionHandler가 도메인 예외·DB 포화(503 Retry-After: 2)·속도 제한(429)을 RFC 9457 Problem Details와 no-store 기본 보안 헤더로 변환한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환
- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드
- **배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)** (`ROLE_WEBHOOK`) — HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한
- **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** (`ROLE_PUBSUB_PUSH`) — Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)

### 핵심 코드 파일 (실행·의존 순서)

- [`SecurityConfig.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java`)
- [`GlobalExceptionHandler.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java`)
- [`ApiRateLimitFilter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java`)
- [`JwtTenantContextFilter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java`)
- [`WebhookSignatureVerificationFilter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java`)
- [`PubSubPushAuthenticationFilter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java`)
- [`AuthService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java`)
- [`AuthController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java`)
- [`TenantTransactionExecutor.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/auth/login`, `/api/v1/auth/refresh`, `/api/v1/auth/logout`, `/api/v1/auth/logout-all`, `/api/v1/auth/me`, `/api/v1/auth/change-password`, `/api/v1/auth/mfa/totp/setup`, `/api/v1/auth/mfa/totp/verify`, `/api/v1/auth/mfa/totp/disable`, `/api/v1/auth/sessions`, `/api/v1/auth/sessions/{familyId}`, `/api/v1/capabilities`, `/api/v1/capabilities/preview-probe`, `/.well-known/jwks.json`, `/.well-known/security.txt` |
| **PostgreSQL 18 테이블** | `users`, `refresh_tokens`, `tenants`, `security_audit_logs` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/login` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `Z3:rbac_all_protected_endpoints_authenticated`
  - `Z3:rbac_chain_isolation_webhook_and_pubsub`
  - `ArchUnit:DddFourLayerDependencyRules`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*M2SecurityAndRulesIntegrationTest*'
  python3 scripts/verification/verify_formal_invariants_z3.py --check
  ```
- **연계 정본 문서**:
  - [`docs/adr/0003-http-rfc-and-rest-api-design.md`](../../../docs/adr/0003-http-rfc-and-rest-api-design.md)
  - [`docs/adr/0008-ddd-and-bulletproof-react-structure.md`](../../../docs/adr/0008-ddd-and-bulletproof-react-structure.md)
  - [`docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md`](../../../docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md)
- **1차 참고 도서 · 기준 원전**:
  - 토비의 스프링 1·2 — 서블릿 필터·의존성 주입·선언적 트랜잭션 추상화 경계
  - Java Persistence with Spring Data and Hibernate — 영속성 컨텍스트와 트랜잭션 경계

## 6. 적용 경계 및 한계

- Spring MVC 서블릿 스택 + Java 25 가상 스레드 기준이며 WebFlux 반응형 파이프라인은 사용하지 않는다.
