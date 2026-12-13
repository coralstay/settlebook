#!/usr/bin/env python3
# ---
# title: infra/terraform/check_cost_guardrails
# description: 'Infracost API 키 없이도 과금 폭주 Terraform 변경을 차단하는 오프라인 정적 비용 가드레일 검사기'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2026-12-14'
# ---
# [왜] 외부 Infracost API 키가 없는 로컬·PR 환경에서도 Cloud SQL 고사양 전환, 다중 영역 HA 이중 과금,
#   GPU/별도 노드 풀 추가, 크레딧 차감 실부담 $10 예산 상한 해제를 CI에서 즉시 차단해야 한다.
# [동작] infra/terraform/*.tf를 정규식 파싱해 db_tier·availability_type·disk_size·노드풀/GPU 금지·
#   INCLUDE_ALL_CREDITS 및 기본 $10 실부담 예산 상한을 검증하고 위반 시 종료 코드 1을 반환한다.
# [확인] python3 infra/terraform/check_cost_guardrails.py 실행 및 GitHub Actions cost.yml 통과로 검증했다.
# [한계] 동적 트래픽 기반 네트워크 송신(egress) 요금이나 실제 GCP 청구서의 실시간 크레딧 소진은
#   google_billing_budget(INCLUDE_ALL_CREDITS, 15,000 KRW / $10 USD) 경보와 병행해 감시한다.

from __future__ import annotations

import pathlib
import re
import sys

ALLOWED_DB_TIERS = {"db-f1-micro", "db-g1-small"}
MAX_DISK_GB = 20
MAX_DEFAULT_NET_BUDGET_USD = 10


def main() -> int:
    tf_dir = pathlib.Path(__file__).resolve().parent
    variables_tf = (tf_dir / "variables.tf").read_text(encoding="utf-8")
    cloudsql_tf = (tf_dir / "cloudsql.tf").read_text(encoding="utf-8")
    iam_wif_tf = (tf_dir / "iam_wif.tf").read_text(encoding="utf-8")
    all_tf = "\n".join(p.read_text(encoding="utf-8") for p in sorted(tf_dir.glob("*.tf")))

    errors: list[str] = []

    tier_match = re.search(r'variable\s+"db_tier"[^}]*default\s*=\s*"([^"]+)"', variables_tf, re.S)
    if not tier_match or tier_match.group(1) not in ALLOWED_DB_TIERS:
        found = tier_match.group(1) if tier_match else "<missing>"
        errors.append(f"db_tier default '{found}' violates cost gate (allowed: {sorted(ALLOWED_DB_TIERS)})")

    if not re.search(r'availability_type\s*=\s*"ZONAL"', cloudsql_tf):
        errors.append("Cloud SQL availability_type must stay 'ZONAL' (REGIONAL doubles billing)")

    disk_match = re.search(r'disk_size\s*=\s*(\d+)', cloudsql_tf)
    if disk_match and int(disk_match.group(1)) > MAX_DISK_GB:
        errors.append(f"Cloud SQL disk_size={disk_match.group(1)}GB exceeds {MAX_DISK_GB}GB guardrail")

    if re.search(r'resource\s+"google_container_node_pool"', all_tf):
        errors.append("Standalone google_container_node_pool forbidden under Autopilot free-cluster credit budget")

    if "guest_accelerator" in all_tf:
        errors.append("GPU guest_accelerator forbidden under $10 net monthly cost gate")

    if 'credit_types_treatment = "INCLUDE_ALL_CREDITS"' not in iam_wif_tf:
        errors.append("google_billing_budget must set credit_types_treatment = 'INCLUDE_ALL_CREDITS'")

    budget_match = re.search(r'variable\s+"monthly_budget_amount"[^}]*default\s*=\s*(\d+)', variables_tf, re.S)
    if not budget_match or int(budget_match.group(1)) > MAX_DEFAULT_NET_BUDGET_USD:
        found = budget_match.group(1) if budget_match else "<missing>"
        errors.append(f"monthly_budget_amount default '{found}' exceeds ${MAX_DEFAULT_NET_BUDGET_USD} USD net cap")

    if errors:
        for err in errors:
            print(f"[COST GATE FAIL] {err}", file=sys.stderr)
        return 1

    print("[COST GATE PASS] Terraform static guardrails verified (db-f1-micro, ZONAL, <=20GB, no GPU/node_pool, $10 net budget).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
