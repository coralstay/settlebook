#!/usr/bin/env python3
# ---
# title: scripts/infra/evaluate_capacity_tier
# description: '3대 제어 지표·CPU·비용 상한·히스테리시스 창으로 Tier 0/1/2 단계별 스케일아웃·스케일다운을 판정하는 GitOps 의사결정기'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] 실시간 자동 확장이 불가능하거나 요금 폭주 위험이 있는 Cloud SQL 주 인스턴스·Memorystore Valkey·등급 전환은
#   지표 급등 시 1단계씩 빠르게 올리고(5분 지속), 지표 하락 시 긴 히스테리시스 창(24시간~7일)과 비용·계약 경계를
#   검증한 뒤 안전하게 내리는 결정론적 판정 도구가 필요하다.
# [동작] 현재 capacity_tier, 3대 제어 지표(cache_fallthrough_ratio, db_saturation, shed_rate), CPU·RPS·지속 시간,
#   월 비용 상한(max_monthly_budget_usd)을 입력받아 SCALE_UP/SCALE_DOWN/SCALE_OUT_INTRA_TIER/SCALE_IN_INTRA_TIER/
#   HOLD/HOLD_BUDGET_CAP/HOLD_SLA_CONTRACT_FLOOR와 정확한 Terraform plan 명령·디스크 축소 경고를 JSON으로 출력한다.
# [확인] python3 -m unittest scripts/infra/test_capacity_tier_evaluator.py 및 source-header lint로 검증한다.
# [한계] 월 추정 비용은 Google Cloud Seoul(asia-northeast3) 기준 보수적 상한 추정치이며, 실제 적용 전에는
#   Infracost와 terraform plan 출력으로 최종 차액을 확인해야 한다.

from __future__ import annotations

import argparse
from dataclasses import asdict, dataclass
import json
from pathlib import Path
import sys

TIER_ORDER = ("tier0", "tier1", "tier2")

TIER_SPECS = {
    "tier0": {
        "var_file": "environments/tier0-serverless.tfvars.example",
        "estimated_monthly_usd": 10,
        "safe_sustained_rps": 25.0,
        "default_disk_size_gb": 20,
        "default_read_pool_nodes": 0,
        "default_valkey_shards": 0,
    },
    "tier1": {
        "var_file": "environments/tier1-standard-ha.tfvars.example",
        "estimated_monthly_usd": 400,
        "safe_sustained_rps": 150.0,
        "default_disk_size_gb": 100,
        "default_read_pool_nodes": 0,
        "default_valkey_shards": 1,
    },
    "tier2": {
        "var_file": "environments/tier2-enterprise-plus.tfvars.example",
        "estimated_monthly_usd": 1800,
        "safe_sustained_rps": 400.0,
        "default_disk_size_gb": 200,
        "default_read_pool_nodes": 2,
        "default_valkey_shards": 2,
    },
}

EXTRA_READ_POOL_NODE_MONTHLY_USD = 180
EXTRA_VALKEY_SHARD_MONTHLY_USD = 220

SCALE_UP_MIN_SUSTAIN_MINUTES = 5
SCALE_IN_INTRA_TIER_MIN_HOURS = 24
SCALE_DOWN_INTER_TIER_MIN_HOURS = 168  # 7 days hysteresis prevents flapping
SCALE_DOWN_HEADROOM_FACTOR = 0.60

MAX_READ_POOL_NODES = 20
MIN_TIER2_READ_POOL_NODES = 2
MAX_VALKEY_SHARDS = 16
MIN_TIER2_VALKEY_SHARDS = 2


@dataclass(frozen=True)
class CapacityTelemetryInput:
    current_tier: str
    cache_fallthrough_percent: float
    db_saturation_percent: float
    shed_rate_percent: float
    api_cpu_p95_percent: float
    cloudsql_cpu_percent: float
    pinned_at_max_instances: bool
    peak_rps: float
    sustain_minutes: int
    underutilized_hours: int
    max_monthly_budget_usd: int
    current_disk_size_gb: int
    current_read_pool_nodes: int
    current_valkey_shards: int
    allow_downgrade_to_tier0: bool = False


@dataclass(frozen=True)
class CapacityDecision:
    action: str
    current_tier: str
    target_tier: str
    target_read_pool_nodes: int
    target_valkey_shards: int
    preserved_disk_size_gb: int | None
    current_estimated_monthly_usd: int
    target_estimated_monthly_usd: int
    estimated_monthly_delta_usd: int
    terraform_var_file: str
    terraform_command: str
    reasons: list[str]
    safety_warnings: list[str]


def estimate_monthly_cost_usd(tier_name: str, read_pool_nodes: int, valkey_shards: int) -> int:
    base_cost_usd = int(TIER_SPECS[tier_name]["estimated_monthly_usd"])
    if tier_name != "tier2":
        return base_cost_usd
    extra_read_nodes = max(0, read_pool_nodes - MIN_TIER2_READ_POOL_NODES)
    extra_valkey_shards = max(0, valkey_shards - MIN_TIER2_VALKEY_SHARDS)
    return (
        base_cost_usd
        + extra_read_nodes * EXTRA_READ_POOL_NODE_MONTHLY_USD
        + extra_valkey_shards * EXTRA_VALKEY_SHARD_MONTHLY_USD
    )


def build_terraform_plan_command(
    target_tier: str,
    target_read_pool_nodes: int,
    target_valkey_shards: int,
    preserved_disk_size_gb: int | None,
) -> str:
    var_file = str(TIER_SPECS[target_tier]["var_file"])
    command_parts = [
        "terraform -chdir=infra/terraform plan",
        f"-var-file={var_file}",
    ]
    if target_tier == "tier2" and target_read_pool_nodes != MIN_TIER2_READ_POOL_NODES:
        command_parts.append(f'-var="db_read_pool_node_count_override={target_read_pool_nodes}"')
    if target_tier == "tier2" and target_valkey_shards != MIN_TIER2_VALKEY_SHARDS:
        command_parts.append(f'-var="valkey_shard_count_override={target_valkey_shards}"')
    if preserved_disk_size_gb is not None:
        command_parts.append(f'-var="db_disk_size_gb_override={preserved_disk_size_gb}"')
    return " ".join(command_parts)


def collect_scale_up_breaches(telemetry: CapacityTelemetryInput) -> list[str]:
    breaches: list[str] = []
    if telemetry.cache_fallthrough_percent > 25.0:
        breaches.append(f"cache_fallthrough_ratio {telemetry.cache_fallthrough_percent:.2f}% > 25.0%")
    if telemetry.db_saturation_percent > 70.0:
        breaches.append(f"db_saturation {telemetry.db_saturation_percent:.2f}% > 70.0%")
    if telemetry.shed_rate_percent > 0.5:
        breaches.append(f"shed_rate {telemetry.shed_rate_percent:.2f}% > 0.5%")
    if telemetry.api_cpu_p95_percent > 70.0:
        breaches.append(f"api_cpu_p95 {telemetry.api_cpu_p95_percent:.2f}% > 70.0%")
    if telemetry.cloudsql_cpu_percent > 70.0:
        breaches.append(f"cloudsql_cpu {telemetry.cloudsql_cpu_percent:.2f}% > 70.0%")
    if telemetry.pinned_at_max_instances:
        breaches.append("active Cloud Run instances pinned at max_instance_count")
    return breaches


def is_deeply_underutilized(telemetry: CapacityTelemetryInput) -> bool:
    return (
        telemetry.cache_fallthrough_percent <= 10.0
        and telemetry.db_saturation_percent <= 30.0
        and telemetry.shed_rate_percent == 0.0
        and telemetry.api_cpu_p95_percent <= 30.0
        and telemetry.cloudsql_cpu_percent <= 25.0
        and not telemetry.pinned_at_max_instances
    )


def evaluate_scale_up(
    telemetry: CapacityTelemetryInput,
    breaches: list[str],
    current_cost_usd: int,
) -> CapacityDecision:
    tier_index = TIER_ORDER.index(telemetry.current_tier)
    if tier_index < len(TIER_ORDER) - 1:
        next_tier = TIER_ORDER[tier_index + 1]
        next_read_pool_nodes = int(TIER_SPECS[next_tier]["default_read_pool_nodes"])
        next_valkey_shards = int(TIER_SPECS[next_tier]["default_valkey_shards"])
        target_cost_usd = estimate_monthly_cost_usd(next_tier, next_read_pool_nodes, next_valkey_shards)
        preserved_disk = (
            telemetry.current_disk_size_gb
            if telemetry.current_disk_size_gb > int(TIER_SPECS[next_tier]["default_disk_size_gb"])
            else None
        )
        if target_cost_usd > telemetry.max_monthly_budget_usd:
            return CapacityDecision(
                action="HOLD_BUDGET_CAP",
                current_tier=telemetry.current_tier,
                target_tier=telemetry.current_tier,
                target_read_pool_nodes=telemetry.current_read_pool_nodes,
                target_valkey_shards=telemetry.current_valkey_shards,
                preserved_disk_size_gb=None,
                current_estimated_monthly_usd=current_cost_usd,
                target_estimated_monthly_usd=target_cost_usd,
                estimated_monthly_delta_usd=target_cost_usd - current_cost_usd,
                terraform_var_file=str(TIER_SPECS[telemetry.current_tier]["var_file"]),
                terraform_command=build_terraform_plan_command(
                    telemetry.current_tier,
                    telemetry.current_read_pool_nodes,
                    telemetry.current_valkey_shards,
                    None,
                ),
                reasons=breaches
                + [
                    f"next tier '{next_tier}' estimated ${target_cost_usd}/mo exceeds budget cap ${telemetry.max_monthly_budget_usd}/mo"
                ],
                safety_warnings=[
                    "Budget guardrail blocked automatic promotion; rely on HTTP 429/503 Retry-After: 2 load shedding or raise max_monthly_budget_usd via approval."
                ],
            )
        warnings = [
            "Verify Infracost diff and approve via GitHub Actions production environment before terraform apply.",
            "Cloud SQL Primary tier promotion performs a restart (~1-3m on ZONAL tier0->tier1, planned failover seconds on REGIONAL HA).",
        ]
        if next_tier == "tier1":
            warnings.append(
                "Central Valkey 8.0 single-tier cache activates automatically with maxmemory-policy=volatile-lru."
            )
        return CapacityDecision(
            action="SCALE_UP",
            current_tier=telemetry.current_tier,
            target_tier=next_tier,
            target_read_pool_nodes=next_read_pool_nodes,
            target_valkey_shards=next_valkey_shards,
            preserved_disk_size_gb=preserved_disk,
            current_estimated_monthly_usd=current_cost_usd,
            target_estimated_monthly_usd=target_cost_usd,
            estimated_monthly_delta_usd=target_cost_usd - current_cost_usd,
            terraform_var_file=str(TIER_SPECS[next_tier]["var_file"]),
            terraform_command=build_terraform_plan_command(
                next_tier, next_read_pool_nodes, next_valkey_shards, preserved_disk
            ),
            reasons=breaches,
            safety_warnings=warnings,
        )

    # Already on tier2: scale out intra-tier read pool and/or Valkey shards
    next_read_pool_nodes = telemetry.current_read_pool_nodes
    next_valkey_shards = telemetry.current_valkey_shards
    if telemetry.cache_fallthrough_percent > 25.0 and next_valkey_shards < MAX_VALKEY_SHARDS:
        next_valkey_shards = min(MAX_VALKEY_SHARDS, next_valkey_shards + 1)
    if (
        telemetry.db_saturation_percent > 70.0
        or telemetry.cloudsql_cpu_percent > 70.0
        or telemetry.shed_rate_percent > 0.5
    ) and next_read_pool_nodes < MAX_READ_POOL_NODES:
        next_read_pool_nodes = min(MAX_READ_POOL_NODES, next_read_pool_nodes + 2)

    target_cost_usd = estimate_monthly_cost_usd("tier2", next_read_pool_nodes, next_valkey_shards)
    if (
        next_read_pool_nodes == telemetry.current_read_pool_nodes
        and next_valkey_shards == telemetry.current_valkey_shards
    ):
        return CapacityDecision(
            action="HOLD",
            current_tier="tier2",
            target_tier="tier2",
            target_read_pool_nodes=telemetry.current_read_pool_nodes,
            target_valkey_shards=telemetry.current_valkey_shards,
            preserved_disk_size_gb=None,
            current_estimated_monthly_usd=current_cost_usd,
            target_estimated_monthly_usd=current_cost_usd,
            estimated_monthly_delta_usd=0,
            terraform_var_file=str(TIER_SPECS["tier2"]["var_file"]),
            terraform_command=build_terraform_plan_command(
                "tier2", telemetry.current_read_pool_nodes, telemetry.current_valkey_shards, None
            ),
            reasons=breaches + ["tier2 horizontal caps reached; review single-store write serialization or Z-axis tenant sharding"],
            safety_warnings=[
                "Single-store TIERED_PROGRESSIVE row-lock ceiling (~50-75 RPS/store) cannot be lifted by horizontal read scaling."
            ],
        )

    if target_cost_usd > telemetry.max_monthly_budget_usd:
        return CapacityDecision(
            action="HOLD_BUDGET_CAP",
            current_tier="tier2",
            target_tier="tier2",
            target_read_pool_nodes=telemetry.current_read_pool_nodes,
            target_valkey_shards=telemetry.current_valkey_shards,
            preserved_disk_size_gb=None,
            current_estimated_monthly_usd=current_cost_usd,
            target_estimated_monthly_usd=target_cost_usd,
            estimated_monthly_delta_usd=target_cost_usd - current_cost_usd,
            terraform_var_file=str(TIER_SPECS["tier2"]["var_file"]),
            terraform_command=build_terraform_plan_command(
                "tier2", telemetry.current_read_pool_nodes, telemetry.current_valkey_shards, None
            ),
            reasons=breaches
            + [
                f"intra-tier2 expansion estimated ${target_cost_usd}/mo exceeds budget cap ${telemetry.max_monthly_budget_usd}/mo"
            ],
            safety_warnings=["Raise max_monthly_budget_usd after approval to expand Read Pool or Valkey shards."],
        )

    return CapacityDecision(
        action="SCALE_OUT_INTRA_TIER",
        current_tier="tier2",
        target_tier="tier2",
        target_read_pool_nodes=next_read_pool_nodes,
        target_valkey_shards=next_valkey_shards,
        preserved_disk_size_gb=None,
        current_estimated_monthly_usd=current_cost_usd,
        target_estimated_monthly_usd=target_cost_usd,
        estimated_monthly_delta_usd=target_cost_usd - current_cost_usd,
        terraform_var_file=str(TIER_SPECS["tier2"]["var_file"]),
        terraform_command=build_terraform_plan_command(
            "tier2", next_read_pool_nodes, next_valkey_shards, None
        ),
        reasons=breaches,
        safety_warnings=[
            "Read Pool node expansion and Valkey CLUSTER shard expansion run online without Primary DB restart."
        ],
    )


def evaluate_scale_down(
    telemetry: CapacityTelemetryInput,
    current_cost_usd: int,
) -> CapacityDecision | None:
    if not is_deeply_underutilized(telemetry):
        return None

    # Step 1: Intra-Tier-2 scale-in first (24h hysteresis, zero primary DB downtime)
    if (
        telemetry.current_tier == "tier2"
        and telemetry.underutilized_hours >= SCALE_IN_INTRA_TIER_MIN_HOURS
        and (
            telemetry.current_read_pool_nodes > MIN_TIER2_READ_POOL_NODES
            or telemetry.current_valkey_shards > MIN_TIER2_VALKEY_SHARDS
        )
    ):
        next_read_pool_nodes = max(MIN_TIER2_READ_POOL_NODES, telemetry.current_read_pool_nodes - 2)
        next_valkey_shards = max(MIN_TIER2_VALKEY_SHARDS, telemetry.current_valkey_shards - 1)
        target_cost_usd = estimate_monthly_cost_usd("tier2", next_read_pool_nodes, next_valkey_shards)
        return CapacityDecision(
            action="SCALE_IN_INTRA_TIER",
            current_tier="tier2",
            target_tier="tier2",
            target_read_pool_nodes=next_read_pool_nodes,
            target_valkey_shards=next_valkey_shards,
            preserved_disk_size_gb=None,
            current_estimated_monthly_usd=current_cost_usd,
            target_estimated_monthly_usd=target_cost_usd,
            estimated_monthly_delta_usd=target_cost_usd - current_cost_usd,
            terraform_var_file=str(TIER_SPECS["tier2"]["var_file"]),
            terraform_command=build_terraform_plan_command(
                "tier2", next_read_pool_nodes, next_valkey_shards, None
            ),
            reasons=[
                f"sustained under-utilization for {telemetry.underutilized_hours}h (>= {SCALE_IN_INTRA_TIER_MIN_HOURS}h) within tier2"
            ],
            safety_warnings=[
                "Confirm Valkey working set fits reduced shard count before applying scale-in to prevent evictions.",
                "Read Pool node reduction runs without restarting Cloud SQL Primary.",
            ],
        )

    # Step 2: Inter-Tier downgrade requires 7-day hysteresis (168h)
    tier_index = TIER_ORDER.index(telemetry.current_tier)
    if tier_index == 0 or telemetry.underutilized_hours < SCALE_DOWN_INTER_TIER_MIN_HOURS:
        return None

    lower_tier = TIER_ORDER[tier_index - 1]
    lower_safe_rps = float(TIER_SPECS[lower_tier]["safe_sustained_rps"]) * SCALE_DOWN_HEADROOM_FACTOR
    if telemetry.peak_rps > lower_safe_rps:
        return None

    if lower_tier == "tier0" and not telemetry.allow_downgrade_to_tier0:
        return CapacityDecision(
            action="HOLD_SLA_CONTRACT_FLOOR",
            current_tier=telemetry.current_tier,
            target_tier=telemetry.current_tier,
            target_read_pool_nodes=telemetry.current_read_pool_nodes,
            target_valkey_shards=telemetry.current_valkey_shards,
            preserved_disk_size_gb=None,
            current_estimated_monthly_usd=current_cost_usd,
            target_estimated_monthly_usd=current_cost_usd,
            estimated_monthly_delta_usd=0,
            terraform_var_file=str(TIER_SPECS[telemetry.current_tier]["var_file"]),
            terraform_command=build_terraform_plan_command(
                telemetry.current_tier,
                telemetry.current_read_pool_nodes,
                telemetry.current_valkey_shards,
                None,
            ),
            reasons=[
                f"underutilized for {telemetry.underutilized_hours}h, but commercial tier1->tier0 downgrade is blocked by SLA contract floor"
            ],
            safety_warnings=[
                "tier0 removes REGIONAL HA SLA (99.50%) and reintroduces Cloud Run min=0 cold starts (11-18s). Pass --allow-downgrade-to-tier0 only for non-commercial/demo cost cutting."
            ],
        )

    lower_read_pool_nodes = int(TIER_SPECS[lower_tier]["default_read_pool_nodes"])
    lower_valkey_shards = int(TIER_SPECS[lower_tier]["default_valkey_shards"])
    lower_default_disk_gb = int(TIER_SPECS[lower_tier]["default_disk_size_gb"])
    preserved_disk_size_gb = (
        telemetry.current_disk_size_gb
        if telemetry.current_disk_size_gb > lower_default_disk_gb
        else None
    )
    target_cost_usd = estimate_monthly_cost_usd(lower_tier, lower_read_pool_nodes, lower_valkey_shards)

    warnings = [
        "Execute Cloud SQL Primary compute downgrade inside a scheduled maintenance window (planned HA failover takes seconds; ZONAL restart takes 1-3 minutes).",
    ]
    if preserved_disk_size_gb is not None:
        warnings.append(
            f"Preserving db_disk_size_gb_override={preserved_disk_size_gb} GB to avoid Cloud SQL disk-shrink downtime. Shrink storage separately only when unused capacity exceeds safety buffer."
        )
    if lower_tier == "tier0":
        warnings.append(
            "Downgrading to tier0 destroys Memorystore Valkey and reverts to 32 MiB local Caffeine (up to 2s cross-instance stale window) and min=0 cold starts."
        )
    else:
        warnings.append(
            "Downgrading tier2->tier1 removes Enterprise Plus Read Pool and switches Valkey CLUSTER to 1-shard HA; verify working set fits STANDARD_SMALL."
        )

    return CapacityDecision(
        action="SCALE_DOWN",
        current_tier=telemetry.current_tier,
        target_tier=lower_tier,
        target_read_pool_nodes=lower_read_pool_nodes,
        target_valkey_shards=lower_valkey_shards,
        preserved_disk_size_gb=preserved_disk_size_gb,
        current_estimated_monthly_usd=current_cost_usd,
        target_estimated_monthly_usd=target_cost_usd,
        estimated_monthly_delta_usd=target_cost_usd - current_cost_usd,
        terraform_var_file=str(TIER_SPECS[lower_tier]["var_file"]),
        terraform_command=build_terraform_plan_command(
            lower_tier, lower_read_pool_nodes, lower_valkey_shards, preserved_disk_size_gb
        ),
        reasons=[
            f"all metrics below scale-down hysteresis thresholds for {telemetry.underutilized_hours}h (>= {SCALE_DOWN_INTER_TIER_MIN_HOURS}h)",
            f"peak_rps {telemetry.peak_rps:.1f} <= {lower_safe_rps:.1f} ({lower_tier} 60% safe headroom)",
        ],
        safety_warnings=warnings,
    )


def evaluate_capacity_decision(telemetry: CapacityTelemetryInput) -> CapacityDecision:
    if telemetry.current_tier not in TIER_SPECS:
        raise ValueError(f"Unsupported current_tier '{telemetry.current_tier}'; expected one of {TIER_ORDER}")

    current_cost_usd = estimate_monthly_cost_usd(
        telemetry.current_tier,
        telemetry.current_read_pool_nodes,
        telemetry.current_valkey_shards,
    )

    breaches = collect_scale_up_breaches(telemetry)
    if breaches and telemetry.sustain_minutes >= SCALE_UP_MIN_SUSTAIN_MINUTES:
        return evaluate_scale_up(telemetry, breaches, current_cost_usd)

    scale_down_decision = evaluate_scale_down(telemetry, current_cost_usd)
    if scale_down_decision is not None:
        return scale_down_decision

    reasons = ["metrics within active tier envelope; GCP Fast Loop autoscaling handles normal variance"]
    if breaches:
        reasons = [
            f"breach observed ({', '.join(breaches)}) but sustain_minutes={telemetry.sustain_minutes} < {SCALE_UP_MIN_SUSTAIN_MINUTES}m debounce"
        ]
    return CapacityDecision(
        action="HOLD",
        current_tier=telemetry.current_tier,
        target_tier=telemetry.current_tier,
        target_read_pool_nodes=telemetry.current_read_pool_nodes,
        target_valkey_shards=telemetry.current_valkey_shards,
        preserved_disk_size_gb=None,
        current_estimated_monthly_usd=current_cost_usd,
        target_estimated_monthly_usd=current_cost_usd,
        estimated_monthly_delta_usd=0,
        terraform_var_file=str(TIER_SPECS[telemetry.current_tier]["var_file"]),
        terraform_command=build_terraform_plan_command(
            telemetry.current_tier,
            telemetry.current_read_pool_nodes,
            telemetry.current_valkey_shards,
            None,
        ),
        reasons=reasons,
        safety_warnings=[],
    )


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Evaluate cost-bounded step-by-step scale-up and scale-down tier transitions for Settlebook."
    )
    parser.add_argument("--input-json", type=Path, help="Optional JSON file containing telemetry fields")
    parser.add_argument("--current-tier", choices=TIER_ORDER, default="tier0")
    parser.add_argument("--cache-fallthrough-percent", type=float, default=5.0)
    parser.add_argument("--db-saturation-percent", type=float, default=20.0)
    parser.add_argument("--shed-rate-percent", type=float, default=0.0)
    parser.add_argument("--api-cpu-p95-percent", type=float, default=20.0)
    parser.add_argument("--cloudsql-cpu-percent", type=float, default=15.0)
    parser.add_argument("--pinned-at-max-instances", action="store_true")
    parser.add_argument("--peak-rps", type=float, default=10.0)
    parser.add_argument("--sustain-minutes", type=int, default=0)
    parser.add_argument("--underutilized-hours", type=int, default=0)
    parser.add_argument("--max-monthly-budget-usd", type=int, default=None)
    parser.add_argument("--current-disk-size-gb", type=int, default=None)
    parser.add_argument("--current-read-pool-nodes", type=int, default=None)
    parser.add_argument("--current-valkey-shards", type=int, default=None)
    parser.add_argument("--allow-downgrade-to-tier0", action="store_true")
    return parser.parse_args(argv)


def build_input_from_args(args: argparse.Namespace) -> CapacityTelemetryInput:
    if args.input_json is not None:
        raw = json.loads(args.input_json.read_text(encoding="utf-8"))
        tier_name = str(raw["current_tier"])
        spec = TIER_SPECS[tier_name]
        return CapacityTelemetryInput(
            current_tier=tier_name,
            cache_fallthrough_percent=float(raw.get("cache_fallthrough_percent", 0.0)),
            db_saturation_percent=float(raw.get("db_saturation_percent", 0.0)),
            shed_rate_percent=float(raw.get("shed_rate_percent", 0.0)),
            api_cpu_p95_percent=float(raw.get("api_cpu_p95_percent", 0.0)),
            cloudsql_cpu_percent=float(raw.get("cloudsql_cpu_percent", 0.0)),
            pinned_at_max_instances=bool(raw.get("pinned_at_max_instances", False)),
            peak_rps=float(raw.get("peak_rps", 0.0)),
            sustain_minutes=int(raw.get("sustain_minutes", 0)),
            underutilized_hours=int(raw.get("underutilized_hours", 0)),
            max_monthly_budget_usd=int(raw.get("max_monthly_budget_usd", spec["estimated_monthly_usd"])),
            current_disk_size_gb=int(raw.get("current_disk_size_gb", spec["default_disk_size_gb"])),
            current_read_pool_nodes=int(raw.get("current_read_pool_nodes", spec["default_read_pool_nodes"])),
            current_valkey_shards=int(raw.get("current_valkey_shards", spec["default_valkey_shards"])),
            allow_downgrade_to_tier0=bool(raw.get("allow_downgrade_to_tier0", False)),
        )

    spec = TIER_SPECS[args.current_tier]
    return CapacityTelemetryInput(
        current_tier=args.current_tier,
        cache_fallthrough_percent=args.cache_fallthrough_percent,
        db_saturation_percent=args.db_saturation_percent,
        shed_rate_percent=args.shed_rate_percent,
        api_cpu_p95_percent=args.api_cpu_p95_percent,
        cloudsql_cpu_percent=args.cloudsql_cpu_percent,
        pinned_at_max_instances=args.pinned_at_max_instances,
        peak_rps=args.peak_rps,
        sustain_minutes=args.sustain_minutes,
        underutilized_hours=args.underutilized_hours,
        max_monthly_budget_usd=(
            args.max_monthly_budget_usd
            if args.max_monthly_budget_usd is not None
            else int(spec["estimated_monthly_usd"])
        ),
        current_disk_size_gb=(
            args.current_disk_size_gb
            if args.current_disk_size_gb is not None
            else int(spec["default_disk_size_gb"])
        ),
        current_read_pool_nodes=(
            args.current_read_pool_nodes
            if args.current_read_pool_nodes is not None
            else int(spec["default_read_pool_nodes"])
        ),
        current_valkey_shards=(
            args.current_valkey_shards
            if args.current_valkey_shards is not None
            else int(spec["default_valkey_shards"])
        ),
        allow_downgrade_to_tier0=args.allow_downgrade_to_tier0,
    )


def main(argv: list[str] | None = None) -> int:
    parsed = parse_args(sys.argv[1:] if argv is None else argv)
    telemetry = build_input_from_args(parsed)
    decision = evaluate_capacity_decision(telemetry)
    print(json.dumps(asdict(decision), ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
