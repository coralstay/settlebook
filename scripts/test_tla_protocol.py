#!/usr/bin/env python3
# ---
# title: scripts.test_tla_protocol
# description: Settlebook TLA+ 분산 프로토콜 모델 검사 정상 통과 및 Read-Before-Retry 제거 시 반례 검출 반증 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-01'
# ---
# [왜] TLA+ 모델 검사가 실제 Settlebook 프로토콜에서 오류 0건을 증명할 뿐만 아니라,
#   Read-Before-Retry를 제거한 취약 변형에서 NoDuplicateErpVoucher 불변식 위반 반례를 정확히 찾아내는지 검증한다.
# [동작] ① 정본 PubSubOutboxVoucherProtocol.tla 전수 탐색 통과(PASS) 검증,
#   ② 임시 복제 스펙에서 Read-Before-Retry 조건을 제거해 504 후 중복 POST 반례(FAIL) 검출을 확인한다.
# [확인] python3 -m unittest scripts/test_tla_protocol.py -v 실행.
# [한계] TLC/Java가 없는 환경에서는 파서 단위 테스트만 실행하고 모델 검사 테스트는 CI에서 TLC 설치 후 강제 실행한다.

"""Unit and falsification tests for scripts/verify_tla_protocol.py."""

from __future__ import annotations

import shutil
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import verify_tla_protocol as tla_verifier


class TlaProtocolVerificationTest(unittest.TestCase):
    """Verify TLC model checking passes on real spec and catches broken Read-Before-Retry."""

    def test_tlc_output_parser_handles_pass_and_violation(self) -> None:
        pass_output = (
            "Model checking completed. No error has been found.\n"
            "12345 states generated, 2345 distinct states found, 0 states left on queue.\n"
        )
        pass_result = tla_verifier.parse_tlc_output(
            pass_output, 0, Path("Demo.tla"), Path("Demo.cfg")
        )
        self.assertEqual("PASS", pass_result.status)
        self.assertEqual(12345, pass_result.states_generated)
        self.assertEqual(2345, pass_result.distinct_states)

        fail_output = (
            "Error: Invariant NoDuplicateErpVoucher is violated.\n"
            "500 states generated, 120 distinct states found, 10 states left on queue.\n"
        )
        fail_result = tla_verifier.parse_tlc_output(
            fail_output, 12, Path("Demo.tla"), Path("Demo.cfg")
        )
        self.assertEqual("FAIL", fail_result.status)
        self.assertIn("NoDuplicateErpVoucher", fail_result.error_summary or "")

    @unittest.skipIf(
        tla_verifier.resolve_tlc_command() is None,
        "TLC model checker is not installed in this environment",
    )
    def test_real_protocol_spec_passes_with_zero_violations(self) -> None:
        results = tla_verifier.run_all_tla_specs(REPO_ROOT, workers="2")
        self.assertEqual(2, len(results))
        for result in results:
            self.assertEqual("PASS", result.status, f"TLC failed ({result.spec_path}): {result.error_summary}\n{result.raw_tail}")
            self.assertGreater(result.distinct_states, 100)

    @unittest.skipIf(
        tla_verifier.resolve_tlc_command() is None,
        "TLC model checker is not installed in this environment",
    )
    def test_removing_two_person_guard_triggers_period_close_counterexample(self) -> None:
        spec_source = (REPO_ROOT / tla_verifier.ORDER_LIFECYCLE_TLA_SPEC).read_text(encoding="utf-8")
        cfg_path = REPO_ROOT / tla_verifier.ORDER_LIFECYCLE_TLA_CFG
        broken_spec = spec_source.replace("    /\\ operator # closeRequester\n", "", 1)
        self.assertNotEqual(spec_source, broken_spec)

        with tempfile.TemporaryDirectory(prefix="settlebook-tla-b4-fault-") as temp_dir:
            temp_root = Path(temp_dir)
            broken_tla_path = temp_root / "OrderRefundReconciliationPeriodProtocol.tla"
            copied_cfg_path = temp_root / "OrderRefundReconciliationPeriodProtocol.cfg"
            broken_tla_path.write_text(broken_spec, encoding="utf-8")
            shutil.copy2(cfg_path, copied_cfg_path)

            fault_result = tla_verifier.run_tlc_model_check(broken_tla_path, copied_cfg_path, workers="2")
            self.assertEqual("FAIL", fault_result.status)
            self.assertIn("TwoPersonApprovalEnforced", fault_result.error_summary or "")

    @unittest.skipIf(
        tla_verifier.resolve_tlc_command() is None,
        "TLC model checker is not installed in this environment",
    )
    def test_removing_read_before_retry_triggers_duplicate_erp_counterexample(self) -> None:
        spec_source = (REPO_ROOT / tla_verifier.DEFAULT_TLA_SPEC).read_text(encoding="utf-8")
        cfg_path = REPO_ROOT / tla_verifier.DEFAULT_TLA_CFG

        # Break Read-Before-Retry: allow DispatchErpSuccess even when orderId is already in erpKnown
        broken_spec = spec_source.replace(
            "    /\\ orderId \\notin erpKnown\n    /\\ erpPostCount' = [erpPostCount EXCEPT ![orderId] = @ + 1]\n    /\\ erpKnown' = erpKnown \\cup {orderId}\n    /\\ voucherState' = [voucherState EXCEPT ![orderId] = \"SENT\"]",
            "    /\\ erpPostCount' = [erpPostCount EXCEPT ![orderId] = @ + 1]\n    /\\ erpKnown' = erpKnown \\cup {orderId}\n    /\\ voucherState' = [voucherState EXCEPT ![orderId] = \"SENT\"]",
            1,
        )
        self.assertNotEqual(spec_source, broken_spec)

        with tempfile.TemporaryDirectory(prefix="settlebook-tla-fault-") as temp_dir:
            temp_root = Path(temp_dir)
            broken_tla_path = temp_root / "PubSubOutboxVoucherProtocol.tla"
            copied_cfg_path = temp_root / "PubSubOutboxVoucherProtocol.cfg"
            broken_tla_path.write_text(broken_spec, encoding="utf-8")
            shutil.copy2(cfg_path, copied_cfg_path)

            fault_result = tla_verifier.run_tlc_model_check(broken_tla_path, copied_cfg_path, workers="2")
            self.assertEqual("FAIL", fault_result.status)
            self.assertIn("NoDuplicateErpVoucher", fault_result.error_summary or "")


if __name__ == "__main__":
    unittest.main()
