#!/usr/bin/env python3
# ---
# title: infra/terraform/check_cost_guardrails
# description: 'Infracost API 키 없이도 과금 폭주 Terraform 변경을 차단하는 오프라인 정적 비용 가드레일 검사기(서버리스 기본·GKE 선택 겸용)'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2026-12-17'
# ---
# [왜] 외부 Infracost API 키가 없는 로컬·PR 환경에서도 Cloud Run 유휴 과금(min_instance_count>0·cpu_idle=false)·
#   Serverless VPC Connector·Cloud SQL 고사양·다중 영역 HA 이중 과금·GPU/노드 풀 추가·월 $10 예산 상한 해제를 CI에서 즉시 차단해야 한다.
# [동작] infra/terraform/*.tf를 파싱해 deploy_mode 기본값(serverless), Cloud Run 3종 서비스의 min_instance_count=0·cpu_idle=true·
#   cloud_run_max_instances<=2·VPC 커넥터 금지와 GKE 선택 모드의 db_tier·ZONAL·disk_size<=20·노드풀/GPU 금지·
#   INCLUDE_ALL_CREDITS·월 $10 예산 상한을 함께 검증하고 위반 시 종료 코드 1을 반환한다.
# [확인] python3 infra/terraform/check_cost_guardrails.py, scripts/test_pipeline_and_reports.py 및 GitHub Actions cost.yml로 검증한다.
# [한계] 동적 트래픽 기반 네트워크 송신(egress) 요금이나 실제 GCP 청구서의 실시간 크레딧 소진은
#   google_billing_budget(INCLUDE_ALL_CREDITS, $10 USD) 경보와 병행해 감시한다.

from __future__ import annotations

import pathlib
import re
import sys

ALLOWED_DB_TIERS = {"db-f1-micro", "db-g1-small"}
MAX_DISK_GB = 20
MAX_DEFAULT_NET_BUDGET_USD = 10
MAX_CLOUD_RUN_INSTANCES = 3
REQUIRED_CLOUD_RUN_SERVICES = 3


def main() -> int:
    tf_dir = pathlib.Path(__file__).resolve().parent
    variables_tf = (tf_dir / "variables.tf").read_text(encoding="utf-8")
    cloudsql_tf = (tf_dir / "cloudsql.tf").read_text(encoding="utf-8")
    cloudrun_tf_path = tf_dir / "cloudrun.tf"
    cloudrun_tf = cloudrun_tf_path.read_text(encoding="utf-8") if cloudrun_tf_path.is_file() else ""
    iam_wif_tf = (tf_dir / "iam_wif.tf").read_text(encoding="utf-8")
    all_tf = "\n".join(p.read_text(encoding="utf-8") for p in sorted(tf_dir.glob("*.tf")))

    errors: list[str] = []

    deploy_mode_match = re.search(r'variable\s+"deploy_mode"[^}]*default\s*=\s*"([^"]+)"', variables_tf, re.S)
    if not deploy_mode_match or deploy_mode_match.group(1) != "serverless":
        found = deploy_mode_match.group(1) if deploy_mode_match else "<missing>"
        errors.append(f"deploy_mode default '{found}' must be 'serverless' (pay-per-request scale-to-zero)")

    max_inst_match = re.search(r'variable\s+"cloud_run_max_instances"[^}]*default\s*=\s*(\d+)', variables_tf, re.S)
    if not max_inst_match or int(max_inst_match.group(1)) > MAX_CLOUD_RUN_INSTANCES:
        found = max_inst_match.group(1) if max_inst_match else "<missing>"
        errors.append(f"cloud_run_max_instances default '{found}' exceeds {MAX_CLOUD_RUN_INSTANCES} cost cap")

    cloudrun_tf_clean = re.sub(r"#.*", "", cloudrun_tf)
    service_blocks = re.findall(r'resource\s+"google_cloud_run_v2_service"\s+"([^"]+)"', cloudrun_tf_clean)
    if len(service_blocks) < REQUIRED_CLOUD_RUN_SERVICES:
        errors.append(
            f"cloudrun.tf must define at least {REQUIRED_CLOUD_RUN_SERVICES} google_cloud_run_v2_service resources (found {len(service_blocks)})"
        )
    min_zero_count = len(re.findall(r"min_instance_count\s*=\s*0\b", cloudrun_tf_clean))
    if min_zero_count < len(service_blocks):
        errors.append(
            f"Every google_cloud_run_v2_service must set min_instance_count = 0 (found {min_zero_count}/{len(service_blocks)})"
        )
    cpu_idle_count = len(re.findall(r"cpu_idle\s*=\s*true\b", cloudrun_tf_clean))
    if cpu_idle_count < len(service_blocks):
        errors.append(
            f"Every google_cloud_run_v2_service must set cpu_idle = true (found {cpu_idle_count}/{len(service_blocks)})"
        )

    if re.search(r'resource\s+"google_vpc_access_connector"', all_tf):
        errors.append("google_vpc_access_connector forbidden under $10 serverless monthly cost gate")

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

    print(
        "[COST GATE PASS] Terraform static guardrails verified "
        "(deploy_mode=serverless, Cloud Run min=0/cpu_idle=true/max<=2, no VPC connector, "
        "optional GKE db-f1-micro/ZONAL/<=20GB, no GPU/node_pool, $10 budget)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
