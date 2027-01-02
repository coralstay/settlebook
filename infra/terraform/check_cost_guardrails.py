#!/usr/bin/env python3
# ---
# title: infra/terraform/check_cost_guardrails
# description: 'Infracost API 키 없이도 과금 폭주 Terraform 기본값 변경을 차단하는 오프라인 정적 비용 가드레일 검사기(tier0 $10 기본값·tier1/2 게이팅 검증)'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2027-01-02'
# ---
# [왜] 외부 Infracost API 키가 없는 로컬·PR 환경에서도 기본 배포(tier0)의 Cloud Run 유휴 과금·
#   Serverless VPC Connector·Cloud SQL 고사양·다중 영역 HA·Memorystore Valkey·Read Pool·CDN 미게이팅·
#   GPU/노드 풀 추가·월 $10 예산 상한 해제를 Fail-Closed로 즉시 차단해야 한다.
# [동작] infra/terraform/*.tf를 파싱해 deploy_mode=serverless, capacity_tier=tier0 기본값, tier0 프로파일 불변식
#   (min=0, max<=3, cpu_idle=true, db-f1-micro, ZONAL, disk<=20GB, enable_cdn/valkey=false, read_pool=0),
#   cdn.tf·valkey.tf·postgres_read_pool 조건부 게이팅, 금지 리소스 부재, INCLUDE_ALL_CREDITS·$10 예산을 검증한다.
# [확인] python3 infra/terraform/check_cost_guardrails.py, scripts/reports/test_pipeline_and_reports.py 및 GitHub Actions cost.yml로 검증한다.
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


def extract_tier0_profile_block(valkey_tf: str) -> str:
    match = re.search(r"tier0\s*=\s*\{(.*?)\n\s*\}", valkey_tf, re.S)
    return match.group(1) if match else ""


def check_cdn_and_valkey_gating_rules(
    variables_tf: str,
    cdn_tf: str,
    valkey_tf: str,
    errors: list[str],
) -> None:
    tier_match = re.search(r'variable\s+"capacity_tier"[^}]*default\s*=\s*"([^"]+)"', variables_tf, re.S)
    if not tier_match or tier_match.group(1) != "tier0":
        found = tier_match.group(1) if tier_match else "<missing>"
        errors.append(f"capacity_tier default '{found}' must exist and stay 'tier0' under $10 cost cap")

    cdn_match = re.search(r'variable\s+"enable_frontend_cdn"[^}]*default\s*=\s*(true|false)', variables_tf, re.S)
    if not cdn_match or cdn_match.group(1) != "false":
        found = cdn_match.group(1) if cdn_match else "<missing>"
        errors.append(f"enable_frontend_cdn default '{found}' must exist and stay 'false' under $10 Tier 0 cost cap")

    if cdn_tf:
        cdn_clean = re.sub(r"#.*", "", cdn_tf)
        cdn_resource_blocks = re.findall(r'resource\s+"([^"]+)"\s+"([^"]+)"', cdn_clean)
        cdn_gated_counts = re.findall(r"count\s*=\s*local\.enable_serverless_cdn(?:_https)?\s*\?\s*1\s*:\s*0", cdn_clean)
        if len(cdn_gated_counts) < len(cdn_resource_blocks):
            errors.append(
                "Every resource in cdn.tf must be gated by count = local.enable_serverless_cdn* "
                f"(found {len(cdn_gated_counts)}/{len(cdn_resource_blocks)})"
            )

    if valkey_tf:
        valkey_clean = re.sub(r"#.*", "", valkey_tf)
        valkey_resource_blocks = re.findall(r'resource\s+"([^"]+)"\s+"([^"]+)"', valkey_clean)
        valkey_gated_counts = re.findall(r"count\s*=\s*local\.enable_valkey_cache\s*\?\s*1\s*:\s*0", valkey_clean)
        if len(valkey_gated_counts) < len(valkey_resource_blocks):
            errors.append(
                "Every resource in valkey.tf must be gated by count = local.enable_valkey_cache ? 1 : 0 "
                f"(found {len(valkey_gated_counts)}/{len(valkey_resource_blocks)})"
            )


def check_tier0_profile_rules(valkey_tf: str, errors: list[str]) -> None:
    tier0_block = extract_tier0_profile_block(valkey_tf)
    if not tier0_block:
        errors.append("valkey.tf must define capacity_tier_profiles.tier0 block for $10 guardrail")
        return

    for field_name in ("api_min_instances", "web_min_instances", "db_read_pool_node_count"):
        match = re.search(rf"{field_name}\s*=\s*(\d+)", tier0_block)
        if not match or int(match.group(1)) != 0:
            found = match.group(1) if match else "<missing>"
            errors.append(f"tier0 {field_name}='{found}' must stay 0 (min_instance_count=0 guardrail)")

    for field_name in ("api_max_instances", "web_max_instances"):
        match = re.search(rf"{field_name}\s*=\s*(\d+)", tier0_block)
        if not match or int(match.group(1)) > MAX_CLOUD_RUN_INSTANCES:
            found = match.group(1) if match else "<missing>"
            errors.append(f"tier0 {field_name}='{found}' exceeds {MAX_CLOUD_RUN_INSTANCES} cost cap")

    cpu_idle_match = re.search(r"cpu_idle\s*=\s*(true|false)", tier0_block)
    if not cpu_idle_match or cpu_idle_match.group(1) != "true":
        errors.append("tier0 cpu_idle must stay true to prevent idle instance billing")

    for toggle_name in ("enable_cdn", "enable_cloud_armor", "enable_valkey", "db_connection_pooling", "db_data_cache"):
        toggle_match = re.search(rf"{toggle_name}\s*=\s*(true|false)", tier0_block)
        if not toggle_match or toggle_match.group(1) != "false":
            errors.append(f"tier0 {toggle_name} must stay false under $10 guardrail")

    tier0_db_match = re.search(r'db_tier\s*=\s*"([^"]+)"', tier0_block)
    if not tier0_db_match or tier0_db_match.group(1) not in ALLOWED_DB_TIERS:
        found = tier0_db_match.group(1) if tier0_db_match else "<missing>"
        errors.append(f"tier0 db_tier '{found}' violates cost gate (allowed: {sorted(ALLOWED_DB_TIERS)})")

    if not re.search(r'db_availability_type\s*=\s*"ZONAL"', tier0_block):
        errors.append("tier0 Cloud SQL db_availability_type must stay 'ZONAL' (REGIONAL doubles billing)")

    for disk_field in ("db_disk_size_gb", "db_disk_autoresize_limit"):
        disk_match = re.search(rf"{disk_field}\s*=\s*(\d+)", tier0_block)
        if not disk_match or int(disk_match.group(1)) > MAX_DISK_GB:
            found = disk_match.group(1) if disk_match else "<missing>"
            errors.append(f"tier0 Cloud SQL {disk_field}={found}GB exceeds {MAX_DISK_GB}GB disk_size guardrail")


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
            f"cloudrun.tf must define at least {REQUIRED_CLOUD_RUN_SERVICES} google_cloud_run_v2_service resources "
            f"(found {len(service_blocks)})"
        )
    safe_min_patterns = re.findall(
        r"min_instance_count\s*=\s*(?:0\b|local\.effective_(?:api|web)_min_instances\b)",
        cloudrun_tf_clean,
    )
    if len(safe_min_patterns) < len(service_blocks):
        errors.append(
            "Every google_cloud_run_v2_service must bind min_instance_count to 0 or local.effective_*_min_instances "
            f"(found {len(safe_min_patterns)}/{len(service_blocks)})"
        )
    safe_cpu_idle_patterns = re.findall(
        r"cpu_idle\s*=\s*(?:true\b|local\.active_capacity_profile\.cpu_idle\b)",
        cloudrun_tf_clean,
    )
    if len(safe_cpu_idle_patterns) < len(service_blocks):
        errors.append(
            "Every google_cloud_run_v2_service must bind cpu_idle to true or local.active_capacity_profile.cpu_idle "
            f"(found {len(safe_cpu_idle_patterns)}/{len(service_blocks)})"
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

    if not re.search(r'availability_type\s*=\s*(?:"ZONAL"|local\.effective_db_availability_type\b)', cloudsql_tf):
        errors.append("Cloud SQL availability_type must bind to 'ZONAL' or local.effective_db_availability_type")

    if not re.search(r"disk_size\s*=\s*(?:20\b|local\.effective_db_disk_size_gb\b)", cloudsql_tf):
        errors.append("Cloud SQL disk_size must bind to <= 20GB or local.effective_db_disk_size_gb")

    if not re.search(r"disk_autoresize_limit\s*=\s*(?:20\b|local\.effective_db_disk_autoresize_limit_gb\b)", cloudsql_tf):
        errors.append("Cloud SQL disk_autoresize_limit must bind to <= 20GB or local.effective_db_disk_autoresize_limit_gb")

    if "postgres_read_pool" in cloudsql_tf and not re.search(
        r"count\s*=\s*local\.enable_sql_read_pool\s*\?\s*1\s*:\s*0",
        cloudsql_tf,
    ):
        errors.append("Cloud SQL postgres_read_pool must be gated by count = local.enable_sql_read_pool ? 1 : 0")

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
    valkey_tf_path = tf_dir / "valkey.tf"
    valkey_tf = valkey_tf_path.read_text(encoding="utf-8") if valkey_tf_path.is_file() else ""
    iam_wif_tf = (tf_dir / "iam_wif.tf").read_text(encoding="utf-8")
    all_tf = "\n".join(p.read_text(encoding="utf-8") for p in sorted(tf_dir.glob("*.tf")))

    errors: list[str] = []
    check_cdn_and_valkey_gating_rules(variables_tf, cdn_tf, valkey_tf, errors)
    check_tier0_profile_rules(valkey_tf, errors)
    check_serverless_rules(variables_tf, cloudrun_tf, all_tf, errors)
    check_database_and_budget_rules(variables_tf, cloudsql_tf, iam_wif_tf, all_tf, errors)

    if errors:
        for err in errors:
            print(f"[COST GATE FAIL] {err}", file=sys.stderr)
        return 1

    print(
        "[COST GATE PASS] Terraform static guardrails verified "
        "(deploy_mode=serverless, capacity_tier=tier0, Cloud Run min=0/cpu_idle=true/max<=3, "
        "cdn.tf/valkey.tf/read_pool gated, no VPC connector, Cloud SQL db-f1-micro/ZONAL/disk<=20GB, "
        "no GPU/node_pool, $10 budget)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
