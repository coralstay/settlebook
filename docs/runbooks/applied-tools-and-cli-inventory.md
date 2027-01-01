---
title: Settlebook 적용 도구 및 명령줄 인터페이스(CLI) 인벤토리
description: 'settlebook 저장소에 실제로 적용된 인프라·보안·비용·문서 동기화·장애 훈련·품질 검증 도구, 실행 위치(CI·Makefile·Git 훅), 로컬 실행 명령 및 미적용 도구 사유 총정리'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-01'
---

# 적용 도구 및 명령줄 인터페이스(CLI) 인벤토리 (`settlebook`)

<!-- [왜] 저장소에 실제로 연결되어 동작하는 인프라·보안·비용·문서 동기화·장애 훈련·테스트 도구의 실행 위치와 로컬 명령이 흩어지면 재현과 유지보수 비용이 커지므로 단일 인벤토리 정본을 유지한다. -->
<!-- [동작] IaC·비용·롤백·장애 훈련 도구, 보안·공급망·문서 동기화·린트 도구, 애플리케이션 9계층·고급 검증·부하 도구, 로컬 재검증 명령, 의도적 미적용 도구 사유 5개 절로 정리한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict ., ~/githubs/bin/source-header lint --strict . 및 Makefile 타깃 실행으로 정합성을 확인한다. -->
<!-- [한계] 개별 기술의 공식 문서 절과 오픈소스 원리 퍼머링크 추적은 docs/tech-stack/README.md에 위임한다. -->

이 문서는 `settlebook` 저장소에 **실제로 연결되어 동작하는 모든 검증·보안·비용·문서 동기화·장애 훈련·품질 도구**를 정리한 기준표다. 각 도구가 어떤 `GitHub Actions` 워크플로·`Makefile`·`Git` 훅에서 실행되는지, 로컬에서 어떤 명령으로 재실행하는지, 그리고 일부 도구를 의도적으로 미적용한 사유를 함께 기록한다.

> 각 기술·도구의 **공식 문서 세부 절**과 **오픈소스 구현 원리·예시(고정 커밋/태그 퍼머링크)** 4단 추적은 [기술 스택 · 공식 문서 · 오픈소스 원리 추적 허브](../tech-stack/README.md)를 참고한다.

---

## 1. 코드형 인프라 (`Infrastructure as Code`) · 비용 · 롤백 · 장애 훈련 도구

| 도구 | 역할 | 자동 실행 위치 | 로컬 실행 명령 |
| :--- | :--- | :--- | :--- |
| `terraform` (`1.16.0`) | `fmt -check` · `validate` · 오프라인 `test` (`mock_provider` 16건) · 생명주기 `precondition`/`postcondition` · 연속 검증 `check` 블록 · 읽기 전용 드리프트 감지(`plan -detailed-exitcode -lock=false`) | `ci.yml`, `drift-check.yml`, `terraform-ref-rollback.yml`, `weekly-report.yml` | `make gcp-validate` |
| `tflint` (`0.64.0`) | Terraform 규칙·폐기 문법·미사용 선언 정적 린터([`infra/terraform/.tflint.hcl`](../../infra/terraform/.tflint.hcl)) | `ci.yml` (`terraform-linters/setup-tflint` 40자 SHA 고정) | `tflint --chdir=infra/terraform` |
| `terraform_tag_rollback.py` + `check_terraform_plan_safety.py` | 서명 기준점 태그(`infra-prod-YYYYMMDD-N`) 생성, 격리 `git worktree` 기반 롤백 플랜·적용 및 보호 자원(Cloud SQL·VPC·Secret·WIF) 삭제 차단 3단계 안전성 게이트 | `terraform-ref-rollback.yml` (원격 읽기 전용), 로컬 운영자 CLI | `python3 scripts/terraform_tag_rollback.py tag-baseline --json` |
| `run_outage_resilience_drills.py` | 로컬 Docker Valkey·PostgreSQL 18·`settlebook-api` 프로세스 강제 종료 후 Pub/Sub 원시 버퍼 무유실 복구·3자 대사 `0원` 실측 훈련(`docs/reports/outage-drills/latest.json`) | 로컬 실스택 훈련 | `make outage-drills` |
| `checkov` (`v12`) | `Dockerfile` 및 `GitHub Actions` 워크플로 정적 보안 하드 게이트(`soft_fail: false`) | `security.yml` | `checkov -d . --framework dockerfile,github_actions` |
| `trivy` | Terraform·Docker 설정 취약점(`HIGH,CRITICAL` 차단), 컨테이너 이미지 취약점, `CycloneDX` 소프트웨어 자재 명세서(SBOM) 생성 | `ci.yml`, `security.yml`, `deploy-cloudrun.yml`, `cd-image-release.yml`, `weekly-report.yml` | `make security` |
| `infracost` | Terraform 변경분 월간 클라우드 예상 비용 산출 및 월 정가 `$20 USD` · 실부담 `$10 USD` 상한 검증 | `cost.yml` | `infracost breakdown --config-file=infracost.yml` |
| `check_cost_guardrails.py` | API 키 없이 오프라인으로 `deploy_mode=serverless` · `min_instance_count=0` · `cpu_idle=true` · `max<=2` · `db-f1-micro`/`ZONAL` · `$10` 예산 상한을 강제하는 정적 가드레일 | `ci.yml`, `cost.yml`, `weekly-report.yml` | `make verify-cost` |
| `check_deploy_status.py` | Terraform 상태 밖 고아 과금 자원 5종(클러스터·고정 IP·로드밸런서·커넥터·매분 스케줄러) 및 라이브 HTTPS `/health`·내부 격리 프로브 점검 | `drift-check.yml` | `make deploy-status` |
| `check_prod_cutover_readiness.py` | 상용 전환(Cutover) `.tfvars` 설정 및 보안·고가용성 사전 조건 정적 검증 | 수동 전환 게이트 | `python3 scripts/check_prod_cutover_readiness.py` |
| `canary_rollout.py` (`canary-rollout-lab`) | Cloud Run 3계층(`simulator`·`api`·`web`) 불변 다이제스트 카나리 분할(`1→5→25→50→100%`)·블루-그린 전환·자동 감시·비상 롤백 | `deploy-cloudrun.yml`, `rollout-control.yml`, `canary-watchdog.yml` | `make rollout-status` |
| `live_pricing.py` | 서울 리전(`asia-northeast3`) 실시간 `Google Cloud Billing Catalog API` 단가 및 주문 단위 원가 시뮬레이션 | `weekly-ops-report.yml` | `make pricing` |
| `helm lint` | 선택 레거시 `Google Kubernetes Engine` Helm 차트 3종 문법 검증 | `ci.yml` | `helm lint deploy/helm/settlebook-api -f deploy/helm/settlebook-api/values-prod.yaml` |
| `sql_migration_guard.py` | 파괴적 SQL 마이그레이션 차단(S05) 및 `Flyway *:future` 롤백 내성 검증(S06) | `ci.yml` (`coralstay/canary-rollout-lab` 커밋 SHA 고정) | `make sql-guard` |

---

## 2. 보안 · 공급망 · 문서 동기화 · 린트 품질 도구

| 도구 | 역할 | 자동 실행 위치 | 로컬 실행 명령 |
| :--- | :--- | :--- | :--- |
| `gitleaks` | 커밋 이력·작업 트리 비밀 유출 탐지 (`.gitleaks.toml`) | `ci.yml`, `security.yml`, `weekly-report.yml`, `.githooks/pre-push` | `make security` |
| `actionlint` (+ `shellcheck`) | `GitHub Actions` 워크플로 19종 문법·표현식·내장 셸 스크립트(`shellcheck`) 정적 린터 | `ci.yml`, `weekly-report.yml` | `make lint` |
| `ruff` | `scripts/` Python 자동화·검증 CLI 정적 린터 | 로컬 사전 검증 | `ruff check scripts/` |
| `source-header` | YAML 머리말 및 `[왜] [동작] [확인] [한계]` 4절 주석·줄 끝 노트 표식 강제 린터 | `ci.yml`, `.githooks/pre-commit` | `source-header lint --strict .` |
| `docsync` | 원시 XML/JSON 재파싱 단일 사실 원장(`docs/docsync/facts.v1.json`)·배지·`README.md`/`docs/GUIDE.md` 슬롯·상대 링크 엄격 검증 | `ci.yml`, `weekly-report.yml`, `weekly-ops-report.yml` | `make docsync-check` |
| `build_site.py` + `site_data.py` | GitHub Pages 쇼케이스(`docs/data.{json,js}`, `docs/index.html` 정적 폴백 34종) 결정론적 생성 + OWASP ASVS 정적 웹 보안·해부 `#L` 줄 범위·인라인 파일명·`UNCLASSIFIED_ROOT_DOC` 엄격 차단 | `ci.yml`, `weekly-report.yml`, `weekly-ops-report.yml` | `make site && make site-check` |
| `sync_use_cases.py` | 단일 정본(`docs/specs/use-cases/catalog.json`) 기준 `OpenAPI 3.1` 76경로·`Flyway` 27테이블·워크플로 19종·화면 14종 100% 역방향 커버리지 검증 및 12개 수직 슬라이스 문서(`docs/specs/slices/`) 자동 생성 | `ci.yml` (`infra-and-security`) | `make use-cases-sync && make use-cases-check` |
| `sync_fitness_functions.py` | 단일 정본(`docs/specs/fitness-functions/catalog.json`) 기준 7대 영역(스크립트/훅·워크플로·백엔드 품질/검증·TLA+·k6·Terraform·프론트엔드) 100% 역방향 커버리지·워크플로 명령 바인딩·5중 근거 계보 매트릭스 생성·차단 | `ci.yml` (`infra-and-security`) | `make fitness-sync && make fitness-check` |
| `generate_sql_telemetry_report.py` | `P6Spy` 바인딩 파라미터 비노출 JSONL 실행 로그 집계·민감정보 유출 차단·`SHA-256` 봉인 SQL 쿼리·4대 이상 징후 리포트(`docs/reports/sql-telemetry/`) 생성·검증 | `ci.yml` (`infra-and-security`) | `make sql-telemetry-check` |
| `run_llm_adversarial_chaos.py` | 다중 LLM 어댑터(외부 OpenAI 호환 API·GitHub Models·Copilot CLI) 6대 페르소나('이 시스템이 고장나는 순간' + `p6spy-sql-auditor`) 적대적 분석·환각 격리(`UNGROUNDED_CLAIM`)·`SHA-256` 봉인·중복 제거 이슈 생성 | `ci.yml`, `weekly-adversarial-llm-chaos.yml` | `make llm-chaos-check` |
| `code_doc_impact_guard.py` + `doc_dedup_guard.py` | 코드 단일 정본 기준 리빙 문서 내 코드 경로·상대 링크 실존 검증, PR 코드-문서 동반 갱신 가드, 폐기 수치·구 경로·다중 파일 중복 블록 차단 | `ci.yml` (`infra-and-security`) | `make ssot-doc-check` |
| `check_openapi_compat.py` | OpenAPI 3.1(JSON Schema 2020-12) 요청·응답 공변/반공변 하위 호환성(Breaking Change) 자동 Diff 게이트 및 명시 허용 목록 검증 | `ci.yml` (`infra-and-security`) | `make openapi-compat-check` |
| `run_chaos_suite.py` | `Chaos Toolkit` 오픈 명세 기반 4대 영역 20종 카오스 실험 실행, 위험 범위 가드, `SHA-256` 무결성 봉인 검증 | `ci.yml`, `weekly-email-digest.yml` | `make chaos-check` |
| `build_weekly_digest_report.py` + `send_weekly_report_email.py` | 운영·검증·카오스 20종·LLM 적대적 분석·P6Spy SQL 리포트·피트니스 근거·3대 장애 훈련·주간 리뷰·오픈 이슈 단일 파일 통합 및 Python 표준 `smtplib`(TLS) 이메일 발송(`settlebook 주간 운영 리포트 및 이슈`) | `weekly-email-digest.yml` | `make weekly-digest-test` |
| `verify_formal_invariants_z3.py` (`Z3 5.5.0`) | `SecurityConfig`·18개 컨트롤러 코드 추출 RBAC 행렬(6정리)·쿠폰/누진 로열티·회계 기간 마감·Tier 0 `$10` 비용/커넥션 불변식 10종 `UNSAT` 기호 검증 | `ci.yml` (`infra-and-security`) | `make formal-check` |
| `verify_tla_protocol.py` (`TLA+ TLC v1.8.0`) | `PubSubOutboxVoucherProtocol.tla`(84,961상태) + `OrderRefundReconciliationPeriodProtocol.tla`(83,171상태) 2종 전수 모델 검사 + Java 추적 대조 | `ci.yml` (`infra-and-security`, `backend-verify`) | `make formal-check` |
| `generate_tech_stack_docs.py` | 66종 기술 스택 정본(`docs/tech-stack/catalog.json`) `Why · Where · How · Limit` 4축 1:1 마크다운 생성, 매니페스트 역방향 커버리지 및 주간 외부 링크·앵커·오픈소스 코드 슬라이스 실측 | `ci.yml` (오프라인), `weekly-tech-stack-link-check.yml` (주간 라이브) | `make tech-stack-check` |
| `SonarQube` | 임시 `SonarQube Community` 컨테이너로 Java 25(`JaCoCo` 연동) 및 TypeScript 정적 분석·품질 게이트 검증 | `sonar.yml` | `gh workflow run sonar.yml -R coralstay/settlebook` |
| `npm audit` | 프론트엔드 의존성 `MODERATE/HIGH/CRITICAL` 취약점 검사 | `security.yml`, `weekly-ops-report.yml` | `cd frontend && npm audit --audit-level=moderate` |
| `check_license_policy.py` | Gradle 런타임 의존성·npm 잠금 파일·컨테이너 `CycloneDX` 소프트웨어 자재 명세서 대상 오픈소스 라이선스 정책 강제 | `ci.yml`, `security.yml`, `deploy-cloudrun.yml`, `cd-image-release.yml` | `python3 scripts/check_license_policy.py --root-license LICENSE --npm-lockfile frontend/package-lock.json` |
| `check_branch_protection.py` | GitHub `main` 브랜치 보호 정책(필수 검사·관리자 강제·커밋 서명) 드리프트 점검 | 수동 점검 | `make branch-protection-check` |
| `actions/attest-build-provenance` | 컨테이너 이미지 다이제스트 대상 `SLSA v1.0` 빌드 출처 증명 | `deploy-cloudrun.yml`, `cd-image-release.yml` | 릴리스 워크플로 자동 실행 |
| `Dependabot` | Gradle · npm · Docker · Terraform · `GitHub Actions` 5개 생태계 주간 업데이트 | `.github/dependabot.yml` | 자동 풀 리퀘스트 생성 |

---

## 3. 애플리케이션 테스트 · 고급 반증 · 부하 검증 도구

| 영역 | 도구 | 역할 | 로컬 실행 명령 |
| :--- | :--- | :--- | :--- |
| **백엔드 (Java 25)** | `JUnit 5` · `ArchUnit` · `jqwik` · `Testcontainers` (PostgreSQL 18 + Valkey 8 + Pub/Sub) · `Checkstyle` (`CC<=7`) · `JaCoCo` · `PITest` (`>= 90%`) | 9계층 검증 + ArchUnit 54규칙(시뮬레이터 8규칙) + 속성 기반·`ActionChain` 상태 머신·메타모픽·독립 오라클/PG 18 SQL 차분·15단계 증분·집합론적 1원 오차 증명(`ZeroOneKrwSetTheoreticProofTest`) | `./backend/gradlew -p backend check pitest` |
| **프론트엔드 (Next.js 16)** | `ESLint` (`TS<=7`/`TSX<=8`) · `TypeScript` · `Vitest` · `fast-check` v5 · `Playwright` | 린트(경고 0건)·타입 검사·단위/속성/차분/증분 검증·아키텍처 19규칙·프로덕션 빌드·브라우저 오일러 종단 테스트 | `npm --prefix frontend run verify && npm --prefix frontend run test:e2e` |
| **부하 검증** | `k6` | 용량 램프(`settlement-capacity-ramp.js`)·캐싱/스탬피드(`caching-and-coalescing-capacity.js`)·원장 키셋(`ledger-keyset-query-load.js`)·무중단 스모크(`zero-downtime-smoke.js`) | `k6 run loadtest/k6/zero-downtime-smoke.js` |

---

## 4. 자주 쓰는 로컬 재검증 명령 모음

```bash
# 1. 인프라(Terraform 포맷·유효성·오프라인 목 단위 테스트 16건·tflint·비용 가드레일) 일괄 검증
make gcp-validate

# 2. 워크플로(actionlint) · 소스 헤더(source-header --strict) · Python ruff 린트
make lint && ruff check scripts/

# 3. 비밀 유출(gitleaks) · 인프라/도커 정적 보안(trivy config)
make security

# 4. 오프라인 비용 가드레일 + scripts/ 전체 단위 테스트
make verify-cost

# 5. 문서·교안·기술 스택·리포트·유즈케이스·정형 검증 엄격 동기화 일괄 검증
make site-check && make docsync-check && make tech-stack-check && make use-cases-check && make formal-check && make report-check && make ops-report-check

# 6. 실운영 Cloud Run · Cloud SQL · 고아 과금 자원 5종 · 라이브 HTTPS 격리 일괄 점검
make deploy-status

# 7. 로컬 3대 장애(Valkey · PostgreSQL 18 · WAS) 실스택 강제 종료 훈련
make outage-drills
```

---

## 5. 의도적으로 미적용한 도구 및 사유

| 도구 | 미적용 사유 |
| :--- | :--- |
| `conftest` (`Open Policy Agent` Rego) | `terraform test` (16건) + `check_cost_guardrails.py` + `check_terraform_plan_safety.py` + `trivy config`가 이미 정책 불변식을 검증하므로 별도 Rego 정책 중복 관리를 피함 |
| `terraform-docs` | 변수·출력 문서 자동 생성이 필수가 아니므로 필요 시 도입 |
| `sqlfluff` | `sql_migration_guard.py`(파괴적 SQL 차단)와 실제 PostgreSQL 18 `Flyway` + `jOOQ` 코드 생성이 스키마·구문을 검증 중 |
| `kubeconform` | Kubernetes 리소스를 순수 매니페스트 대신 Helm 차트로 관리하므로 `helm lint` 사용 |
| `vulture` | 보조 Python 스크립트는 `ruff`와 `scripts/test_*.py` 단위 테스트로 정적·동적 검증 중 |
| 단독 `shellcheck` 스텝 | 독립 `.sh` 진입점을 최소화(`sh/py` 경계)하고, `GitHub Actions` 워크플로 내부 셸 블록은 `actionlint`가 `shellcheck`를 자동 호출해 검증 |
