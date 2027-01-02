#!/usr/bin/env python3
# ---
# title: scripts.reports.test_weekly_email_digest
# description: 통합 주간 운영 리포트 및 이슈 단일 파일 생성기와 Python smtplib 모의 서버 종단 발송 단위 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 주간 운영·검증·카오스 엔지니어링·3대 장애 훈련·오픈 이슈를 하나의 파일로 합치고
#   정확한 제목('settlebook 주간 운영 리포트 및 이슈')과 단일 첨부 파일로 메일을 발송하는 전 과정을
#   외부 SMTP 계정 없이도 로컬에서 100% 재현 검증해야 한다.
# [동작] 통합 리포트 빌더(정상·실패 경보 판정), 비밀값 미설정 시 안전 건너뜀 대 실패 전환,
#   로컬 127.0.0.1 모의 SMTP 서버 실 MIME 송수신(제목·UTF-8 본문·HTML 대안·단일 첨부 파일)을 단언한다.
# [확인] python3 -m unittest scripts/reports/test_weekly_email_digest.py -v 및 ruff check로 검증한다.
# [한계] 실제 외부 SMTP TLS 핸드셰이크와 메일함 수신은 저장소 Secrets 등록 후 workflow_dispatch로 확인한다.

"""Unit and loopback mock-SMTP tests for weekly consolidated digest and email delivery."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent.parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import build_weekly_digest_report as digest_builder
import send_weekly_report_email as mail_sender


class WeeklyEmailDigestTest(unittest.TestCase):
    """Verify single-file digest consolidation and SMTP MIME delivery."""

    def test_consolidates_ops_verification_chaos_outage_and_issues_into_one_report(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            chaos_json = tmp_dir / "chaos.json"
            chaos_json.write_text(
                json.dumps(
                    {
                        "verdict": "PASS",
                        "mode": "fast",
                        "executed_at_utc": "2027-01-01T00:00:00Z",
                        "summary": {"total": 20, "passed": 20, "failed": 0},
                        "experiments": [
                            {"id": "CHAOS-RULE-01", "domain": "ruleset", "verdict": "PASS"},
                            {"id": "CHAOS-USR-01", "domain": "user_behavior", "verdict": "PASS"},
                            {"id": "CHAOS-OPS-01", "domain": "service_ops", "verdict": "PASS"},
                            {"id": "CHAOS-SRE-01", "domain": "sre_resilience", "verdict": "PASS"},
                        ],
                    }
                ),
                encoding="utf-8",
            )
            issues_json = tmp_dir / "issues.json"
            issues_json.write_text(
                json.dumps(
                    {
                        "source": "test-fixture",
                        "open_issues": [
                            {
                                "number": 401,
                                "title": "[SEV-2] Canary latency drift",
                                "labels": ["incident", "SEV-2"],
                                "created_at": "2027-01-01",
                                "html_url": "https://github.com/coralstay/settlebook/issues/401",
                            }
                        ],
                        "open_prs": [
                            {
                                "number": 115,
                                "title": "chore(deps): bump frontend deps",
                                "labels": ["dependencies"],
                                "created_at": "2027-01-01",
                                "html_url": "https://github.com/coralstay/settlebook/pull/115",
                            }
                        ],
                        "dependabot_alerts": 0,
                        "codeql_alerts": 0,
                    }
                ),
                encoding="utf-8",
            )

            data = digest_builder.collect_weekly_digest_data(
                REPO_ROOT,
                chaos_json_path=chaos_json,
                issues_snapshot_path=issues_json,
                report_date="2027-01-01",
            )
            markdown_body = digest_builder.render_weekly_digest_markdown(data)
            html_body = digest_builder.render_weekly_digest_html(data, markdown_body)

            self.assertEqual("settlebook 주간 운영 리포트 및 이슈", data["title"])
            self.assertEqual("WARN", data["overall_verdict"])
            self.assertIn("# settlebook 주간 운영 리포트 및 이슈", markdown_body)
            self.assertIn("## 4. 카오스 엔지니어링 4대 영역 20시나리오 결과", markdown_body)
            self.assertIn("## 4-2. 주간 LLM 적대적 카오스 ('이 시스템이 고장나는 순간')", markdown_body)
            self.assertIn("## 4-3. P6Spy SQL 쿼리 · 4대 이상 징후 리포트 (바인딩 파라미터 비노출)", markdown_body)
            self.assertIn("아키텍처 피트니스 함수 단일 정본", markdown_body)
            self.assertIn("20/20", markdown_body)
            self.assertIn("#401", markdown_body)
            self.assertIn("PR #115", markdown_body)
            self.assertIn("<!DOCTYPE html>", html_body)
            self.assertIn("settlebook 주간 운영 리포트 및 이슈", html_body)

    def test_missing_smtp_secrets_report_exact_env_names_and_skip_gracefully(self) -> None:
        config, missing = mail_sender.load_smtp_config_from_env({})
        self.assertIsNone(config)
        self.assertEqual(
            ["SMTP_HOST", "SMTP_USERNAME", "SMTP_PASSWORD", "SMTP_FROM", "REPORT_MAIL_TO"],
            missing,
        )

    def test_mock_smtp_end_to_end_delivers_utf8_subject_and_single_attachment(self) -> None:
        sample_md = "# settlebook 주간 운영 리포트 및 이슈\n\n- 카오스: 20/20 PASS\n"
        sample_html = "<html><body><h1>settlebook 주간 운영 리포트 및 이슈</h1></body></html>"
        message = mail_sender.build_digest_email_message(
            subject=mail_sender.DEFAULT_SUBJECT,
            mail_from="noreply@settlebook.local",
            recipients=("ops@settlebook.local",),
            markdown_text=sample_md,
            html_text=sample_html,
            attachment_filename="settlebook-weekly-report-2027-01-01.md",
        )
        result = mail_sender.run_mock_smtp_delivery_test(message, ("ops@settlebook.local",))
        self.assertEqual("PASS", result["verdict"])
        self.assertEqual("settlebook 주간 운영 리포트 및 이슈", result["subject"])
        self.assertEqual(["settlebook-weekly-report-2027-01-01.md"], result["attachments"])
        self.assertGreater(result["raw_bytes"], 200)


if __name__ == "__main__":
    unittest.main()
