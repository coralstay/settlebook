---
title: 'P1. 전 계층 6계층 캐싱 · 금융 no-store · 단일 권위 캐시 · 1초 Fail-Fast'
description: '열린 금융 금액 ArchUnit #44 전면 차단 vs 허용 4종 단일 권위(Caffeine OR Valkey 8 MGET)'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# P1. 전 계층 6계층 캐싱 · 금융 no-store · 단일 권위 캐시 · 1초 Fail-Fast

<!-- [왜] 금융 금액의 구버전 노출은 회계 사고로 직결되고, 반대로 저변동 설정·마감 월 조회까지 모두 DB로 보내면 HikariCP 풀이 포화된다. -->
<!-- [동작] 미마감 금융 API는 전 계층에서 Cache-Control: no-store, private와 ArchUnit #44로 캐시를 금지하고, 저변동 허용 4종만 Tier 0 로컬 Caffeine 또는 Tier 1/2 중앙 Valkey 8 단독 권위(사설 CA TLS·조건부 Lua·1초 읽기 Fail-Fast)로 서빙한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*RuntimeResilienceAndValkeyHardeningIntegrationTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*' 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] Tier 0 배포에서는 월 $10 비용 가드를 지키기 위해 Memorystore for Valkey·Cloud CDN을 프로비저닝하지 않고 로컬 실스택·Testcontainers에서 검증한다. -->

> 관점: **4. 횡단 아키텍처 정책 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: 미마감 금융 API는 전 계층에서 Cache-Control: no-store, private와 ArchUnit #44로 캐시를 금지하고, 저변동 허용 4종만 Tier 0 로컬 Caffeine 또는 Tier 1/2 중앙 Valkey 8 단독 권위(사설 CA TLS·조건부 Lua·1초 읽기 Fail-Fast)로 서빙한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  Req["API 요청"] --> Split{"열린 금융 금액인가?"}
  Split -->|"예 (원장·주문·미마감 대사)"| NoStore["no-store 강제 · ArchUnit #44 캐시 차단 -> L6 PG 직행"]
  Split -->|"아니오 (허용 4종)"| AuthCache["단일 권위 캐시: Tier 0 Caffeine OR Tier 1/2 Valkey MGET"]
  AuthCache -->|"미스"| PgFast["L6 PostgreSQL 18 (1,000ms Fail-Fast -> 503 Retry-After: 2)"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 금융 금액의 구버전 노출은 회계 사고로 직결되고, 반대로 저변동 설정·마감 월 조회까지 모두 DB로 보내면 HikariCP 풀이 포화된다.
- **동작 순서**:
  1. L1~L3(브라우저·Cloud CDN·Next.js): 모든 금융 응답에 no-store, private 및 CDN-Cache-Control: no-store를 기본 강제한다.
  2. L4 단일 권위(A안): Tier 0은 로컬 Caffeine + V21 8B cache_versions 에포크($0), Tier 1/2는 중앙 Valkey 8(단일 RTT MGET·사설 CA TLS·재기동 0->1 오염 차단 조건부 Lua)만 권위 계층으로 둔다.
  3. 허용 4개 네임스페이스(UI 프로필·A/B 오버라이드·정산 규칙 스냅샷·마감 월 요약)만 캐싱하고, 열린 금융 패키지가 캐시를 참조하면 ArchUnit #44가 빌드를 차단한다.
  4. L6 PostgreSQL 18 읽기 트랜잭션은 statement_timeout=1,000ms로 제한해 포화 시 503 Retry-After: 2로 즉시 차단한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드
- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)

### 핵심 코드 파일 (실행·의존 순서)

- [`CacheKeyPolicy.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java`)
- [`TwoTierCacheService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java`)
- [`CentralValkeyGenerationCoordinator.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java`)
- [`ValkeyClientFactory.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java`)
- [`ValkeySharedKeyValueCacheAdapter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java`)
- [`CachingLabController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java`)
- [`CachingLabService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/labs/caching/benchmark`, `/api/v1/labs/caching/telemetry`, `/api/v1/admin/ui-profile`, `/api/v1/rules/effective`, `/api/v1/reports/daily-settlements` |
| **PostgreSQL 18 테이블** | `cache_versions`, `tenant_ui_profiles`, `experiment_rollout_overrides`, `tenant_settlement_rules`, `accounting_periods` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/labs/caching` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `ArchUnit:Rule44_OpenFinancialCacheProhibition`
  - `ArchUnit:Rule45_CachePolicyBoundary`
  - `Z3:cost_tier0_budget_guardrail`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*RuntimeResilienceAndValkeyHardeningIntegrationTest*'
  ./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*'
  ```
- **연계 정본 문서**:
  - [`docs/specs/CACHING_STRATEGY.md`](../../../docs/specs/CACHING_STRATEGY.md)
  - [`docs/adr/0007-end-to-end-caching-strategy.md`](../../../docs/adr/0007-end-to-end-caching-strategy.md)
  - [`docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md`](../../../docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md)
  - [`docs/anatomy/06_end_to_end_caching_and_fail_fast.md`](../../../docs/anatomy/06_end_to_end_caching_and_fail_fast.md)
- **1차 참고 도서 · 기준 원전**:
  - Cloud Native (보리스 숄 외) — 4.4.2 데이터 캐싱 · 6.5.3 캐시 사용하기
  - Fundamentals of Software Architecture — Ch.15 복제 캐시 대 분산 캐시 대 니어 캐시
  - Design Patterns for Cloud Native Applications — 4.7.3 캐싱 패턴

## 6. 적용 경계 및 한계

- Tier 0 배포에서는 월 $10 비용 가드를 지키기 위해 Memorystore for Valkey·Cloud CDN을 프로비저닝하지 않고 로컬 실스택·Testcontainers에서 검증한다.
