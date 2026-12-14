# ---
# title: Makefile
# description: 'Settlebook 실시간 클라우드 단가 조회(make pricing)·비용 가드레일(make cost)·단위 테스트 실행 진입점'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2026-12-14'
# ---

REGION ?= asia-northeast3
ORDERS ?= 100000
ARGS ?=

.PHONY: pricing cost test-pricing verify-cost

pricing:
	python3 scripts/live_pricing.py --region $(REGION) --orders $(ORDERS) $(ARGS)

test-pricing:
	python3 -m unittest discover -s scripts -p "test_*.py" -v

verify-cost:
	python3 infra/terraform/check_cost_guardrails.py
	python3 -m unittest discover -s scripts -p "test_*.py" -v

cost: verify-cost pricing
