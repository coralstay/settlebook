#!/usr/bin/env python3
# ---
# title: scripts.verification.test_llm_adversarial_chaos
# description: 주간 LLM 적대적 카오스 분석기(scripts/verification/run_llm_adversarial_chaos.py)의 다중 어댑터 우선순위·환각 격리·위험 범위 차단·SHA-256 봉인·이슈 승격 필터 단위 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 외부 LLM 분석 결과가 존재하지 않는 파일·범위 이탈 줄 번호·가짜 FF-* ID를 인용할 때 기계적으로 UNGROUNDED_CLAIM으로 격리하고,
#   프로덕션 쓰기 주입 차단·다중 프로바이더 우선순위·고위험 미검증 이슈 승격 조건이 정확히 동작하는지 오프라인 단위 테스트로 보장해야 한다.
# [동작] 소켓 없는 인메모리 HTTP 응답 스텁과 픽스처로 프로바이더 우선순위, 환각 격리, blast_radius_guard 거부,
#   SHA-256 --check 변조 탐지, 이슈 승격 필터를 검증한다.
# [확인] python3 -m unittest scripts/verification/test_llm_adversarial_chaos.py -v 및 ruff check로 검증한다.
# [한계] 실제 외부 LLM 서비스 응답 품질이 아닌 어댑터·보안 경계·근거 검증기·봉인 무결성의 결정론적 동작을 검증한다.

"""Unit and security-boundary tests for scripts/verification/run_llm_adversarial_chaos.py."""

from __future__ import annotations

import contextlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent.parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from run_llm_adversarial_chaos import (
    build_adversarial_prompt,
    build_report_document,
    enforce_blast_radius_guard,
    invoke_openai_compatible_chat,
    render_adversarial_markdown,
    resolve_llm_provider,
    select_issue_eligible_scenarios,
    validate_adversarial_scenarios,
    verify_sealed_report,
)


class _StubHttpBody:
    def __init__(self, payload: dict[str, Any]) -> None:
        self._buffer = io.BytesIO(json.dumps(payload).encode("utf-8"))

    def read(self) -> bytes:
        return self._buffer.read()


class LlmAdversarialChaosUnitTest(unittest.TestCase):
    def test_multi_provider_priority_and_graceful_fallback(self) -> None:
        res_openai = resolve_llm_provider(
            "auto",
            "",
            {
                "LLM_API_BASE_URL": "https://api.example.com/v1",
                "LLM_API_KEY": "secret-token",
                "LLM_MODEL": "custom-model",
                "GITHUB_MODELS_TOKEN": "gh-token",
                "COPILOT_GITHUB_TOKEN": "cp-token",
            },
            copilot_binary_finder=lambda _name: "/usr/local/bin/copilot",
        )
        self.assertEqual("openai_compatible", res_openai.provider)
        self.assertEqual("custom-model", res_openai.model)

        res_models = resolve_llm_provider(
            "auto",
            "",
            {"GITHUB_MODELS_TOKEN": "gh-token", "COPILOT_GITHUB_TOKEN": "cp-token"},
            copilot_binary_finder=lambda _name: "/usr/local/bin/copilot",
        )
        self.assertEqual("github_models", res_models.provider)

        res_copilot = resolve_llm_provider(
            "auto",
            "",
            {"COPILOT_GITHUB_TOKEN": "cp-token"},
            copilot_binary_finder=lambda _name: "/usr/local/bin/copilot",
        )
        self.assertEqual("copilot_cli", res_copilot.provider)

        res_offline = resolve_llm_provider(
            "auto",
            "",
            {},
            copilot_binary_finder=lambda _name: None,
        )
        self.assertEqual("offline_baseline", res_offline.provider)
        self.assertIn("LLM_SKIPPED_MISSING_CREDENTIALS", res_offline.reason)

    def test_blast_radius_guard_blocks_production_and_write_targets(self) -> None:
        allowed = enforce_blast_radius_guard("ci-ephemeral", prod_write_forbidden=True)
        self.assertTrue(allowed["prod_write_forbidden"])

        with self.assertRaises(ValueError):
            enforce_blast_radius_guard("prod", prod_write_forbidden=True)
        with self.assertRaises(ValueError):
            enforce_blast_radius_guard("ci-ephemeral", prod_write_forbidden=False)

    def test_grounding_validator_quarantines_hallucinations_and_filters_issues(self) -> None:
        raw_scenarios = [
            {
                "scenario_id": "LLM-BREAK-01",
                "persona": "settlement-ledger-corruptor",
                "severity": "CRITICAL",
                "title": "실존 코드 기반 미검증 가설",
                "target_files": [{"path": "scripts/docs/sync_fitness_functions.py", "start_line": 1, "end_line": 10}],
                "existing_fitness_function_ids": ["FF-SSOT-04"],
                "failure_trigger_sequence": "Real trigger",
                "why_existing_gates_miss": "Real gap",
                "recommended_regression_test": "Add test",
                "verification_status": "UNVERIFIED_HYPOTHESIS",
            },
            {
                "scenario_id": "LLM-BREAK-02",
                "persona": "auth-tenant-proxy-bypass",
                "severity": "CRITICAL",
                "title": "존재하지 않는 파일과 가짜 FF 인용 환각",
                "target_files": [{"path": "backend/does/not/Exist.java", "start_line": 1, "end_line": 5}],
                "existing_fitness_function_ids": ["FF-FAKE-99"],
                "failure_trigger_sequence": "Fake trigger",
                "why_existing_gates_miss": "Fake gap",
                "recommended_regression_test": "Fake test",
                "verification_status": "UNVERIFIED_HYPOTHESIS",
            },
            {
                "scenario_id": "LLM-BREAK-03",
                "persona": "db-cache-cascade-breaker",
                "severity": "HIGH",
                "title": "이미 회귀 테스트로 완화된 항목",
                "target_files": [{"path": "scripts/docs/sync_fitness_functions.py", "start_line": 1, "end_line": 5}],
                "existing_fitness_function_ids": ["FF-SSOT-04"],
                "failure_trigger_sequence": "Fixed trigger",
                "why_existing_gates_miss": "Was missed",
                "recommended_regression_test": "Already added",
                "verification_status": "MITIGATED_BY_TEST",
            },
        ]
        validated = validate_adversarial_scenarios(
            raw_scenarios,
            repo_root=REPO_ROOT,
            valid_fitness_ids={"FF-SSOT-04"},
        )
        self.assertEqual("GROUNDED", validated[0]["grounding_status"])
        self.assertTrue(validated[0]["issue_eligible"])
        self.assertEqual("UNGROUNDED_CLAIM", validated[1]["grounding_status"])
        self.assertFalse(validated[1]["issue_eligible"])
        self.assertEqual("GROUNDED", validated[2]["grounding_status"])
        self.assertFalse(validated[2]["issue_eligible"])

        eligible = select_issue_eligible_scenarios({"scenarios": validated})
        self.assertEqual(["LLM-BREAK-01"], [item["scenario_id"] for item in eligible])

    def test_openai_compatible_adapter_and_sha256_seal_roundtrip(self) -> None:
        captured_requests: list[tuple[str, str]] = []

        def fake_opener(request: Any, timeout: float = 0.0) -> Any:
            captured_requests.append((request.full_url, request.get_header("Authorization")))
            payload = {
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "scenarios": [
                                        {
                                            "scenario_id": "LLM-BREAK-01",
                                            "persona": "auth-tenant-proxy-bypass",
                                            "severity": "HIGH",
                                            "title": "모의 LLM 시나리오",
                                            "target_files": [
                                                {
                                                    "path": "scripts/docs/sync_fitness_functions.py",
                                                    "start_line": 1,
                                                    "end_line": 5,
                                                }
                                            ],
                                            "existing_fitness_function_ids": ["FF-SSOT-04"],
                                            "failure_trigger_sequence": "Step 1 -> Step 2",
                                            "why_existing_gates_miss": "Mock blind spot",
                                            "recommended_regression_test": "Add regression test",
                                            "verification_status": "UNVERIFIED_HYPOTHESIS",
                                        }
                                    ]
                                }
                            )
                        }
                    }
                ]
            }
            return contextlib.nullcontext(_StubHttpBody(payload))

        response = invoke_openai_compatible_chat(
            base_url="https://api.example.com/v1",
            api_key="test-key",
            model="test-model",
            system_prompt="sys",
            user_prompt="usr",
            url_opener=fake_opener,
        )
        self.assertEqual(1, len(response["scenarios"]))
        self.assertEqual(("https://api.example.com/v1/chat/completions", "Bearer test-key"), captured_requests[0])

        validated = validate_adversarial_scenarios(
            response["scenarios"],
            repo_root=REPO_ROOT,
            valid_fitness_ids={"FF-SSOT-04"},
        )
        resolution = resolve_llm_provider("offline_baseline", "", {})
        report = build_report_document(
            repo_root=REPO_ROOT,
            provider_resolution=resolution,
            environment="ci-ephemeral",
            diff_context={"head_sha": "abc123456789", "lookback_days": 7, "commit_count": 1},
            fitness_catalog_sha256="0" * 64,
            validated_scenarios=validated,
            execution_status="LLM_ANALYZED",
            generated_at_utc="2027-01-01T00:00:00Z",
        )
        with tempfile.TemporaryDirectory() as tmp_dir:
            report_dir = Path(tmp_dir)
            (report_dir / "latest.json").write_text(
                json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                encoding="utf-8",
            )
            (report_dir / "ADVERSARIAL_REPORT.md").write_text(
                render_adversarial_markdown(report),
                encoding="utf-8",
            )
            self.assertEqual([], verify_sealed_report(REPO_ROOT, report_dir))

            (report_dir / "ADVERSARIAL_REPORT.md").write_text("# Tampered\n", encoding="utf-8")
            errors = verify_sealed_report(REPO_ROOT, report_dir)
            self.assertTrue(any("drifted" in err for err in errors))

    def test_p6spy_sql_auditor_persona_and_prompt_injection_from_telemetry(self) -> None:
        _, user_prompt = build_adversarial_prompt(
            {"head_sha": "abc123", "lookback_days": 7, "commit_count": 1, "diff_stat": "", "patch_text": ""},
            [{"id": "FF-SSOT-04", "enforcement": "ci-pr-blocking", "name": "Fitness SSOT"}],
            sql_telemetry_context={
                "available": True,
                "summary": {
                    "total_queries": 42,
                    "unique_templates": 12,
                    "by_query_type": {"SELECT": 20, "CUD": 10, "RLS_PLUMBING": 12},
                    "by_anomaly_kind": {"SLOW_QUERY": 1},
                },
                "top_slow_templates": [
                    {
                        "sql_hash": "deadbeef1234",
                        "query_type": "SELECT",
                        "max_ms": 140,
                        "execution_count": 2,
                        "tables": ["daily_store_settlements"],
                        "anomalies": {"SLOW_QUERY": 1},
                        "prepared_sql": "SELECT store_id FROM daily_store_settlements WHERE tenant_id = ?",
                    }
                ],
                "cloud_anomaly_samples": [],
            },
        )
        self.assertIn("p6spy-sql-auditor", user_prompt)
        self.assertIn("deadbeef1234", user_prompt)
        validated = validate_adversarial_scenarios(
            [
                {
                    "scenario_id": "LLM-SQL-01",
                    "persona": "p6spy-sql-auditor",
                    "severity": "HIGH",
                    "title": "P6Spy 슬로우 쿼리 인덱스 누락 가설",
                    "target_files": [
                        {"path": "scripts/reports/generate_sql_telemetry_report.py", "start_line": 1, "end_line": 20}
                    ],
                    "existing_fitness_function_ids": ["FF-SSOT-04"],
                    "failure_trigger_sequence": "Large range scan triggers SLOW_QUERY >= 100ms",
                    "why_existing_gates_miss": "Small test dataset hides sequential scan",
                    "recommended_regression_test": "Add EXPLAIN index assertion",
                    "verification_status": "UNVERIFIED_HYPOTHESIS",
                }
            ],
            repo_root=REPO_ROOT,
            valid_fitness_ids={"FF-SSOT-04"},
        )
        self.assertEqual("GROUNDED", validated[0]["grounding_status"])
        self.assertTrue(validated[0]["issue_eligible"])


if __name__ == "__main__":
    unittest.main()
