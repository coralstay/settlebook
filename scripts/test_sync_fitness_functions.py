#!/usr/bin/env python3
# ---
# title: scripts.test_sync_fitness_functions
# description: 아키텍처 피트니스 함수 단일 정본 검증기(scripts/sync_fitness_functions.py)의 실저장소 통과 및 전 오류 코드·워크플로 바인딩·제외 남용 차단 반증 단위 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-01'
# ---
# [왜] 피트니스 함수 단일 정본 검증기 자체가 미매핑 자산·bool 줄번호·줄 범위 이탈·워크플로 트리거/명령 미바인딩·
#   오류 삼킴(|| true)·제외 남용·자기참조 증거·홈 경로 유출·--strict 의미를 실제로 차단하는지 반증 단위 테스트로 입증해야 한다.
# [동작] 실저장소 카탈로그 검증 통과를 확인한 뒤, 인메모리 사본과 임시 워크스페이스에 15종의 결함을 각각 주입해
#   audit_fitness_catalog 및 main(--check --strict / --write --check)가 정확한 오류 코드로 실패하는지 검증한다.
# [확인] python3 -m unittest scripts/test_sync_fitness_functions.py -v 및 ruff check로 검증한다.
# [한계] 정적 역방향 커버리지와 워크플로 명령 바인딩·줄 범위 차단 동작을 검증하며, 개별 게이트의 런타임 동작은 각 스위트가 검증한다.

"""Unit and falsification tests for scripts/sync_fitness_functions.py."""

from __future__ import annotations

import copy
import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from sync_fitness_functions import (
    CATALOG_RELATIVE_PATH,
    FitnessCodebaseInventory,
    audit_fitness_catalog,
    collect_fitness_codebase_inventory,
    main,
    render_fitness_hub_markdown,
)


class SyncFitnessFunctionsUnitTest(unittest.TestCase):
    def setUp(self) -> None:
        self.catalog = json.loads((REPO_ROOT / CATALOG_RELATIVE_PATH).read_text(encoding="utf-8"))
        self.inventory = collect_fitness_codebase_inventory(REPO_ROOT)

    def test_live_repository_catalog_and_hub_pass_strict_check(self) -> None:
        findings, summary = audit_fitness_catalog(self.catalog, self.inventory, REPO_ROOT)
        self.assertEqual([], findings)
        self.assertGreaterEqual(summary["fitness_functions_total"], 91)
        self.assertEqual(
            summary["reverse_coverage"]["guard_scripts_live"],
            summary["reverse_coverage"]["guard_scripts_covered"]
            + summary["reverse_coverage"]["guard_scripts_excluded"],
        )
        self.assertEqual(
            summary["reverse_coverage"]["workflows_live"],
            summary["reverse_coverage"]["workflows_covered"] + summary["reverse_coverage"]["workflows_excluded"],
        )
        self.assertEqual(
            summary["reverse_coverage"]["k6_load_gates_live"],
            summary["reverse_coverage"]["k6_load_gates_covered"],
        )
        exit_code = main(["--repo-root", str(REPO_ROOT), "--check", "--strict"])
        self.assertEqual(0, exit_code)
        self.assertEqual(2, main(["--repo-root", str(REPO_ROOT), "--write", "--check"]))

    def test_unmapped_script_workflow_and_k6_gate_are_rejected(self) -> None:
        mutated_inventory = FitnessCodebaseInventory(
            guard_scripts=self.inventory.guard_scripts | frozenset({"scripts/new_unregistered_guard.py"}),
            workflows=self.inventory.workflows | frozenset({".github/workflows/unregistered.yaml"}),
            arch_and_verification_tests=self.inventory.arch_and_verification_tests,
            formal_specs=self.inventory.formal_specs,
            k6_load_gates=self.inventory.k6_load_gates | frozenset({"loadtest/k6/unregistered-load.js"}),
            terraform_gates=self.inventory.terraform_gates,
            frontend_gates=self.inventory.frontend_gates,
        )
        findings, summary = audit_fitness_catalog(self.catalog, mutated_inventory, REPO_ROOT)
        finding_codes = {item.code for item in findings}
        self.assertIn("UNMAPPED_GUARD_SCRIPT", finding_codes)
        self.assertIn("UNMAPPED_WORKFLOW", finding_codes)
        self.assertIn("UNMAPPED_K6_LOAD_GATE", finding_codes)
        rendered = render_fitness_hub_markdown(self.catalog, summary)
        self.assertIn("| `1` |", rendered)

    def test_bool_line_bounds_inverted_range_duplicate_id_and_invalid_enforcement_are_rejected(self) -> None:
        mutated_catalog = copy.deepcopy(self.catalog)
        mutated_catalog["fitness_functions"][0]["code_refs"][0]["start_line"] = True
        mutated_catalog["fitness_functions"][0]["code_refs"][0]["end_line"] = True
        mutated_catalog["fitness_functions"][1]["code_refs"][0]["start_line"] = 20
        mutated_catalog["fitness_functions"][1]["code_refs"][0]["end_line"] = 5
        mutated_catalog["fitness_functions"][1]["enforcement"] = "invalid-tier"
        mutated_catalog["fitness_functions"][1]["workflow_refs"] = [
            {"path": "scripts/not_a_workflow.py", "start_line": 1, "end_line": 1, "note": "bad prefix"}
        ]
        mutated_catalog["fitness_functions"][1]["id"] = mutated_catalog["fitness_functions"][0]["id"]
        mutated_catalog["fitness_functions"][0]["rationale_refs"] = []
        mutated_catalog["fitness_functions"][0]["evidence_refs"] = [
            {"path": "docs/specs/fitness-functions/catalog.json", "kind": "spec-ssot", "note": "self ref"}
        ]
        findings, _ = audit_fitness_catalog(mutated_catalog, self.inventory, REPO_ROOT)
        finding_codes = {item.code for item in findings}
        self.assertIn("INVALID_LINE_RANGE_TYPE", finding_codes)
        self.assertIn("OUT_OF_BOUNDS_LINE_RANGE", finding_codes)
        self.assertIn("DUPLICATE_FITNESS_ID", finding_codes)
        self.assertIn("INVALID_ENFORCEMENT", finding_codes)
        self.assertIn("INVALID_REF_PREFIX", finding_codes)
        self.assertIn("MISSING_RATIONALE_REFS", finding_codes)
        self.assertIn("SELF_REFERENTIAL_EVIDENCE_REF", finding_codes)

    def test_home_path_leak_exclusion_abuse_and_ci_missing_workflow_ref_are_rejected(self) -> None:
        mutated_catalog = copy.deepcopy(self.catalog)
        mutated_catalog["fitness_functions"][0]["failure_behavior"] = "See /Users/alice/local/report.log"
        mutated_catalog["fitness_functions"][0]["workflow_refs"] = []
        mutated_catalog["excluded_non_fitness_scripts"].append(
            {"path": "scripts/sync_fitness_functions.py", "reason": "trying to bypass active CI script"}
        )
        mutated_catalog["excluded_non_fitness_scripts"].append(
            {"path": "scripts/nonexistent_stale_script.py", "reason": "stale exclusion entry"}
        )
        if mutated_catalog["excluded_non_fitness_scripts"]:
            mutated_catalog["excluded_non_fitness_scripts"].append(
                dict(mutated_catalog["excluded_non_fitness_scripts"][0])
            )
        mutated_catalog["excluded_non_fitness_workflows"].append(
            {"path": ".github/workflows/ci.yml", "reason": "trying to exclude core CI workflow"}
        )
        findings, _ = audit_fitness_catalog(mutated_catalog, self.inventory, REPO_ROOT)
        finding_codes = {item.code for item in findings}
        self.assertIn("HOME_PATH_LEAK", finding_codes)
        self.assertIn("MISSING_WORKFLOW_REFS_FOR_CI_GATE", finding_codes)
        self.assertIn("FORBIDDEN_EXCLUSION_ACTIVE_CI_GATE", finding_codes)
        self.assertIn("STALE_EXCLUSION_PATH", finding_codes)
        self.assertIn("DUPLICATE_EXCLUSION_PATH", finding_codes)

    def test_strict_mode_enforces_workflow_trigger_command_binding_and_error_swallowing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            tmp_root = Path(tmp_dir)
            (tmp_root / "scripts").mkdir(parents=True)
            (tmp_root / ".github" / "workflows").mkdir(parents=True)
            (tmp_root / "docs" / "specs" / "fitness-functions").mkdir(parents=True)
            (tmp_root / "docs" / "adr").mkdir(parents=True)

            (tmp_root / "scripts" / "sample_guard.py").write_text("print('ok')\n", encoding="utf-8")
            (tmp_root / ".github" / "workflows" / "ci.yml").write_text(
                "name: CI\non:\n  pull_request:\n    branches: [main]\njobs:\n  test:\n    steps:\n"
                "      - run: python3 scripts/sample_guard.py\n",
                encoding="utf-8",
            )
            (tmp_root / ".github" / "workflows" / "manual.yml").write_text(
                "name: Manual\non:\n  workflow_dispatch:\njobs:\n  run:\n    steps:\n"
                "      - run: echo unrelated || true\n",
                encoding="utf-8",
            )
            (tmp_root / "docs" / "adr" / "0001.md").write_text("# ADR\n", encoding="utf-8")

            good_catalog = {
                "schema_version": 1,
                "updated_date": "2027-01-01",
                "title": "Mini Fitness Catalog",
                "description": "Mini test catalog",
                "categories": [{"id": "core", "title": "Core", "summary": "Core gates"}],
                "excluded_non_fitness_scripts": [],
                "excluded_non_fitness_workflows": [
                    {"path": ".github/workflows/manual.yml", "reason": "manual helper workflow not a fitness gate"}
                ],
                "fitness_functions": [
                    {
                        "id": "FF-CORE-01",
                        "category": "core",
                        "name": "Sample Guard",
                        "dimension": "code-quality",
                        "enforcement": "ci-pr-blocking",
                        "threshold_or_invariant": "exit 0",
                        "failure_behavior": "PR fail",
                        "code_refs": [
                            {"path": "scripts/sample_guard.py", "start_line": 1, "end_line": 1, "note": "sample"}
                        ],
                        "workflow_refs": [
                            {"path": ".github/workflows/ci.yml", "start_line": 8, "end_line": 8, "note": "ci"}
                        ],
                        "rationale_refs": [{"path": "docs/adr/0001.md", "reason": "ADR basis"}],
                        "evidence_refs": [
                            {"path": "docs/adr/0001.md", "kind": "spec-ssot", "note": "spec evidence"}
                        ],
                        "verify_command": "python3 scripts/sample_guard.py",
                    }
                ],
            }
            (tmp_root / CATALOG_RELATIVE_PATH).write_text(json.dumps(good_catalog), encoding="utf-8")
            self.assertEqual(0, main(["--repo-root", str(tmp_root), "--write"]))
            self.assertEqual(0, main(["--repo-root", str(tmp_root), "--check", "--strict"]))

            # Single-line anchor label must render ci.yml#L8 (not ci.yml#L8-L8)
            hub_text = (tmp_root / "docs" / "specs" / "fitness-functions" / "README.md").read_text(encoding="utf-8")
            self.assertIn("`ci.yml#L8`", hub_text)
            self.assertNotIn("`ci.yml#L8-L8`", hub_text)

            # Mutate workflow_refs to point at manual.yml (no pull_request, unbound command, swallows || true)
            bad_catalog = copy.deepcopy(good_catalog)
            bad_catalog["excluded_non_fitness_workflows"] = [
                {"path": ".github/workflows/ci.yml", "reason": "invalid exclusion"}
            ]
            bad_catalog["fitness_functions"][0]["workflow_refs"] = [
                {"path": ".github/workflows/manual.yml", "start_line": 7, "end_line": 7, "note": "wrong workflow"}
            ]
            bad_findings, _ = audit_fitness_catalog(
                bad_catalog, collect_fitness_codebase_inventory(tmp_root), tmp_root
            )
            bad_codes = {item.code for item in bad_findings}
            self.assertIn("CI_PR_BLOCKING_NO_PR_TRIGGER", bad_codes)
            self.assertIn("BLOCKING_WORKFLOW_SWALLOWS_FAILURE", bad_codes)
            self.assertIn("WORKFLOW_REF_UNBOUND_TO_GATE", bad_codes)

            # Without --strict, warning-only binding issue passes; with --strict it fails closed!
            warn_only_catalog = copy.deepcopy(good_catalog)
            warn_only_catalog["excluded_non_fitness_workflows"] = []
            warn_only_catalog["fitness_functions"][0]["workflow_refs"] = [
                {"path": ".github/workflows/manual.yml", "start_line": 7, "end_line": 7, "note": "manual"}
            ]
            # Keep ci.yml covered by a second entry so only warnings exist
            warn_only_catalog["fitness_functions"].append(
                {
                    "id": "FF-CORE-02",
                    "category": "core",
                    "name": "CI Wrapper",
                    "dimension": "code-quality",
                    "enforcement": "ci-pr-blocking",
                    "threshold_or_invariant": "exit 0",
                    "failure_behavior": "PR fail",
                    "code_refs": [
                        {"path": "scripts/sample_guard.py", "start_line": 1, "end_line": 1, "note": "sample"}
                    ],
                    "workflow_refs": [
                        {"path": ".github/workflows/ci.yml", "start_line": 8, "end_line": 8, "note": "ci"}
                    ],
                    "rationale_refs": [{"path": "docs/adr/0001.md", "reason": "ADR basis"}],
                    "evidence_refs": [
                        {"path": "docs/adr/0001.md", "kind": "spec-ssot", "note": "spec evidence"}
                    ],
                    "verify_command": "python3 scripts/sample_guard.py",
                }
            )
            (tmp_root / CATALOG_RELATIVE_PATH).write_text(json.dumps(warn_only_catalog), encoding="utf-8")
            self.assertEqual(0, main(["--repo-root", str(tmp_root), "--write"]))
            self.assertEqual(0, main(["--repo-root", str(tmp_root), "--check"]))
            self.assertEqual(1, main(["--repo-root", str(tmp_root), "--check", "--strict"]))


if __name__ == "__main__":
    unittest.main()
