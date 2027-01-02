---
title: 'P2. 동시성 전역 락 · 과부하 역압 · 제로 트러스트 보안 정책'
description: '단방향 자문 락 계층, HikariCP 503 역압, 실시간 JWT 회수, Nonce CSP · Fail-Closed 프록시'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# P2. 동시성 전역 락 · 과부하 역압 · 제로 트러스트 보안 정책

<!-- [왜] 다중 스레드 동시 쓰기 스큐, 커넥션 풀 자기 교착, 퍼센트 인코딩 경로 우회, 탈취 토큰 재사용은 개별 기능 단위가 아닌 횡단 방어선으로만 막을 수 있다. -->
<!-- [동작] 누진 로열티·부분 환불·세션 회전·오프보딩 동시 경합에서의 교착을 6단계 전역 자문 락 계층으로 제거하고, 과부하 시 503 Retry-After: 2 역압과 제로 트러스트(실시간 JWT 회수·PathContainer 정규화·Fail-Closed 프록시)를 전 계층에 강제한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ConcurrencyStressIntegrationTest*', python3 scripts/verification/verify_formal_invariants_z3.py --check, npm --prefix frontend run verify 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] ApiRateLimitFilter는 단일 인스턴스 인메모리 버킷이므로 Tier 1 다중 인스턴스 확장 시 Valkey 분산 속도 제한 또는 Cloud Armor 정책으로 승격한다. -->

> 관점: **4. 횡단 아키텍처 정책 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: 누진 로열티·부분 환불·세션 회전·오프보딩 동시 경합에서의 교착을 6단계 전역 자문 락 계층으로 제거하고, 과부하 시 503 Retry-After: 2 역압과 제로 트러스트(실시간 JWT 회수·PathContainer 정규화·Fail-Closed 프록시)를 전 계층에 강제한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  Edge["Next.js proxy.ts (Nonce CSP · 경로 탈출 · /sim 자격 제거)"] --> Rate["ApiRateLimitFilter + PathContainer 정규화"]
  Rate --> Auth["AccessTokenPrincipalVerifier (0ms sid/pwd_ver 회수)"]
  Auth --> Lock["전역 자문 락 단방향 순서 + @Version"]
  Lock --> Shed["DatabaseSaturationDetector -> 503 Retry-After: 2"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 다중 스레드 동시 쓰기 스큐, 커넥션 풀 자기 교착, 퍼센트 인코딩 경로 우회, 탈취 토큰 재사용은 개별 기능 단위가 아닌 횡단 방어선으로만 막을 수 있다.
- **동작 순서**:
  1. 전역 자문 락 단방향 순서(tenant -> accounting_period -> store -> order -> outbox)와 @Version 낙관적 잠금으로 40P01 교착과 쓰기 스큐를 차단한다.
  2. HikariCP 풀 포화·잠금 타임아웃을 DatabaseSaturationDetector가 감지해 500 대신 503 Retry-After: 2로 즉시 역압을 반환하고, ApiRateLimitFilter와 RemoteIpValve로 경로 인코딩 우회를 봉쇄한다.
  3. AccessTokenPrincipalVerifier가 세대 카운터로 로그아웃·비밀번호 변경·오프보딩 토큰을 실시간 무효화하며, Next.js runtime-proxy.ts가 Nonce CSP와 /sim/* 자격 증명 제거·경로 탈출 차단을 Fail-Closed로 강제한다.
  4. /labs/concurrency 실험실에서 4축(정합성·처리량·p95 지연·단순성) 잠금 전략을 실시간 비교 검증한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환
- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)** (`ROLE_WEBHOOK`) — HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드

### 핵심 코드 파일 (실행·의존 순서)

- [`DatabaseSaturationDetector.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java`)
- [`AccessTokenPrincipalVerifier.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java`)
- [`SecurityRequestPathNormalizer.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java`)
- [`ExperimentController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java`)
- [`proxy.ts`](../../../frontend/src/proxy.ts) (`frontend/src/proxy.ts`)
- [`runtime-proxy.ts`](../../../frontend/src/lib/runtime-proxy.ts) (`frontend/src/lib/runtime-proxy.ts`)
- [`frontend-architecture.test.ts`](../../../frontend/src/test/frontend-architecture.test.ts) (`frontend/src/test/frontend-architecture.test.ts`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/labs/concurrency-lab/run`, `/api/v1/labs/concurrency-lab/runs`, `/api/v1/labs/report`, `/api/v1/labs/run` |
| **PostgreSQL 18 테이블** | `refresh_tokens`, `security_audit_logs`, `tenant_webhook_secrets`, `stores`, `accounting_periods` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/login`, `/labs`, `/labs/concurrency` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `Z3:rbac_all_protected_endpoints_authenticated`
  - `Z3:rbac_finance_viewer_write_blocked`
  - `Z3:rbac_super_admin_exclusive_onboard`
  - `CodeQL:4LanguageOwaspSecurityExtended`
  - `FrontendArch:19BulletproofAndFailClosedRules`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*ConcurrencyStressIntegrationTest*'
  python3 scripts/verification/verify_formal_invariants_z3.py --check
  npm --prefix frontend run verify
  ```
- **연계 정본 문서**:
  - [`docs/security/owasp-audit-report.md`](../../../docs/security/owasp-audit-report.md)
  - [`docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md`](../../../docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md)
  - [`docs/reference/SYSTEM_STRATEGIES_ROADMAP.md`](../../../docs/reference/SYSTEM_STRATEGIES_ROADMAP.md)
  - [`docs/anatomy/08_adversarial_falsification_experiments.md`](../../../docs/anatomy/08_adversarial_falsification_experiments.md)
- **1차 참고 도서 · 기준 원전**:
  - JAVA CONCURRENCY IN PRACTICE · 모던 자바 동시성 프로그래밍 — 동시성 불변식·가상 스레드 핀닝 회피
  - Building Secure and Reliable Systems — 제로 트러스트·심층 방어·과부하 제어
  - Cloud Native (보리스 숄 외) — 6.2.8 레이트 리미팅과 스로틀링 · 6.3 보안 강화

## 6. 적용 경계 및 한계

- ApiRateLimitFilter는 단일 인스턴스 인메모리 버킷이므로 Tier 1 다중 인스턴스 확장 시 Valkey 분산 속도 제한 또는 Cloud Armor 정책으로 승격한다.
