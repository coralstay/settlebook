---
title: Settlebook 액터·관점·수직 슬라이스 온보딩 허브
description: '7대 액터, 5대 독자 진입 경로, 4대 관점 12개 수직 슬라이스와 코드 역방향 100% 커버리지 정본 색인 (catalog.json 자동 생성)'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 액터 · 관점 · 수직 슬라이스 온보딩 허브 (`docs/specs/slices/`)

<!-- [왜] 코드베이스 전체를 순차 탐독하지 않고 액터·관점·수직 슬라이스 단위로 5분 이내에 핵심 코드·테이블·API·워크플로·검증 명령에 진입하며, 코드 변경과 문서 불일치를 역방향 커버리지 게이트로 차단한다. -->
<!-- [동작] 단일 정본 docs/specs/use-cases/catalog.json에서 7대 액터, 5대 독자 경로, 4대 관점 12개 수직 슬라이스 색인과 개별 슬라이스 문서를 결정론적으로 생성한다. -->
<!-- [확인] python3 scripts/docs/sync_use_cases.py --check --strict --json 및 source-header lint --strict . 실행으로 100% 역방향 커버리지와 문서 일치를 검증한다. -->
<!-- [한계] 이 디렉터리의 마크다운은 자동 생성 산출물이므로 직접 편집하지 말고 docs/specs/use-cases/catalog.json을 수정한 뒤 python3 scripts/docs/sync_use_cases.py --write를 실행한다. -->

> 단일 정본 카탈로그: [`docs/specs/use-cases/catalog.json`](../use-cases/catalog.json) · 상위 명세 허브: [`docs/specs/README.md`](../README.md) · 전체 색인: [`docs/README.md`](../../README.md)

## 1. 역방향 코드 커버리지 실측 요약

| 검증 대상 코드 자산 | 실측 총량 | 카탈로그 매핑률 | 검증 명령 |
| :--- | ---: | :---: | :--- |
| `OpenAPI 3.1` 공개 API 경로 | `76`개 | `100%` | `python3 scripts/docs/sync_use_cases.py --check --strict` |
| `Flyway V1~V24` 논리 테이블 | `27`개 | `100%` | `python3 scripts/docs/sync_use_cases.py --check --strict` |
| `GitHub Actions` 워크플로 | `19`개 | `100%` | `python3 scripts/docs/sync_use_cases.py --check --strict` |
| `Next.js 16` App Router 화면 | `14`개 | `100%` | `python3 scripts/docs/sync_use_cases.py --check --strict` |

## 2. 독자 역할별 5분 진입 경로 (*Docs for Developers* 독자 루프 기준)

| 독자 역할 | 목표 | 권장 수직 슬라이스 순서 |
| :--- | :--- | :--- |
| **신규 백엔드 개발자 (5분 코드 진입)** | Spring 요청 체인부터 순수 복식부기 코어, PostgreSQL 18 행 수준 보안, 3자 대사까지 핵심 코드 경로를 파악한다. | [`R1`](r1-spring-request-security-and-tx-lifecycle.md) → [`B1`](b1-webhook-ingestion-and-ledger.md) → [`R2`](r2-postgresql18-tables-partitions-and-rls.md) → [`B2`](b2-orders-and-partial-refund.md) → [`B4`](b4-reconciliation-and-period-close.md) → [`P2`](p2-concurrency-overload-and-zero-trust-security.md) |
| **프론트엔드 개발자 (계약·화면·실험)** | OpenAPI 3.1 계약, 역할별 화면 접근, 공개 포털·UX/A·B 통계 및 6계층 캐싱 경계를 파악한다. | [`R1`](r1-spring-request-security-and-tx-lifecycle.md) → [`B5`](b5-tenant-rules-compliance-and-offboarding.md) → [`R3`](r3-statistics-analytics-and-ab-queries.md) → [`P1`](p1-end-to-end-caching-and-fail-fast.md) |
| **운영 · SRE · 배포 담당자** | Cloud Native CI 2단계(빌드·테스트), CD 2단계(배포·출시), 출시 후 4대 메트릭·드리프트·3대 장애 복구 절차를 파악한다. | [`O1`](o1-ci-build-and-test-stages.md) → [`O2`](o2-cd-deploy-release-and-post-release-ops.md) → [`B3`](b3-outbox-and-erp-voucher-dispatch.md) → [`P1`](p1-end-to-end-caching-and-fail-fast.md) → [`P2`](p2-concurrency-overload-and-zero-trust-security.md) |
| **보안 · 회계 감사 리뷰어** | 역할 기반 접근 제어(Z3 증명), 행 수준 보안, 1원 오차 불허 3자 대사, 개인정보 보호 감사 및 공급망 게이트를 점검한다. | [`P2`](p2-concurrency-overload-and-zero-trust-security.md) → [`B4`](b4-reconciliation-and-period-close.md) → [`B5`](b5-tenant-rules-compliance-and-offboarding.md) → [`R2`](r2-postgresql18-tables-partitions-and-rls.md) → [`O1`](o1-ci-build-and-test-stages.md) |
| **AI 코딩 에이전트 컨텍스트 라우터** | 전체 문서 60여 개를 읽지 않고 수정 대상 파일·테이블·API가 속한 1~2개 수직 슬라이스 정본과 검증 명령으로 직행한다. | [`R1`](r1-spring-request-security-and-tx-lifecycle.md) → [`B1`](b1-webhook-ingestion-and-ledger.md) → [`R2`](r2-postgresql18-tables-partitions-and-rls.md) → [`O1`](o1-ci-build-and-test-stages.md) → [`O2`](o2-cd-deploy-release-and-post-release-ops.md) |

## 3. 7대 액터(Actor) 권한 · 경계 지도

| 액터 | 권한 토큰 | 인증 경계 | 주요 관여 슬라이스 | 역할 요약 |
| :--- | :--- | :--- | :--- | :--- |
| **플랫폼 총괄 관리자 (SUPER_ADMIN)** | `ROLE_SUPER_ADMIN` | RS256 JWT + TOTP MFA + X-Tenant-Id 전환 | [`B5`](b5-tenant-rules-compliance-and-offboarding.md), [`B4`](b4-reconciliation-and-period-close.md), [`R1`](r1-spring-request-security-and-tx-lifecycle.md), [`R3`](r3-statistics-analytics-and-ab-queries.md), [`P2`](p2-concurrency-overload-and-zero-trust-security.md) | 신규 프랜차이즈 고객사 온보딩, 전체 테넌트 전환, 보안·규제 감사, 전표·대사·실험 운영을 총괄한다. |
| **고객사 정산·보안 관리자 (TENANT_ADMIN)** | `ROLE_TENANT_ADMIN` | RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS | [`B1`](b1-webhook-ingestion-and-ledger.md), [`B2`](b2-orders-and-partial-refund.md), [`B3`](b3-outbox-and-erp-voucher-dispatch.md), [`B4`](b4-reconciliation-and-period-close.md), [`B5`](b5-tenant-rules-compliance-and-offboarding.md), [`P1`](p1-end-to-end-caching-and-fail-fast.md) | 소속 프랜차이즈의 점포·사용자·정산 규칙 버전·부분 환불·전표 재전송·3자 대사·회계 마감·보안 감사를 수행한다. |
| **재무 읽기 전용 검토자 (FINANCE_VIEWER)** | `ROLE_FINANCE_VIEWER` | RS256 JWT + 읽기 전용 @PreAuthorize 가드 | [`B1`](b1-webhook-ingestion-and-ledger.md), [`B2`](b2-orders-and-partial-refund.md), [`B4`](b4-reconciliation-and-period-close.md), [`R2`](r2-postgresql18-tables-partitions-and-rls.md), [`R3`](r3-statistics-analytics-and-ab-queries.md) | 정산 대시보드, 복식부기 원장, 주문·환불 이력, 대사 결과, A/B 통계를 조회하고 CSV로 내보낸다(모든 쓰기 차단). |
| **배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)** | `ROLE_WEBHOOK` | HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한 | [`B1`](b1-webhook-ingestion-and-ledger.md), [`R1`](r1-spring-request-security-and-tx-lifecycle.md), [`P2`](p2-concurrency-overload-and-zero-trust-security.md) | 배달의민족·쿠팡이츠·요기요 주문 완료 및 취소 이벤트를 /webhooks/{platform}/events로 전송한다. |
| **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** | `ROLE_PUBSUB_PUSH` | Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰) | [`B1`](b1-webhook-ingestion-and-ledger.md), [`B3`](b3-outbox-and-erp-voucher-dispatch.md), [`R1`](r1-spring-request-security-and-tx-lifecycle.md), [`O2`](o2-cd-deploy-release-and-post-release-ops.md) | 데이터베이스·WAS 장애 중 엣지 버퍼에 적재된 원시 웹훅 바이트를 /internal/pubsub/webhooks/raw로 무손실 드레인한다. |
| **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** | `EXTERNAL_ERP_SIMULATOR` | Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기 | [`B1`](b1-webhook-ingestion-and-ledger.md), [`B3`](b3-outbox-and-erp-voucher-dispatch.md), [`B4`](b4-reconciliation-and-period-close.md), [`O2`](o2-cd-deploy-release-and-post-release-ops.md) | 배달 플랫폼 HMAC 웹훅을 생성하고, 외부 회계 전표 수락·조회(Read-Before-Retry)·503/504·삭제·고아 장애를 시뮬레이션한다. |
| **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** | `PUBLIC_AND_CICD` | 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro) | [`B5`](b5-tenant-rules-compliance-and-offboarding.md), [`R3`](r3-statistics-analytics-and-ab-queries.md), [`O1`](o1-ci-build-and-test-stages.md), [`O2`](o2-cd-deploy-release-and-post-release-ops.md), [`P1`](p1-end-to-end-caching-and-fail-fast.md) | 공개 테넌트 진입 포털·유입 귀속을 사용하고, 19개 GitHub Actions 워크플로로 빌드·테스트·배포·출시·드리프트·주간 통합 리포트를 수행한다. |

## 4. 4대 관점 · 12개 수직 슬라이스 색인

### 1. 비즈니스 유즈케이스 관점

프랜차이즈 배달 정산 도메인에서 액터가 수행하는 핵심 업무 흐름 5개 수직 슬라이스.

| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |
| :--- | :--- | :--- |
| [B1. 배달 웹훅 수집 · 순수 정산 엔진 · 불변 복식부기 원장](b1-webhook-ingestion-and-ledger.md) | HMAC-SHA256 멱등 수집 → Pub/Sub 내구 버퍼 → 정수 원화 차대변 균형 분개 | API `2` · 테이블 `5` · 워크플로 `0` · 화면 `3` |
| [B2. 주문 조회 · 부가가치세 비례 부분 환불 · 취소](b2-orders-and-partial-refund.md) | 누적 비례 안분(Cumulative Proration) 1원 잔차 소거 및 독립 환불 원장 | API `3` · 테이블 `5` · 워크플로 `0` · 화면 `1` |
| [B3. 트랜잭션 아웃박스 · 외부 회계 전표 발행 · 회복 탄력성](b3-outbox-and-erp-voucher-dispatch.md) | FOR UPDATE SKIP LOCKED + 단일 비행 수렴 + Read-Before-Retry + 회로 차단기 | API `5` · 테이블 `3` · 워크플로 `0` · 화면 `2` |
| [B4. 2계층 3자 대사 · 회계 기간 이중 승인 마감 · 수동 조정](b4-reconciliation-and-period-close.md) | REPEATABLE READ 4축 내부 대사 + 외부 정본 키 차집합 대사(MATCHED ⇔ P = L) | API `8` · 테이블 `4` · 워크플로 `0` · 화면 `1` |
| [B5. 다중 테넌트 온보딩 · 규칙 버전 · 규제 감사 · 오프보딩](b5-tenant-rules-compliance-and-offboarding.md) | 고객사 수명주기, 버전 관리 정산 규칙, 개인정보 보호 접속기록 점검, 즉시 파기·캐시 퇴출 | API `23` · 테이블 `7` · 워크플로 `0` · 화면 `3` |

### 2. 런타임 · 데이터베이스 · 통계 쿼리 관점

요청이 서버를 통과해 데이터베이스 스키마와 집계·실험 통계 쿼리로 실행되는 내부 원리 3개 슬라이스.

| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |
| :--- | :--- | :--- |
| [R1. 기본 Spring Boot 요청 · 4단 보안 필터 체인 · 트랜잭션 수명주기](r1-spring-request-security-and-tx-lifecycle.md) | HTTP 진입 → @Order(0)~(3) SecurityFilterChain → TenantTransactionExecutor → GlobalExceptionHandler | API `15` · 테이블 `4` · 워크플로 `0` · 화면 `1` |
| [R2. PostgreSQL 18 27개 테이블 · 월별 파티셔닝 · 행 수준 보안 · JPA/jOOQ 경계](r2-postgresql18-tables-partitions-and-rls.md) | Flyway V1~V24 스키마, FORCE RLS, 불변 트리거, JPA 쓰기 대 jOOQ 키셋 읽기 분리 | API `5` · 테이블 `7` · 워크플로 `0` · 화면 `1` |
| [R3. 통계 · 매출 집계 · UX 텔레메트리 · A/B 실험 검정 쿼리](r3-statistics-analytics-and-ab-queries.md) | PostgreSQL DB 측 GROUP BY·percentile_disc·오염 세션 배제 및 이표본 비율 Z-검정·SRM | API `14` · 테이블 `8` · 워크플로 `0` · 화면 `3` |

### 3. 운영 · CI/CD 관점 (Cloud Native 기준)

Cloud Native 도서 그림 5-6과 6장 모범 사례에 맞춰 코드 검증부터 무중단 출시·장애 복구까지 정리한 2개 슬라이스.

| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |
| :--- | :--- | :--- |
| [O1. Continuous Integration (지속적 통합) 2단계: 빌드(Build) · 테스트(Test)](o1-ci-build-and-test-stages.md) | Cloud Native 5.4.2~5.4.3 기준 — 멀티스테이지 불변 빌드 + 9계층·보안·비용·정형 검증 무우회 게이트 | API `0` · 테이블 `0` · 워크플로 `8` · 화면 `0` |
| [O2. Continuous Delivery (지속적 전달) 2단계: 배포(Deploy) · 출시(Release) + 출시 후 운영](o2-cd-deploy-release-and-post-release-ops.md) | Cloud Native 5.4.4~5.4.6 · 6.7.1(배포 ≠ 출시) · 6.7.6(불변 인프라) · 6.8.8(실서비스 지속 테스트) | API `0` · 테이블 `0` · 워크플로 `11` · 화면 `0` |

### 4. 횡단 아키텍처 정책 관점

캐싱 전략과 동등한 층위(L1~L6)에서 전 유즈케이스를 관통하는 성능·정합성·보안 정책 2개 슬라이스.

| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |
| :--- | :--- | :--- |
| [P1. 전 계층 6계층 캐싱 · 금융 no-store · 단일 권위 캐시 · 1초 Fail-Fast](p1-end-to-end-caching-and-fail-fast.md) | 열린 금융 금액 ArchUnit #44 전면 차단 vs 허용 4종 단일 권위(Caffeine OR Valkey 8 MGET) | API `5` · 테이블 `5` · 워크플로 `0` · 화면 `1` |
| [P2. 동시성 전역 락 · 과부하 역압 · 제로 트러스트 보안 정책](p2-concurrency-overload-and-zero-trust-security.md) | 단방향 자문 락 계층, HikariCP 503 역압, 실시간 JWT 회수, Nonce CSP · Fail-Closed 프록시 | API `4` · 테이블 `5` · 워크플로 `0` · 화면 `3` |
