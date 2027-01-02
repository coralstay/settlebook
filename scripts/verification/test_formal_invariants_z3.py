#!/usr/bin/env python3
# ---
# title: scripts.verification.test_formal_invariants_z3
# description: Z3 SMT 정형 불변식 검증기의 실제 코드 UNSAT 통과 및 고의 권한 상승·결함 주입 SAT 반례 탐지 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] Z3 정형 검증기가 실제 저장소에서 항상 UNSAT만 출력하는 빈 껍데기(tautology)가 아니라,
#   권한 누출·재무 뷰어 쓰기 허용·온보딩 권한 침범 같은 고의 결함 주입 시 즉시 SAT 반례를 찾아내는지 반증해야 한다.
# [동작] 실제 코드 추출 검증(10/10 UNSAT)과 고의 RBAC 결함 4종 주입(SAT 반례 검출)을 단위 테스트로 검증한다.
# [확인] z3-solver가 설치된 Python에서 python3 -m unittest scripts/verification/test_formal_invariants_z3.py -v 실행.
# [한계] z3-solver 미설치 환경에서는 추출기 구조 테스트만 실행하고 Z3 솔버 테스트는 CI에서 z3-solver 설치 후 강제 실행한다.

"""Unit and falsification tests for scripts/verification/verify_formal_invariants_z3.py."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent.parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import verify_formal_invariants_z3 as z3_verifier


class FormalInvariantsZ3Test(unittest.TestCase):
    """Verify both live UNSAT proofs and intentional fault SAT counterexample detection."""

    def test_endpoint_extractor_covers_all_controllers(self) -> None:
        endpoint_rules = z3_verifier.extract_endpoint_access_rules(REPO_ROOT)
        self.assertGreaterEqual(len(endpoint_rules), 75)
        extracted_paths = {rule.path for rule in endpoint_rules}
        self.assertIn("/api/v1/admin/tenants/onboard", extracted_paths)
        self.assertIn("/webhooks/{platform}/events", extracted_paths)
        self.assertIn("/internal/pubsub/webhooks/raw", extracted_paths)

    @unittest.skipIf(z3_verifier.z3 is None, "z3-solver is not installed in this Python interpreter")
    def test_live_repository_all_ten_z3_proofs_are_unsat(self) -> None:
        endpoint_rules, proof_results = z3_verifier.run_all_formal_proofs(REPO_ROOT)
        self.assertGreaterEqual(len(endpoint_rules), 75)
        self.assertEqual(10, len(proof_results))
        for proof_result in proof_results:
            self.assertEqual(
                "UNSAT",
                proof_result.verdict,
                f"Expected UNSAT for {proof_result.proof_id}, got {proof_result.verdict}: {proof_result.counterexample}",
            )

    @unittest.skipIf(z3_verifier.z3 is None, "z3-solver is not installed in this Python interpreter")
    def test_injected_rbac_vulnerabilities_produce_sat_counterexamples(self) -> None:
        baseline_rules = z3_verifier.extract_endpoint_access_rules(REPO_ROOT)

        # Fault 1: Leak FINANCE_VIEWER onto partial-refund financial write
        leaked_viewer_rules = [
            z3_verifier.EndpointAccessRule(
                controller_name=rule.controller_name,
                http_method=rule.http_method,
                path=rule.path,
                chain_name=rule.chain_name,
                allowed_roles=rule.allowed_roles | frozenset({"FINANCE_VIEWER"}),
            )
            if rule.path == "/api/v1/orders/{orderId}/partial-refund"
            else rule
            for rule in baseline_rules
        ]
        fault1_by_id = {
            result.proof_id: result for result in z3_verifier.verify_rbac_invariants_z3(leaked_viewer_rules)
        }
        self.assertEqual("SAT_COUNTEREXAMPLE", fault1_by_id["rbac_finance_viewer_write_blocked"].verdict)
        self.assertEqual("SAT_COUNTEREXAMPLE", fault1_by_id["rbac_financial_write_endpoints_require_admin"].verdict)

        # Fault 2: Leak TENANT_ADMIN onto SUPER_ADMIN-only tenant onboard
        leaked_onboard_rules = [
            z3_verifier.EndpointAccessRule(
                controller_name=rule.controller_name,
                http_method=rule.http_method,
                path=rule.path,
                chain_name=rule.chain_name,
                allowed_roles=rule.allowed_roles | frozenset({"TENANT_ADMIN"}),
            )
            if rule.path == "/api/v1/admin/tenants/onboard"
            else rule
            for rule in baseline_rules
        ]
        fault2_by_id = {
            result.proof_id: result for result in z3_verifier.verify_rbac_invariants_z3(leaked_onboard_rules)
        }
        self.assertEqual("SAT_COUNTEREXAMPLE", fault2_by_id["rbac_super_admin_exclusive_onboard"].verdict)

        # Fault 3: Leak ANONYMOUS onto an admin audit route
        leaked_anonymous_rules = [
            z3_verifier.EndpointAccessRule(
                controller_name=rule.controller_name,
                http_method=rule.http_method,
                path=rule.path,
                chain_name=rule.chain_name,
                allowed_roles=rule.allowed_roles | frozenset({"ANONYMOUS"}),
            )
            if rule.path == "/api/v1/admin/audit-logs"
            else rule
            for rule in baseline_rules
        ]
        fault3_by_id = {
            result.proof_id: result for result in z3_verifier.verify_rbac_invariants_z3(leaked_anonymous_rules)
        }
        self.assertEqual("SAT_COUNTEREXAMPLE", fault3_by_id["rbac_all_protected_endpoints_authenticated"].verdict)
        self.assertEqual("SAT_COUNTEREXAMPLE", fault3_by_id["rbac_admin_routes_deny_anonymous_and_viewer"].verdict)

        # Fault 4: Leak ROLE_WEBHOOK onto internal API route
        leaked_webhook_rules = [
            z3_verifier.EndpointAccessRule(
                controller_name=rule.controller_name,
                http_method=rule.http_method,
                path=rule.path,
                chain_name=rule.chain_name,
                allowed_roles=rule.allowed_roles | frozenset({"WEBHOOK"}),
            )
            if rule.path == "/api/v1/orders"
            else rule
            for rule in baseline_rules
        ]
        fault4_by_id = {
            result.proof_id: result for result in z3_verifier.verify_rbac_invariants_z3(leaked_webhook_rules)
        }
        self.assertEqual("SAT_COUNTEREXAMPLE", fault4_by_id["rbac_chain_isolation_webhook_and_pubsub"].verdict)


if __name__ == "__main__":
    unittest.main()
