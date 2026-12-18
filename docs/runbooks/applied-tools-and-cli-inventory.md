---
title: Settlebook 적용 도구 및 명령줄 인터페이스(CLI) 인벤토리
description: 'settlebook 저장소에 실제로 적용된 인프라·보안·비용·품질 검증 도구, 실행 위치(CI·Makefile·Git 훅), 로컬 실행 명령 및 미적용 도구 사유 총정리'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2026-12-19'
---

# 적용 도구 및 명령줄 인터페이스(CLI) 인벤토리 (`settlebook`)

이 문서는 `settlebook` 저장소에 **실제로 연결되어 동작하는 모든 검증·보안·비용·품질 도구**를 한눈에 다시 찾아볼 수 있도록 정리한 기준표입니다. 각 도구가 어떤 `GitHub Actions` 워크플로·`Makefile`·`Git` 훅에서 실행되는지, 로컬에서 어떤 명령으로 재실행하는지, 그리고 왜 일부 도구는 의도적으로 넣지 않았는지 함께 기록합니다.

> 각 기술·도구의 **공식 문서 세부 절**과 **오픈소스 구현 원리·예시(고정 커밋/태그 퍼머링크)** 4단 추적은 [기술 스택 · 공식 문서 · 오픈소스 원리 추적 허브](../tech-stack/README.md)를 참고하세요.

---

## 1. `Infrastructure as Code (코드형 인프라)` · 비용 · 배포 검증 도구

| 도구 | 역할 | 자동 실행 위치 | 로컬 실행 명령 |
| :--- | :--- | :--- | :--- |
| `terraform` (`1.16.0`) | `fmt -check` · `validate` · 오프라인 `test` (`mock_provider` 5종) · 생명주기 `precondition`/`postcondition` · 연속 검증 `check` 블록 3종 · 읽기 전용 드리프트 감지(`plan -detailed-exitcode -lock=false`) | `ci.yml`, `drift-check.yml`(매일 09:30 한국 표준시), `weekly-report.yml` | `make gcp-validate` |
| `tflint` (`0.64.0`) | Terraform 규칙·폐기 문법·미사용 선언 정적 린터([`infra/terraform/.tflint.hcl`](../../infra/terraform/.tflint.hcl)) | `ci.yml` (`terraform-linters/setup-tflint` 40자 SHA 고정) | `tflint --chdir=infra/terraform` |
| `checkov` (`v12`) | `Dockerfile` 및 `GitHub Actions` 워크플로 정적 보안 하드 게이트(`soft_fail: false`) | `security.yml` | `checkov -d . --framework dockerfile,github_actions` |
| `trivy` | Terraform·Docker 설정 취약점(`HIGH,CRITICAL` 차단), 컨테이너 이미지 취약점, `CycloneDX` `Software Bill of Materials (소프트웨어 자재 명세서)` 생성 | `ci.yml`, `security.yml`, `deploy-cloudrun.yml`, `cd-image-release.yml`, `weekly-report.yml` | `make security` |
| `infracost` | Terraform 변경분 월간 클라우드 예상 비용 산출 및 월 정가 `$20 USD` · 실부담 `$10 USD` 상한 검증 | `cost.yml` | `infracost breakdown --config-file=infracost.yml` |
| `check_cost_guardrails.py` | API 키 없이 오프라인으로 `deploy_mode=serverless` · `min_instance_count=0` · `cpu_idle=true` · `max<=2` · `db-f1-micro`/`ZONAL` · `$10` 예산 상한을 강제하는 정적 가드레일 | `ci.yml`, `cost.yml`, `weekly-report.yml` | `make verify-cost` |
| `check_deploy_status.py` | Terraform 상태 밖의 고아 과금 자원 5종(클러스터·고정 IP·로드밸런서·커넥터·매분 스케줄러) 및 라이브 HTTPS·내부 격리 프로브 점검 | `drift-check.yml` | `make deploy-status` |
| `canary_rollout.py` (`canary-rollout-lab`) | Cloud Run 3계층(`simulator`·`api`·`web`) 불변 다이제스트 카나리 분할(`1→5→25→50→100%`)·자동 감시·비상 롤백 | `deploy-cloudrun.yml`, `rollout-control.yml`, `canary-watchdog.yml` | `make rollout-status` |
| `live_pricing.py` | 서울 리전(`asia-northeast3`) 실시간 `Google Cloud Billing Catalog API` 단가 및 주문 단위 원가 시뮬레이션 | `weekly-ops-report.yml` | `make pricing` |
| `helm lint` | 선택 레거시 `Google Kubernetes Engine` Helm 차트 3종 문법 검증 | `ci.yml` | `helm lint deploy/helm/settlebook-api -f deploy/helm/settlebook-api/values-prod.yaml` |
| `sql_migration_guard.py` | 파괴적 SQL 마이그레이션 차단(S05) 및 `Flyway *:future` 롤백 내성 검증(S06) | `ci.yml` (`coralstay/canary-rollout-lab` 커밋 SHA 고정) | `make sql-guard` |

---

## 2. 보안 · 공급망 · 워크플로 · 주석 품질 도구

| 도구 | 역할 | 자동 실행 위치 | 로컬 실행 명령 |
| :--- | :--- | :--- | :--- |
| `gitleaks` | 커밋 이력·작업 트리 비밀 유출 탐지 (`.gitleaks.toml`) | `ci.yml`, `security.yml`, `weekly-report.yml`, `.githooks/pre-push` | `make security` |
| `actionlint` (+ `shellcheck`) | `GitHub Actions` 워크플로 문법·표현식·내장 셸 스크립트(`shellcheck`) 정적 린터 | `ci.yml`, `weekly-report.yml` | `make lint` |
| `source-header` | YAML 머리말 및 `[왜] [동작] [확인] [한계]` 4절 주석·줄 끝 노트 표식 강제 린터 | `ci.yml`, `.githooks/pre-commit` | `source-header lint --strict .` |
| `SonarQube` | 임시 `SonarQube Community` 컨테이너로 Java 25(`JaCoCo` 연동) 및 TypeScript 정적 분석·품질 게이트 검증 | `sonar.yml` | `gh workflow run sonar.yml -R coralstay/settlebook` |
| `npm audit` | 프론트엔드 의존성 `HIGH/CRITICAL` 취약점 검사 | `security.yml`, `weekly-ops-report.yml` | `cd frontend && npm audit --audit-level=high` |
| `check_license_policy.py` | Gradle 런타임 의존성·npm 잠금 파일·컨테이너 `CycloneDX` 소프트웨어 자재 명세서 대상 오픈소스 라이선스 정책 강제 | `ci.yml`, `security.yml`, `deploy-cloudrun.yml`, `cd-image-release.yml` | `python3 scripts/check_license_policy.py --root-license LICENSE --npm-lockfile frontend/package-lock.json` |
| `check_branch_protection.py` | GitHub `main` 브랜치 보호 정책(필수 검사 8종·관리자 강제·커밋 서명) 드리프트 점검 | 수동 점검 | `make branch-protection-check` |
| `actions/attest-build-provenance` | 컨테이너 이미지 다이제스트 대상 `SLSA v1.0` 빌드 출처 증명 | `deploy-cloudrun.yml`, `cd-image-release.yml` | 릴리스 워크플로 자동 실행 |
| `Dependabot` | Gradle · npm · Docker · Terraform · `GitHub Actions` 5개 생태계 주간 업데이트 | `.github/dependabot.yml` | 자동 풀 리퀘스트 생성 |

---

## 3. 애플리케이션 테스트 · 부하 검증 도구

| 영역 | 도구 | 역할 | 로컬 실행 명령 |
| :--- | :--- | :--- | :--- |
| **백엔드 (Java 25)** | `JUnit 5` · `ArchUnit` · `QuickTheories` · `Testcontainers` · `JaCoCo` · `PITest` | 단위·아키텍처 경계 16규칙·속성 기반 2,500건·실제 PostgreSQL 18 통합·동시성·커버리지(`>= 80%`)·변이 테스트(`>= 80%`) | `cd backend && ./gradlew check` |
| **프론트엔드 (Next.js 16)** | `ESLint` · `TypeScript` · `Vitest` · `Playwright` | 린트(경고 0건)·타입 검사·단위/커버리지·프로덕션 빌드·브라우저 종단 테스트 | `cd frontend && npm run verify && npm run test:e2e` |
| **부하 검증** | `k6` | 웹훅 수집(`webhook-ingestion-load.js`)·원장 키셋 조회(`ledger-keyset-query-load.js`)·무중단 스모크(`zero-downtime-smoke.js`) | `k6 run loadtest/k6/zero-downtime-smoke.js` |

---

## 4. 자주 쓰는 로컬 재검증 명령 모음

```bash
# 1. 인프라(Terraform 포맷·유효성·오프라인 목 단위 테스트·tflint·비용 가드레일) 일괄 검증
make gcp-validate

# 2. 워크플로(actionlint) · 소스 헤더(source-header --strict) 린트
make lint

# 3. 비밀 유출(gitleaks) · 인프라/도커 정적 보안(trivy config)
make security

# 4. 오프라인 비용 가드레일 + scripts/ 파이썬 계약·리포트 단위 테스트 전체
make verify-cost

# 5. 실운영 Cloud Run · Cloud SQL · 고아 과금 자원 5종 · 라이브 HTTPS 격리 일괄 점검
make deploy-status

# 6. 원격 Terraform 상태 읽기 전용 드리프트 즉시 수동 실행 (GitHub Actions)
gh workflow run drift-check.yml -R coralstay/settlebook --ref main
```

---

## 5. 의도적으로 미적용한 도구 및 사유

| 도구 | 미적용 사유 |
| :--- | :--- |
| `conftest` (`Open Policy Agent` Rego) | `terraform test` + `check_cost_guardrails.py` + `trivy config`가 이미 정책 불변식을 검증하므로 별도 Rego 정책 중복 관리를 피함 |
| `terraform-docs` | 변수·출력 문서 자동 생성이 필수가 아니므로 필요 시 도입 |
| `sqlfluff` | `sql_migration_guard.py`(파괴적 SQL 차단)와 실제 PostgreSQL 18 `Flyway` + `jOOQ` 코드 생성이 스키마·구문을 검증 중 |
| `kubeconform` | Kubernetes 리소스를 순수 매니페스트 대신 Helm 차트로 관리하므로 `helm lint` 사용 |
| `ruff` · `vulture` | 주 런타임이 Java/Next.js이며 보조 스크립트는 Python 표준 라이브러리 단일 파일로 유지 |
| 단독 `shellcheck` 스텝 | 독립 `.sh` 파일이 거의 없고, `GitHub Actions` 워크플로 내부 셸 블록은 `actionlint`가 `shellcheck`를 자동 호출해 검증 |
