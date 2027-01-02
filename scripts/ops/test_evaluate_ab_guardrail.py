#!/usr/bin/env python3
# ---
# title: scripts/ops/test_evaluate_ab_guardrail
# description: 'OpenFeature A/B 가드레일 워치독(scripts/ops/evaluate_ab_guardrail.py)의 표본 보류·승격 후보·전환율/분노클릭/LCP 회귀 탐지 및 자동 롤백 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-22'
# updated_date: '2027-01-02'
# ---
# [왜] A/B 워치독이 소표본에서 오탐 롤백을 유발하거나 실제 UX 회귀(전환율 하락·분노 클릭 급증·LCP 저하)를
#   놓치지 않도록 모든 분기 계약을 오프라인 단위 테스트로 고정해야 한다.
# [동작] 모의 A/B 리포트 JSON을 evaluate_ab_report()와 CLI main()에 주입해 6개 시나리오와 요약 마크다운 출력을 단언한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v
# [한계] 실제 HTTP 네트워크 왕복은 백엔드 UxAnalyticsIntegrationTest가 검증한다.
"""scripts/ops/evaluate_ab_guardrail.py 단위 테스트."""
from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import evaluate_ab_guardrail as guardrail  # noqa: E402


def _make_report(
    *,
    control_sessions: int = 50,
    treatment_sessions: int = 50,
    control_rate: float = 20.0,
    treatment_rate: float = 28.0,
    abs_lift: float = 8.0,
    p_value: float = 0.02,
    significant: bool = True,
    control_rage: float = 1.0,
    treatment_rage: float = 1.2,
    control_lcp: int = 1100,
    treatment_lcp: int = 1150,
) -> dict:
    return {
        "experimentKey": "dashboard_insight_layout",
        "windowDays": 14,
        "variants": [
            {
                "variant": "control",
                "uniqueSessions": control_sessions,
                "rageClickRatePct": control_rage,
                "p95LcpMs": control_lcp,
            },
            {
                "variant": "treatment",
                "uniqueSessions": treatment_sessions,
                "rageClickRatePct": treatment_rage,
                "p95LcpMs": treatment_lcp,
            },
        ],
        "comparison": {
            "controlVariant": "control",
            "treatmentVariant": "treatment",
            "controlRatePct": control_rate,
            "treatmentRatePct": treatment_rate,
            "absoluteLiftPct": abs_lift,
            "pValue": p_value,
            "statisticallySignificant": significant,
            "minSessionsPerVariant": 30,
        },
    }


class EvaluateAbGuardrailTest(unittest.TestCase):
    def test_holds_when_sample_is_insufficient(self) -> None:
        res = guardrail.evaluate_ab_report(_make_report(control_sessions=12, treatment_sessions=15))
        self.assertEqual(res["verdict"], "INSUFFICIENT_SAMPLE")
        self.assertEqual(res["recommendedAction"], "HOLD")
        self.assertFalse(res["shouldFailGate"])

    def test_detects_promote_candidate_when_significant_positive_lift_and_no_breach(self) -> None:
        res = guardrail.evaluate_ab_report(_make_report(abs_lift=8.0, p_value=0.015, significant=True))
        self.assertEqual(res["verdict"], "PROMOTE_CANDIDATE")
        self.assertEqual(res["recommendedAction"], "PROMOTE_TREATMENT")
        self.assertFalse(res["shouldFailGate"])
        self.assertEqual(res["breaches"], [])

    def test_detects_conversion_regression_and_triggers_rollback_recommendation(self) -> None:
        res = guardrail.evaluate_ab_report(
            _make_report(control_rate=30.0, treatment_rate=22.0, abs_lift=-8.0, p_value=0.01, significant=True)
        )
        self.assertEqual(res["verdict"], "REGRESSION_DETECTED")
        self.assertEqual(res["recommendedAction"], "ROLLBACK_CONTROL")
        self.assertTrue(res["shouldFailGate"])
        self.assertTrue(any("conversion_regression" in b for b in res["breaches"]))

    def test_detects_rage_click_spike_and_lcp_regression_even_without_conversion_drop(self) -> None:
        res = guardrail.evaluate_ab_report(
            _make_report(
                abs_lift=1.0,
                p_value=0.45,
                significant=False,
                control_rage=1.0,
                treatment_rage=8.5,
                control_lcp=1200,
                treatment_lcp=3100,
            )
        )
        self.assertEqual(res["verdict"], "REGRESSION_DETECTED")
        self.assertEqual(res["recommendedAction"], "ROLLBACK_CONTROL")
        self.assertEqual(len(res["breaches"]), 2)

    def test_returns_healthy_monitoring_when_neutral(self) -> None:
        res = guardrail.evaluate_ab_report(_make_report(abs_lift=0.5, p_value=0.72, significant=False))
        self.assertEqual(res["verdict"], "HEALTHY_MONITORING")
        self.assertEqual(res["recommendedAction"], "CONTINUE")
        self.assertFalse(res["shouldFailGate"])

    def test_cli_offline_report_file_and_step_summary_and_auto_rollback_hook(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_path = Path(tmp) / "report.json"
            summary_path = Path(tmp) / "summary.md"
            report_path.write_text(
                json.dumps(_make_report(abs_lift=-6.5, p_value=0.01, significant=True)),
                encoding="utf-8",
            )
            with mock.patch.dict("os.environ", {"SETTLEBOOK_WATCHDOG_TOKEN": "tok-test"}):
                with mock.patch.object(
                    guardrail,
                    "trigger_control_rollback",
                    return_value={"status": "ROLLED_BACK_CONTROL", "rolloutPercentage": 0, "version": 3},
                ) as rollback_mock:
                    rc = guardrail.main([
                        "--report-file", str(report_path),
                        "--api-url", "https://api.settlebook.example",
                        "--auto-rollback",
                        "--step-summary", str(summary_path),
                    ])
            self.assertEqual(rc, 1)
            rollback_mock.assert_called_once()
            summary = summary_path.read_text(encoding="utf-8")
            self.assertIn("REGRESSION_DETECTED", summary)
            self.assertIn("ROLLED_BACK_CONTROL", summary)

    def test_cli_mints_short_lived_jwt_from_email_password_and_logs_out(self) -> None:
        with mock.patch.dict(
            "os.environ",
            {
                "SETTLEBOOK_WATCHDOG_TOKEN": "",
                "SETTLEBOOK_WATCHDOG_EMAIL": "watchdog@settlebook.dev",
                "SETTLEBOOK_WATCHDOG_PASSWORD": "Watchdog!2026",
            },
        ):
            with mock.patch.object(guardrail, "login_for_access_token", return_value="jwt-short") as login_mock:
                with mock.patch.object(
                    guardrail,
                    "fetch_live_report",
                    return_value=_make_report(abs_lift=5.0, p_value=0.02, significant=True),
                ) as fetch_mock:
                    with mock.patch.object(guardrail, "logout_best_effort") as logout_mock:
                        rc = guardrail.main(["--api-url", "https://settlebook-web-nwdgfa6bwq-du.a.run.app"])
        self.assertEqual(rc, 0)
        login_mock.assert_called_once_with(
            "https://settlebook-web-nwdgfa6bwq-du.a.run.app", "watchdog@settlebook.dev", "Watchdog!2026"
        )
        fetch_mock.assert_called_once()
        logout_mock.assert_called_once_with("https://settlebook-web-nwdgfa6bwq-du.a.run.app", "jwt-short")

    def test_blocks_promotion_and_flags_breach_when_sample_ratio_mismatch_detected(self) -> None:
        srm_report = _make_report(abs_lift=8.0, p_value=0.005, significant=True)
        srm_report["comparison"]["sampleRatioMismatchDetected"] = True
        srm_report["comparison"]["sampleRatioChiSquare"] = 18.42
        srm_report["comparison"]["sampleRatioPValue"] = 0.0001

        verdict = guardrail.evaluate_ab_report(srm_report)
        self.assertEqual(verdict["verdict"], "REGRESSION_DETECTED")
        self.assertTrue(verdict["shouldFailGate"])
        self.assertTrue(any("sample_ratio_mismatch" in breach for breach in verdict["breaches"]))


if __name__ == "__main__":
    unittest.main()
