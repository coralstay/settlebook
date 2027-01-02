#!/usr/bin/env python3
# ---
# title: scripts/verification/test_chaos_suite
# description: '4대 영역 카오스 엔지니어링 카탈로그 스키마, 위험 범위 가드, 정상 상태 사전 중단, 롤백 미중단 규약 및 SHA-256 변조 차단 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 카오스 엔지니어링 실행기 자체가 위험 범위 가드를 우회하거나, 사전 정상 상태 실패 시 장애를 주입하거나,
#   롤백 실패로 후속 정리를 건너뛰거나, 봉인 해시 변조를 놓치면 신뢰성 게이트가 무력화된다.
# [동작] unittest로 experiments.json 20종 Chaos Toolkit 스키마 준수, prod 환경 차단, 사전 steady-state 미달 즉시 중단,
#   Chaos Toolkit 실패 롤백 미중단 규약, 5종 SRE 실시간 장애 주입기, SHA-256 변조 및 마크다운 드리프트 차단을 검증한다.
# [확인] python3 -m unittest scripts/verification/test_chaos_suite.py -v 및 ci.yml infra-and-security 잡으로 검증한다.
# [한계] 실제 JVM/Testcontainers 장애 주입 실행은 ChaosFailurePacketAndRulesetIntegrationTest 및 --mode full로 검증한다.

"""Unit tests for Chaos Toolkit-compliant 4-domain Chaos Engineering suite."""

from __future__ import annotations

import copy
import json
import sys
import tempfile
import unittest
from pathlib import Path

REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
SCRIPTS_DIRECTORY = Path(__file__).resolve().parent
if str(SCRIPTS_DIRECTORY) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIRECTORY))

import run_chaos_suite as chaos_module


class ChaosCatalogAndLifecycleUnitTest(unittest.TestCase):
    def test_committed_catalog_satisfies_chaos_toolkit_spec_and_four_domains(self) -> None:
        catalog = json.loads(chaos_module.DEFAULT_CATALOG_PATH.read_text(encoding="utf-8"))
        errors = chaos_module.validate_chaos_catalog(catalog)
        self.assertEqual(errors, [], f"Catalog errors: {errors}")
        self.assertEqual(len(catalog["experiments"]), 20)

        counts_by_domain: dict[str, int] = {}
        for experiment in catalog["experiments"]:
            domain_id = str(experiment["domain"])
            counts_by_domain[domain_id] = counts_by_domain.get(domain_id, 0) + 1
        for required_domain in chaos_module.REQUIRED_DOMAINS:
            self.assertEqual(counts_by_domain.get(required_domain), 5)

    def test_catalog_validator_rejects_missing_blast_radius_guard_or_tolerance(self) -> None:
        catalog = json.loads(chaos_module.DEFAULT_CATALOG_PATH.read_text(encoding="utf-8"))
        mutated = copy.deepcopy(catalog)
        mutated["experiments"][0]["controls"] = []
        del mutated["experiments"][0]["steady-state-hypothesis"]["probes"][0]["tolerance"]
        errors = chaos_module.validate_chaos_catalog(mutated)
        self.assertTrue(any("blast-radius-guard" in error for error in errors))
        self.assertTrue(any("tolerance" in error for error in errors))

    def test_blast_radius_guard_blocks_production_environments(self) -> None:
        catalog = json.loads(chaos_module.DEFAULT_CATALOG_PATH.read_text(encoding="utf-8"))
        experiment = catalog["experiments"][0]
        outcome = chaos_module.run_single_experiment(
            experiment,
            mode="fast",
            environment="production",
        )
        self.assertFalse(outcome["passed"])
        self.assertEqual(outcome["status"], "BLOCKED_BY_BLAST_RADIUS_GUARD")
        self.assertEqual(outcome["method_results"], [])

    def test_pre_steady_state_failure_bails_before_method_injection(self) -> None:
        method_invoked = {"called": False}

        def failing_probe() -> bool:
            return False

        def forbidden_action() -> dict[str, bool]:
            method_invoked["called"] = True
            return {"passed": True}

        synthetic_experiment = {
            "id": "CHAOS-SYNTH-BAIL",
            "domain": "service-ops-sre",
            "title": "Pre-steady-state bailout test",
            "slices": ["O2"],
            "controls": [
                {
                    "name": "blast-radius-guard",
                    "provider": {
                        "type": "python",
                        "module": "synthetic",
                        "func": "enforce_blast_radius_guard",
                        "arguments": {
                            "allowed_environments": ["local-ephemeral"],
                            "prod_write_forbidden": True,
                            "max_duration_seconds": 60,
                            "abort_on_steady_state_failure": True,
                        },
                    },
                }
            ],
            "steady-state-hypothesis": {
                "title": "Must be True",
                "probes": [
                    {
                        "type": "probe",
                        "name": "failing-pre-probe",
                        "tolerance": True,
                        "provider": {"type": "python", "module": "synthetic", "func": "failing_probe"},
                    }
                ],
            },
            "method": [
                {
                    "type": "action",
                    "name": "must-not-run",
                    "execution_tier": "fast",
                    "provider": {"type": "python", "module": "synthetic", "func": "forbidden_action"},
                }
            ],
            "rollbacks": [
                {
                    "type": "action",
                    "name": "noop",
                    "provider": {"type": "python", "module": "synthetic", "func": "noop_ephemeral_rollback", "arguments": {"resource": "x"}},
                }
            ],
        }
        outcome = chaos_module.run_single_experiment(
            synthetic_experiment,
            mode="fast",
            environment="local-ephemeral",
            provider_registry={
                "failing_probe": failing_probe,
                "forbidden_action": forbidden_action,
                "noop_ephemeral_rollback": chaos_module.noop_ephemeral_rollback,
            },
        )
        self.assertFalse(outcome["passed"])
        self.assertEqual(outcome["status"], "BAIL_PRE_STEADY_STATE_FAILED")
        self.assertFalse(method_invoked["called"])

    def test_failed_rollback_does_not_bail_subsequent_rollback_actions(self) -> None:
        executed_rollbacks: list[str] = []

        def ok_probe() -> bool:
            return True

        def first_failing_rollback() -> dict[str, bool]:
            executed_rollbacks.append("first")
            raise RuntimeError("simulated rollback 1 failure")

        def second_succeeding_rollback() -> dict[str, bool]:
            executed_rollbacks.append("second")
            return {"rolled_back": True}

        synthetic_experiment = {
            "id": "CHAOS-SYNTH-ROLLBACK",
            "domain": "service-ops-sre",
            "title": "Rollback continuation per Chaos Toolkit spec",
            "slices": ["O2"],
            "controls": [
                {
                    "name": "blast-radius-guard",
                    "provider": {
                        "type": "python",
                        "module": "synthetic",
                        "func": "enforce_blast_radius_guard",
                        "arguments": {
                            "allowed_environments": ["local-ephemeral"],
                            "prod_write_forbidden": True,
                            "max_duration_seconds": 60,
                            "abort_on_steady_state_failure": True,
                        },
                    },
                }
            ],
            "steady-state-hypothesis": {
                "title": "Steady state ok",
                "probes": [
                    {
                        "type": "probe",
                        "name": "ok-probe",
                        "tolerance": True,
                        "provider": {"type": "python", "module": "synthetic", "func": "ok_probe"},
                    }
                ],
            },
            "method": [
                {
                    "type": "action",
                    "name": "ok-method",
                    "execution_tier": "fast",
                    "provider": {"type": "python", "module": "synthetic", "func": "ok_probe"},
                }
            ],
            "rollbacks": [
                {
                    "type": "action",
                    "name": "first-fails",
                    "provider": {"type": "python", "module": "synthetic", "func": "first_failing_rollback"},
                },
                {
                    "type": "action",
                    "name": "second-must-still-run",
                    "provider": {"type": "python", "module": "synthetic", "func": "second_succeeding_rollback"},
                },
            ],
        }
        outcome = chaos_module.run_single_experiment(
            synthetic_experiment,
            mode="fast",
            environment="local-ephemeral",
            provider_registry={
                "ok_probe": ok_probe,
                "first_failing_rollback": first_failing_rollback,
                "second_succeeding_rollback": second_succeeding_rollback,
            },
        )
        self.assertEqual(executed_rollbacks, ["first", "second"])
        self.assertFalse(outcome["passed"])
        self.assertEqual(len(outcome["rollback_results"]), 2)
        self.assertFalse(outcome["rollback_results"][0]["passed"])
        self.assertTrue(outcome["rollback_results"][1]["passed"])

    def test_fast_mode_executes_all_sre_fault_injectors_and_seals_report_with_tamper_detection(self) -> None:
        report = chaos_module.run_chaos_suite(mode="fast", environment="ci-ephemeral")
        self.assertEqual(report["verdict"], "PASS", f"Failed IDs: {report['failed_experiment_ids']}")
        self.assertEqual(report["total_experiments"], 20)
        self.assertEqual(report["passed_experiments"], 20)
        self.assertEqual(report["domain_summary"]["service-ops-sre"]["live_executed"], 5)

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            json_path = temp_root / "latest.json"
            md_path = temp_root / "CHAOS_REPORT.md"
            json_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            md_path.write_text(chaos_module.render_chaos_markdown(report), encoding="utf-8")

            self.assertEqual(
                chaos_module.verify_committed_chaos_artifacts(
                    report_json_path=json_path,
                    report_markdown_path=md_path,
                ),
                [],
            )

            # Tamper verdict or count -> SHA-256 seal must catch tampering
            tampered = copy.deepcopy(report)
            tampered["passed_experiments"] = 19
            json_path.write_text(json.dumps(tampered, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            tamper_errors = chaos_module.verify_committed_chaos_artifacts(
                report_json_path=json_path,
                report_markdown_path=md_path,
            )
            self.assertTrue(any("report_sha256" in error for error in tamper_errors))

    def test_committed_chaos_artifacts_pass_strict_verification(self) -> None:
        if not chaos_module.DEFAULT_REPORT_JSON_PATH.is_file():
            self.skipTest("Committed chaos report not yet generated")
        errors = chaos_module.verify_committed_chaos_artifacts()
        self.assertEqual(errors, [], f"Committed chaos report verification errors: {errors}")


if __name__ == "__main__":
    unittest.main()
