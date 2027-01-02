#!/usr/bin/env python3
# ---
# title: scripts/infra/test_capacity_tier_evaluator
# description: '비용 기반 양방향 스케일아웃·스케일다운 의사결정기(evaluate_capacity_tier.py) 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] 지표 급등 시 1단계 승격·예산 상한 차단·단기 스파이크 디바운스와 지표 하락 시 24시간/7일 히스테리시스·
#   SLA 하한 보호·디스크 크기 보존 스케일다운 규칙이 회귀 없이 동작함을 자동 검증해야 한다.
# [동작] evaluate_capacity_decision과 CLI 진입점에 대해 정상 유지, 1단계 승격, 예산 상한 차단, Tier 2 내부 확장/축소,
#   7일 히스테리시스 스케일다운 및 디스크 보존, SLA 하한 차단 시나리오 9종을 단언한다.
# [확인] python3 -m unittest scripts/infra/test_capacity_tier_evaluator.py 통과로 검증한다.
# [한계] 실제 Cloud Monitoring 시계열 API 조회는 포함하지 않고 순수 판정 로직과 CLI 직렬화만 검증한다.

from __future__ import annotations

import json
from pathlib import Path
import subprocess
import sys
import unittest

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from evaluate_capacity_tier import (  # noqa: E402
    CapacityTelemetryInput,
    evaluate_capacity_decision,
)


class CapacityTierEvaluatorTest(unittest.TestCase):
    def test_debounce_blocks_short_spike_scale_up(self) -> None:
        telemetry = CapacityTelemetryInput(
            current_tier="tier0",
            cache_fallthrough_percent=40.0,
            db_saturation_percent=85.0,
            shed_rate_percent=1.2,
            api_cpu_p95_percent=82.0,
            cloudsql_cpu_percent=78.0,
            pinned_at_max_instances=True,
            peak_rps=35.0,
            sustain_minutes=3,
            underutilized_hours=0,
            max_monthly_budget_usd=500,
            current_disk_size_gb=20,
            current_read_pool_nodes=0,
            current_valkey_shards=0,
        )
        decision = evaluate_capacity_decision(telemetry)
        self.assertEqual(decision.action, "HOLD")
        self.assertEqual(decision.target_tier, "tier0")
        self.assertIn("debounce", decision.reasons[0])

    def test_tier0_promotes_to_tier1_when_budget_allows(self) -> None:
        telemetry = CapacityTelemetryInput(
            current_tier="tier0",
            cache_fallthrough_percent=32.0,
            db_saturation_percent=75.0,
            shed_rate_percent=0.8,
            api_cpu_p95_percent=74.0,
            cloudsql_cpu_percent=72.0,
            pinned_at_max_instances=True,
            peak_rps=30.0,
            sustain_minutes=6,
            underutilized_hours=0,
            max_monthly_budget_usd=500,
            current_disk_size_gb=20,
            current_read_pool_nodes=0,
            current_valkey_shards=0,
        )
        decision = evaluate_capacity_decision(telemetry)
        self.assertEqual(decision.action, "SCALE_UP")
        self.assertEqual(decision.target_tier, "tier1")
        self.assertEqual(decision.estimated_monthly_delta_usd, 390)
        self.assertIn("environments/tier1-standard-ha.tfvars.example", decision.terraform_command)

    def test_budget_cap_blocks_scale_up_and_preserves_load_shedding(self) -> None:
        telemetry = CapacityTelemetryInput(
            current_tier="tier0",
            cache_fallthrough_percent=35.0,
            db_saturation_percent=80.0,
            shed_rate_percent=1.0,
            api_cpu_p95_percent=75.0,
            cloudsql_cpu_percent=75.0,
            pinned_at_max_instances=True,
            peak_rps=30.0,
            sustain_minutes=10,
            underutilized_hours=0,
            max_monthly_budget_usd=10,
            current_disk_size_gb=20,
            current_read_pool_nodes=0,
            current_valkey_shards=0,
        )
        decision = evaluate_capacity_decision(telemetry)
        self.assertEqual(decision.action, "HOLD_BUDGET_CAP")
        self.assertEqual(decision.target_tier, "tier0")
        self.assertGreater(decision.estimated_monthly_delta_usd, 0)

    def test_tier2_intra_tier_scale_out_and_scale_in_by_cost(self) -> None:
        scale_out = evaluate_capacity_decision(
            CapacityTelemetryInput(
                current_tier="tier2",
                cache_fallthrough_percent=30.0,
                db_saturation_percent=76.0,
                shed_rate_percent=0.6,
                api_cpu_p95_percent=60.0,
                cloudsql_cpu_percent=75.0,
                pinned_at_max_instances=False,
                peak_rps=450.0,
                sustain_minutes=10,
                underutilized_hours=0,
                max_monthly_budget_usd=3000,
                current_disk_size_gb=200,
                current_read_pool_nodes=2,
                current_valkey_shards=2,
            )
        )
        self.assertEqual(scale_out.action, "SCALE_OUT_INTRA_TIER")
        self.assertEqual(scale_out.target_read_pool_nodes, 4)
        self.assertEqual(scale_out.target_valkey_shards, 3)
        self.assertIn("db_read_pool_node_count_override=4", scale_out.terraform_command)
        self.assertIn("valkey_shard_count_override=3", scale_out.terraform_command)

        scale_in = evaluate_capacity_decision(
            CapacityTelemetryInput(
                current_tier="tier2",
                cache_fallthrough_percent=4.0,
                db_saturation_percent=18.0,
                shed_rate_percent=0.0,
                api_cpu_p95_percent=15.0,
                cloudsql_cpu_percent=12.0,
                pinned_at_max_instances=False,
                peak_rps=120.0,
                sustain_minutes=0,
                underutilized_hours=24,
                max_monthly_budget_usd=3000,
                current_disk_size_gb=200,
                current_read_pool_nodes=4,
                current_valkey_shards=3,
            )
        )
        self.assertEqual(scale_in.action, "SCALE_IN_INTRA_TIER")
        self.assertEqual(scale_in.target_read_pool_nodes, 2)
        self.assertEqual(scale_in.target_valkey_shards, 2)
        self.assertLess(scale_in.estimated_monthly_delta_usd, 0)

    def test_tier2_scales_down_to_tier1_after_7_days_preserving_disk_size(self) -> None:
        decision = evaluate_capacity_decision(
            CapacityTelemetryInput(
                current_tier="tier2",
                cache_fallthrough_percent=5.0,
                db_saturation_percent=15.0,
                shed_rate_percent=0.0,
                api_cpu_p95_percent=18.0,
                cloudsql_cpu_percent=14.0,
                pinned_at_max_instances=False,
                peak_rps=60.0,
                sustain_minutes=0,
                underutilized_hours=168,
                max_monthly_budget_usd=1800,
                current_disk_size_gb=200,
                current_read_pool_nodes=2,
                current_valkey_shards=2,
            )
        )
        self.assertEqual(decision.action, "SCALE_DOWN")
        self.assertEqual(decision.target_tier, "tier1")
        self.assertEqual(decision.preserved_disk_size_gb, 200)
        self.assertEqual(decision.estimated_monthly_delta_usd, -1400)
        self.assertIn('db_disk_size_gb_override=200', decision.terraform_command)

    def test_tier1_to_tier0_blocked_by_sla_floor_unless_explicitly_allowed(self) -> None:
        base_kwargs = dict(
            current_tier="tier1",
            cache_fallthrough_percent=2.0,
            db_saturation_percent=10.0,
            shed_rate_percent=0.0,
            api_cpu_p95_percent=10.0,
            cloudsql_cpu_percent=8.0,
            pinned_at_max_instances=False,
            peak_rps=8.0,
            sustain_minutes=0,
            underutilized_hours=200,
            max_monthly_budget_usd=400,
            current_disk_size_gb=100,
            current_read_pool_nodes=0,
            current_valkey_shards=1,
        )
        blocked = evaluate_capacity_decision(CapacityTelemetryInput(**base_kwargs, allow_downgrade_to_tier0=False))
        self.assertEqual(blocked.action, "HOLD_SLA_CONTRACT_FLOOR")
        self.assertEqual(blocked.target_tier, "tier1")

        allowed = evaluate_capacity_decision(CapacityTelemetryInput(**base_kwargs, allow_downgrade_to_tier0=True))
        self.assertEqual(allowed.action, "SCALE_DOWN")
        self.assertEqual(allowed.target_tier, "tier0")
        self.assertEqual(allowed.preserved_disk_size_gb, 100)
        self.assertEqual(allowed.estimated_monthly_delta_usd, -390)

    def test_cli_json_output(self) -> None:
        proc = subprocess.run(
            [
                sys.executable,
                str(SCRIPTS_DIR / "evaluate_capacity_tier.py"),
                "--current-tier",
                "tier1",
                "--db-saturation-percent",
                "78",
                "--sustain-minutes",
                "10",
                "--max-monthly-budget-usd",
                "2000",
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        payload = json.loads(proc.stdout)
        self.assertEqual(payload["action"], "SCALE_UP")
        self.assertEqual(payload["target_tier"], "tier2")


if __name__ == "__main__":
    unittest.main()
