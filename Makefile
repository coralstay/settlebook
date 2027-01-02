# ---
# title: Makefile
# description: 'Settlebook 실시간 클라우드 단가(make pricing)·비용 가드레일(make cost)·기계 실측 리포트(make report)·린트 통합 진입점'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2027-01-01'
# ---

REGION ?= asia-northeast3
ORDERS ?= 100000
SCENARIO ?= ALL
ARGS ?=
DOCSYNC_BIN ?= $(firstword $(wildcard ../bin/docsync ../../bin/docsync) docsync)
CANARY_LAB_DIR ?= $(firstword $(wildcard ../canary-rollout-lab ../../canary-rollout-lab))

.PHONY: help hooks lint security gcp-validate pricing cost test-pricing verify-cost report report-check ops-report ops-report-check docsync-sync docsync-check tech-stack tech-stack-check tech-links-check deploy-status rollout-status rollout-advance rollout-rollback infra-tag infra-rollback-plan infra-rollback-apply sql-guard branch-protection-check experiment experiment-compare experiment-report experiment-report-check tenant-ab-reports site site-check outage-drills chaos-fast chaos-full chaos-check use-cases-sync use-cases-check fitness-sync fitness-check sql-telemetry-check llm-chaos-check formal-check ssot-doc-check openapi-compat-check weekly-digest-test

help: ## 사용 가능한 타깃 목록 출력
	@grep -E '^[a-zA-Z_-]+:.*## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*## "}; {printf "  %-20s %s\n", $$1, $$2}'

hooks: ## source-header git pre-commit 훅(.githooks) 연결
	git config core.hooksPath .githooks

lint: ## GitHub Actions 워크플로(actionlint)·소스 헤더(source-header --strict) 검증. source-header가 없으면 실패
	@if command -v actionlint >/dev/null 2>&1; then actionlint; fi
	source-header lint --strict .

security: ## 비밀 유출(gitleaks)·인프라 설정 취약점(trivy config) 로컬 일괄 스캔
	@if command -v gitleaks >/dev/null 2>&1; then gitleaks detect --source . --no-git --redact --config .gitleaks.toml; fi
	@if command -v trivy >/dev/null 2>&1; then trivy config --exit-code 1 --severity HIGH,CRITICAL --skip-dirs references --skip-dirs docs/reports .; fi

gcp-validate: ## Google Cloud Platform Terraform 포맷·유효성·오프라인 목 단위 테스트(terraform test)·tflint
	terraform -chdir=infra/terraform fmt -check -recursive
	terraform -chdir=infra/terraform init -backend=false -input=false
	terraform -chdir=infra/terraform validate
	terraform -chdir=infra/terraform test
	tflint --chdir=infra/terraform
	python3 infra/terraform/check_cost_guardrails.py

pricing: ## 서울 리전(asia-northeast3) 실시간 GCP 서버리스 단가 및 주문 단위 원가 시뮬레이션
	python3 scripts/infra/live_pricing.py --region $(REGION) --orders $(ORDERS) $(ARGS)

test-pricing: ## scripts/ 전체 단위 테스트 (단가·배포 상태·운영/검증 리포트·파이프라인 계약)
	python3 -m unittest discover -s scripts -p "test_*.py" -v

verify-cost: ## 오프라인 $10 실부담 비용 가드레일 + scripts/ 전체 단위 테스트
	python3 infra/terraform/check_cost_guardrails.py
	python3 -m unittest discover -s scripts -p "test_*.py" -v

cost: verify-cost pricing ## 비용 가드레일 검증 + 실시간 단가/원가 조회

report: ## 각 검증 도구의 네이티브 원시 출력(docs/reports/raw/)과 VERIFICATION_REPORT.md 생성
	python3 scripts/reports/generate_verification_reports.py $(ARGS)

report-check: ## 커밋된 원시 리포트 SHA-256과 VERIFICATION_REPORT.md 1:1 무결성 검증
	python3 scripts/reports/generate_verification_reports.py --check

ops-report: ## 라이브 가용성·TLS·서울 단가·공급망·활동 주간 운영 리포트 생성
	python3 scripts/reports/generate_ops_report.py --preserve-missing

ops-report-check: ## 커밋된 주간 운영 리포트 원시 JSON SHA-256과 OPS_REPORT.md 1:1 무결성 검증
	python3 scripts/reports/generate_ops_report.py --check

docsync-sync: ## docsync 단일 사실 원장·표준 VERIFICATION.md·README 슬롯·SVG 배지 동기화
	$(DOCSYNC_BIN) sync .

docsync-check: ## docsync 오프라인 재파싱 무결성·슬롯·배지·산문 주장 린트 검증
	$(DOCSYNC_BIN) check . --strict

tech-stack: ## 기술 스택·공식 문서·오픈소스 원리 퍼머링크 허브(docs/tech-stack/) 재생성
	python3 scripts/docs/generate_tech_stack_docs.py

tech-stack-check: ## 기술 스택 정본(catalog.json) 오프라인 계약 및 마크다운 1:1 무결성 검증
	python3 scripts/docs/generate_tech_stack_docs.py --check

tech-links-check: ## 기술 스택 외부 공식 문서 HTTP 200 및 오픈소스 퍼머링크 줄 범위 실측
	python3 scripts/docs/generate_tech_stack_docs.py --check --verify-links

deploy-status: ## 실시간 Cloud Run·Cloud SQL 배포 상태 및 고아 과금 자원 0건 점검
	python3 scripts/ops/check_deploy_status.py

rollout-status: ## Cloud Run 3계층(simulator·api·web) 카나리·롤아웃 현황 조회 (canary-rollout-lab 연동)
	PYTHONPATH="$(CANARY_LAB_DIR)" python3 $(CANARY_LAB_DIR)/engine/canary_rollout.py --manifest deploy/rollout.json status

rollout-advance: ## 사람 승인 후 web(또는 TIER=api|simulator) 카나리 1단계 전진(1->5->25->50->100%)
	PYTHONPATH="$(CANARY_LAB_DIR)" python3 $(CANARY_LAB_DIR)/engine/canary_rollout.py --manifest deploy/rollout.json advance --tier $(or $(TIER),web)

rollout-rollback: ## 카나리 중단(stable=100) 또는 승격 후 10초 비상 수동 롤백(prev-stable=100)
	PYTHONPATH="$(CANARY_LAB_DIR)" python3 $(CANARY_LAB_DIR)/engine/canary_rollout.py --manifest deploy/rollout.json rollback --tier $(or $(TIER),web)

infra-tag: ## PLAN_RC=0 확정 시점의 서명 인프라 기준점 태그(infra-prod-YYYYMMDD-N) 생성 (ARGS=--execute 지정 시 실제 생성)
	python3 scripts/infra/terraform_tag_rollback.py tag-baseline $(ARGS)

infra-rollback-plan: ## 격리 git worktree에서 이전 인프라 태그(REF=infra-prod-...) 기준 읽기 전용 Terraform 롤백 플랜 및 안전성 판정
	python3 scripts/infra/terraform_tag_rollback.py plan --ref "$(REF)" $(ARGS)

infra-rollback-apply: ## 격리 git worktree에서 안전성 게이트 통과 후 이전 인프라 태그(REF=infra-prod-...) 적용 및 PLAN_RC=0 검증
	python3 scripts/infra/terraform_tag_rollback.py apply --ref "$(REF)" --confirm-ref "$(REF)" $(ARGS)

sql-guard: ## 파괴적 SQL 마이그레이션(S05) 및 Flyway *:future 롤백 안전성(S06) 정적 점검
	python3 $(CANARY_LAB_DIR)/engine/sql_migration_guard.py --dir backend/settlebook-api/src/main/resources/db/migration --spring-config backend/settlebook-api/src/main/resources/application.yaml

branch-protection-check: ## GitHub main 브랜치 보호 정책(필수 검사 8종·enforce_admins·서명) 드리프트 점검
	python3 scripts/ci/check_branch_protection.py

experiment: ## 동시성 제어·3자 대사 실측 실험 재현 실행 및 JSON 스냅샷 출력 (SCENARIO=ALL|C1..R4)
	python3 scripts/verification/run_concurrency_reconciliation_experiment.py --scenario $(SCENARIO) $(ARGS)

experiment-compare: ## 두 실험 JSON 스냅샷 전후 비교 (BEFORE=... AFTER=...)
	python3 scripts/verification/run_concurrency_reconciliation_experiment.py --compare $(BEFORE) $(AFTER)

experiment-report: ## 커밋된 baseline/after JSON으로 마크다운 리포트와 백엔드 리소스 정본 동기화
	python3 scripts/verification/run_concurrency_reconciliation_experiment.py --generate-report

experiment-report-check: ## 동시성·3자 대사 리포트와 백엔드 정본 JSON 1:1 무결성 검증
	python3 scripts/verification/run_concurrency_reconciliation_experiment.py --check-report

tenant-ab-reports: ## 테넌트 ID별 UX·OpenFeature A/B 리포트(JSON·Markdown·CSV·가드레일 판정) 생성 및 reports/tenants/ 적재
	python3 scripts/ops/generate_tenant_ux_ab_reports.py $(ARGS)

site: ## GitHub Pages 정적 쇼케이스 데이터(docs/data.json · docs/data.js · docs/index.html 폴백) 결정론적 생성
	PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/docs/build_site.py

site-check: ## GitHub Pages 정적 웹 보안(OWASP ASVS)·상대 링크·경로 비유출·정본 동기화 엄격 검증
	PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/docs/build_site.py --check --strict --json

outage-drills: ## 실제 Docker PostgreSQL 18·Valkey 8·Pub/Sub·API·Web 3대 장애(Valkey/DB/WAS 사망) 무손실 훈련 실행
	python3 scripts/verification/run_outage_resilience_drills.py --output docs/reports/outage-drills/latest.json $(ARGS)

chaos-fast: ## 4대 영역 카오스 엔지니어링 고속 SRE 장애 주입·카탈로그 검증 및 봉인 리포트 생성
	python3 scripts/verification/run_chaos_suite.py --mode fast --write

chaos-full: ## 4대 영역 20종 카오스 엔지니어링 전체 장애 주입(Testcontainers·Vitest·SRE) 및 리포트 봉인
	python3 scripts/verification/run_chaos_suite.py --mode full --write

chaos-check: ## Chaos Toolkit 오픈 API 카탈로그 스키마 및 latest.json·CHAOS_REPORT.md SHA-256 1:1 검증
	python3 scripts/verification/run_chaos_suite.py --check

use-cases-sync: ## 단일 정본 catalog.json에서 4대 관점 12개 수직 슬라이스 Living Markdown 재생성
	python3 scripts/docs/sync_use_cases.py --write

use-cases-check: ## OpenAPI 76경로·Flyway 27테이블·워크플로 19종·화면 14종 100% 역방향 커버리지 엄격 검증
	python3 scripts/docs/sync_use_cases.py --check --strict

fitness-sync: ## 아키텍처 피트니스 함수 단일 정본(catalog.json) 5중 근거 계보 허브 재생성
	python3 scripts/docs/sync_fitness_functions.py --write

fitness-check: ## 아키텍처 피트니스 함수 100% 역방향 커버리지·워크플로 바인딩·줄 범위 엄격 검증
	python3 scripts/docs/sync_fitness_functions.py --check --strict --json

sql-telemetry-check: ## P6Spy 바인딩 비노출 SQL 쿼리·이상 징후 리포트 SHA-256 및 개인정보 비유출 검증
	python3 scripts/reports/generate_sql_telemetry_report.py --check

llm-chaos-check: ## 주간 LLM 적대적 카오스('이 시스템이 고장나는 순간') 봉인 리포트 무결성 검증
	python3 scripts/verification/run_llm_adversarial_chaos.py --check

formal-check: ## Z3 SMT 정형 불변식(10종) 검증 실행
	python3 scripts/verification/verify_formal_invariants_z3.py --check

ssot-doc-check: ## 코드 단일 정본(SSOT) 리빙 문서 코드 경로 실존 및 중복·폐기 용어 엄격 검사
	python3 scripts/docs/code_doc_impact_guard.py --check-refs
	python3 scripts/docs/doc_dedup_guard.py --check

openapi-compat-check: ## OpenAPI 3.1 하위 호환성(Breaking Change) Diff 게이트 검사
	python3 scripts/ci/check_openapi_compat.py

weekly-digest-test: ## 주간 통합 단일 파일 리포트 생성 및 로컬 모의 SMTP 종단 발송 검증
	python3 -m unittest scripts/reports/test_weekly_email_digest.py -v
