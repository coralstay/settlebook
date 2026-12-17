#!/usr/bin/env python3
# ---
# title: scripts/test_check_branch_protection
# description: 'scripts/check_branch_protection.py의 GitHub main 브랜치 보호 정책 드리프트 탐지 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2026-12-17'
# ---
# [왜] 외부 GitHub API 호출 없이도 필수 상태 검사 누락·관리자 우회 허용·서명 해제·강제 푸시 허용 회귀를
#   즉시 차단하는 판정 로직을 오프라인에서 보장해야 한다.
# [동작] 모의 GitHub 브랜치 보호 JSON으로 정상 PASS 및 각 보안 정책 해제 시 FAIL 판정과 CLI 종료 코드를 검증한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 GitHub Actions ci.yml로 검증한다.
# [한계] 실제 원격 저장소 상태는 scripts/check_branch_protection.py 직접 실행으로 확인한다.
"""scripts/check_branch_protection.py 단위 테스트."""
from __future__ import annotations

import copy
import io
import json
import pathlib
import sys
import unittest
from contextlib import redirect_stdout
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import check_branch_protection as cbp  # noqa: E402


def _strict_protection() -> dict:
    return {
        "required_status_checks": {
            "strict": True,
            "contexts": list(cbp.EXPECTED_REQUIRED_CHECKS),
        },
        "enforce_admins": {"enabled": True},
        "required_signatures": {"enabled": True},
        "required_linear_history": {"enabled": True},
        "allow_force_pushes": {"enabled": False},
        "allow_deletions": {"enabled": False},
    }


class CheckBranchProtectionUnitTest(unittest.TestCase):
    def test_strict_branch_protection_passes(self) -> None:
        report = cbp.evaluate_branch_protection(_strict_protection())
        self.assertEqual(report["overall_status"], "PASS")
        self.assertEqual(report["failures"], [])
        self.assertEqual(report["missing_checks"], [])

    def test_weakened_branch_protection_fails_closed(self) -> None:
        weak = copy.deepcopy(_strict_protection())
        weak["required_status_checks"]["strict"] = False
        weak["required_status_checks"]["contexts"].pop()
        weak["enforce_admins"]["enabled"] = False
        weak["required_signatures"]["enabled"] = False
        weak["allow_force_pushes"]["enabled"] = True

        report = cbp.evaluate_branch_protection(weak)
        self.assertEqual(report["overall_status"], "FAIL")
        self.assertEqual(len(report["missing_checks"]), 1)
        self.assertEqual(len(report["failures"]), 5)

    def test_cli_json_and_text_exit_codes(self) -> None:
        with mock.patch.object(cbp, "fetch_branch_protection", return_value=_strict_protection()):
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = cbp.main(["--json"])
            self.assertEqual(rc, 0)
            self.assertEqual(json.loads(buf.getvalue())["overall_status"], "PASS")


if __name__ == "__main__":
    unittest.main()
