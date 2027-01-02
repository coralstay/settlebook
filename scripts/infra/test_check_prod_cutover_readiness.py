#!/usr/bin/env python3
# ---
# title: scripts/infra/test_check_prod_cutover_readiness
# description: 'B2B 상용 전환(Cutover) 준비 게이트 스크립트(check_prod_cutover_readiness.py) 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-22'
# updated_date: '2027-01-02'
# ---
# [왜] 상용 전환 검증 스크립트가 정상 prod.tfvars는 통과시키고, 데모 프로필 활성·삭제 보호 미설정·
#   경보 채널 누락·데모 비밀키 혼입 같은 치명적 설정 실수를 확실히 실패(종료 코드 1)로 차단하는지 검증한다.
# [동작] 실제 저장소 기준 검사, 완전한 상용 tfvars 통과, 누락/위반 tfvars 실패 케이스를 임시 파일로 단위 검증한다.
# [확인] python3 -m unittest scripts/infra/test_check_prod_cutover_readiness.py 실행으로 검증한다.
# [한계] 실제 클라우드 API 호출은 수행하지 않고 파일 기반 정적 설정 규칙만 검증한다.

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path

TOPIC_SCRIPTS_DIR = Path(__file__).resolve().parent
if str(TOPIC_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(TOPIC_SCRIPTS_DIR))

import check_prod_cutover_readiness as cutover


class CheckProdCutoverReadinessTest(unittest.TestCase):
    def test_repository_baseline_passes(self) -> None:
        buf = StringIO()
        with redirect_stdout(buf):
            code = cutover.main(["--json"])
        self.assertEqual(code, 0, buf.getvalue())
        payload = json.loads(buf.getvalue())
        self.assertTrue(payload["passed"])
        self.assertEqual(payload["failedChecks"], 0)
        self.assertGreaterEqual(payload["totalChecks"], 6)

    def test_strict_prod_tfvars_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tfvars = Path(tmp) / "prod.tfvars"
            tfvars.write_text(
                "\n".join(
                    [
                        'project_id = "customer-prod-123"',
                        "enable_demo_profile = false",
                        "restrict_internal_run_invoker = true",
                        "cloud_run_deletion_protection = true",
                        "db_deletion_protection = true",
                        "sim_mutation_require_auth = true",
                        'alert_email = "sre@customer.co.kr"',
                    ]
                ),
                encoding="utf-8",
            )
            buf = StringIO()
            with redirect_stdout(buf):
                code = cutover.main(["--tfvars", str(tfvars), "--json"])
            self.assertEqual(code, 0, buf.getvalue())
            payload = json.loads(buf.getvalue())
            self.assertTrue(payload["passed"])

    def test_demo_enabled_or_missing_alerts_fails_cutover_gate(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tfvars = Path(tmp) / "bad.tfvars"
            tfvars.write_text(
                "\n".join(
                    [
                        "enable_demo_profile = true",
                        "restrict_internal_run_invoker = false",
                        "cloud_run_deletion_protection = false",
                        "db_deletion_protection = false",
                        "sim_mutation_require_auth = true",
                        'note = "Settlebook!2026"',
                    ]
                ),
                encoding="utf-8",
            )
            buf = StringIO()
            with redirect_stdout(buf):
                code = cutover.main(["--tfvars", str(tfvars), "--json"])
            self.assertEqual(code, 1)
            payload = json.loads(buf.getvalue())
            self.assertFalse(payload["passed"])
            failed_names = {c["name"] for c in payload["checks"] if not c["passed"]}
            self.assertIn("tfvars_enable_demo_profile", failed_names)
            self.assertIn("tfvars_restrict_internal_run_invoker", failed_names)
            self.assertIn("tfvars_cloud_run_deletion_protection", failed_names)
            self.assertIn("tfvars_db_deletion_protection", failed_names)
            self.assertIn("tfvars_alert_channel_configured", failed_names)
            self.assertIn("tfvars_zero_demo_literals", failed_names)

    def test_https_webhook_preserved_and_hcl_block_comments_blocked(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            ok_tfvars = Path(tmp) / "webhook.tfvars"
            ok_tfvars.write_text(
                "\n".join(
                    [
                        "enable_demo_profile = false // inline comment",
                        "restrict_internal_run_invoker = true # hash comment",
                        "cloud_run_deletion_protection = true",
                        "db_deletion_protection = true",
                        "sim_mutation_require_auth = true",
                        'alert_webhook_url = "https://hooks.slack.com/services/T000/B000/XXX"',
                    ]
                ),
                encoding="utf-8",
            )
            buf = StringIO()
            with redirect_stdout(buf):
                code = cutover.main(["--tfvars", str(ok_tfvars), "--json"])
            self.assertEqual(code, 0, buf.getvalue())

            commented_tfvars = Path(tmp) / "commented.tfvars"
            commented_tfvars.write_text(
                "\n".join(
                    [
                        "/*",
                        "enable_demo_profile = false",
                        "restrict_internal_run_invoker = true",
                        "cloud_run_deletion_protection = true",
                        "db_deletion_protection = true",
                        "sim_mutation_require_auth = true",
                        "*/",
                        'alert_webhook_url = "//"',
                    ]
                ),
                encoding="utf-8",
            )
            buf2 = StringIO()
            with redirect_stdout(buf2):
                code2 = cutover.main(["--tfvars", str(commented_tfvars), "--json"])
            self.assertEqual(code2, 1)
            payload2 = json.loads(buf2.getvalue())
            failed2 = {c["name"] for c in payload2["checks"] if not c["passed"]}
            self.assertIn("tfvars_enable_demo_profile", failed2)
            self.assertIn("tfvars_alert_channel_configured", failed2)

    def test_nested_blocks_heredocs_and_invalid_alerts_cannot_bypass_gate(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bypass_tfvars = Path(tmp) / "bypass.tfvars"
            bypass_tfvars.write_text(
                "\n".join(
                    [
                        "enable_demo_profile = true",
                        "metadata = {",
                        "  enable_demo_profile = false",
                        "  restrict_internal_run_invoker = true",
                        "}",
                        "notes = <<EOF",
                        "enable_demo_profile = false",
                        "cloud_run_deletion_protection = true",
                        "EOF",
                        'alert_email = "@."',
                        'alert_webhook_url = "https://localhost/hook"',
                    ]
                ),
                encoding="utf-8",
            )
            buf = StringIO()
            with redirect_stdout(buf):
                code = cutover.main(["--tfvars", str(bypass_tfvars), "--json"])
            self.assertEqual(code, 1)
            payload = json.loads(buf.getvalue())
            failed = {c["name"] for c in payload["checks"] if not c["passed"]}
            self.assertIn("tfvars_enable_demo_profile", failed)
            self.assertIn("tfvars_restrict_internal_run_invoker", failed)
            self.assertIn("tfvars_cloud_run_deletion_protection", failed)
            self.assertIn("tfvars_alert_channel_configured", failed)


if __name__ == "__main__":
    unittest.main()
