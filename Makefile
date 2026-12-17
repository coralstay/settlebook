# ---
# title: Makefile
# description: 'Settlebook 실시간 클라우드 단가(make pricing)·비용 가드레일(make cost)·기계 실측 리포트(make report)·린트 통합 진입점'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2026-12-17'
# ---

REGION ?= asia-northeast3
ORDERS ?= 100000
SCENARIO ?= ALL
ARGS ?=

.PHONY: hooks lint pricing cost test-pricing verify-cost report report-check experiment experiment-compare experiment-report experiment-report-check

hooks: ## source-header git pre-commit 훅(.githooks) 연결
	git config core.hooksPath .githooks

lint: ## GitHub Actions 워크플로(actionlint)·소스 헤더(source-header --strict) 검증. source-header가 없으면 실패
	@if command -v actionlint >/dev/null 2>&1; then actionlint; fi
	source-header lint --strict .

pricing: ## 서울 리전(asia-northeast3) 실시간 GCP 단가 및 주문 단위 원가 시뮬레이션
	python3 scripts/live_pricing.py --region $(REGION) --orders $(ORDERS) $(ARGS)

test-pricing: ## 실시간 단가·원가 계산기 단위 테스트
	python3 -m unittest discover -s scripts -p "test_*.py" -v

verify-cost: ## 오프라인 $10 실부담 비용 가드레일 + 단가 계산기 단위 테스트
	python3 infra/terraform/check_cost_guardrails.py
	python3 -m unittest discover -s scripts -p "test_*.py" -v

cost: verify-cost pricing ## 비용 가드레일 검증 + 실시간 단가/원가 조회

report: ## 각 검증 도구의 네이티브 원시 출력(docs/reports/raw/)과 VERIFICATION_REPORT.md 생성
	python3 scripts/generate_verification_reports.py $(ARGS)

report-check: ## 커밋된 원시 리포트 SHA-256과 VERIFICATION_REPORT.md 1:1 무결성 검증
	python3 scripts/generate_verification_reports.py --check

experiment: ## 동시성·락·3자 대사 실측 실험 재현 실행 및 JSON 스냅샷 출력 (SCENARIO=ALL|C1..R4)
	python3 scripts/run_concurrency_reconciliation_experiment.py --scenario $(SCENARIO) $(ARGS)

experiment-compare: ## 두 실험 JSON 스냅샷 전후 비교 (BEFORE=... AFTER=...)
	python3 scripts/run_concurrency_reconciliation_experiment.py --compare $(BEFORE) $(AFTER)

experiment-report: ## 커밋된 baseline/after JSON으로 마크다운 리포트와 백엔드 리소스 정본 동기화
	python3 scripts/run_concurrency_reconciliation_experiment.py --generate-report

experiment-report-check: ## 동시성·3자 대사 리포트와 백엔드 정본 JSON 1:1 무결성 검증
	python3 scripts/run_concurrency_reconciliation_experiment.py --check-report
