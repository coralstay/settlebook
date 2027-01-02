---
title: 'R3. 통계 · 매출 집계 · UX 텔레메트리 · A/B 실험 검정 쿼리'
description: 'PostgreSQL DB 측 GROUP BY·percentile_disc·오염 세션 배제 및 이표본 비율 Z-검정·SRM'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# R3. 통계 · 매출 집계 · UX 텔레메트리 · A/B 실험 검정 쿼리

<!-- [왜] 수만 건의 텔레메트리나 원장 행을 JVM 힙으로 끌어와 집계하면 메모리 고갈과 교차 변형 오염·심슨의 역설이 발생한다. -->
<!-- [동작] 정산 시계열·점포 집계(jOOQ)와 퍼스트파티 0원 UX/유입 귀속·OpenFeature A/B 실험 통계를 원시 행 힙 적재 없이 PostgreSQL 18에서 집계하고 순수 Java 통계 엔진으로 p-value·신뢰구간·표본 비율 불일치(SRM)를 산출한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*UxAnalyticsIntegrationTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*AbExperimentStatisticsTest*' 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 단기 스냅샷 및 1~90일 창 기준 집계이며 주간 500만 행 초과 시 ux_telemetry_events 월별 파티셔닝과 읽기 풀 분리가 필요하다. -->

> 관점: **2. 런타임 · 데이터베이스 · 통계 쿼리 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: 정산 시계열·점포 집계(jOOQ)와 퍼스트파티 0원 UX/유입 귀속·OpenFeature A/B 실험 통계를 원시 행 힙 적재 없이 PostgreSQL 18에서 집계하고 순수 Java 통계 엔진으로 p-value·신뢰구간·표본 비율 불일치(SRM)를 산출한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  Client["Next.js 16 퍼스트파티 태깅"] --> Ingest["UxAnalyticsController (Zero-PII)"]
  Ingest --> Pg["PostgreSQL 18 (ux_telemetry_events)"]
  Pg -->|"세미조인 오염 배제 + GROUP BY + percentile_disc"| Jooq["UxAnalyticsRepository (jOOQ)"]
  Jooq --> Stats["AbExperimentStatistics (Z-Test · SRM · CSV)"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 수만 건의 텔레메트리나 원장 행을 JVM 힙으로 끌어와 집계하면 메모리 고갈과 교차 변형 오염·심슨의 역설이 발생한다.
- **동작 순서**:
  1. UxAnalyticsRepository가 단일 패스 커버링 인덱스 세미조인으로 단일 변형·노출 확인(EXPERIMENT_EXPOSURE) 세션만 필터링해 교차 변형 오염을 제거한다.
  2. PostgreSQL 18 SQL에서 GROUP BY, COUNT(*) FILTER (WHERE ...), percentile_disc(0.95)로 변형별 전환·Web Vitals p95·상위 15개 UI 태그·상위 20개 경로만 집계해 반환한다.
  3. AbExperimentStatistics가 이표본 비율 Z-검정(양측 p-value, 95% 신뢰구간)과 카이제곱 표본 비율 불일치(SRM)를 계산하고 수식 주입 중화 CSV로 내보낸다.
  4. SettlementReportRepository와 AcquisitionRepository가 04:00 KST 영업일 기준 시계열 매출·플랫폼별 비중·UTM 유입 귀속 퍼널을 산출한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드
- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환
- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)

### 핵심 코드 파일 (실행·의존 순서)

- [`UxAnalyticsController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java`)
- [`PublicAcquisitionController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java`)
- [`UxAnalyticsService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java`)
- [`AbExperimentStatistics.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java`)
- [`UxAnalyticsRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java`)
- [`AcquisitionRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/public/analytics/acquisition`, `/api/v1/analytics/events`, `/api/v1/analytics/experiments`, `/api/v1/analytics/experiments/{experimentKey}`, `/api/v1/analytics/experiments/{experimentKey}/archive`, `/api/v1/analytics/experiments/{experimentKey}/restore`, `/api/v1/analytics/experiments/{experimentKey}/control`, `/api/v1/analytics/reports/ab-summary`, `/api/v1/analytics/reports/ab-summary.csv`, `/api/v1/analytics/reports/acquisition-summary`, `/api/v1/analytics/reports/tenant-bundle`, `/api/v1/analytics/tenants`, `/api/v1/reports/daily-settlements`, `/api/v1/reports/ledgers` |
| **PostgreSQL 18 테이블** | `ux_telemetry_events`, `tenant_ab_experiments`, `experiment_rollout_overrides`, `acquisition_touches`, `visitor_identity_links`, `daily_store_settlements`, `ledger_entries`, `ledger_lines` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/`, `/tenants/[tenantCode]`, `/labs/ux-analytics` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `ArchUnit:NoRawSqlInAnalyticsOrReports`
  - `jqwik:IncrementalProjectionAndDeltaParity`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*UxAnalyticsIntegrationTest*'
  ./backend/gradlew -p backend :settlebook-api:test --tests '*AbExperimentStatisticsTest*'
  ```
- **연계 정본 문서**:
  - [`docs/adr/0005-modular-monolith-and-experimentation-boundaries.md`](../../../docs/adr/0005-modular-monolith-and-experimentation-boundaries.md)
  - [`docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md`](../../../docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md)
- **1차 참고 도서 · 기준 원전**:
  - 데이터 분석을 위한 SQL 레시피 — 4장(시계열·당월 누계 매출), 5~6장(유입원별 CVR·이탈률), 7장(17강 하루 집계 범위 04:00 KST · 18강 이상값)
  - A/B 테스트 (Ron Kohavi · Diane Tang · Ya Xu) — 50:50 검정력·표본 비율 불일치(SRM)·이표본 Z-검정·가드레일 지표

## 6. 적용 경계 및 한계

- 단기 스냅샷 및 1~90일 창 기준 집계이며 주간 500만 행 초과 시 ux_telemetry_events 월별 파티셔닝과 읽기 풀 분리가 필요하다.
