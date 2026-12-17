#!/usr/bin/env python3
# ---
# title: scripts/test_run_concurrency_reconciliation_experiment
# description: '동시성·3자 대사 실험 러너의 JSON 평탄화·단일 표·전후 비교표 출력 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2026-12-17'
# ---
# [왜] 재현 가능한 실험 러너가 기준선 대비 개선 수치를 잘못 계산하거나 키 정렬이 흔들리면 의사결정 근거가 왜곡된다.
# [동작] 준비: 중첩 기준선·개선 후 딕셔너리 픽스처 → 실행: flatten_metrics, render_single, render_comparison →
#   단언: 수치 델타 부호, 문자열 상태 전이(OPEN -> CLOSED), 신규 키 표시가 정확함을 확인한다.
# [확인] python3 -m unittest scripts/test_run_concurrency_reconciliation_experiment.py 실행으로 검증한다.
# [한계] 실제 Gradle/Testcontainers 서브프로세스 실행은 make experiment로 별도 검증한다.
"""run_concurrency_reconciliation_experiment 단위 테스트."""

from __future__ import annotations

import unittest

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


if __name__ == "__main__":
    unittest.main()
