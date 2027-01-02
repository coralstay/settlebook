---
title: Settlebook 지속적 통합·배포 파이프라인 및 주간 코드 리뷰 운영 가이드
description: 'settlebook 지속적 통합·전달 파이프라인, 보안·비용 게이트, Cloud Build 릴리즈, 매주 월요일 기계 실측 리포트 및 개인 구독 기반 GitHub Copilot 코드 리뷰 동작 방식 운영 가이드'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-14'
updated_date: '2027-01-02'
---

# 지속적 통합·배포 파이프라인 및 주간 코드 리뷰 운영 가이드 (`settlebook`)

이 문서는 `settlebook` 저장소에 구성된 모든 `GitHub Actions` 워크플로, `Google Cloud Build`(`cloudbuild.yaml`) 릴리즈 파이프라인, `Dependabot` 정책, 그리고 매주 월요일 자동 실행되는 기계 실측 리포트와 `GitHub Copilot(깃허브 코파일럿)` 파일 기반 코드 리뷰의 동작 원리와 운영 절차를 정리합니다. 4대 황금 신호·`99.5%` SLO·오류 예산 배포 동결 정책·데이터 보존 및 재해 복구 훈련 기준은 [SRE 운영 기준 명세서](../reference/SRE_OPERATIONS_STANDARD.md)를 참조합니다.

---

## 1. 브랜치 전략: 확장형 트렁크 기반 개발 (`Scaled Trunk-Based Development`)

이 저장소는 `trunkbaseddevelopment.com`과 Google Cloud `DORA (DevOps Research and Assessment)` 표준에 따라 **단일 영구 트렁크(`main`) + 단기 브랜치 + Pull Request (풀 리퀘스트) 자동 게이트 + `Squash and merge (스쿼시 병합)`** 전략을 사용합니다.

| 항목 | 적용 규칙 (GitHub 서버 측 강제 포함) |
| :--- | :--- |
| **영구 브랜치** | `main` 단 1개 (`develop` 장기 통합 브랜치 미사용, 항상 배포 가능 상태 유지) |
| **단기 작업 브랜치** | `feat/*`, `fix/*`, `chore/*`, `docs/*`, `dependabot/*`, `chore/weekly-*`, `chore/release-*` — **수명 수 시간~최대 1~2일** 목표, 소규모 배치로 자주 통합 |
| **병합 방식** | **`Squash and merge` 전용** (`allow_squash_merge: true`, `allow_merge_commit: false`, `allow_rebase_merge: false`, `required_linear_history: true`, `allow_auto_merge: true`) |
| **브랜치 정리** | 병합 직후 단기 브랜치 자동 삭제 (`delete_branch_on_merge: true`) |
| **보호 및 무결성** | `main` 필수 상태 검사 8종(`Backend`, `Frontend`, `Infrastructure & Security`, `Secret Scan`, `IaC/Container CVE`, `SonarQube`, `Source Header`, `Terraform Cost Policy & Infracost ($10 Net Cash Gate)`) · 병합 전 최신화(`strict: true`) · 관리자 우회 차단(`enforce_admins: true`) · 서명 커밋 필수(`required_signatures: true`) · 모든 외부 GitHub Actions 40자리 불변 커밋 `SHA` 고정 · 강제 푸시/삭제 차단 |
| **릴리스 및 구버전 핫픽스** | **배포 버튼은 사람이 직접 실행(지속적 전달, `workflow_dispatch` 전용)** — [`coralstay/canary-rollout-lab`](https://github.com/coralstay/canary-rollout-lab) 40자리 불변 커밋 해시 고정 엔진 연동: [`deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml)(`dev` 0% 프리뷰, `prod` 카나리 1단계 `1%` 개방, 또는 `prod` 블루-그린 `0% green` 스테이징) → [`rollout-control.yml`](../../.github/workflows/rollout-control.yml)(빌드 없이 10~20초 고속 `advance` `1%→5%→25%→50%→100%` / `promote` / 블루-그린 `cutover-green`·`abort-green` / 비상 수동 `rollback`) + [`canary-watchdog.yml`](../../.github/workflows/canary-watchdog.yml)(카나리 활성 중 30분 주기 자동 감시·롤백). 선택적 `Google Kubernetes Engine` 모드는 [`cd-image-release.yml`](../../.github/workflows/cd-image-release.yml)을 유지합니다. 데이터베이스 변경은 확장-전환-축소(Expand-and-Contract) 정적 차단(`S05`)과 `Flyway *:future`(`S06`)를 강제합니다. |

---

## 2. 전체 자동화 파이프라인 한눈에 보기

```mermaid
flowchart TD
    PR["풀 리퀘스트 · main 푸시"] --> CI["ci.yml (Java 25 9계층 검증 · Next.js · Terraform · Helm · Gitleaks · Trivy)"]
    PR --> SEC["security.yml (Gitleaks · npm audit · Checkov · 컨테이너 3종 Trivy · SARIF · CycloneDX)"]
    PR --> SONAR["sonar.yml (임시 SonarQube 품질 게이트: Java 25 + JaCoCo + TypeScript)"]
    PR --> COST["cost.yml (정적 비용 가드 · 단가 테스트 · Infracost 월 실부담 $10 상한)"]

    MANUAL["사람 수동 배포 버튼 (workflow_dispatch: dev / prod)"] --> CR["deploy-cloudrun.yml (ci.yml 재호출 -> 이미지 3종 CVE 차단 -> SLSA 증명 -> Cloud Run dev 프리뷰 또는 prod 무중단 전환)"]
    MANUAL_GKE["선택 GKE 배포 (workflow_dispatch)"] --> CD["cd-image-release.yml (Helm 태그 릴리스 PR -> Argo CD)"]

    DAILY["매일 03:00 한국 표준시 (18:00 협정 세계시)"] --> SEC

    MON0900["매주 월요일 09:00 한국 표준시"] --> DEP["dependabot.yml (Gradle · npm · Docker · Terraform · Actions)"]
    MON0900 --> WREP["weekly-report.yml (기계 실측 리포트 -> docs/reports/ 풀 리퀘스트)"]
    MON0915["매주 월요일 09:15 한국 표준시"] --> WOPS["weekly-ops-report.yml (라이브 가용성·TLS·단가·공급망 -> docs/ops-reports/ 풀 리퀘스트)"]
    MANUAL_REV["수동 감사 실행 (workflow_dispatch)"] --> WREV["weekly-copilot-review.yml (증분·스냅샷 읽기 전용 리뷰 -> docs/reviews/ 풀 리퀘스트)"]
```

---

## 3. 워크플로 및 자동화 구성 전체 표

| 구성 파일 | 트리거 · 주기 | 핵심 검증·처리 단계 | 산출물 · 반영 방식 | 필요 비밀값 · 저장소 변수 |
| :--- | :--- | :--- | :--- | :--- |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | `main` 대상 풀 리퀘스트, `main` 푸시, `workflow_call` | ① `backend-verify`: `Java 25`, `./gradlew check pitest` (9계층·고급 반증 검증: `JUnit`·`jqwik`·`ArchUnit 54규칙`·`Testcontainers`·`Checkstyle`·`JaCoCo`·`PITest >= 90%`) 및 실행 요약 게시<br>② `frontend-verify`: `Node.js 24`, `npm ci`, `npm run lint`, `Vitest` (`fast-check` 포함), `npm run build`<br>③ `infra-and-security`: `Terraform fmt/validate/test(16건)` + `tflint` + 오프라인 `$10` 비용 가드레일, `Helm` 차트 3종 린트, `Gitleaks`, `docs/reports/` 무결성 대조(`--check`), `docsync check --strict`, `scripts/docs/build_site.py --check --strict --json`, `Trivy` 설정 취약점 차단(`HIGH`/`CRITICAL`) | `backend-verification-reports`, `frontend-vitest-report`, `verification-reports-raw` 아티팩트 및 실행 요약 출력 | 기본 `GITHUB_TOKEN` |
| [`.github/workflows/security.yml`](../../.github/workflows/security.yml) | `main` 대상 풀 리퀘스트, `main` 푸시, 매일 03:00 한국 표준시(`0 18 * * *`), 수동 실행 | ① `secret-and-sast`: 전체 이력 `Gitleaks`, 프론트엔드 `npm audit --audit-level=moderate`<br>② `iac-and-container-scan`: `Checkov` 하드 게이트(`dockerfile`·`github_actions`, `soft_fail: false`) + `Trivy` 설정 차단(`Terraform`·`Helm`·`Dockerfile`), 백엔드 실행 `JAR` 및 컨테이너 이미지 3종(`settlebook-api`, `external-simulator`, `settlebook-web`) 빌드 → `Trivy` 취약점 차단(`HIGH`/`CRITICAL`), `SARIF` 3종 보안 탭 업로드, `CycloneDX` 소프트웨어 자재 명세서 3종 생성 | GitHub Security `SARIF` 경고 3종, `container-sbom-cyclonedx` 아티팩트 | 기본 `GITHUB_TOKEN` |
| [`.github/workflows/codeql.yml`](../../.github/workflows/codeql.yml) | `main` 대상 풀 리퀘스트, `main` 푸시, 주간 스케줄, 수동 실행 | 4개 언어(`java-kotlin`, `javascript-typescript`, `python`, `actions`) `security-extended` 정적 애플리케이션 보안 분석(SAST) 수행 및 `SARIF` 업로드 | GitHub Code Scanning `SARIF` 경보 | 기본 `GITHUB_TOKEN` (`security-events: write`) |
| [`.github/workflows/sonar.yml`](../../.github/workflows/sonar.yml) | 풀 리퀘스트, 수동 실행 | 임시 `PostgreSQL 17` + `SonarQube Community` 서비스 컨테이너 기동, `Java 25` 바이트코드 및 `JaCoCo XML` 커버리지 생성 후 `sonar-scanner-cli` 품질 게이트 대기 | 품질 게이트 통과/차단 | 없음 (매 실행마다 임시 관리자 비밀번호·토큰 자동 생성) |
| [`.github/workflows/cost.yml`](../../.github/workflows/cost.yml) | `infra/terraform/**`·`infracost.yml`·`infracost-usage.yml`·`scripts/infra/live_pricing.py`·`scripts/infra/test_live_pricing.py` 변경 풀 리퀘스트/`main` 푸시, 수동 실행 | 오프라인 정적 비용 가드레일(`infra/terraform/check_cost_guardrails.py`: 서버리스 `min_instance_count=0`·`cpu_idle=true`·`max_instances<=3`·VPC 커넥터 금지 + Cloud SQL `db-f1-micro`/단일 존 가드) 및 `scripts/` 단위 테스트 항상 실행 → 인증 토큰 존재 시 `Infracost` v2 또는 v0.10 실행 후 월 정가 `<= $20.00` · 크레딧 차감 실부담 `<= $10.00 USD` 강제 | `$GITHUB_STEP_SUMMARY` 요약표 및 멱등 풀 리퀘스트 비용표 코멘트, 상한 초과 시 차단 | 선택: `INFRACOST_CLI_AUTHENTICATION_TOKEN` 또는 `INFRACOST_API_KEY` |
| [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | 수동 실행(`workflow_dispatch`, `deploy_env: dev \| prod`, `deploy_strategy: canary \| blue-green`, `target_tier`, `canary_steps: 1,5,25,50`, `main` 전용) | ① `ci.yml` 재호출 통과 필수<br>② 3종 컨테이너 빌드 → `Trivy` 취약점 차단 → `CycloneDX` 자재 명세서 → `@sha256:` 다이제스트 푸시 → `SLSA v1.0` 출처 증명<br>③ `dev`: 0% 격리 프리뷰 태그 배포(`spec.template` 자동 복원) / `prod` `canary`: `simulator → api → web` 카나리 1단계(`1%`) 개방 / `prod` `blue-green`: `0%` `green` 태그 스테이징 + 15건 합성 프로브 및 실패 시 자동 정리(`S11`) | `release-sbom-cyclonedx-cloudrun`, `SLSA` 증명 3종, `dev` 프리뷰 또는 `prod` 카나리/블루-그린 스테이징 요약 | 필수 비밀값: `GCP_PROJECT_ID`, `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_DEPLOYER_SERVICE_ACCOUNT` |
| [`.github/workflows/rollout-control.yml`](../../.github/workflows/rollout-control.yml) | 수동 실행(`workflow_dispatch`, `action: status \| advance \| promote \| cutover-green \| rollback \| abort-green`, `tier: web \| api \| simulator \| all-sequential`) | 빌드 없이 10~20초 만에 Cloud Run 3계층 상태 조회(`green` 태그 포함), 카나리 단계 전진·승격, 블루-그린 일괄 전환(`cutover-green`), `green` 스테이징 폐기(`abort-green`), 비상 수동 롤백(`prev-stable=100`) 수행 | `$GITHUB_STEP_SUMMARY` JSON·전환 결과 | 필수 비밀값: `GCP_PROJECT_ID`, `GCP_WORKLOAD_IDENTITY_PROVIDER`, 상태=`GCP_DRIFT_SERVICE_ACCOUNT` / 승격·전환=`GCP_DEPLOYER_SERVICE_ACCOUNT` / 비상롤백·폐기=`GCP_ROLLBACK_SERVICE_ACCOUNT` |
| [`.github/workflows/canary-watchdog.yml`](../../.github/workflows/canary-watchdog.yml) | 매 30분 스케줄(`*/30 * * * *`), 수동 실행 | 3계층 카나리 비활성 시 3초 만에 종료; 활성 카나리가 있으면 `stable` 대 `canary` 지표 및 읽기 전용 프로브 대조 → 이상 시 즉시 `stable=100` 자동 롤백 및 권한 분리 하류 잡(`notify-incident`)으로 중복 방지 `SEV-2` 인시던트 이슈·선택 웹훅 발행 | `$GITHUB_STEP_SUMMARY` 워치독 판정, 이상 시 GitHub Issue(`incident`·`SEV-2`) | 필수 비밀값: `GCP_PROJECT_ID`, `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_ROLLBACK_SERVICE_ACCOUNT` (선택: `ALERT_WEBHOOK_URL`) |
| [`.github/workflows/ab-guardrail-watchdog.yml`](../../.github/workflows/ab-guardrail-watchdog.yml) | 주기 스케줄, 수동 실행 | 테넌트별 OpenFeature A/B 실험 전환율·표본 비율 불일치(SRM)·Web Vitals 가드레일을 평가([`scripts/ops/evaluate_ab_guardrail.py`](../../scripts/ops/evaluate_ab_guardrail.py))하고 이상 시 자동 중단·알림 | `$GITHUB_STEP_SUMMARY` 가드레일 판정 및 아티팩트 | 기본 `GITHUB_TOKEN` |
| [`.github/workflows/drift-check.yml`](../../.github/workflows/drift-check.yml) | 매일 09:30 한국 표준시(`30 0 * * *`), 수동 실행 | 원격 Terraform 상태 읽기 전용 드리프트 탐지(`plan -detailed-exitcode -lock=false`) 및 `scripts/ops/check_deploy_status.py` 고아 과금 자원 감사(자동 적용 금지) → 권한 분리 하류 잡(`notify-incident`)으로 실패 시 인시던트 이슈·선택 웹훅 발행, 정상 복귀 시 `[AUTO-RECOVERED]` 기록 | `$GITHUB_STEP_SUMMARY` 드리프트·감사 요약, 이상 시 GitHub Issue(`incident`) | 필수 비밀값: `GCP_PROJECT_ID`, `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_DRIFT_SERVICE_ACCOUNT`, `GCP_BILLING_ACCOUNT_ID` (선택: `GCP_ALERT_EMAIL`, `GCP_ALERT_WEBHOOK_URL`, `ALERT_WEBHOOK_URL`) |
| [`.github/workflows/terraform-ref-rollback.yml`](../../.github/workflows/terraform-ref-rollback.yml) | 수동 실행(`workflow_dispatch`, `target_ref: infra-prod-YYYYMMDD-N`, `allow_non_protected_destroy`) | 대상 인프라 서명 태그를 격리 디렉터리에 체크아웃해 읽기 전용 WIF로 `terraform plan -lock=false` 및 `scripts/infra/check_terraform_plan_safety.py`(보호 자원 삭제 차단)를 평가(자동 적용 금지) | `$GITHUB_STEP_SUMMARY` 롤백 안전성 판정 및 로컬 적용 명령 안내 | 필수 비밀값: `GCP_PROJECT_ID`, `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_DRIFT_SERVICE_ACCOUNT`, `GCP_BILLING_ACCOUNT_ID` |
| [`.github/workflows/synthetic-traffic.yml`](../../.github/workflows/synthetic-traffic.yml) | 6시간 주기(`15 1,7,13,19 * * *` → `heartbeat`), 매주 일요일 03:30 KST(`30 18 * * 6` → `retention-maintenance`), 수동 실행(`heartbeat \| canary-fill \| retention-maintenance \| k6-* \| chaos-drill`) | `scripts/ops/run_synthetic_traffic.py` 또는 `SHA-256` 검증된 `k6 v2.4.0`(`loadtest/k6/*`)으로 실제 업무 웹훅·키셋 조회·3자 대사·주간 보존 정리(`POST /api/v1/admin/maintenance/retention`)·카나리 모수 충전·회계 503 장애 훈련 및 강제 원복 수행 → 권한 분리 하류 잡(`notify-incident`)으로 실패 시 `SEV-2` 인시던트 이슈·복구 기록 자동화 | `$GITHUB_STEP_SUMMARY` 실측표, `synthetic-result.json` 아티팩트, 이상 시 GitHub Issue(`incident`·`SEV-2`) | 기본 `GITHUB_TOKEN` (선택: `ALERT_WEBHOOK_URL`, GCP OIDC 미사용) |
| [`.github/workflows/cd-image-release.yml`](../../.github/workflows/cd-image-release.yml) | 수동 실행(`workflow_dispatch`, 대상 환경 `deploy_env`, `main` 브랜치·`production` 환경 승인 전용, 선택 `deploy_mode=gke`용) | ① `ci.yml` 재호출 전체 통과 필수 및 `refs/heads/main` 분기 가드<br>② `Java 25` 실행 `JAR` 빌드 + `Google Cloud` 워크로드 신원 연합(`OpenID Connect`) 무키 인증<br>③ 컨테이너 3종 불변 태그(`:GITHUB_SHA`) 빌드 → `Trivy` 취약점 차단 → `CycloneDX` 소프트웨어 자재 명세서 → `Artifact Registry` 푸시 → `SLSA v1.0` 빌드 출처 증명<br>④ 허용 목록 검증된 `deploy_env` 기준 `deploy/helm/*/values-${DEPLOY_ENV}.yaml` 태그 갱신 릴리스 Pull Request 생성 및 병합 후 적용용 `Helm` 업그레이드 명령 요약 출력(`Argo CD` 설치 시 자동 동기화 연계) | `release-sbom-cyclonedx` 아티팩트, `SLSA` 증명 3종, `chore/release-prod-helm-tags` GitOps 릴리스 Pull Request | 필수 비밀값: `GCP_PROJECT_ID`, `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_DEPLOYER_SERVICE_ACCOUNT` |
| [`cloudbuild.yaml`](../../cloudbuild.yaml) | `Google Cloud Build` 트리거 또는 수동 제출 | `Gradle` 실행 `JAR` 빌드 → 이미지 3종 빌드·`Artifact Registry` 푸시 → `Google Cloud Deploy` 릴리즈(`rel-${SHORT_SHA}`, `skaffold.yaml`) 생성 | `Google Kubernetes Engine` 배포 릴리즈 | `Google Cloud` 서비스 계정 권한 |
| [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml) | 매주 월요일 09:00 한국 표준시(`0 0 * * 1`), 수동 실행 | 백엔드 9계층 전체 검증(`./gradlew check pitest`), 프론트엔드·`Terraform`·`Helm`·`gitleaks`·`trivy`·`actionlint` 실측 후 `scripts/reports/generate_verification_reports.py`, `docsync sync`, `scripts/docs/build_site.py` 실행 및 `--check --strict --json` 무결성 검증 | `docs/reports/`, `docs/docsync/`, `docs/badges/`, `docs/data.{json,js}`, `docs/index.html` 갱신 시 `chore/weekly-verification-report` 브랜치 풀 리퀘스트 생성·갱신 | 기본 `GITHUB_TOKEN` |
| [`.github/workflows/weekly-ops-report.yml`](../../.github/workflows/weekly-ops-report.yml) | 매주 월요일 09:15 한국 표준시(`15 0 * * 1`), 수동 실행 | [`scripts/reports/generate_ops_report.py`](../../scripts/reports/generate_ops_report.py)로 라이브 엔드포인트·`TLS` 만료·보안 헤더·서울 리전 실시간 단가·의존성 공급망·주간 활동·30일 `SLI/SLO` 오류 예산(`sre-slo.json`) 5종을 원시 JSON으로 수집하고 `docsync sync`·`scripts/docs/build_site.py` 및 `--check --strict --json` 무결성 검증 | `docs/ops-reports/`, `docs/docsync/`, `docs/badges/`, `docs/data.{json,js}`, `docs/index.html` 갱신 시 `chore/weekly-ops-report` 브랜치 풀 리퀘스트 생성·갱신 | 기본 `GITHUB_TOKEN` (선택: `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_DRIFT_SERVICE_ACCOUNT`) |
| [`.github/workflows/weekly-adversarial-llm-chaos.yml`](../../.github/workflows/weekly-adversarial-llm-chaos.yml) | 매주 월요일 09:25 한국 표준시(`25 0 * * 1`), 수동 실행 | 2단계 권한 분리 잡: ① `analyze` 잡(`contents: read`, `models: read`)으로 다중 어댑터(외부 OpenAI 호환 API → GitHub Models → Copilot CLI → 오프라인 폴백) 6대 페르소나('이 시스템이 고장나는 순간' + `p6spy-sql-auditor`) 분석·코드 실존 기계 검증(`UNGROUNDED_CLAIM` 격리)·`SHA-256` 봉인 → ② `sync-issues` 잡(`issues: write`)으로 `GROUNDED` + `HIGH`/`CRITICAL` + `UNVERIFIED_HYPOTHESIS` 항목만 중복 제거 이슈(`chaos-adversarial` / `sql-p6spy-anomaly`) 발행 | `adversarial-llm-chaos-report` 아티팩트(`latest.json`, `ADVERSARIAL_REPORT.md`) 및 중복 제거 GitHub Issue | 선택: `LLM_API_BASE_URL`, `LLM_API_KEY`, `LLM_MODEL`, `GITHUB_MODELS_TOKEN`, `COPILOT_GITHUB_TOKEN` (미설정 시 정직한 오프라인 폴백) |
| [`.github/workflows/weekly-email-digest.yml`](../../.github/workflows/weekly-email-digest.yml) | 매주 월요일 09:45 한국 표준시(`45 0 * * 1`), 수동 실행 | 4대 영역 카오스 스위트(`scripts/verification/run_chaos_suite.py --mode fast`)·주간 LLM 적대적 카오스·P6Spy SQL 리포트·피트니스 함수 근거 요약·운영 리포트·검증 리포트·3대 장애 훈련·주간 리뷰·오픈 이슈/PR/보안 경보를 단일 파일로 통합([`scripts/reports/build_weekly_digest_report.py`](../../scripts/reports/build_weekly_digest_report.py))하고 Python 표준 `smtplib`(TLS)로 제목 `settlebook 주간 운영 리포트 및 이슈` 발송([`scripts/reports/send_weekly_report_email.py`](../../scripts/reports/send_weekly_report_email.py)) | `settlebook-weekly-digest` 단일 통합 리포트 아티팩트(Markdown·HTML·JSON) 및 주간 이메일 발송 | 선택: `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`, `REPORT_MAIL_TO` (미설정 시 아티팩트 업로드만 정상 완료) |
| [`.github/workflows/weekly-tech-stack-link-check.yml`](../../.github/workflows/weekly-tech-stack-link-check.yml) | 매주 월요일 09:45 한국 표준시(`45 0 * * 1`), 수동 실행 | [`scripts/docs/generate_tech_stack_docs.py`](../../scripts/docs/generate_tech_stack_docs.py) `--check --verify-links --warn-on-rate-limit`로 66종 기술 공식 문서 HTTP 200·HTML `#앵커`·오픈소스 코드 슬라이스 실측 검증 | `$GITHUB_STEP_SUMMARY` 검증 결과 게시(읽기 전용) | 기본 `GITHUB_TOKEN` |
| [`.github/workflows/weekly-copilot-review.yml`](../../.github/workflows/weekly-copilot-review.yml) | 수동 실행 전용(`workflow_dispatch`; 일상 리뷰는 저장소 규칙 집합 네이티브 Copilot 리뷰로 일원화) | 2단계 권한 분리 잡: ① `review` 잡(`contents: read`, 버전 고정 `@github/copilot@1.0.125`)으로 증분 변경분 읽기 전용 코드 리뷰·검증·아티팩트 업로드 → ② `open-pr` 잡(`contents: write`, `pull-requests: write`, `COPILOT_GITHUB_TOKEN` 미접근)으로 아티팩트 재검증 후 풀 리퀘스트 생성 | `docs/reviews/weekly/YYYY-MM-DD.md`·`docs/reviews/LATEST.md`를 `chore/weekly-copilot-review` 브랜치 풀 리퀘스트로 생성·갱신 | 필수 비밀값: `COPILOT_GITHUB_TOKEN` (개인 구독 세분화 개인 접근 토큰, `review` 잡에만 주입) |
| [`.github/dependabot.yml`](../../.github/dependabot.yml) | 매주 월요일 09:00 한국 표준시 | `gradle(/backend)`, `npm(/frontend)`, `docker`(3개 경로), `terraform(/infra/terraform)`, `github-actions` 5개 생태계 묶음 업데이트 | 생태계별 그룹 풀 리퀘스트 자동 생성 | 없음 |

---

## 4. 주간 GitHub Copilot 파일 기반 코드 리뷰 동작 방식

### 4.1 기계 실측 리포트와 분리한 이유 (`Why · How · Verify · Limit`)

- **왜 분리했는가**: `weekly-report.yml`은 `JUnit`·`PIT`·`JaCoCo`·`Trivy` 같은 **결정적 기계 실측(`docs/reports/`)**을 담당하며 `SHA-256` 무결성 검증(`--check`)과 연결됩니다. 반면 코파일럿 코드 리뷰는 **비결정적 대규모 언어 모델(Large Language Model) 정성 리뷰**이므로, 일상 코드 리뷰는 저장소 규칙 집합(`coralstay-main-standard`)의 네이티브 Pull Request Copilot 리뷰로 일원화하고 파일 기반 아카이브 리뷰는 `workflow_dispatch` 수동 감사 워크플로·별도 브랜치(`chore/weekly-copilot-review`)·별도 디렉터리(`docs/reviews/`)로 분리해 토큰 만료나 요청 한도 초과가 기계 실측 리포트에 영향을 주지 않게 했습니다.
- **어떻게 동작하는가**:
  1. `actions/checkout@v7.0.1`(`fetch-depth: 0`)으로 전체 커밋 이력을 내려받습니다.
  2. `COPILOT_GITHUB_TOKEN` 비밀값 존재 여부를 선행 검사합니다(미설정 시 실행 요약에 설정 안내를 남기고 실패).
  3. [`scripts/ci/weekly_copilot_review.py`](../../scripts/ci/weekly_copilot_review.py)가 `docs/reviews/weekly/*.md` 중 최신 파일의 기계 판독 메타데이터(`<!-- copilot-review-meta: {...} -->`)에서 직전 `head_commit`을 읽어 이번 비교 기준(`base_commit`)으로 삼습니다. 최초 실행이라 이전 파일이 없으면 최근 7일 커밋 범위의 직전 부모(또는 빈 트리)를 기준으로 삼습니다.
  4. 아래 잡음·순환 경로를 `git diff`에서 제외합니다.
     - `docs/reviews/**` (지난주 리뷰 문서를 다시 리뷰하는 순환 차단)
     - `docs/reports/**`, `references/**`, `**/*.bak`
     - 잠금 파일 및 바이너리·압축 산출물(`uv.lock`, `**/package-lock.json`, `**/pnpm-lock.yaml`, `**/yarn.lock`, `**/*.jar`, `**/*.min.js`, `**/*.min.css`)
  5. 제외 후 변경 파일이 0건이면 코파일럿을 호출하지 않고 정상 종료합니다(요청 한도 절약).
  6. 변경 패치는 기본 `65,000`바이트(전체 프롬프트 `110,000`바이트) 상한 이내로 줄 단위 절단하며, 절단 시 생략 바이트 수를 문서 메타데이터에 명시합니다.
  7. [`copilot-instructions.md`](../../.github/copilot-instructions.md) 지침과 변경분을 전달해 버전 고정된 `@github/copilot@1.0.125` 명령줄 도구를 **읽기 전용 잡(`review`, `contents: read`)** 안에서 호출합니다.
     - 허용: `--allow-tool=read`
     - 차단: `--deny-tool=write`, `--deny-tool=shell`, `--deny-tool=url`, `--deny-tool=memory`, `--deny-tool=read(.env)`
  8. 응답에서 중복 메타데이터 주석을 살균한 뒤 `source-header` 규격 YAML 머리글(`license: Apache-2.0`)과 메타데이터가 포함된 `docs/reviews/weekly/YYYY-MM-DD.md`(같은 날짜에 이미 파일이 있으면 `YYYY-MM-DD-2.md` 순번 할당)로 저장하고, 전체 주차 인덱스 `docs/reviews/LATEST.md`를 갱신합니다.
  9. `review` 잡에서 `python3 scripts/ci/weekly_copilot_review.py --check`와 `docs/reviews/` 외부 무변경 가드를 통과하면 결과물을 `weekly-copilot-reviews` 아티팩트로 업로드합니다. 이후 별도 `open-pr` 잡(`contents: write`, `pull-requests: write`, `COPILOT_GITHUB_TOKEN` 비노출)이 아티팩트를 내려받아 `--check`와 외부 무변경 가드를 재검증한 뒤 `chore/weekly-copilot-review` 브랜치로 푸시해 풀 리퀘스트를 생성하거나 갱신합니다(`dry_run: true`이면 `open-pr` 잡을 건너뜁니다).
- **무엇으로 확인하는가**:
  - 로컬 단위 테스트(`python3 -m unittest discover -s scripts -p "test_*.py" -v`), 정적 검사(`actionlint`, `source-header lint`), 미리보기 실행(`python3 scripts/ci/weekly_copilot_review.py --dry-run`)으로 로직을 검증합니다.
  - 원격에서는 `workflow_dispatch` 1회 수동 실행으로 실제 리뷰 파일과 풀 리퀘스트 생성을 확인합니다.
- **대가와 한계**:
  - **기준 커밋 전진 조건**: 열린 `chore/weekly-copilot-review` 풀 리퀘스트를 `main`에 병합해야 다음 수동 감사 실행(`workflow_dispatch`) 시 그 파일의 `head_commit`이 새 기준점이 됩니다. 병합하지 않고 두면 다음 실행에도 직전 `main` 기준 커밋부터 누적 비교합니다.
  - **대규모 변경 절단**: 비교 범위 변경분이 `65,000`바이트를 넘으면 초과 패치가 절단되며, 대규모 언어 모델 특성상 오탐 가능성은 검토자가 최종 판정합니다.
  - **토큰 만료 관리**: 정기 스케줄은 제거했으므로 60일 비활성 중지 대상은 아니지만, 수동 감사 실행 시점에 `COPILOT_GITHUB_TOKEN` 만료 여부를 확인해야 합니다.

---

## 5. 개인 구독 인증 (`COPILOT_GITHUB_TOKEN`) 및 자동 풀 리퀘스트용 개인 `GitHub App` 설정

이 저장소는 **권한 분리 원칙**에 따라 두 종류의 인증을 완전히 분리해 사용합니다.

### 5.1 주간 코드 리뷰 읽기 전용 인증 (`COPILOT_GITHUB_TOKEN`)
1. GitHub 웹 화면 우측 상단 프로필 → `Settings` → 좌측 하단 `Developer settings` → `Personal access tokens` → `Fine-grained tokens` → `Generate new token`으로 이동합니다.
2. 토큰 이름(예: `coralstay-weekly-copilot-review`)과 만료 기한(예: 90일 또는 180일)을 지정합니다.
3. 권한(`Account permissions`)에서 **`Copilot Requests`** 권한만 활성화하고 토큰을 발급합니다.
4. `settlebook` 저장소의 `Settings` → `Secrets and variables` → `Actions` → `New repository secret`에 `COPILOT_GITHUB_TOKEN`으로 등록합니다(`review` 잡에만 주입됨).

### 5.2 자동 풀 리퀘스트 생성 및 서명 커밋용 개인 `GitHub App` (A안)
`main` 브랜치는 필수 상태 검사 8종과 커밋 서명 강제(`required_signatures: true`)·관리자 우회 차단(`enforce_admins: true`)을 요구하므로, 주간 리포트·운영 리포트·코드 리뷰·GitOps 릴리스 워크플로는 **`actions/create-github-app-token`**과 [`scripts/ci/create_verified_pr_commit.py`](../../scripts/ci/create_verified_pr_commit.py)(`GraphQL createCommitOnBranch`)로 **1시간 유효 일회용 토큰**과 **GitHub 서명 검증(`Verified`) 커밋**을 생성합니다.

1. GitHub `Settings` → `Developer settings` → `GitHub Apps` → `New GitHub App`으로 이동합니다.
   - 이름: 예 `coralstay-weekly-pr-bot` (개인 계정 전용 `Only on this account`, Webhook `Active` 체크 해제)
   - Repository permissions: **`Contents: Read and write`**, **`Pull requests: Read and write`** (2개만 부여)
2. 생성 후 앱 화면에서 **`Client ID`**를 복사하고, 하단 `Private keys`에서 **`Generate a private key`**로 `.pem` 키 파일을 내려받습니다.
3. 좌측 `Install App`에서 본인 계정의 대상 저장소(`pdf-flow-server`, `settlebook`, `coralstay`)에만 선택 설치합니다.
4. 각 저장소의 `Settings` → `Secrets and variables` → `Actions`에 아래 2개 항목을 등록합니다.
   - Variables 탭 → `PR_APP_CLIENT_ID`: 2단계에서 복사한 `Client ID`
   - Secrets 탭 → `PR_APP_PRIVATE_KEY`: 2단계 `.pem` 파일 전문
5. 설정이 끝나면 주간 워크플로와 `cd-image-release.yml`이 연 풀 리퀘스트가 즉시 `Verified` 서명 커밋을 포함하고 `ci.yml`·`security.yml`·`sonar.yml` 필수 검사를 자동 실행합니다(미설정 시 `GITHUB_TOKEN`으로 안전 폴백).

---

## 6. 일상 운영 및 수동 검증 명령

### 원격 수동 실행 (`workflow_dispatch`)

GitHub `Actions` → `Weekly Copilot Code Review` → `Run workflow`에서 아래 입력을 선택할 수 있습니다.

- `review_mode`:
  - `incremental` (기본값): 직전 리뷰 이후(또는 최근 7일) 변경분만 리뷰
  - `full-snapshot`: 저장소 전체 기준 스냅샷 리뷰(최초 점검이나 대규모 재점검 시 사용)
- `base_ref`: 특정 커밋 해시나 태그(예: `HEAD~5`)부터 강제 비교할 때 입력
- `model`: 기본 코파일럿 모델 대신 특정 모델을 지정하고 싶을 때 입력
- `dry_run`: `true` 선택 시 리뷰 파일 생성·`--check` 무결성 검증·아티팩트 업로드까지만 수행하고 풀 리퀘스트는 생략

### 로컬 점검 명령

```bash
# 1. 주간 리뷰 변경 범위·절단 여부·프롬프트 크기 미리보기 (Copilot 호출 없음)
python3 scripts/ci/weekly_copilot_review.py --dry-run

# 2. scripts/ 전체 단위 테스트 (live_pricing + weekly_copilot_review)
python3 -m unittest discover -s scripts -p "test_*.py" -v

# 3. 워크플로 문법 및 파일 헤더 규칙 점검
actionlint .github/workflows/*.yml
source-header lint --strict .

# 4. act로 풀 리퀘스트 푸시 전 로컬 GitHub Actions 잡 사전 검증 (.actrc 자동 적용)
act pull_request -W .github/workflows/ci.yml -j source-header
act pull_request -W .github/workflows/cost.yml -j cost-guardrails

# 5. 실시간 Google Cloud 서버리스 배포 상태·고아 과금 자원(GKE·고정 IP·포워딩 규칙·VPC 커넥터) 0건 일괄 점검
python3 scripts/ops/check_deploy_status.py
python3 scripts/ops/check_deploy_status.py --json

# 6. GitHub main 브랜치 보호 정책(필수 검사 8종·enforce_admins·서명) 드리프트 점검
python3 scripts/ci/check_branch_protection.py
```
