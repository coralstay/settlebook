---
title: settlebook 기술 스택 추적 — 04. 지속적 통합(CI) · 보안 · 품질 검증
description: 'GitHub Actions, TFLint, Checkov, Trivy, Infracost, Gitleaks, actionlint/ShellCheck, source-header, SonarQube, Dependabot, npm audit, JUnit, ArchUnit, QuickTheories, Testcontainers, JaCoCo, PITest, k6'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-02'
---

# 04. 지속적 통합(CI) · 보안 · 품질 검증 (`settlebook`)

> 상위 지도: [`docs/tech-stack/README.md`](README.md) · 단일 정본: [`catalog.json`](catalog.json)

GitHub Actions, TFLint, Checkov, Trivy, Infracost, Gitleaks, actionlint/ShellCheck, source-header, SonarQube, Dependabot, npm audit, JUnit, ArchUnit, QuickTheories, Testcontainers, JaCoCo, PITest, k6

## 목차

- [GitHub Actions & Ephemeral App Tokens (`ubuntu-24.04 · 40자 SHA 고정 · 13개 워크플로` — 지속적 통합 · 지속적 배포 오케스트레이션)](#github-actions--ephemeral-app-tokens-ubuntu-2404--40자-sha-고정--13개-워크플로)
- [TFLint (`0.64.0` — Terraform 정적 분석 린터 (CI))](#tflint-0640)
- [Checkov (`v12 (Action) · 3.3.10` — IaC · Dockerfile · 워크플로 정적 보안 스캐너 (CI))](#checkov-v12-action--3310)
- [Trivy (`v0.74.0 (Action v0.36.0)` — 취약점 · IaC 오구성 · SBOM 통합 스캐너 (CI/CD))](#trivy-v0740-action-v0360)
- [Infracost & 오프라인 정적 비용 가드레일 (`CLI v2.24.0 / v0.10.47 + check_cost_guardrails.py` — 클라우드 FinOps 비용 게이트 (CI))](#infracost--오프라인-정적-비용-가드레일-cli-v2240--v01047--check_cost_guardrailspy)
- [Gitleaks (`v8.30.1 (Action v3.0.0)` — 비밀 유출 탐지 (CI · Git pre-push 훅))](#gitleaks-v8301-action-v300)
- [actionlint & ShellCheck (`actionlint v1.7.12 · ShellCheck` — CI 워크플로 · 셸 스크립트 정적 분석)](#actionlint--shellcheck-actionlint-v1712--shellcheck)
- [source-header (`pinned SHA e3b8c121f6a4` — 문서·코드 헤더 및 4절 주석 계약 린터 (CI · pre-commit))](#source-header-pinned-sha-e3b8c121f6a4)
- [docsync (`v2.1.0 (pinned SHA 47be8c12ca58)` — 오프라인 결정론적 문서일치·프로젝트 문서 매트릭스·README 규격·슬롯·SVG 배지 (CI · 로컬 CLI))](#docsync-v210-pinned-sha-47be8c12ca58)
- [SonarQube Community (`sonarqube:community · scanner-cli 11` — 정적 코드 품질 · 보안 핫스팟 게이트 (CI))](#sonarqube-community-sonarqubecommunity--scanner-cli-11)
- [Dependabot (`version: 2` — 의존성 자동 보안 패치 (CI))](#dependabot-version-2)
- [npm audit & SPDX 오픈소스 라이선스 게이트 (`npm (Node 24) · check_license_policy.py` — 의존성 취약점 · 라이선스 컴플라이언스 (CI/CD))](#npm-audit--spdx-오픈소스-라이선스-게이트-npm-node-24--check_license_policypy)
- [JUnit (Jupiter API · Platform 6.1.3) (`Platform 6.1.3 (Boot 4.2 정렬)` — Java 테스트 실행 프레임워크)](#junit-jupiter-api--platform-613-platform-613-boot-42-정렬)
- [ArchUnit (`1.5.1` — 아키텍처 경계 피트니스 테스트 (CI))](#archunit-151)
- [jqwik & QuickTheories (`jqwik 1.9.3 · QuickTheories 0.26` — 속성 기반 · 상태 머신 · 메타모픽 테스트)](#jqwik--quicktheories-jqwik-193--quicktheories-026)
- [Testcontainers Java (`Spring Boot 4.2 관리 (PostgreSQL · GCloud · Grafana)` — 실제 컨테이너 기반 통합 테스트 (CI))](#testcontainers-java-spring-boot-42-관리-postgresql--gcloud--grafana)
- [JaCoCo & PITest (`JaCoCo 0.8.16 · PITest 1.19.0` — 코드 커버리지 · 바이트코드 변이 테스트 (CI))](#jacoco--pitest-jacoco-0816--pitest-1190)
- [Grafana k6 (`k6 (Go 기반 부하 엔진)` — 성능 · 무중단 부하 검증)](#grafana-k6-k6-go-기반-부하-엔진)

---

## GitHub Actions & Ephemeral App Tokens (`ubuntu-24.04 · 40자 SHA 고정 · 13개 워크플로`)

- **분류 · 역할**: `지속적 통합 · 지속적 배포 오케스트레이션` — 재사용 가능한 CI(workflow_call), 보안·비용·드리프트·주간 리포트 자동화, 최소 권한 GitHub App 단기 토큰
- **왜 사용했는가 (Why)**: PR 검증, 보안·비용·드리프트·카오스·주간 리포트·사람 승인 배포를 단일 플랫폼에서 무우회 필수 상태 검사로 자동화하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 전 워크플로에 ubuntu-24.04·40자 SHA 액션 고정·최소 권한 permissions·권한 분리 잡·단기 GitHub App 토큰을 적용한다.
- **한계 · 대가 (Limit)**: 공용 러너 대기열 지연이나 월간 실행 시간 제약이 있을 수 있으나, 어떤 경우에도 필수 CI 검사 우회는 금지한다.
- **공식 문서 루트**: [https://docs.github.com/en/actions](https://docs.github.com/en/actions)
- **오픈소스 저장소 (고정 기준 `v2.339.1`)**: [https://github.com/actions/runner](https://github.com/actions/runner)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | 4개 잡(source-header, backend-verify, frontend-verify, infra-and-security) 재사용 CI |
| [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml) | actions/create-github-app-token + GraphQL 서명 커밋 주간 리포트 PR |
| [`scripts/ci/create_verified_pr_commit.py`](../../scripts/ci/create_verified_pr_commit.py) | GitHub GraphQL createCommitOnBranch 기반 서버 서명 Verified 커밋 생성 |
| [`.github/workflows/codeql.yml`](../../.github/workflows/codeql.yml) | Java 25·TypeScript·Python·GitHub Actions 4개 언어 CodeQL security-extended 정적 애플리케이션 보안 분석(SAST) |
| [`.github/workflows/weekly-tech-stack-link-check.yml`](../../.github/workflows/weekly-tech-stack-link-check.yml) | 매주 월요일 09:45 KST 기술 스택 공식 문서·HTML 앵커·오픈소스 코드 슬라이스 자동 실측 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **GitHub Actions 보안 하드닝 (SHA 고정·최소 권한)** | [바로가기](https://docs.github.com/en/actions/security-for-github-actions/security-guides/security-hardening-for-github-actions) | 모든 외부 액션을 40자 커밋 SHA에 고정하고 permissions를 잡별 최소 권한으로 제한 |
| **재사용 워크플로 (Reusable Workflows)** | [바로가기](https://docs.github.com/en/actions/sharing-automations/reusing-workflows) | deploy-cloudrun.yml과 cd-image-release.yml이 ci.yml을 workflow_call로 직접 재사용해 게이트 우회 차단 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **GitHub Actions Runner JobRunner.RunAsync** | [소스 코드 보기](https://github.com/actions/runner/blob/v2.339.1/src/Runner.Worker/JobRunner.cs#L36-L66) | 에이전트 잡 메시지를 수신해 스텝 순차 실행·타임아웃·취소·비밀 마스킹을 수행 |
| **actions/create-github-app-token 단기 토큰 액션** | [소스 코드 보기](https://github.com/actions/create-github-app-token/blob/f418cff399f7aef4c2f0ad47e25ca7a6abbdd6fc/action.yml#L1-L31) | 정적 PAT 대신 1시간 유효 설치 토큰을 최소 권한으로 발급해 PR 자동화 수행 |

---

## TFLint (`0.64.0`)

- **분류 · 역할**: `Terraform 정적 분석 린터 (CI)` — 오프라인 Terraform 추천 규칙 집합으로 폐기 문법·미사용 선언·미문서화 변수 정적 차단
- **왜 사용했는가 (Why)**: terraform validate가 잡지 못하는 폐기 문법, 미사용 선언, 미문서화·미타입 변수를 오프라인 정적 분석으로 조기 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: infra/terraform/.tflint.hcl의 recommended 프리셋과 6개 추가 규칙을 매 PR infra-and-security 잡에서 실행한다.
- **한계 · 대가 (Limit)**: GCP 라이브 리소스 할당량이나 런타임 권한 오류는 검증하지 못하며, 실제 적용 시 plan/apply 단계가 확인한다.
- **공식 문서 루트**: [https://github.com/terraform-linters/tflint/blob/master/docs/user-guide/README.md](https://github.com/terraform-linters/tflint/blob/master/docs/user-guide/README.md)
- **오픈소스 저장소 (고정 기준 `v0.64.0`)**: [https://github.com/terraform-linters/tflint](https://github.com/terraform-linters/tflint)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infra/terraform/.tflint.hcl`](../../infra/terraform/.tflint.hcl) | terraform recommended preset + unused_declarations/typed_variables/documented_variables 강제 |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | terraform-linters/setup-tflint(40자 SHA 고정)으로 매 PR 자동 검증 |
| [`Makefile`](../../Makefile) | make gcp-validate 로컬 인프라 일괄 검증 포함 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **TFLint 기본 Terraform 규칙셋 (recommended)** | [바로가기](https://github.com/terraform-linters/tflint-ruleset-terraform/blob/main/docs/rules/README.md) | terraform validate가 잡지 않는 미사용 변수·폐기 문법·버전 제약 누락을 AST 순회로 검출 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **TFLint Runner 초기화 및 HCL 평가기 (runner.go)** | [소스 코드 보기](https://github.com/terraform-linters/tflint/blob/v0.64.0/tflint/runner.go#L42-L72) | HCL 모듈 트리와 어노테이션을 로드해 규칙 플러그인에 평가 컨텍스트를 제공 |

---

## Checkov (`v12 (Action) · 3.3.10`)

- **분류 · 역할**: `IaC · Dockerfile · 워크플로 정적 보안 스캐너 (CI)` — Dockerfile과 GitHub Actions 워크플로의 보안 오구성을 하드 게이트(soft_fail: false)로 차단
- **왜 사용했는가 (Why)**: Dockerfile과 GitHub Actions 워크플로의 컨테이너 권한 상승·보안 오구성을 하드 게이트로 자동 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: security.yml에서 dockerfile·github_actions 프레임워크를 soft_fail=false로 실행해 0건 위반을 강제한다.
- **한계 · 대가 (Limit)**: 의도적 수동 입력(workflow_dispatch)에 대한 CKV_GHA_7만 명시 제외하며, 추가 정책 예외는 코드 리뷰가 필요하다.
- **공식 문서 루트**: [https://www.checkov.io/1.Welcome/What%20is%20Checkov.html](https://www.checkov.io/1.Welcome/What%20is%20Checkov.html)
- **오픈소스 저장소 (고정 기준 `3.3.10`)**: [https://github.com/bridgecrewio/checkov](https://github.com/bridgecrewio/checkov)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.github/workflows/security.yml`](../../.github/workflows/security.yml) | framework: dockerfile,github_actions 하드 게이트(soft_fail: false) |
| [`infra/terraform/iam_wif.tf`](../../infra/terraform/iam_wif.tf) | 인라인 감사 사유 주석(# checkov:skip=CKV_GCP_125) |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Checkov 정책 기반 코드형 인프라 스캔** | [바로가기](https://www.checkov.io/2.Basics/CLI%20Command%20Reference.html) | 프레임워크별 파서가 선언 파일을 그래프 모델로 변환해 내장 보안 정책 수백 종을 평가 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Checkov RunnerRegistry 프레임워크 디스패처** | [소스 코드 보기](https://github.com/bridgecrewio/checkov/blob/3.3.10/checkov/common/runners/runner_registry.py#L81-L111) | 선택된 프레임워크 러너를 병렬 실행하고 정책 위반 결과를 집계해 종료 코드를 결정 |

---

## Trivy (`v0.74.0 (Action v0.36.0)`)

- **분류 · 역할**: `취약점 · IaC 오구성 · SBOM 통합 스캐너 (CI/CD)` — Terraform·Docker 설정 오구성 차단, 컨테이너 3종 HIGH/CRITICAL CVE 게이트, SARIF 보안 탭 업로드, CycloneDX SBOM 생성
- **왜 사용했는가 (Why)**: IaC 오설정(Terraform·Helm·Docker), 컨테이너 3종 OS/앱 CVE, SARIF 코드 스캐닝, CycloneDX SBOM을 단일 스캐너로 통합하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: ci.yml·security.yml·배포 워크플로에서 CRITICAL/HIGH exit-code 1 하드 게이트와 SARIF 업로드를 수행한다.
- **한계 · 대가 (Limit)**: ignore-unfixed=true 적용 시 아직 업스트림 패치가 없는 취약점은 차단하지 않으므로 일간 재스캔으로 패치 출시 즉시 탐지한다.
- **공식 문서 루트**: [https://trivy.dev/latest/docs/](https://trivy.dev/latest/docs/)
- **오픈소스 저장소 (고정 기준 `4cdb2db63d52cfb5f6c9199e2d08196f2bb9dc77`)**: [https://github.com/aquasecurity/trivy](https://github.com/aquasecurity/trivy)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | trivy config HIGH/CRITICAL exit-code=1 게이트 |
| [`.github/workflows/security.yml`](../../.github/workflows/security.yml) | IaC + 컨테이너 3종 CVE 게이트 + SARIF 업로드 + CycloneDX SBOM |
| [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | 릴리스 직전 이미지 3종 Pre-release CVE 차단 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Trivy Misconfiguration 스캔** | [바로가기](https://trivy.dev/latest/docs/scanner/misconfiguration/) | Terraform/Dockerfile/Helm 설정을 Rego 정책으로 정적 평가해 권한 과다·암호화 누락 차단 |
| **Trivy 컨테이너 이미지 취약점 및 SBOM** | [바로가기](https://trivy.dev/latest/docs/target/container_image/) | OS 패키지 DB와 Java JAR/npm lockfile을 분석해 수정 가능한 HIGH/CRITICAL CVE 차단 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Trivy Misconf Scanner (pkg/misconf/scanner.go)** | [소스 코드 보기](https://github.com/aquasecurity/trivy/blob/4cdb2db63d52cfb5f6c9199e2d08196f2bb9dc77/pkg/misconf/scanner.go#L148-L178) | 파일시스템에서 IaC 파일을 탐지해 내장 OPA Rego 정책 엔진으로 오구성 판정 |

---

## Infracost & 오프라인 정적 비용 가드레일 (`CLI v2.24.0 / v0.10.47 + check_cost_guardrails.py`)

- **분류 · 역할**: `클라우드 FinOps 비용 게이트 (CI)` — Terraform 변경분 월간 추정 비용 산출(정가 <=$20, 실부담 <=$10) + API 키 없이 동작하는 오프라인 정적 비용 가드레일
- **왜 사용했는가 (Why)**: Terraform 변경으로 월 실부담 $10 상한을 넘는 리소스(NAT, GKE, 고사양 DB 등)가 PR에서 머지되는 비용 사고를 사전 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 오프라인 정적 비용 가드레일(check_cost_guardrails.py)과 Infracost(Gross <= $20, Net <= $10) 이중 게이트를 cost.yml에서 강제한다.
- **한계 · 대가 (Limit)**: 트래픽 변동성 사용량은 infracost-usage.yml 가정치에 의존하므로 실제 과금은 Cloud Billing 예산 경보가 보완한다.
- **공식 문서 루트**: [https://www.infracost.io/docs/](https://www.infracost.io/docs/)
- **오픈소스 저장소 (고정 기준 `v0.10.47`)**: [https://github.com/infracost/infracost](https://github.com/infracost/infracost)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infracost.yml`](../../infracost.yml) | infra/terraform 서버리스 변수 및 infracost-usage.yml 사용량 모델 연결 |
| [`.github/workflows/cost.yml`](../../.github/workflows/cost.yml) | 오프라인 정적 가드레일 + Infracost v2/v1 월 정가 $20/실부담 $10 상한 및 PR 코멘트 |
| [`infra/terraform/check_cost_guardrails.py`](../../infra/terraform/check_cost_guardrails.py) | API 키 없이 min=0·cpu_idle·db-f1-micro·VPC 커넥터 금지를 정적 강제 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Infracost 사용량 파일 (infracost-usage.yml)** | [바로가기](https://www.infracost.io/docs/features/usage_based_resources/) | 요청 수·저장 용량 기반 서버리스 리소스의 월간 추정 비용을 HCL과 결합해 계산 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Infracost 가격 조회기 (internal/prices/prices.go)** | [소스 코드 보기](https://github.com/infracost/infracost/blob/v0.10.47/internal/prices/prices.go#L45-L75) | 리소스별 비용 컴포넌트를 Cloud Pricing API에 일괄 질의해 월간 추정 단가를 채우는 엔진 |

---

## Gitleaks (`v8.30.1 (Action v3.0.0)`)

- **분류 · 역할**: `비밀 유출 탐지 (CI · Git pre-push 훅)` — 전체 커밋 이력 및 푸시 직전 발신 커밋 범위에서 API 키·개인키·토큰 유출을 fail-closed 차단
- **왜 사용했는가 (Why)**: API 키·개인키·토큰이 Git 커밋 이력이나 로컬 푸시에 실수로 포함되는 비밀 유출 사고를 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 로컬 .githooks/pre-push에서 발신 커밋을 fail-closed 검사하고, CI/Security에서 fetch-depth: 0 전체 이력을 스캔한다.
- **한계 · 대가 (Limit)**: 패턴 기반 탐지이므로 테스트용 가짜 비밀은 .gitleaks.toml에 최소 범위로만 허용하고 실제 키는 Secret Manager에만 둔다.
- **공식 문서 루트**: [https://github.com/gitleaks/gitleaks](https://github.com/gitleaks/gitleaks)
- **오픈소스 저장소 (고정 기준 `v8.30.1`)**: [https://github.com/gitleaks/gitleaks](https://github.com/gitleaks/gitleaks)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.gitleaks.toml`](../../.gitleaks.toml) | 기본 규칙 확장 및 최소 허용 경로 지정 |
| [`.githooks/pre-push`](../../.githooks/pre-push) | 공개 저장소 푸시 직전 SSH 전용·금지 경로·gitleaks git --redact 강제 차단 |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | fetch-depth: 0 전체 커밋 이력 비밀 스캔 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Gitleaks 정규식·엔트로피 비밀 탐지 규칙** | [바로가기](https://github.com/gitleaks/gitleaks#configuration) | 사전 컴파일된 정규식 키워드 필터와 섀넌 엔트로피 임계치로 오탐을 줄이며 비밀 유출 탐지 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Gitleaks 바이트 스트림 탐지기 (detect/detect.go)** | [소스 코드 보기](https://github.com/gitleaks/gitleaks/blob/v8.30.1/detect/detect.go#L196-L226) | Aho-Corasick 프리필터 후 규칙 정규식·엔트로피·allowlist를 순차 평가해 Finding 반환 |

---

## actionlint & ShellCheck (`actionlint v1.7.12 · ShellCheck`)

- **분류 · 역할**: `CI 워크플로 · 셸 스크립트 정적 분석` — GitHub Actions YAML 구문·표현식 타입·권한 오류와 워크플로 내장 bash 스크립트 결함(SC 코드)을 동시 차단
- **왜 사용했는가 (Why)**: GitHub Actions YAML 표현식 오타·컨텍스트 오용과 워크플로 인라인 셸 스크립트 주입·쿼팅 결함을 푸시 전·CI에서 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: SHA-256 검증된 actionlint v1.7.12 바이너리와 내장 shellcheck를 전체 .github/workflows/*.yml에 실행한다.
- **한계 · 대가 (Limit)**: 외부 호출 Python 스크립트 내부 로직은 검사하지 않으므로 ruff와 scripts/**/test_*.py가 보완한다.
- **공식 문서 루트**: [https://github.com/rhysd/actionlint/blob/main/docs/usage.md](https://github.com/rhysd/actionlint/blob/main/docs/usage.md)
- **오픈소스 저장소 (고정 기준 `011a6d15e749bb3f2d771eed9c7aa0e7e3e10ee7`)**: [https://github.com/rhysd/actionlint](https://github.com/rhysd/actionlint)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | SHA-256 검증된 actionlint v1.7.12 + 러너 내장 shellcheck 자동 연계 |
| [`Makefile`](../../Makefile) | make lint 로컬 워크플로 검증 포함 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **actionlint 검사 규칙 목록 및 ShellCheck 통합** | [바로가기](https://github.com/rhysd/actionlint/blob/main/docs/checks.md) | ${{ ... }} 표현식 정적 타입 검사와 run: 블록의 ShellCheck 위임 실행으로 CI 런타임 장애 예방 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **actionlint 저장소 린터 (linter.go)** | [소스 코드 보기](https://github.com/rhysd/actionlint/blob/011a6d15e749bb3f2d771eed9c7aa0e7e3e10ee7/linter.go#L264-L294) | .github/workflows/*.yml을 파싱해 모든 규칙 패스와 외부 shellcheck 프로세스를 실행 |
| **ShellCheck AST 분석기 (Analyzer.hs)** | [소스 코드 보기](https://github.com/koalaman/shellcheck/blob/919d37c4d77a7ce16cfc76ebdd781dd6e8081fa5/src/ShellCheck/Analyzer.hs#L20-L50) | POSIX/Bash 구문 트리를 순회하며 인용 누락·단어 분할·파이프 오류를 정적 분석 |

---

## source-header (`pinned SHA e3b8c121f6a4`)

- **분류 · 역할**: `문서·코드 헤더 및 4절 주석 계약 린터 (CI · pre-commit)` — 모든 파일의 YAML 헤더와 소스·테스트 파일의 [왜][동작][확인][한계] 4절 주석을 커밋·CI에서 엄격 강제
- **왜 사용했는가 (Why)**: 모든 소스·테스트·문서가 작성 이유·동작·검증·한계([왜][동작][확인][한계])와 YAML 메타데이터를 일관 유지하도록 기계 강제하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: PreToolUse 훅(삭제 차단), git pre-commit 훅, CI source-header --strict 3겹으로 헤더와 4절 주석을 보호한다.
- **한계 · 대가 (Limit)**: 형식·필수 절 존재를 기계 검증하며, 주석 내용이 실제 코드 변경을 정확히 반영하는지는 code_doc_impact_guard와 리뷰가 보완한다.
- **공식 문서 루트**: [https://github.com/coralstay/cli-source-header-file-linter](https://github.com/coralstay/cli-source-header-file-linter)
- **오픈소스 저장소 (고정 기준 `e3b8c121f6a47f93b2f4fe8f9902bd37998b4c17`)**: [https://github.com/coralstay/cli-source-header-file-linter](https://github.com/coralstay/cli-source-header-file-linter)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.source-header.json`](../../.source-header.json) | 검사 포함·제외 경로 및 *.bak 격리 설정 |
| [`.githooks/pre-commit`](../../.githooks/pre-commit) | 커밋 직전 fix --staged + lint --staged --strict fail-closed 실행 |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | 전용 source-header 잡에서 전체 저장소 strict 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **source-header 4절 주석 및 헤더 규격** | [바로가기](https://github.com/coralstay/cli-source-header-file-linter/blob/e3b8c121f6a47f93b2f4fe8f9902bd37998b4c17/README.md) | 파일 목적·입출력·검증 근거·한계를 코드와 같은 파일 상단에 고정해 문서-코드 괴리 차단 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **source-header.py 설정 로더 및 린트 엔진** | [소스 코드 보기](https://github.com/coralstay/cli-source-header-file-linter/blob/e3b8c121f6a47f93b2f4fe8f9902bd37998b4c17/source-header.py#L172-L202) | 워크스페이스 규칙을 로드해 YAML 메타데이터·필수 4절·줄 끝 노트 표식을 검사 |

---

## docsync (`v2.1.0 (pinned SHA 47be8c12ca58)`)

- **분류 · 역할**: `오프라인 결정론적 문서일치·프로젝트 문서 매트릭스·README 규격·슬롯·SVG 배지 (CI · 로컬 CLI)` — 프로젝트 유형별 필수 문서 매트릭스·통일 5절 README 가독성 규격 검증, 원시 산출물 재파싱 기반 facts.v1.json 생성, README 마커 슬롯 자동 주입 및 오프라인 WCAG SVG 배지 생성
- **왜 사용했는가 (Why)**: README·GUIDE·배지의 테스트 수·커버리지·변이 점수가 코드와 어긋나는 문서 거짓말을 원천 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 12개 원시 산출물을 재파싱해 SHA-256 봉인된 facts.v1.json을 만들고, 5개 마커 슬롯과 3개 SVG 배지를 오프라인 strict 검증한다.
- **한계 · 대가 (Limit)**: 주간 스냅샷 갱신 시점(weekly-report.yml)과 최신 PR 사이 일시적 수치 차이가 날 수 있어 facts 생성 커밋 해시를 함께 표기한다.
- **공식 문서 루트**: [https://github.com/coralstay/cli-docsync-doc-integrity](https://github.com/coralstay/cli-docsync-doc-integrity)
- **오픈소스 저장소 (고정 기준 `47be8c12ca582a654ded95ce8c245c7c123c51ec`)**: [https://github.com/coralstay/cli-docsync-doc-integrity](https://github.com/coralstay/cli-docsync-doc-integrity)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.docsync.json`](../../.docsync.json) | schema_version 2 선언적 문서 매트릭스·README 규격·원시 수집기·마커 슬롯·오프라인 배지 매니페스트 |
| [`Makefile`](../../Makefile) | docsync-sync 및 docsync-check 로컬 검증 타깃 |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | source-header 잡 내 40자리 커밋 해시 고정 복합 액션으로 오프라인 문서일치 게이트 강제 |
| [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml) | 주간 검증 리포트 생성 직후 docsync v2 사실 원장·배지·README 슬롯 자동 동기화 및 엄격 검증 |
| [`.github/workflows/weekly-ops-report.yml`](../../.github/workflows/weekly-ops-report.yml) | 주간 운영 리포트 생성 직후 docsync v2 사실 원장·배지·README 슬롯 자동 동기화 및 엄격 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **docsync 표준 문서 포맷 명세 v2 (유형별 필수 문서 매트릭스 · README 5단 요약 및 통일 5절 규격)** | [바로가기](https://github.com/coralstay/cli-docsync-doc-integrity/blob/47be8c12ca582a654ded95ce8c245c7c123c51ec/docs/DOCUMENT_FORMAT_SPEC.md) | 7개 프로젝트 유형 필수 문서 역할 매트릭스, 5단 요약·통일 5절·220줄 상한 README 규격 및 원시 산출물 전용 facts.v1.json을 정본으로 정의 |
| **docsync 생성 산출물 CC0-1.0 라이선스 예외 부여 및 프로세스 외 격리 규격** | [바로가기](https://github.com/coralstay/cli-docsync-doc-integrity/blob/47be8c12ca582a654ded95ce8c245c7c123c51ec/LICENSE-OUTPUT-GRANT.md) | AGPL-3.0-only 엔진 본체와 별개로 생성 JSON·마크다운·SVG·워크플로 호출 조각을 CC0-1.0으로 개방해 Apache-2.0 저장소와 프로세스 외 격리 실행 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **docsync_core/commands.py::run_sync 오프라인 동기화 오케스트레이터** | [소스 코드 보기](https://github.com/coralstay/cli-docsync-doc-integrity/blob/47be8c12ca582a654ded95ce8c245c7c123c51ec/docsync_core/commands.py#L145-L182) | 원시 XML/JSON 파싱 결과를 facts.v1.json·VERIFICATION.md·슬롯·SVG 배지로 결정론적 렌더링하고 문서 매트릭스·README 규격을 검증 |
| **docsync_core/commands.py::run_check 오프라인 무결성·슬롯·문서 규격 검증기** | [소스 코드 보기](https://github.com/coralstay/cli-docsync-doc-integrity/blob/47be8c12ca582a654ded95ce8c245c7c123c51ec/docsync_core/commands.py#L198-L226) | 원시 파일 재파싱 무결성·본문 1:1 일치·슬롯·배지·프로젝트 문서 매트릭스·README 가독성 규격을 오프라인으로 검증 |

---

## SonarQube Community (`sonarqube:community · scanner-cli 11`)

- **분류 · 역할**: `정적 코드 품질 · 보안 핫스팟 게이트 (CI)` — 매 PR마다 임시 SonarQube 서비스 컨테이너를 기동해 Java 25(JaCoCo 연동)와 TypeScript 품질 게이트 검증
- **왜 사용했는가 (Why)**: Java 25와 TypeScript의 인지 복잡도(S3776), 버그, 취약점, 보안 핫스팟, JaCoCo 커버리지를 단일 품질 게이트로 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 매 PR마다 임시 PostgreSQL 17 + SonarQube Community 컨테이너를 기동해 -Dsonar.qualitygate.wait=true로 병합을 제어한다.
- **한계 · 대가 (Limit)**: 임시 컨테이너 기동과 스캔에 약 6~9분이 소요되며, 과거 PR 간 히스토리 추세 저장 없이 PR 단위 품질 게이트로 동작한다.
- **공식 문서 루트**: [https://docs.sonarsource.com/sonarqube-server/latest/](https://docs.sonarsource.com/sonarqube-server/latest/)
- **오픈소스 저장소 (고정 기준 `26.12.0.136340`)**: [https://github.com/SonarSource/sonarqube](https://github.com/SonarSource/sonarqube)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`sonar-project.properties`](../../sonar-project.properties) | Java 25 바이트코드·JaCoCo XML·frontend/src 멀티 언어 분석 범위 선언 |
| [`.github/workflows/sonar.yml`](../../.github/workflows/sonar.yml) | 임시 PostgreSQL 17 + SonarQube 컨테이너 기동 후 -Dsonar.qualitygate.wait=true 게이트 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **SonarQube Quality Gates 원리** | [바로가기](https://docs.sonarsource.com/sonarqube-server/latest/quality-standards-administration/managing-quality-gates/introduction-to-quality-gates/) | 신규/전체 코드의 버그·취약점·코드 스멜·커버리지 임계치 충족 여부를 자동 판정 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **SonarQube QualityGateServiceImpl 평가 엔진** | [소스 코드 보기](https://github.com/SonarSource/sonarqube/blob/26.12.0.136340/server/sonar-ce-task-projectanalysis/src/main/java/org/sonar/ce/task/projectanalysis/qualitygate/QualityGateServiceImpl.java#L32-L62) | 스캔 측정 지표(Measure)와 품질 게이트 조건을 대조해 OK/ERROR 상태를 계산 |

---

## Dependabot (`version: 2`)

- **분류 · 역할**: `의존성 자동 보안 패치 (CI)` — Gradle·npm·Docker·Terraform·GitHub Actions 5개 생태계의 주간 그룹화 버전 업데이트 PR 자동 생성
- **왜 사용했는가 (Why)**: Gradle·npm·Docker·Terraform·GitHub Actions 5대 생태계의 보안 패치와 버전 노후화를 수동 추적 없이 자동화하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: .github/dependabot.yml에서 5개 생태계 그룹화 주간 업데이트 PR을 열고 전체 필수 CI 통과 후 병합한다.
- **한계 · 대가 (Limit)**: 메이저 업그레이드가 lint·계약 규칙과 충돌할 수 있어 모든 Dependabot PR도 무우회 필수 CI를 통과해야 한다.
- **공식 문서 루트**: [https://docs.github.com/en/code-security/dependabot](https://docs.github.com/en/code-security/dependabot)
- **오픈소스 저장소 (고정 기준 `v0.409.0`)**: [https://github.com/dependabot/dependabot-core](https://github.com/dependabot/dependabot-core)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.github/dependabot.yml`](../../.github/dependabot.yml) | 매주 월요일 09:00 KST 5개 생태계 그룹 업데이트 및 호환 불가 메이저 버전 제외 규칙 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Dependabot 그룹화 업데이트 및 버전 무시 정책** | [바로가기](https://docs.github.com/en/code-security/dependabot/working-with-dependabot/dependabot-options-reference) | 다수 소규모 업데이트를 생태계별 1개 PR로 묶어 CI 비용과 리뷰 피로를 절감 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **dependabot-core Updater 코어 엔진** | [소스 코드 보기](https://github.com/dependabot/dependabot-core/blob/v0.409.0/updater/lib/dependabot/updater.rb#L25-L55) | 생태계별 파일 파서·버전 해석기·잠금 파일 갱신기를 조율해 PR 변경분을 생성 |

---

## npm audit & SPDX 오픈소스 라이선스 게이트 (`npm (Node 24) · check_license_policy.py`)

- **분류 · 역할**: `의존성 취약점 · 라이선스 컴플라이언스 (CI/CD)` — 프론트엔드 MODERATE 이상 취약점 차단 및 Gradle·npm·CycloneDX SBOM 전체 대상 재귀 SPDX 라이선스 정책 강제
- **왜 사용했는가 (Why)**: 프론트엔드 중등급(moderate) 이상 취약점과 Apache-2.0 상용 납품에 위배되는 강카피레프트(AGPL/SSPL/순수 GPL) 라이선스 혼입을 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: npm audit --audit-level=moderate와 재귀 SPDX 파서(check_license_policy.py)로 npm·Gradle POM·컨테이너 CycloneDX SBOM을 fail-closed 검사한다.
- **한계 · 대가 (Limit)**: 권고 DB에 아직 등록되지 않은 제로데이 취약점은 탐지할 수 없으며, 신규 패키지 라이선스 미식별 시 license-policy.json 확인이 필요하다.
- **공식 문서 루트**: [https://docs.npmjs.com/cli/v11/](https://docs.npmjs.com/cli/v11/)
- **오픈소스 저장소 (고정 기준 `libnpmpack-v8.0.6`)**: [https://github.com/npm/cli](https://github.com/npm/cli)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.github/workflows/security.yml`](../../.github/workflows/security.yml) | npm audit --audit-level=high 및 check_license_policy.py 통합 게이트 |
| [`license-policy.json`](../../license-policy.json) | Allow/Notice/Deny(AGPL/GPL/SSPL/BUSL) 정책 및 앱/OS PURL 분리 규칙 |
| [`scripts/ci/check_license_policy.py`](../../scripts/ci/check_license_policy.py) | OR/AND/WITH 재귀 하강 SPDX 평가기로 Apache-2.0 호환성 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **npm audit 보안 권고 검증** | [바로가기](https://docs.npmjs.com/cli/v11/commands/npm-audit) | package-lock.json 의존 트리를 npm Advisory DB와 대조해 지정 심각도 이상 취약점 시 실패 |
| **SPDX 라이선스 표현식 표준** | [바로가기](https://spdx.github.io/spdx-spec/v2.3/SPDX-license-expressions/) | 복합 라이선스(OR/AND/WITH)를 논리식으로 평가해 허용 가능한 대안 라이선스 존재 여부 판정 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **npm CLI Audit 커맨드 구현 (audit.js)** | [소스 코드 보기](https://github.com/npm/cli/blob/libnpmpack-v8.0.6/lib/commands/audit.js#L8-L38) | Arborist 트리를 직렬화해 레지스트리 bulk advisory 엔드포인트에 질의하고 심각도 필터 적용 |

---

## JUnit (Jupiter API · Platform 6.1.3) (`Platform 6.1.3 (Boot 4.2 정렬)`)

- **분류 · 역할**: `Java 테스트 실행 프레임워크` — 단위·WebMVC 슬라이스·실제 PostgreSQL/PubSub 통합·동시성·계약 회귀 9계층 백엔드 테스트 실행
- **왜 사용했는가 (Why)**: 단위·WebMVC·Testcontainers·계약·동시성·적대적 보안 9계층 백엔드 검증을 표준 플랫폼 위에서 실행·XML 수집하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: JUnit Platform 6.1.3과 @Nested·@ParameterizedTest로 71+ 스위트를 실행하고 원시 XML을 docsync·검증 리포트에 봉인한다.
- **한계 · 대가 (Limit)**: 테스트 자체의 단언 품질 부족은 JUnit만으로 탐지할 수 없어 PITest 변이 테스트(90% 게이트)로 보완한다.
- **공식 문서 루트**: [https://docs.junit.org/current/user-guide/](https://docs.junit.org/current/user-guide/)
- **오픈소스 저장소 (고정 기준 `r5.11.4`)**: [https://github.com/junit-team/junit5](https://github.com/junit-team/junit5)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | useJUnitPlatform() 및 junit-platform-launcher:6.1.3 버전 정렬 |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/WebMvcSliceTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/WebMvcSliceTest.java) | MockMvc 기반 경량 컨트롤러·보안 슬라이스 테스트 |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/DomainModelInvariantTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/DomainModelInvariantTest.java) | 도메인 모델 불변식 순수 단위 테스트 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **JUnit Jupiter 확장 모델 및 생명주기** | [바로가기](https://docs.junit.org/current/extensions/overview.html) | HierarchicalTestEngine이 ExtensionContext 트리를 구성해 Spring/Testcontainers 확장 생명주기를 조율 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **JupiterTestEngine 탐색·실행 엔진** | [소스 코드 보기](https://github.com/junit-team/junit5/blob/r5.11.4/junit-jupiter-engine/src/main/java/org/junit/jupiter/engine/JupiterTestEngine.java#L41-L71) | 테스트 클래스·메서드 디스크립터 트리를 탐색하고 확장 콜백 순서대로 실행 |

---

## ArchUnit (`1.5.1`)

- **분류 · 역할**: `아키텍처 경계 피트니스 테스트 (CI)` — 바이트코드·소스 정적 분석으로 도메인 순수성·전 모듈 균일 DDD-1 4계층·JPA/jOOQ 경계·Lombok @Setter/@Data 금지 등 54규칙(+ external-simulator 8규칙) 강제
- **왜 사용했는가 (Why)**: DDD-1 4계층, 순수 금융 코어(부동소수점·IO 금지), JPA/jOOQ CQRS, 열린 금융 캐시 금지(#44)가 코드 리뷰 실수로 무너지는 것을 빌드 시점 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 바이트코드 및 소스 임포트 스캔으로 settlebook-api 54규칙과 external-simulator 8규칙(총 62규칙)을 매 PR 강제한다.
- **한계 · 대가 (Limit)**: 구조·의존성 경계만 검증하며 비즈니스 수식 정확성은 속성·차분·정형 검증이 담당한다.
- **공식 문서 루트**: [https://www.archunit.org/userguide/html/000_Index.html](https://www.archunit.org/userguide/html/000_Index.html)
- **오픈소스 저장소 (고정 기준 `v1.5.1`)**: [https://github.com/TNG/ArchUnit](https://github.com/TNG/ArchUnit)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java) | 54개 @ArchTest 규칙으로 패키지 의존성·전 모듈 균일 DDD 계층·응용→API 역의존 차단·순환 의존·엔티티 불변성 검증 |
| [`backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java`](../../backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java) | 8개 @ArchTest 규칙으로 시뮬레이터 전 모듈 균일 4계층·도메인 순수성·무순환 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **ArchUnit 계층 아키텍처 규칙 검증** | [바로가기](https://www.archunit.org/userguide/html/000_Index.html#_layer_checks) | ASM으로 컴파일된 .class 바이트코드를 읽어 호출·상속·필드 의존 그래프의 위반을 테스트 실패로 차단 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **ArchUnit Architectures 레이어 규칙 빌더** | [소스 코드 보기](https://github.com/TNG/ArchUnit/blob/v1.5.1/archunit/src/main/java/com/tngtech/archunit/library/Architectures.java#L113-L143) | layeredArchitecture() DSL로 계층 정의와 허용 접근 방향을 ArchRule로 컴파일 |

---

## jqwik & QuickTheories (`jqwik 1.9.3 · QuickTheories 0.26`)

- **분류 · 역할**: `속성 기반 · 상태 머신 · 메타모픽 테스트` — 무작위 주문·수수료·할인·부분 환불 입력 생성, ActionChain 상태 머신 참조 모델 대조, 메타모픽 관계(MR-1~6) 및 자동 반례 축소(Shrinking) 검증
- **왜 사용했는가 (Why)**: 예시 몇 건으로는 놓치는 경계값·반올림 1원 누수·상태 전이 순열·합계 상쇄 오류를 수천 건 무작위 생성과 자동 축소로 반증하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: jqwik(집합론·ActionChain·메타모픽·독립 차분 오라클)과 QuickTheories(PITest 호환 L1 속성)를 고정 시드로 매 PR 실행한다.
- **한계 · 대가 (Limit)**: 확률적 탐색이므로 고정 시드 외 정책·경계 조건의 전수 기호 증명은 Z3 SMT 검증기가 보완한다.
- **공식 문서 루트**: [https://jqwik.net/](https://jqwik.net/)
- **오픈소스 저장소 (고정 기준 `quicktheories-parent-0.25`)**: [https://github.com/quicktheories/QuickTheories](https://github.com/quicktheories/QuickTheories)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementPropertyBasedTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementPropertyBasedTest.java) | QuickTheories 2,500+ 무작위 정산 시나리오에서 차변합=대변합 및 원단위 보존 불변식 검증 |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java) | jqwik @Property 2,000건 생성·축소로 정산 항등식·역분개 상계·다회 부분 환불 부가세 0원 해소 검증 |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/verification/FinancialStateMachineActionChainTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/FinancialStateMachineActionChainTest.java) | jqwik ActionChain 4종 상태 머신(부분 환불·회계 전표·아웃박스·회계 기간) 참조 모델 전 단계 대조 |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java) | jqwik 6대 메타모픽 관계(MR-1~6: 역분개 대합·누진 순열 불변·단조성·구간 가법성·k-분할 동치·A/B 반대칭) 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **jqwik 속성 기반 테스팅 및 ActionChain 상태 머신 가이드** | [바로가기](https://jqwik.net/docs/current/user-guide.html#stateful-testing) | JUnit Platform 엔진으로 무작위 생성·경계값 믹스인·시퀀스 축소를 수행해 최소 반례를 자동 도출 |
| **QuickTheories 생성기·축소(Shrinking) 원리** | [바로가기](https://github.com/quicktheories/QuickTheories#quicktheories) | 의사 난수 소스로 입력 공간을 탐색하고 실패 시 최소 반례로 자동 축소해 경계 버그 발견 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **QuickTheory 속성 검증 진입점** | [소스 코드 보기](https://github.com/quicktheories/QuickTheories/blob/quicktheories-parent-0.25/core/src/main/java/org/quicktheories/QuickTheory.java#L23-L53) | forAll() 생성기 조합과 checkAssert() 실행·반례 축소 루프를 연결하는 API |

---

## Testcontainers Java (`Spring Boot 4.2 관리 (PostgreSQL · GCloud · Grafana)`)

- **분류 · 역할**: `실제 컨테이너 기반 통합 테스트 (CI)` — 임시 PostgreSQL 18·GCP Pub/Sub 에뮬레이터 컨테이너를 기동해 RLS·파티션·동시성·jOOQ 코드 생성을 실환경 검증
- **왜 사용했는가 (Why)**: H2 같은 인메모리 DB 모의로는 검증 불가능한 PostgreSQL 18 월별 파티션·FORCE RLS·자문 락·EXPLAIN ANALYZE·Valkey 8 TLS·Pub/Sub를 실컨테이너로 검증하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: CI와 로컬 Docker 데몬에서 임시 PostgreSQL 18·Valkey 8·Pub/Sub 컨테이너를 기동해 통합·동시성·장애 테스트를 실행한다.
- **한계 · 대가 (Limit)**: Docker 런타임이 필요하고 단위 테스트보다 실행 시간이 길어 순수 도메인 테스트와 계층을 분리해 운영한다.
- **공식 문서 루트**: [https://java.testcontainers.org/](https://java.testcontainers.org/)
- **오픈소스 저장소 (고정 기준 `2.0.5`)**: [https://github.com/testcontainers/testcontainers-java](https://github.com/testcontainers/testcontainers-java)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/TestcontainersConfiguration.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/TestcontainersConfiguration.java) | @ServiceConnection 기반 PostgreSQL 18 컨테이너 자동 바인딩 |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/M3PubSubEmulatorIntegrationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/M3PubSubEmulatorIntegrationTest.java) | PubSubEmulatorContainer 기반 실제 발행/구독/ack 통합 검증 |
| [`backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java`](../../backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java) | 빌드 시점 임시 PostgreSQL 18 기동으로 jOOQ 코드 생성 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Testcontainers PostgreSQL 모듈** | [바로가기](https://java.testcontainers.org/modules/databases/postgres/) | 인메모리 H2 대신 실제 PostgreSQL 컨테이너로 파티셔닝·RLS·권고 잠금 동작을 정확히 재현 |
| **Testcontainers GCloud Pub/Sub 에뮬레이터 모듈** | [바로가기](https://java.testcontainers.org/modules/gcloud/) | 클라우드 과금 없이 gRPC 기반 Pub/Sub 에뮬레이터 컨테이너로 메시징 파이프라인 검증 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **PostgreSQLContainer 모듈 구현** | [소스 코드 보기](https://github.com/testcontainers/testcontainers-java/blob/2.0.5/modules/postgresql/src/main/java/org/testcontainers/containers/PostgreSQLContainer.java#L21-L51) | 동적 포트 바인딩·JDBC URL 합성·WaitStrategy 준비 대기를 캡슐화한 컨테이너 래퍼 |

---

## JaCoCo & PITest (`JaCoCo 0.8.16 · PITest 1.19.0`)

- **분류 · 역할**: `코드 커버리지 · 바이트코드 변이 테스트 (CI)` — 전체 줄 >=80%·핵심 패키지 줄 >=90%/분기 >=80% 강제 + 핵심 28패턴 바이트코드 변이 살상률 >=90%로 테스트 변별력 실측
- **왜 사용했는가 (Why)**: 실행만 되고 검증하지 않는 허위 테스트를 걸러내기 위해 줄/분기 커버리지(JaCoCo)와 바이트코드 변이 사멸률(PITest >= 90%)을 함께 강제하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: JaCoCo(전역 줄 80% · 금융 코어 줄 90%/분기 80%)와 PITest 1.19.0(핵심 28개 패턴 90% 사멸)을 Gradle check/pitest 게이트로 집행한다.
- **한계 · 대가 (Limit)**: PITest는 바이트코드 변이 실행 비용이 커 핵심 금융·보안·캐시·통계 28개 클래스 패턴에 집중 적용한다.
- **공식 문서 루트**: [https://www.jacoco.org/jacoco/trunk/doc/](https://www.jacoco.org/jacoco/trunk/doc/)
- **오픈소스 저장소 (고정 기준 `v0.8.16`)**: [https://github.com/jacoco/jacoco](https://github.com/jacoco/jacoco)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | jacocoTestCoverageVerification 규칙 및 pitest mutationThreshold=80(핵심 정산·아웃박스 클래스) |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | ./gradlew check pitest 실행 및 XML 리포트 아티팩트 업로드 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **JaCoCo 바이트코드 프로브 계측 원리** | [바로가기](https://www.jacoco.org/jacoco/trunk/doc/flow.html) | 클래스 로드 시 제어 흐름 그래프 분기점에 boolean 프로브를 삽입해 실행된 명령·분기 측정 |
| **PITest 변이 테스트 (Mutation Testing)** | [바로가기](https://pitest.org/quickstart/mutators/) | 조건 반전·산술 치환 변이체를 바이트코드에 주입하고 테스트가 변이체를 실패(Kill)시키는지 측정 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **JaCoCo Analyzer 바이트코드 커버리지 분석기** | [소스 코드 보기](https://github.com/jacoco/jacoco/blob/v0.8.16/org.jacoco.core/src/org/jacoco/core/analysis/Analyzer.java#L48-L78) | 실행된 프로브 배열과 .class 제어 흐름을 역매핑해 줄·분기 커버리지 트리를 산출 |
| **PITest GregorMutater 바이트코드 변이 생성기** | [소스 코드 보기](https://github.com/hcoles/pitest/blob/1.31.0/pitest/src/main/java/org/pitest/mutationtest/engine/gregor/GregorMutater.java#L44-L74) | ASM ClassVisitor로 대상 메서드의 바이트코드 명령을 치환해 변이체 클래스를 생성 |

---

## Grafana k6 (`k6 (Go 기반 부하 엔진)`)

- **분류 · 역할**: `성능 · 무중단 부하 검증` — 웹훅 대량 수집·24만 행 키셋 원장 조회·롤아웃 무중단 스모크 부하 시나리오 및 p95/오류율 임계치 검증
- **왜 사용했는가 (Why)**: HikariCP pool=4 포화 부하 차단(503), 120 RPS 혼합 트래픽 대사 0원 유지, A/A 통계 건전성, 무중단 배포 스모크를 실부하로 계측하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: loadtest/k6/*.js 시나리오로 로컬 실스택과 원격 Cloud Run(synthetic-traffic.yml)에 부하를 인가해 p95·오류율 임계치를 검증한다.
- **한계 · 대가 (Limit)**: 단일 부하 생성기 환경에서는 대규모 다지역 분산 DDoS 특성까지 재현하지 못하며, 운영 부하 테스트는 저용량 제한으로 실행한다.
- **공식 문서 루트**: [https://grafana.com/docs/k6/latest/](https://grafana.com/docs/k6/latest/)
- **오픈소스 저장소 (고정 기준 `006583cf0feebccbb106a05ef3ea705759b4be00`)**: [https://github.com/grafana/k6](https://github.com/grafana/k6)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`loadtest/k6/webhook-ingestion-load.js`](../../loadtest/k6/webhook-ingestion-load.js) | 고동시성 HMAC 서명 배달 웹훅 수집 부하 스크립트 |
| [`loadtest/k6/ledger-keyset-query-load.js`](../../loadtest/k6/ledger-keyset-query-load.js) | 키셋 페이지네이션 원장 조회 지연 실측 스크립트 |
| [`loadtest/k6/zero-downtime-smoke.js`](../../loadtest/k6/zero-downtime-smoke.js) | 롤아웃 중 HTTP 5xx 0건 무중단 스모크 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **k6 Executors (가상 사용자 스케줄링)** | [바로가기](https://grafana.com/docs/k6/latest/using-k6/scenarios/executors/) | Go 고루틴 위에서 내장 JS 런타임(goja)으로 수천 개 가상 사용자를 저오버헤드로 스케줄링 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **k6 RampingVUs 실행기 (ramping_vus.go)** | [소스 코드 보기](https://github.com/grafana/k6/blob/006583cf0feebccbb106a05ef3ea705759b4be00/lib/executor/ramping_vus.go#L27-L57) | 단계별(stages) 목표 가상 사용자 곡선에 따라 고루틴 풀을 동적으로 증감시키는 스케줄러 |
