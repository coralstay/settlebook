---
title: 'O2. Continuous Delivery (지속적 전달) 2단계: 배포(Deploy) · 출시(Release) + 출시 후 운영'
description: 'Cloud Native 5.4.4~5.4.6 · 6.7.1(배포 ≠ 출시) · 6.7.6(불변 인프라) · 6.8.8(실서비스 지속 테스트)'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# O2. Continuous Delivery (지속적 전달) 2단계: 배포(Deploy) · 출시(Release) + 출시 후 운영

<!-- [왜] 코드 빌드와 실트래픽 노출을 한 단계로 묶으면 장애가 즉시 전체 사용자에게 번지고, 수동 콘솔 변경은 인프라 드리프트와 고아 과금을 유발한다. -->
<!-- [동작] Cloud Native 도서의 '배포와 출시는 별도의 행위(6.7.1)' 원칙을 그대로 구현해, 1단계 배포(트래픽 0% 스테이징·합성 프로브), 2단계 출시(1→5→25→50% 카나리·50:50 A/B·블루-그린 일괄 전환·10~20초 롤백), 출시 후 운영(4대 메트릭·드리프트·서명 태그 롤백·3대 장애 훈련)으로 분리한다. -->
<!-- [확인] python3 scripts/infra/test_terraform_tag_rollback.py, python3 scripts/ops/check_deploy_status.py, python3 -m unittest scripts/verification/test_run_outage_resilience_drills.py 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 월 $10 비용 가드레일(Tier 0) 유지를 위해 Cloud Run min_instances=0과 단일 존 Cloud SQL db-f1-micro를 사용하며 상용 전환 시 Tier 1/2 프리셋과 check_prod_cutover_readiness.py 6항목 통과가 필요하다. -->

> 관점: **3. 운영 · CI/CD 관점 (Cloud Native 기준)** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: Cloud Native 도서의 '배포와 출시는 별도의 행위(6.7.1)' 원칙을 그대로 구현해, 1단계 배포(트래픽 0% 스테이징·합성 프로브), 2단계 출시(1→5→25→50% 카나리·50:50 A/B·블루-그린 일괄 전환·10~20초 롤백), 출시 후 운영(4대 메트릭·드리프트·서명 태그 롤백·3대 장애 훈련)으로 분리한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  Img["검증 아티팩트 (@sha256 · SLSA v1.0)"] --> Dep["CD 1단계 · 배포 (5.4.4): 트래픽 0% 스테이징 + 15 프로브"]
  Dep -->|"사람 승인 (production)"| Rel["CD 2단계 · 출시 (5.4.5): 1->5->25->50% 카나리 / cutover-green"]
  Rel -->|"이상 탐지"| Rb["10~20초 즉시 롤백 (prev-stable=100%)"]
  Rel -->|"100% 승격"| Post["출시 후 운영 (5.4.6): 4대 메트릭 · 드리프트 · 합성 테스트 · 3대 장애 훈련"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: 코드 빌드와 실트래픽 노출을 한 단계로 묶으면 장애가 즉시 전체 사용자에게 번지고, 수동 콘솔 변경은 인프라 드리프트와 고아 과금을 유발한다.
- **동작 순서**:
  1. [CD 1단계 · 배포 (Cloud Native 5.4.4 · 6.7.1)] deploy-cloudrun.yml이 ci.yml 재검증 후 @sha256 다이제스트·SLSA v1.0 출처 증명을 부여해 dev 0% 프리뷰 또는 prod green 0% 스테이징 + 15건 읽기 전용 합성 프로브를 수행한다.
  2. [CD 2단계 · 출시 (Cloud Native 5.4.5 · 6.7.5)] rollout-control.yml이 사람 승인(production 환경) 후 빌드 없이 10~20초 내 카나리 승격(1→5→25→50% A/B 창→100%)·블루-그린 일괄 전환(cutover-green)·비상 롤백(prev-stable=100%)을 실행한다.
  3. [출시 후 · 불변 인프라 · 관측 · 지속 테스트 (Cloud Native 5.4.6 · 5.5 · 6.7.6 · 6.8.8)] canary-watchdog.yml(30분), ab-guardrail-watchdog.yml, drift-check.yml(일간 Terraform 계획·고아 자원 0건), terraform-ref-rollback.yml(서명 태그 infra-prod-* 격리 worktree 계획), synthetic-traffic.yml(6시간 합성 업무·3자 대사), weekly-ops-report.yml이 상시 감시한다.
  4. Valkey·PostgreSQL 18·settlebook-api 강제 종료 3대 장애 훈련(run_outage_resilience_drills.py)으로 0건 유실·0원 대사를 실측 검증한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)
- **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** (`ROLE_PUBSUB_PUSH`) — Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)
- **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** (`EXTERNAL_ERP_SIMULATOR`) — Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기
- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환

### 핵심 코드 파일 (실행·의존 순서)

- [`deploy-cloudrun.yml`](../../../.github/workflows/deploy-cloudrun.yml) (`.github/workflows/deploy-cloudrun.yml`)
- [`rollout-control.yml`](../../../.github/workflows/rollout-control.yml) (`.github/workflows/rollout-control.yml`)
- [`canary-watchdog.yml`](../../../.github/workflows/canary-watchdog.yml) (`.github/workflows/canary-watchdog.yml`)
- [`drift-check.yml`](../../../.github/workflows/drift-check.yml) (`.github/workflows/drift-check.yml`)
- [`terraform-ref-rollback.yml`](../../../.github/workflows/terraform-ref-rollback.yml) (`.github/workflows/terraform-ref-rollback.yml`)
- [`synthetic-traffic.yml`](../../../.github/workflows/synthetic-traffic.yml) (`.github/workflows/synthetic-traffic.yml`)
- [`rollout.json`](../../../deploy/rollout.json) (`deploy/rollout.json`)
- [`terraform_tag_rollback.py`](../../../scripts/infra/terraform_tag_rollback.py) (`scripts/infra/terraform_tag_rollback.py`)
- [`run_outage_resilience_drills.py`](../../../scripts/verification/run_outage_resilience_drills.py) (`scripts/verification/run_outage_resilience_drills.py`)
- [`build_weekly_digest_report.py`](../../../scripts/reports/build_weekly_digest_report.py) (`scripts/reports/build_weekly_digest_report.py`)
- [`send_weekly_report_email.py`](../../../scripts/reports/send_weekly_report_email.py) (`scripts/reports/send_weekly_report_email.py`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | 없음 (운영·인프라 전용 슬라이스) |
| **PostgreSQL 18 테이블** | 없음 |
| **GitHub Actions 워크플로** | `deploy-cloudrun.yml`, `rollout-control.yml`, `canary-watchdog.yml`, `cd-image-release.yml`, `drift-check.yml`, `terraform-ref-rollback.yml`, `synthetic-traffic.yml`, `ab-guardrail-watchdog.yml`, `weekly-ops-report.yml`, `weekly-adversarial-llm-chaos.yml`, `weekly-email-digest.yml` |
| **Next.js 화면 라우트** | 없음 |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `check_terraform_plan_safety:3LayerDestructiveGuard`
  - `outage_drills:ValkeyDbWas_ZeroLoss_ZeroKrw`
- **즉시 검증 명령**:
  ```bash
  python3 scripts/infra/test_terraform_tag_rollback.py
  python3 scripts/ops/check_deploy_status.py
  python3 -m unittest scripts/verification/test_run_outage_resilience_drills.py
  ```
- **연계 정본 문서**:
  - [`docs/specs/DEPLOYMENT_STRATEGY.md`](../../../docs/specs/DEPLOYMENT_STRATEGY.md)
  - [`docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md`](../../../docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md)
  - [`docs/runbooks/incident-response.md`](../../../docs/runbooks/incident-response.md)
  - [`docs/reference/SRE_OPERATIONS_STANDARD.md`](../../../docs/reference/SRE_OPERATIONS_STANDARD.md)
- **1차 참고 도서 · 기준 원전**:
  - Cloud Native (보리스 숄 외) — 5.4.4 배포 단계(CD) · 5.4.5 출시 단계(CD) · 5.4.6 출시 후 · 5.5 모니터링 · 6.7 운용(6.7.1 배포≠출시 · 6.7.6 불변 인프라) · 6.8.8 실서비스 지속 테스트
  - 데브옵스 엔지니어를 위한 실전 관찰 가능성 엔지니어링 — 가설 기반 디버깅·핵심 분석 루프·구조화 원격 측정

## 6. 적용 경계 및 한계

- 월 $10 비용 가드레일(Tier 0) 유지를 위해 Cloud Run min_instances=0과 단일 존 Cloud SQL db-f1-micro를 사용하며 상용 전환 시 Tier 1/2 프리셋과 check_prod_cutover_readiness.py 6항목 통과가 필요하다.
