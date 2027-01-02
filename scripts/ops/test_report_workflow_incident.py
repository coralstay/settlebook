#!/usr/bin/env python3
# ---
# title: scripts/ops/test_report_workflow_incident
# description: 'scripts/ops/report_workflow_incident.py의 인시던트 이슈 생성·중복 방지 코멘트·자동 복구·Slack/Discord 웹훅·dry-run 오프라인 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-20'
# updated_date: '2027-01-02'
# ---
# [왜] 장애 대응 자동화 스크립트가 중복 이슈 폭주를 유발하거나 평문 HTTP 웹훅을 허용하거나 웹훅 장애로 GitHub Issue
#   기록을 중단시키면 안 되므로, 외부 네트워크 없이 모든 분기를 결정적으로 검증하는 단위 테스트가 필요하다.
# [동작] 모의 GitHubApiClient와 모의 HTTP 오프너로 신규 생성, 기존 오픈 이슈 중복 코멘트, 정상 복귀 코멘트,
#   오픈 이슈 부재 시 무동작(noop), Discord/Slack 페이로드 형식, 평문 http:// 웹훅 차단, 웹훅 예외 격리, --dry-run을 단언한다.
# [확인] python3 -m unittest scripts/ops/test_report_workflow_incident.py -v 및 ci.yml infra-and-security 잡으로 검증한다.
# [한계] 실제 GitHub API 토큰 권한과 Slack/Discord 서버 응답은 drift-check.yml 및 canary-watchdog.yml 원격 실행으로 병행 확인한다.
"""scripts/ops/report_workflow_incident.py 오프라인 단위 테스트."""
from __future__ import annotations

import datetime as dt
import io
import json
import sys
import unittest
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import report_workflow_incident as inc_mod  # noqa: E402


class FakeResponse:
    def __init__(self, status: int, body: Any) -> None:
        self.status = status
        self._raw = json.dumps(body).encode("utf-8") if not isinstance(body, (bytes, str)) else (
            body if isinstance(body, bytes) else body.encode("utf-8")
        )

    def read(self) -> bytes:
        return self._raw

    def __enter__(self) -> "FakeResponse":
        return self

    def __exit__(self, *args: Any) -> None:
        return None


class FakeGitHubClient(inc_mod.GitHubApiClient):
    def __init__(self, open_issues: Optional[List[Dict[str, Any]]] = None) -> None:
        super().__init__(token="test-token")
        self.open_issues = open_issues or []
        self.ensured_labels: List[str] = []
        self.created_issues: List[Dict[str, Any]] = []
        self.comments: List[Tuple[int, str]] = []
        self.added_labels: List[Tuple[int, List[str]]] = []

    def ensure_label(self, repo: str, name: str) -> None:
        self.ensured_labels.append(name)

    def find_open_incident(self, repo: str, dedup_key: str) -> Optional[Dict[str, Any]]:
        marker = inc_mod.marker_for(dedup_key)
        for item in self.open_issues:
            if marker in (item.get("body") or ""):
                return item
        return None

    def create_issue(self, repo: str, title: str, body: str, labels: List[str]) -> Dict[str, Any]:
        issue = {
            "number": 101,
            "html_url": f"https://github.com/{repo}/issues/101",
            "title": title,
            "body": body,
            "labels": labels,
        }
        self.created_issues.append(issue)
        return issue

    def comment_issue(self, repo: str, issue_number: int, body: str) -> Dict[str, Any]:
        self.comments.append((issue_number, body))
        return {"html_url": f"https://github.com/{repo}/issues/{issue_number}#issuecomment-1"}

    def add_labels(self, repo: str, issue_number: int, labels: List[str]) -> Any:
        self.added_labels.append((issue_number, list(labels)))
        return labels


class ReportWorkflowIncidentTest(unittest.TestCase):
    def test_failed_creates_new_issue_and_sends_slack_webhook(self) -> None:
        client = FakeGitHubClient(open_issues=[])
        captured: List[Dict[str, Any]] = []

        def fake_webhook(req: Any, timeout: int = 10) -> FakeResponse:
            captured.append(json.loads(req.data.decode("utf-8")))
            return FakeResponse(200, "ok")

        res = inc_mod.process_incident(
            repo="coralstay/settlebook",
            dedup_key="drift-check-prod",
            status="failed",
            severity="SEV-2",
            title="[SEV-2] Infrastructure Drift Failure",
            run_url="https://github.com/coralstay/settlebook/actions/runs/123",
            runbook_section="시나리오 6",
            summary="PLAN_RC=2, AUDIT_RC=0",
            webhook_url="https://hooks.slack.com/services/T000/B000/XXX",
            dry_run=False,
            client=client,
            webhook_opener=fake_webhook,
            now_utc=dt.datetime(2026, 12, 20, 1, 0, 0, tzinfo=dt.timezone.utc),
        )
        self.assertEqual(res["action"], "created")
        self.assertEqual(res["issue_number"], 101)
        self.assertTrue(res["webhook_sent"])
        self.assertEqual(client.ensured_labels, ["incident", "SEV-2"])
        self.assertEqual(len(client.created_issues), 1)
        self.assertIn("<!-- incident-key:drift-check-prod -->", client.created_issues[0]["body"])
        self.assertIn("docs/runbooks/incident-response.md", client.created_issues[0]["body"])
        self.assertIn("text", captured[0])
        self.assertIn("[SEV-2]", captured[0]["text"])

    def test_failed_deduplicates_existing_open_incident_with_comment(self) -> None:
        existing = {
            "number": 77,
            "html_url": "https://github.com/coralstay/settlebook/issues/77",
            "body": "<!-- incident-key:canary-watchdog-prod -->\nexisting body",
        }
        client = FakeGitHubClient(open_issues=[existing])
        res = inc_mod.process_incident(
            repo="coralstay/settlebook",
            dedup_key="canary-watchdog-prod",
            status="failed",
            severity="SEV-2",
            title="[SEV-2] Canary Auto-Rollback Triggered",
            run_url="https://github.com/coralstay/settlebook/actions/runs/456",
            runbook_section="시나리오 1",
            summary="web rolled_back=true",
            webhook_url="",
            dry_run=False,
            client=client,
        )
        self.assertEqual(res["action"], "commented")
        self.assertEqual(res["issue_number"], 77)
        self.assertEqual(len(client.created_issues), 0)
        self.assertEqual(len(client.comments), 1)
        self.assertIn("반복 이상 감지", client.comments[0][1])

    def test_failed_escalates_severity_label_when_higher_severity_recurs_and_never_downgrades(self) -> None:
        existing_sev3 = {
            "number": 94,
            "html_url": "https://github.com/coralstay/settlebook/issues/94",
            "body": "<!-- incident-key:drift-check-prod -->\nopen drift incident",
            "labels": [{"name": "incident"}, {"name": "SEV-3"}],
        }
        client = FakeGitHubClient(open_issues=[existing_sev3])
        escalated = inc_mod.process_incident(
            repo="coralstay/settlebook",
            dedup_key="drift-check-prod",
            status="failed",
            severity="SEV-2",
            title="[SEV-2] Infrastructure Drift or Live Guardrail Failure",
            run_url="https://github.com/coralstay/settlebook/actions/runs/52067183740",
            runbook_section="시나리오 6",
            summary="PLAN_RC=2, AUDIT_RC=1",
            webhook_url="",
            dry_run=False,
            client=client,
        )
        self.assertEqual(escalated["action"], "commented")
        self.assertTrue(escalated["severity_escalated"])
        self.assertEqual(client.ensured_labels, ["SEV-2"])
        self.assertEqual(client.added_labels, [(94, ["SEV-2"])])

        existing_sev2 = {
            "number": 94,
            "html_url": "https://github.com/coralstay/settlebook/issues/94",
            "body": "<!-- incident-key:drift-check-prod -->\nopen drift incident",
            "labels": [{"name": "incident"}, {"name": "SEV-3"}, {"name": "SEV-2"}],
        }
        client_no_downgrade = FakeGitHubClient(open_issues=[existing_sev2])
        repeated_lower = inc_mod.process_incident(
            repo="coralstay/settlebook",
            dedup_key="drift-check-prod",
            status="failed",
            severity="SEV-3",
            title="[SEV-3] Infrastructure Drift or Live Guardrail Failure",
            run_url="https://github.com/coralstay/settlebook/actions/runs/52067183741",
            runbook_section="시나리오 6",
            summary="PLAN_RC=2, AUDIT_RC=0",
            webhook_url="",
            dry_run=False,
            client=client_no_downgrade,
        )
        self.assertFalse(repeated_lower["severity_escalated"])
        self.assertEqual(client_no_downgrade.added_labels, [])

    def test_recovered_comments_on_open_incident_and_formats_discord_payload(self) -> None:
        existing = {
            "number": 88,
            "html_url": "https://github.com/coralstay/settlebook/issues/88",
            "body": "<!-- incident-key:drift-check-prod -->\nopen drift incident",
        }
        client = FakeGitHubClient(open_issues=[existing])
        captured: List[Dict[str, Any]] = []

        def fake_webhook(req: Any, timeout: int = 10) -> FakeResponse:
            captured.append(json.loads(req.data.decode("utf-8")))
            return FakeResponse(204, "")

        res = inc_mod.process_incident(
            repo="coralstay/settlebook",
            dedup_key="drift-check-prod",
            status="recovered",
            severity="SEV-3",
            title="[RECOVERED] Drift Normal",
            run_url="https://github.com/coralstay/settlebook/actions/runs/789",
            runbook_section="시나리오 6",
            summary="PLAN_RC=0, AUDIT_RC=0",
            webhook_url="https://discord.com/api/webhooks/123456/token",
            dry_run=False,
            client=client,
            webhook_opener=fake_webhook,
        )
        self.assertEqual(res["action"], "recovered")
        self.assertTrue(res["webhook_sent"])
        self.assertEqual(len(client.comments), 1)
        self.assertIn("[AUTO-RECOVERED]", client.comments[0][1])
        self.assertIn("content", captured[0])
        self.assertIn("[RECOVERED]", captured[0]["content"])

    def test_recovered_without_open_issue_is_noop(self) -> None:
        client = FakeGitHubClient(open_issues=[])
        called = False

        def fail_if_called(*args: Any, **kwargs: Any) -> FakeResponse:
            nonlocal called
            called = True
            return FakeResponse(200, "ok")

        res = inc_mod.process_incident(
            repo="coralstay/settlebook",
            dedup_key="drift-check-prod",
            status="recovered",
            severity="SEV-3",
            title="[RECOVERED] Drift Normal",
            run_url="https://github.com/coralstay/settlebook/actions/runs/999",
            runbook_section="시나리오 6",
            summary="PLAN_RC=0, AUDIT_RC=0",
            webhook_url="https://hooks.slack.com/services/T000/B000/XXX",
            dry_run=False,
            client=client,
            webhook_opener=fail_if_called,
        )
        self.assertEqual(res["action"], "noop")
        self.assertFalse(called)
        self.assertEqual(len(client.comments), 0)

    def test_plaintext_webhook_rejected_and_webhook_error_is_non_fatal(self) -> None:
        with self.assertRaises(ValueError):
            inc_mod.validate_webhook_url("http://insecure.example.com/hook")

        client = FakeGitHubClient(open_issues=[])

        def broken_webhook(*args: Any, **kwargs: Any) -> FakeResponse:
            raise OSError("network unreachable")

        res = inc_mod.process_incident(
            repo="coralstay/settlebook",
            dedup_key="drift-check-prod",
            status="failed",
            severity="SEV-2",
            title="[SEV-2] Test",
            run_url="https://github.com/coralstay/settlebook/actions/runs/1",
            runbook_section="시나리오 6",
            summary="test",
            webhook_url="https://hooks.slack.com/services/T000/B000/XXX",
            dry_run=False,
            client=client,
            webhook_opener=broken_webhook,
        )
        self.assertEqual(res["action"], "created")
        self.assertFalse(res["webhook_sent"])
        self.assertEqual(res["webhook_error"], "OSError")

    def test_dry_run_cli_requires_no_token_or_network(self) -> None:
        buf = io.StringIO()
        old_stdout = sys.stdout
        try:
            sys.stdout = buf
            rc = inc_mod.main(
                [
                    "--repo",
                    "coralstay/settlebook",
                    "--dedup-key",
                    "drift-check-prod",
                    "--status",
                    "failed",
                    "--severity",
                    "SEV-3",
                    "--title",
                    "[SEV-3] Dry run test",
                    "--run-url",
                    "https://github.com/coralstay/settlebook/actions/runs/42",
                    "--dry-run",
                ]
            )
        finally:
            sys.stdout = old_stdout
        self.assertEqual(rc, 0)
        parsed = json.loads(buf.getvalue())
        self.assertEqual(parsed["action"], "dry_run")


if __name__ == "__main__":
    unittest.main()
