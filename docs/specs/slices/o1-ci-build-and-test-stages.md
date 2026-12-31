---
title: 'O1. Continuous Integration (지속적 통합) 2단계: 빌드(Build) · 테스트(Test)'
description: 'Cloud Native 5.4.2~5.4.3 기준 — 멀티스테이지 불변 빌드 + 9계층·보안·비용·정형 검증 무우회 게이트'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# O1. Continuous Integration (지속적 통합) 2단계: 빌드(Build) · 테스트(Test)

<!-- [왜] 결함·취약점·문서 드리프트·비용 초과가 main에 섞이면 이후 배포·출시 파이프라인 전체가 오염되므로 통합 시점에 기계적으로 차단해야 한다. -->
<!-- [동작] Cloud Native 도서 그림 5-6의 CI 2단계(빌드 단계 · 테스트 단계)에 따라 모든 Pull Request와 main 푸시에서 멀티스테이지 경량 아티팩트 빌드, 9계층 동적·변이 검증, 공급망·비용·문서일치·정형 검증(Z3·TLA+)을 무우회(bypass_actors=[])로 강제한다. -->
<!-- [확인] python3 scripts/sync_use_cases.py --check --strict, python3 scripts/verify_formal_invariants_z3.py --check, python3 scripts/verify_tla_protocol.py --check, PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/build_site.py --check --strict --json 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 공용 GitHub Actions 러너 큐 지연 시에도 우회 병합은 금지하며 실패 로그는 즉시 ci-log-archive로 격리 저장한다. -->

> 관점: **3. 운영 · CI/CD 관점 (Cloud Native 기준)** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: Cloud Native 도서 그림 5-6의 CI 2단계(빌드 단계 · 테스트 단계)에 따라 모든 Pull Request와 main 푸시에서 멀티스테이지 경량 아티팩트 빌드, 9계층 동적·변이 검증, 공급망·비용·문서일치·정형 검증(Z3·TLA+)을 무우회(bypass_actors=[])로 강제한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  Src["소스 코드 (단기 브랜치 PR)"] --> Build["CI 1단계 · 빌드 (5.4.2): 멀티스테이지 · AOT · @sha256"]
  Build --> TestStatic["CI 2단계 · 정적/계약/보안/비용: ArchUnit · Trivy · Sonar · $10"]
  Build --> TestDynamic["CI 2단계 · 동적/변이/정형: JUnit · PITest · Playwright · Z3 · TLA+"]
  TestStatic --> Gate{"무우회 규칙셋 (bypass_actors=[])"}
  TestDynamic --> Gate
  Gate -->|"전량 통과"| Main["main 스쿼시 병합 (서명 필수)"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 결함·취약점·문서 드리프트·비용 초과가 main에 섞이면 이후 배포·출시 파이프라인 전체가 오염되므로 통합 시점에 기계적으로 차단해야 한다.
- **동작 순서**:
  1. [CI 1단계 · 빌드 (Cloud Native 5.4.2 · 6.7.7)] Gradle Java 25 컴파일·unpacked AOT 컨테이너·Next.js standalone 비루트 멀티스테이지 빌드 및 불변 커밋 SHA/@sha256 패키징을 수행한다.
  2. [CI 2단계 · 테스트 · 정적/계약/보안/비용 (Cloud Native 5.4.3)] source-header, docsync, sync_use_cases, build_site --strict, Checkstyle/ESLint, ArchUnit 54규칙, OpenAPI 3.1 계약, sql-guard S05/S06, Terraform 16테스트·tflint·$10 비용 가드, Helm, Gitleaks, Checkov, Trivy, SonarQube를 통과해야 한다.
  3. [CI 2단계 · 테스트 · 동적/변이/정형 (Cloud Native 5.2 · 5.4.3)] JUnit 5 + Testcontainers(PG 18·Valkey·Pub/Sub), jqwik 속성·상태머신·집합론 1원 증명, PITest 변이 사멸률, JaCoCo, Vitest + fast-check, Playwright E2E, Z3 SMT 검증, TLA+ 모델 검사를 실행한다.
  4. 주간 검증 리포트(weekly-report.yml), 기술 스택 링크 검증(weekly-tech-stack-link-check.yml), 수동 Copilot 감사(weekly-copilot-review.yml)로 지속 정합성을 유지한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)
- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환

### 핵심 코드 파일 (실행·의존 순서)

- [`ci.yml`](../../../.github/workflows/ci.yml) (`.github/workflows/ci.yml`)
- [`codeql.yml`](../../../.github/workflows/codeql.yml) (`.github/workflows/codeql.yml`)
- [`security.yml`](../../../.github/workflows/security.yml) (`.github/workflows/security.yml`)
- [`sonar.yml`](../../../.github/workflows/sonar.yml) (`.github/workflows/sonar.yml`)
- [`cost.yml`](../../../.github/workflows/cost.yml) (`.github/workflows/cost.yml`)
- [`check_cost_guardrails.py`](../../../infra/terraform/check_cost_guardrails.py) (`infra/terraform/check_cost_guardrails.py`)
- [`sync_use_cases.py`](../../../scripts/sync_use_cases.py) (`scripts/sync_use_cases.py`)
- [`verify_formal_invariants_z3.py`](../../../scripts/verify_formal_invariants_z3.py) (`scripts/verify_formal_invariants_z3.py`)
- [`verify_tla_protocol.py`](../../../scripts/verify_tla_protocol.py) (`scripts/verify_tla_protocol.py`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | 없음 (운영·인프라 전용 슬라이스) |
| **PostgreSQL 18 테이블** | 없음 |
| **GitHub Actions 워크플로** | `ci.yml`, `codeql.yml`, `security.yml`, `sonar.yml`, `cost.yml`, `weekly-report.yml`, `weekly-tech-stack-link-check.yml`, `weekly-copilot-review.yml` |
| **Next.js 화면 라우트** | 없음 |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `Z3:all_formal_invariants_unsat`
  - `TLA+:PubSubOutboxVoucherProtocol_0_violations`
  - `sync_use_cases:100PercentReverseCoverage`
- **즉시 검증 명령**:
  ```bash
  python3 scripts/sync_use_cases.py --check --strict
  python3 scripts/verify_formal_invariants_z3.py --check
  python3 scripts/verify_tla_protocol.py --check
  PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/build_site.py --check --strict --json
  ```
- **연계 정본 문서**:
  - [`docs/runbooks/cicd-and-code-review.md`](../../../docs/runbooks/cicd-and-code-review.md)
  - [`docs/runbooks/applied-tools-and-cli-inventory.md`](../../../docs/runbooks/applied-tools-and-cli-inventory.md)
  - [`docs/adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md`](../../../docs/adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md)
- **1차 참고 도서 · 기준 원전**:
  - Cloud Native (보리스 숄 외) — 5.2 테스팅 · 5.4.2 빌드 단계(CI) · 5.4.3 테스트 단계(CI) · 6.7.7 컨테이너화된 빌드
  - Fundamentals of Software Architecture (Mark Richards · Neal Ford) — Ch.6 아키텍처 피트니스 함수와 거버넌스

## 6. 적용 경계 및 한계

- 공용 GitHub Actions 러너 큐 지연 시에도 우회 병합은 금지하며 실패 로그는 즉시 ci-log-archive로 격리 저장한다.
