#!/usr/bin/env python3
# ---
# title: scripts/infra/test_terraform_tag_rollback
# description: 'Terraform 이전 Git 태그(infra-prod-*) 롤백 안전성 게이트·기준점 태깅·격리 worktree CLI 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-27'
# updated_date: '2027-01-02'
# ---
# [왜] Terraform 인프라 태그 롤백 시 app-prod-* 교차 오입력·명령 옵션 주입·보호 자원(Cloud SQL/VPC/WIF/시크릿) 삭제·
#   Cloud SQL 디스크 축소·임시 worktree 미정리 같은 치명적 회귀를 오프라인 단위 테스트로 영구 봉쇄한다.
# [동작] 입력: 모의 Terraform plan JSON 및 모의 command runner ->
#   처리: ref 형식 검증, NO_CHANGES/SAFE_TO_APPLY/BLOCKED_DESTRUCTIVE/BLOCKED_PROTECTED_RESOURCE/디스크 축소 판정,
#   기준점 태그 순번 산출, apply 이중 확인 차단, 예외 시 finally worktree 강제 정리 단언 ->
#   출력: unittest PASS/FAIL 판정.
# [확인] python3 -m unittest scripts/infra/test_terraform_tag_rollback.py -v, ruff check, source-header lint --strict .로 검증한다.
# [한계] 실제 GCP 원격 tfstate 조회·적용은 terraform-ref-rollback.yml 및 운영자 로컬 CLI 실행으로 병행 확인한다.
"""Unit tests for Terraform Git-tag rollback safety gate and isolated worktree CLI."""

from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Sequence
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import check_terraform_plan_safety as safety_module
import terraform_tag_rollback as rollback_module


def _completed(returncode: int = 0, stdout: str = "", stderr: str = "") -> subprocess.CompletedProcess[str]:
    return subprocess.CompletedProcess(args=["mock"], returncode=returncode, stdout=stdout, stderr=stderr)


class TerraformPlanSafetyUnitTest(unittest.TestCase):
    """Verify strict ref validation and destructive/protected plan blocking."""

    def test_validate_infra_target_ref_accepts_infra_tag_and_sha_and_rejects_app_or_injection(self) -> None:
        self.assertEqual(
            safety_module.validate_infra_target_ref("infra-prod-20261227-1"),
            "infra-prod-20261227-1",
        )
        valid_sha = "ae11afc498cd5ba2c2790a052ba006ec3f447ce1"
        self.assertEqual(safety_module.validate_infra_target_ref(valid_sha), valid_sha)

        for rejected_ref in (
            "",
            "   ",
            "app-prod-20261227-1",
            "main",
            "v1.0.0",
            "--exec=sh",
            "../infra-prod-20261227-1",
            "infra-prod-20261301-1",
            "infra-prod-20261227-0",
            "infra-prod-20261227-1;rm -rf /",
            "AE11AFC498CD5BA2C2790A052BA006EC3F447CE1",
        ):
            with self.subTest(rejected_ref=rejected_ref), self.assertRaises(ValueError):
                safety_module.validate_infra_target_ref(rejected_ref)

    def test_no_changes_and_safe_in_place_updates_pass(self) -> None:
        no_change_report = safety_module.evaluate_terraform_plan_safety(
            {"resource_changes": [{"address": "google_sql_database_instance.postgres", "type": "google_sql_database_instance", "change": {"actions": ["no-op"]}}]},
            target_ref="infra-prod-20261227-1",
        )
        self.assertEqual(no_change_report["verdict"], "NO_CHANGES")
        self.assertTrue(no_change_report["passed"])

        safe_update_plan = {
            "resource_changes": [
                {
                    "address": "google_monitoring_alert_policy.cloudrun_5xx_spike[0]",
                    "type": "google_monitoring_alert_policy",
                    "change": {"actions": ["update"], "before": {}, "after": {}},
                },
                {
                    "address": "google_logging_metric.cache_hit_ratio_degraded[0]",
                    "type": "google_logging_metric",
                    "change": {"actions": ["create"], "before": None, "after": {}},
                },
            ]
        }
        safe_report = safety_module.evaluate_terraform_plan_safety(
            safe_update_plan,
            target_ref="infra-prod-20261227-1",
        )
        self.assertEqual(safe_report["verdict"], "SAFE_TO_APPLY")
        self.assertTrue(safe_report["passed"])
        self.assertEqual(safe_report["counts"]["create"], 1)
        self.assertEqual(safe_report["counts"]["update"], 1)
        markdown_output = safety_module.render_plan_safety_markdown(safe_report)
        self.assertIn("terraform_tag_rollback.py apply --ref infra-prod-20261227-1 --confirm-ref infra-prod-20261227-1", markdown_output)

    def test_non_protected_delete_is_blocked_unless_explicitly_allowed(self) -> None:
        non_protected_delete_plan = {
            "resource_changes": [
                {
                    "address": "google_monitoring_alert_policy.cache_hit_ratio_degraded[0]",
                    "type": "google_monitoring_alert_policy",
                    "change": {"actions": ["delete"], "before": {}, "after": None},
                }
            ]
        }
        blocked_report = safety_module.evaluate_terraform_plan_safety(
            non_protected_delete_plan,
            target_ref="infra-prod-20261227-1",
            allow_destructive=False,
        )
        self.assertEqual(blocked_report["verdict"], "BLOCKED_DESTRUCTIVE")
        self.assertFalse(blocked_report["passed"])
        self.assertEqual(blocked_report["counts"]["delete"], 1)

        unlocked_report = safety_module.evaluate_terraform_plan_safety(
            non_protected_delete_plan,
            target_ref="infra-prod-20261227-1",
            allow_destructive=True,
        )
        self.assertEqual(unlocked_report["verdict"], "SAFE_TO_APPLY")
        self.assertTrue(unlocked_report["passed"])

    def test_protected_resource_replace_and_cloudsql_disk_shrink_are_hard_blocked(self) -> None:
        protected_replace_plan = {
            "resource_changes": [
                {
                    "address": "google_sql_database_instance.postgres",
                    "type": "google_sql_database_instance",
                    "change": {
                        "actions": ["delete", "create"],
                        "before": {"settings": [{"disk_size": 100}]},
                        "after": {"settings": [{"disk_size": 100}]},
                    },
                }
            ]
        }
        blocked_even_with_allow = safety_module.evaluate_terraform_plan_safety(
            protected_replace_plan,
            target_ref="infra-prod-20261227-1",
            allow_destructive=True,
        )
        self.assertEqual(blocked_even_with_allow["verdict"], "BLOCKED_PROTECTED_RESOURCE")
        self.assertFalse(blocked_even_with_allow["passed"])
        self.assertEqual(blocked_even_with_allow["counts"]["protected_hazards"], 1)

        disk_shrink_plan = {
            "resource_changes": [
                {
                    "address": "google_sql_database_instance.postgres",
                    "type": "google_sql_database_instance",
                    "change": {
                        "actions": ["update"],
                        "before": {"settings": [{"disk_size": 200}]},
                        "after": {"settings": [{"disk_size": 100}]},
                    },
                }
            ]
        }
        shrink_report = safety_module.evaluate_terraform_plan_safety(
            disk_shrink_plan,
            target_ref="infra-prod-20261227-1",
            allow_destructive=True,
            allow_protected_destructive=True,
        )
        self.assertEqual(shrink_report["verdict"], "BLOCKED_PROTECTED_RESOURCE")
        self.assertFalse(shrink_report["passed"])
        self.assertEqual(shrink_report["counts"]["disk_shrink_hazards"], 1)
        self.assertIn("db_disk_size_gb_override=200", shrink_report["blocking_reasons"][0])

    def test_cli_validate_ref_and_plan_json_exit_codes(self) -> None:
        self.assertEqual(safety_module.main(["--validate-ref", "infra-prod-20261227-1"]), 0)
        self.assertEqual(safety_module.main(["--validate-ref", "app-prod-20261227-1"]), 1)

        with tempfile.TemporaryDirectory() as temporary_dir:
            plan_path = Path(temporary_dir) / "plan.json"
            summary_path = Path(temporary_dir) / "summary.md"
            plan_path.write_text(json.dumps({"resource_changes": []}), encoding="utf-8")
            exit_code = safety_module.main([
                "--plan-json",
                str(plan_path),
                "--target-ref",
                "infra-prod-20261227-1",
                "--step-summary",
                str(summary_path),
                "--json",
            ])
            self.assertEqual(exit_code, 0)
            self.assertIn("NO_CHANGES", summary_path.read_text(encoding="utf-8"))


class TerraformTagRollbackCliUnitTest(unittest.TestCase):
    """Verify baseline tag sequencing, double-confirm apply guard, and worktree cleanup."""

    def test_compute_next_infra_baseline_tag_increments_per_date(self) -> None:
        existing_tags = [
            "infra-prod-20261226-3",
            "infra-prod-20261227-1",
            "infra-prod-20261227-2",
            "app-prod-20261227-9",
        ]
        self.assertEqual(
            rollback_module.compute_next_infra_baseline_tag(existing_tags, "20261227"),
            "infra-prod-20261227-3",
        )
        self.assertEqual(
            rollback_module.compute_next_infra_baseline_tag(existing_tags, "20261228"),
            "infra-prod-20261228-1",
        )

    def test_tag_baseline_blocks_dirty_tree_and_creates_signed_tag_when_executed(self) -> None:
        runtime_vars = rollback_module.TerraformRuntimeVariables()
        with self.assertRaises(RuntimeError):
            rollback_module.run_tag_baseline(
                Path("/tmp"),
                runtime_vars=runtime_vars,
                date_yyyymmdd="20261227",
                skip_live_plan_check=True,
                runner=lambda command, _cwd: _completed(0, stdout=" M infra/terraform/cloudsql.tf\n"),
            )

        recorded_commands: list[list[str]] = []

        def fake_runner(command: Sequence[str], _cwd: Path) -> subprocess.CompletedProcess[str]:
            cmd_list = list(command)
            recorded_commands.append(cmd_list)
            if cmd_list[:2] == ["git", "status"]:
                return _completed(0, stdout="")
            if cmd_list[:2] == ["git", "rev-parse"]:
                return _completed(0, stdout="ae11afc498cd5ba2c2790a052ba006ec3f447ce1\n")
            if cmd_list[:2] == ["git", "tag"] and "-l" in cmd_list:
                return _completed(0, stdout="infra-prod-20261227-1\n")
            return _completed(0, stdout="")

        result = rollback_module.run_tag_baseline(
            Path("/tmp"),
            runtime_vars=runtime_vars,
            date_yyyymmdd="20261227",
            execute=True,
            skip_live_plan_check=True,
            runner=fake_runner,
        )
        self.assertEqual(result["tag"], "infra-prod-20261227-2")
        self.assertTrue(result["executed"])
        self.assertTrue(any(cmd[:3] == ["git", "tag", "-s"] for cmd in recorded_commands))

    def test_apply_requires_matching_confirm_ref_and_always_cleans_worktree(self) -> None:
        runtime_vars = rollback_module.TerraformRuntimeVariables()
        with self.assertRaises(ValueError):
            rollback_module.run_worktree_rollback(
                Path("/tmp"),
                target_ref="infra-prod-20261227-1",
                runtime_vars=runtime_vars,
                apply_changes=True,
                confirm_ref="infra-prod-20261227-2",
            )

        recorded_commands: list[list[str]] = []

        def failing_plan_runner(command: Sequence[str], _cwd: Path) -> subprocess.CompletedProcess[str]:
            cmd_list = list(command)
            recorded_commands.append(cmd_list)
            if cmd_list[:2] == ["git", "rev-parse"]:
                return _completed(0, stdout="ae11afc498cd5ba2c2790a052ba006ec3f447ce1\n")
            if cmd_list[:3] == ["git", "worktree", "add"]:
                worktree_tf_dir = Path(cmd_list[4]) / "infra" / "terraform"
                worktree_tf_dir.mkdir(parents=True, exist_ok=True)
                return _completed(0)
            if cmd_list[0] == "terraform" and "init" in cmd_list:
                return _completed(0)
            if cmd_list[0] == "terraform" and "plan" in cmd_list:
                return _completed(1, stderr="simulated GCP auth failure")
            return _completed(0)

        with self.assertRaises(RuntimeError):
            rollback_module.run_worktree_rollback(
                Path("/tmp"),
                target_ref="infra-prod-20261227-1",
                runtime_vars=runtime_vars,
                apply_changes=False,
                runner=failing_plan_runner,
            )

        self.assertTrue(
            any(cmd[:4] == ["git", "worktree", "remove", "--force"] for cmd in recorded_commands),
            "Temporary git worktree must always be removed in finally block on failure",
        )

    def test_apply_blocks_destructive_plan_without_calling_terraform_apply(self) -> None:
        runtime_vars = rollback_module.TerraformRuntimeVariables()
        recorded_commands: list[list[str]] = []

        def destructive_plan_runner(command: Sequence[str], _cwd: Path) -> subprocess.CompletedProcess[str]:
            cmd_list = list(command)
            recorded_commands.append(cmd_list)
            if cmd_list[:2] == ["git", "rev-parse"]:
                return _completed(0, stdout="ae11afc498cd5ba2c2790a052ba006ec3f447ce1\n")
            if cmd_list[:3] == ["git", "worktree", "add"]:
                (Path(cmd_list[4]) / "infra" / "terraform").mkdir(parents=True, exist_ok=True)
                return _completed(0)
            if cmd_list[0] == "terraform" and "init" in cmd_list:
                return _completed(0)
            if cmd_list[0] == "terraform" and "plan" in cmd_list:
                return _completed(2)
            if cmd_list[0] == "terraform" and "show" in cmd_list:
                return _completed(
                    0,
                    stdout=json.dumps({
                        "resource_changes": [
                            {
                                "address": "google_sql_database_instance.postgres",
                                "type": "google_sql_database_instance",
                                "change": {"actions": ["delete", "create"], "before": {}, "after": {}},
                            }
                        ]
                    }),
                )
            return _completed(0)

        result = rollback_module.run_worktree_rollback(
            Path("/tmp"),
            target_ref="infra-prod-20261227-1",
            runtime_vars=runtime_vars,
            apply_changes=True,
            confirm_ref="infra-prod-20261227-1",
            runner=destructive_plan_runner,
        )
        self.assertEqual(result["status"], "BLOCKED")
        self.assertFalse(result["applied"])
        self.assertFalse(
            any(cmd[0] == "terraform" and "apply" in cmd for cmd in recorded_commands),
            "terraform apply must never be called when safety gate blocks the plan",
        )
        self.assertTrue(any(cmd[:4] == ["git", "worktree", "remove", "--force"] for cmd in recorded_commands))


if __name__ == "__main__":
    unittest.main()
