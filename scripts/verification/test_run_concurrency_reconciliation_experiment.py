#!/usr/bin/env python3
# ---
# title: scripts/verification/test_run_concurrency_reconciliation_experiment
# description: '동시성·3자 대사 실험 러너의 JSON 평탄화·시나리오 명령 조립·전후 비교·리포트 동기화 무결성 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2027-01-02'
# ---
# [왜] 재현 가능한 실험 러너가 기준선 대비 개선 수치를 잘못 계산하거나 시나리오 필터·리포트 동기화 검증이 누락되면
#   웹 콘솔 리포트와 CLI 실행 근거가 서로 어긋난다.
# [동작] 준비: 중첩 기준선·개선 후 딕셔너리 및 임시 디렉토리 픽스처 → 실행: flatten_metrics, render_comparison,
#   build_gradle_command, sync_report_artifacts, check_report_artifacts →
#   단언: 수치 델타 부호·문자열 전이·단일 시나리오 Gradle 필터·리포트 1:1 동기화 및 변조 감지를 검증한다.
# [확인] python3 -m unittest scripts/verification/test_run_concurrency_reconciliation_experiment.py 실행으로 검증한다.
# [한계] 실제 Gradle/Testcontainers 서브프로세스 실행은 make experiment로 별도 검증한다.
"""run_concurrency_reconciliation_experiment 단위 테스트."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

TOPIC_SCRIPTS_DIR = Path(__file__).resolve().parent
if str(TOPIC_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(TOPIC_SCRIPTS_DIR))

import run_concurrency_reconciliation_experiment as runner


class RunConcurrencyReconciliationExperimentTest(unittest.TestCase):
    def test_flatten_metrics_sorts_nested_keys(self) -> None:
        nested = {"b": {"y": 2, "x": 1}, "a": "ok"}
        self.assertEqual(runner.flatten_metrics(nested), [("a", "ok"), ("b.x", 1), ("b.y", 2)])

    def test_render_comparison_formats_numeric_deltas_and_state_transitions(self) -> None:
        before = {
            "expC2": {"erpPostCalls": 8, "cbState": "OPEN"},
            "expR1": {"detectedByTier1": False},
        }
        after = {
            "expC2": {"erpPostCalls": 1, "cbState": "CLOSED"},
            "expR1": {"detectedByTier1": False, "detectedByTier2": True},
        }
        table = runner.render_comparison(before, after)
        self.assertIn("| `expC2.erpPostCalls` | `8` | `1` | `-7` |", table)
        self.assertIn("| `expC2.cbState` | `OPEN` | `CLOSED` | `OPEN -> CLOSED` |", table)
        self.assertIn("| `expR1.detectedByTier1` | `False` | `False` | `유지` |", table)
        self.assertIn("| `expR1.detectedByTier2` | `-` | `True` | `- -> True` |", table)

    def test_build_gradle_command_targets_single_scenario_or_all_and_rejects_unknown(self) -> None:
        all_cmd = runner.build_gradle_command(Path("/tmp/out.json"), "ALL", rerun_tasks=True)
        self.assertIn("--rerun", all_cmd)
        self.assertIn(runner.EXPERIMENT_TEST_CLASS, all_cmd)

        r4_cmd = runner.build_gradle_command(Path("/tmp/out.json"), "r4", rerun_tasks=False)
        self.assertNotIn("--rerun", r4_cmd)
        self.assertIn(
            f"{runner.EXPERIMENT_TEST_CLASS}.expR4_measureCommitThenTimeoutReadBeforeRetry",
            r4_cmd,
        )

        with self.assertRaises(ValueError):
            runner.build_gradle_command(Path("/tmp/out.json"), "INVALID", rerun_tasks=True)

    def test_sync_and_check_report_artifacts_detect_drift(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            docs_dir = root / "docs"
            backend_dir = root / "backend"
            baseline = docs_dir / "baseline.json"
            after = docs_dir / "after.json"
            report = docs_dir / "REPORT.md"
            docs_dir.mkdir(parents=True)
            baseline.write_text(json.dumps({"expC2": {"calls": 8}}), encoding="utf-8")
            after.write_text(json.dumps({"expC2": {"calls": 1}}), encoding="utf-8")

            runner.sync_report_artifacts(baseline, after, report, backend_dir)
            self.assertEqual(runner.check_report_artifacts(baseline, after, report, backend_dir), [])
            report_text = report.read_text(encoding="utf-8")
            self.assertIn("트레이드오프 4축 요약표", report_text)
            self.assertIn("단일 자바 가상 머신 프로세스 메모리 경계", report_text)

            four_axis = runner.render_four_axis_tradeoff_table(
                {
                    "expC1_webhookContention": {
                        "flatRate": {
                            "dupP50Ms": 68,
                            "dupP95Ms": 78,
                            "freshP50Ms": 179,
                            "freshP95Ms": 239,
                            "wallMs": 326,
                        },
                        "tieredProgressive": {"freshP95Ms": 247},
                    },
                    "expC2_singleVoucherAmplification": {
                        "erpPostCallsOnSuccess": 8,
                        "circuitBreakerStateAfterSingleVoucher": "OPEN",
                    },
                    "expC3_liveReconciliationInFlight": {"falsePositiveMismatchedOnFreshPending": 3},
                },
                {
                    "expC1_webhookContention": {
                        "flatRate": {
                            "dupP50Ms": 92,
                            "dupP95Ms": 122,
                            "errors": 0,
                            "freshP50Ms": 279,
                            "freshP95Ms": 319,
                            "royaltyFeeKrw": 3000,
                            "wallMs": 387,
                        },
                        "tieredProgressive": {"errors": 0, "freshP95Ms": 157, "royaltyFeeKrw": 4400},
                    },
                    "expC2_singleVoucherAmplification": {
                        "erpPostCallsOnSuccess": 1,
                        "circuitBreakerStateAfterSingleVoucher": "CLOSED",
                    },
                    "expC3_liveReconciliationInFlight": {
                        "tornReads": 0,
                        "falsePositiveMismatchedOnFreshPending": 0,
                    },
                },
            )
            self.assertIn("1. 일관성 (`Consistency`)", four_axis)
            self.assertIn("정액제 5개 지표 전원 악화", four_axis)
            self.assertIn("`68 -> 92`", four_axis)
            self.assertIn("`326 -> 387ms`", four_axis)
            self.assertIn("`8 -> 1`회 · 차단기 `OPEN -> CLOSED`", four_axis)
            self.assertIn("`3 -> 0`건 억제", four_axis)

            warmed_axis = runner.render_four_axis_tradeoff_table(
                {
                    "expC1_webhookContention": {
                        "flatRate": {
                            "dupP50Ms": 68,
                            "dupP95Ms": 78,
                            "freshP50Ms": 179,
                            "freshP95Ms": 239,
                            "wallMs": 326,
                        },
                        "tieredProgressive": {"freshP95Ms": 247},
                    },
                    "expC2_singleVoucherAmplification": {
                        "erpPostCallsOnSuccess": 8,
                        "circuitBreakerStateAfterSingleVoucher": "OPEN",
                    },
                    "expC3_liveReconciliationInFlight": {"falsePositiveMismatchedOnFreshPending": 3},
                },
                {
                    "expC1_webhookContention": {
                        "flatRate": {
                            "dupP50Ms": 13,
                            "dupP95Ms": 25,
                            "errors": 0,
                            "freshP50Ms": 47,
                            "freshP95Ms": 57,
                            "measuredRounds": 5,
                            "royaltyFeeKrw": 3000,
                            "wallMs": 57,
                            "warmupRounds": 2,
                        },
                        "tieredProgressive": {
                            "errors": 0,
                            "freshP50Ms": 82,
                            "freshP95Ms": 202,
                            "measuredRounds": 5,
                            "royaltyFeeKrw": 4400,
                            "wallMs": 110,
                            "warmupRounds": 2,
                        },
                    },
                    "expC2_singleVoucherAmplification": {
                        "erpPostCallsOnSuccess": 1,
                        "circuitBreakerStateAfterSingleVoucher": "CLOSED",
                    },
                    "expC3_liveReconciliationInFlight": {
                        "tornReads": 0,
                        "falsePositiveMismatchedOnFreshPending": 0,
                    },
                },
            )
            self.assertIn("동일 워밍업 `W=2·R=5` 대조에서 정액제 완료 `57ms` vs 누진제 `110ms`", warmed_axis)
            self.assertIn("구 콜드 기준선(`N=1`) 대비 정액 5지표 5/5 단축", warmed_axis)

            # Tamper backend resource copy and confirm drift is caught
            (backend_dir / "after.json").write_text('{"expC2": {"calls": 999}}\n', encoding="utf-8")
            errors = runner.check_report_artifacts(baseline, after, report, backend_dir)
            self.assertEqual(len(errors), 1)
            self.assertIn("after.json", errors[0])


if __name__ == "__main__":
    unittest.main()
