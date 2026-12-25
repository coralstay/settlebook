#!/usr/bin/env python3
# ---
# title: infra/terraform/check_cost_guardrails
# description: 'Infracost API 키 없이도 과금 폭주 Terraform 변경을 차단하는 오프라인 정적 비용 가드레일 검사기(서버리스 기본·GKE 선택 겸용)'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2026-12-25'
# ---
# [왜] 외부 Infracost API 키가 없는 로컬·PR 환경에서도 Cloud Run 유휴 과금(min_instance_count>0·cpu_idle=false)·
#   Serverless VPC Connector·Cloud SQL 고사양·자동 증설 무제한·다중 영역 HA 이중 과금·CDN 미게이팅·GPU/노드 풀 추가·
#   월 $10 예산 상한 해제를 Fail-Closed로 즉시 차단해야 한다.
# [동작] infra/terraform/*.tf를 파싱해 deploy_mode=serverless, Cloud Run 3종 min_instance_count=0·cpu_idle=true·
#   cloud_run_max_instances<=3, enable_frontend_cdn=false 및 cdn.tf 전 리소스 조건부 count,
#   Cloud SQL db_tier·ZONAL·disk_size<=20·disk_autoresize_limit<=20, 노드풀/GPU 금지, INCLUDE_ALL_CREDITS·$10 예산 상한을 검증한다.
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


def check_cdn_gating_rules(variables_tf: str, cdn_tf: str, errors: list[str]) -> None:
    cdn_match = re.search(r'variable\s+"enable_frontend_cdn"[^}]*default\s*=\s*(true|false)', variables_tf, re.S)
    if not cdn_match or cdn_match.group(1) != "false":
        found = cdn_match.group(1) if cdn_match else "<missing>"
        errors.append(f"enable_frontend_cdn default '{found}' must exist and stay 'false' under $10 Tier 0 cost cap")
    if not cdn_tf:
        return
    cdn_clean = re.sub(r"#.*", "", cdn_tf)
    resource_blocks = re.findall(r'resource\s+"([^"]+)"\s+"([^"]+)"', cdn_clean)
    gated_counts = re.findall(r"count\s*=\s*local\.enable_serverless_cdn(?:_https)?\s*\?\s*1\s*:\s*0", cdn_clean)
    if len(gated_counts) < len(resource_blocks):
        errors.append(
            f"Every resource in cdn.tf must be gated by count = local.enable_serverless_cdn* "
            f"(found {len(gated_counts)}/{len(resource_blocks)})"
        )


def check_serverless_rules(variables_tf: str, cloudrun_tf: str, all_tf: str, errors: list[str]) -> None:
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


def check_database_and_budget_rules(
    variables_tf: str,
    cloudsql_tf: str,
    iam_wif_tf: str,
    all_tf: str,
    errors: list[str],
) -> None:
    tier_match = re.search(r'variable\s+"db_tier"[^}]*default\s*=\s*"([^"]+)"', variables_tf, re.S)
    if not tier_match or tier_match.group(1) not in ALLOWED_DB_TIERS:
        found = tier_match.group(1) if tier_match else "<missing>"
        errors.append(f"db_tier default '{found}' violates cost gate (allowed: {sorted(ALLOWED_DB_TIERS)})")

    if not re.search(r'availability_type\s*=\s*"ZONAL"', cloudsql_tf):
        errors.append("Cloud SQL availability_type must stay 'ZONAL' (REGIONAL doubles billing)")

    disk_match = re.search(r"disk_size\s*=\s*(\d+)", cloudsql_tf)
    if not disk_match or int(disk_match.group(1)) > MAX_DISK_GB:
        found = disk_match.group(1) if disk_match else "<missing>"
        errors.append(f"Cloud SQL disk_size={found}GB must exist and stay <= {MAX_DISK_GB}GB guardrail")

    autoresize_limit_match = re.search(r"disk_autoresize_limit\s*=\s*(\d+)", cloudsql_tf)
    if not autoresize_limit_match or int(autoresize_limit_match.group(1)) > MAX_DISK_GB:
        found = autoresize_limit_match.group(1) if autoresize_limit_match else "<missing>"
        errors.append(f"Cloud SQL disk_autoresize_limit={found}GB must exist and stay <= {MAX_DISK_GB}GB guardrail")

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


def main() -> int:
    tf_dir = pathlib.Path(__file__).resolve().parent
    variables_tf = (tf_dir / "variables.tf").read_text(encoding="utf-8")
    cloudsql_tf = (tf_dir / "cloudsql.tf").read_text(encoding="utf-8")
    cloudrun_tf_path = tf_dir / "cloudrun.tf"
    cloudrun_tf = cloudrun_tf_path.read_text(encoding="utf-8") if cloudrun_tf_path.is_file() else ""
    cdn_tf_path = tf_dir / "cdn.tf"
    cdn_tf = cdn_tf_path.read_text(encoding="utf-8") if cdn_tf_path.is_file() else ""
    iam_wif_tf = (tf_dir / "iam_wif.tf").read_text(encoding="utf-8")
    all_tf = "\n".join(p.read_text(encoding="utf-8") for p in sorted(tf_dir.glob("*.tf")))

    errors: list[str] = []
    check_cdn_gating_rules(variables_tf, cdn_tf, errors)
    check_serverless_rules(variables_tf, cloudrun_tf, all_tf, errors)
    check_database_and_budget_rules(variables_tf, cloudsql_tf, iam_wif_tf, all_tf, errors)

    if errors:
        for err in errors:
            print(f"[COST GATE FAIL] {err}", file=sys.stderr)
        return 1

    print(
        "[COST GATE PASS] Terraform static guardrails verified "
        "(deploy_mode=serverless, Cloud Run min=0/cpu_idle=true/max<=3, enable_frontend_cdn=false + cdn.tf gated, "
        "no VPC connector, Cloud SQL db-f1-micro/ZONAL/disk<=20GB/autoresize_limit<=20GB, no GPU/node_pool, $10 budget)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
