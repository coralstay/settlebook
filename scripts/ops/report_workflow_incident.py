#!/usr/bin/env python3
# ---
# title: scripts/ops/report_workflow_incident
# description: '드리프트 점검·카나리 워치독 실패 또는 자동 롤백 시 중복 방지 GitHub 인시던트 이슈 생성·갱신·복구 기록 및 선택적 Slack/Discord 웹훅 알림을 전송하는 표준 라이브러리 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-20'
# updated_date: '2027-01-02'
# ---
# [왜] drift-check.yml이나 canary-watchdog.yml이 실패하거나 카나리 자동 롤백을 실행해도 워크플로 실패 배지만 남으면
#   장애 인지와 사후 회고 추적이 지연된다. 별도 유료 SaaS 없이 GitHub Issue 중복 방지 추적과 선택적 Slack/Discord
#   웹훅 푸시를 일관된 심각도·런북 링크·종료 판정 체크리스트로 자동화한다.
# [동작] 입력: --repo, --dedup-key, --status(failed|recovered), --severity(SEV-1~3), --title, --run-url, 선택적
#   --summary-text/--summary-file 및 환경변수 GITHUB_TOKEN·ALERT_WEBHOOK_URL →
#   처리: incident 라벨의 열린 이슈 중 HTML 마커(<!-- incident-key:<key> -->)를 탐색해 실패 시 신규 이슈 생성 또는
#   중복 코멘트 추가, 정상 복귀 시 열린 이슈에만 [AUTO-RECOVERED] 코멘트를 기록하고, 유효한 https:// 웹훅이 설정되면
#   Discord(content) 또는 Slack/범용(text) JSON 페이로드를 전송한다 →
#   출력: action(created|commented|recovered|noop|dry_run)·issue_number·issue_url·webhook_sent JSON.
# [확인] python3 -m unittest scripts/ops/test_report_workflow_incident.py -v 및 --dry-run 오프라인 실행으로 검증한다.
# [한계] 웹훅 URL이 비어 있으면 외부 메신저 전송을 건너뛰며 GitHub Issue만 기록한다. 복구 시 자동 이슈 닫기는 수행하지
#   않고 운영자가 docs/runbooks/incident-response.md 종료 판정 4항목을 확인한 뒤 수동으로 닫는다.
"""워크플로 장애·자동 롤백 인시던트 이슈 추적 및 선택적 웹훅 알림 도구 (표준 라이브러리 전용)."""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

GITHUB_API_BASE = "https://api.github.com"
MAX_SUMMARY_CHARS = 2500
MAX_DISCORD_CHARS = 1900

LABEL_STYLES: Dict[str, Tuple[str, str]] = {
    "incident": ("b60205", "Automated or manual operational incident tracking"),
    "SEV-1": ("d93f0b", "Critical production outage or data integrity incident"),
    "SEV-2": ("fbca04", "Degraded service, canary auto-rollback, or circuit breaker OPEN"),
    "SEV-3": ("0e8a16", "Configuration drift, cost guardrail warning, or non-critical issue"),
}
SEVERITY_RANK: Dict[str, int] = {"SEV-1": 1, "SEV-2": 2, "SEV-3": 3}


def should_escalate_severity_label(existing_issue: Dict[str, Any], incoming_severity: str) -> bool:
    """기존 열린 인시던트 이슈의 심각도 라벨보다 새 심각도가 더 높으면 라벨 격상이 필요함을 판별한다."""
    incoming_rank = SEVERITY_RANK.get(incoming_severity)
    if incoming_rank is None:
        return False
    existing_label_names: set[str] = set()
    for raw_label in existing_issue.get("labels") or []:
        label_name = raw_label.get("name") if isinstance(raw_label, dict) else str(raw_label)
        if label_name:
            existing_label_names.add(label_name)
    if incoming_severity in existing_label_names:
        return False
    existing_ranks = [SEVERITY_RANK[name] for name in existing_label_names if name in SEVERITY_RANK]
    if not existing_ranks:
        return True
    return incoming_rank < min(existing_ranks)


def marker_for(dedup_key: str) -> str:
    cleaned = dedup_key.strip()
    if not cleaned or any(ch in cleaned for ch in ("\n", "\r", "<", ">")):
        raise ValueError(f"Invalid dedup_key: {dedup_key!r}")
    return f"<!-- incident-key:{cleaned} -->"


def validate_webhook_url(raw_url: str) -> str:
    url = raw_url.strip()
    if not url:
        return ""
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme != "https" or not parsed.netloc:
        raise ValueError("Webhook URL must use https:// with a valid host")
    return url


def clamp_summary(text: str, limit: int = MAX_SUMMARY_CHARS) -> str:
    cleaned = text.strip()
    if len(cleaned) <= limit:
        return cleaned
    return cleaned[: limit - 20].rstrip() + "\n...(truncated)"


def runbook_url_for(repo: str) -> str:
    return f"https://github.com/{repo}/blob/main/docs/runbooks/incident-response.md"


def build_issue_body(
    *,
    repo: str,
    dedup_key: str,
    severity: str,
    run_url: str,
    runbook_section: str,
    summary: str,
    timestamp_utc: str,
) -> str:
    runbook_url = runbook_url_for(repo)
    excerpt = clamp_summary(summary) or "요약 없음 (워크플로 실행 로그 참조)"
    return "\n".join(
        [
            marker_for(dedup_key),
            f"## 자동 인시던트 보고 (`{severity}`)",
            "",
            f"- **탐지 시각 (UTC)**: `{timestamp_utc}`",
            f"- **중복 방지 키**: `{dedup_key}`",
            f"- **워크플로 실행 로그**: {run_url}",
            f"- **대응 런북 ({runbook_section})**: [docs/runbooks/incident-response.md]({runbook_url})",
            "",
            "### 관측 요약",
            "```text",
            excerpt,
            "```",
            "",
            "### 장애 종료 필수 판정 4항목 (Exit Criteria)",
            "- [ ] `rollout-control.yml` (`action=status`): 3계층 `stable=100%`, 의도치 않은 `canary`·`green` `0건`",
            "- [ ] `drift-check.yml`: `PLAN_RC: 0`, `AUDIT_RC: 0`, 고아 자원 누수 `$0.00 USD/월`",
            "- [ ] 라이브 HTTPS 및 내부 격리 프로브 5종 전원 `PASS`",
            "- [ ] 영업일 1계층·2계층 3자 대사 `MATCHED` (`discrepancyKrw=0`)",
            "- [ ] (`SEV-1`·`SEV-2`) 종료 후 48시간 이내 비난 없는 사후 회고(Blameless Post-Mortem) 기록",
        ]
    )


def build_followup_comment(
    *,
    severity: str,
    run_url: str,
    summary: str,
    timestamp_utc: str,
) -> str:
    excerpt = clamp_summary(summary) or "요약 없음 (워크플로 실행 로그 참조)"
    return "\n".join(
        [
            f"### 반복 이상 감지 (`{severity}` · `{timestamp_utc}`)",
            f"- 실행 로그: {run_url}",
            "```text",
            excerpt,
            "```",
        ]
    )


def build_recovery_comment(
    *,
    run_url: str,
    summary: str,
    timestamp_utc: str,
) -> str:
    excerpt = clamp_summary(summary) or "정상 복귀 확인"
    return "\n".join(
        [
            f"### [AUTO-RECOVERED] 자동 점검 정상 복귀 (`{timestamp_utc}`)",
            f"- 정상 실행 로그: {run_url}",
            f"- 확인 내용: `{excerpt}`",
            "- 종료 판정 4항목 확인 후 이 이슈를 닫아 주세요.",
        ]
    )


def build_webhook_payload(
    webhook_url: str,
    *,
    status: str,
    severity: str,
    title: str,
    run_url: str,
    issue_url: str,
    runbook_url: str,
    summary: str,
) -> Dict[str, str]:
    prefix = "[RECOVERED]" if status == "recovered" else f"[{severity}]"
    lines = [
        f"{prefix} {title}",
        f"Run: {run_url}",
    ]
    if issue_url:
        lines.append(f"Issue: {issue_url}")
    lines.append(f"Runbook: {runbook_url}")
    if summary.strip():
        lines.append(f"Summary: {clamp_summary(summary, 500)}")
    message = "\n".join(lines)
    parsed = urllib.parse.urlparse(webhook_url)
    host = (parsed.hostname or "").lower()
    if host in ("discord.com", "discordapp.com", "ptb.discord.com", "canary.discord.com"):
        return {"content": message[:MAX_DISCORD_CHARS]}
    return {"text": message}


class GitHubApiClient:
    def __init__(self, token: str, opener: Optional[Callable[..., Any]] = None) -> None:
        self._token = token
        self._opener = opener or urllib.request.urlopen

    def request_json(
        self,
        method: str,
        path: str,
        payload: Optional[Dict[str, Any]] = None,
        allow_statuses: Tuple[int, ...] = (),
    ) -> Tuple[int, Any]:
        url = f"{GITHUB_API_BASE}{path}"
        data = json.dumps(payload).encode("utf-8") if payload is not None else None
        headers = {
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {self._token}",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "settlebook-incident-reporter",
        }
        if data is not None:
            headers["Content-Type"] = "application/json; charset=utf-8"
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with self._opener(req, timeout=15) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
                return resp.status, (json.loads(raw) if raw.strip() else None)
        except urllib.error.HTTPError as err:
            if err.code in allow_statuses:
                raw = err.read().decode("utf-8", errors="replace")
                return err.code, (json.loads(raw) if raw.strip() else None)
            detail = err.read().decode("utf-8", errors="replace")[:300]
            raise RuntimeError(f"GitHub API {method} {path} failed ({err.code}): {detail}") from err

    def ensure_label(self, repo: str, name: str) -> None:
        color, desc = LABEL_STYLES.get(name, ("ededed", "Incident label"))
        self.request_json(
            "POST",
            f"/repos/{repo}/labels",
            {"name": name, "color": color, "description": desc},
            allow_statuses=(422,),
        )

    def find_open_incident(self, repo: str, dedup_key: str) -> Optional[Dict[str, Any]]:
        marker = marker_for(dedup_key)
        _, items = self.request_json(
            "GET",
            f"/repos/{repo}/issues?state=open&labels=incident&per_page=100",
        )
        for item in items or []:
            if "pull_request" in item:
                continue
            if marker in (item.get("body") or ""):
                return item
        return None

    def create_issue(self, repo: str, title: str, body: str, labels: List[str]) -> Dict[str, Any]:
        _, created = self.request_json(
            "POST",
            f"/repos/{repo}/issues",
            {"title": title, "body": body, "labels": labels},
        )
        return created

    def comment_issue(self, repo: str, issue_number: int, body: str) -> Dict[str, Any]:
        _, comment = self.request_json(
            "POST",
            f"/repos/{repo}/issues/{issue_number}/comments",
            {"body": body},
        )
        return comment

    def add_labels(self, repo: str, issue_number: int, labels: List[str]) -> Any:
        _, updated = self.request_json(
            "POST",
            f"/repos/{repo}/issues/{issue_number}/labels",
            {"labels": labels},
        )
        return updated


def send_webhook(
    webhook_url: str,
    payload: Dict[str, str],
    opener: Optional[Callable[..., Any]] = None,
) -> Tuple[bool, Optional[str]]:
    if not webhook_url:
        return False, None
    open_fn = opener or urllib.request.urlopen
    req = urllib.request.Request(
        webhook_url,
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Content-Type": "application/json; charset=utf-8",
            "User-Agent": "settlebook-incident-reporter",
        },
        method="POST",
    )
    try:
        with open_fn(req, timeout=10) as resp:
            resp.read()
            return 200 <= resp.status < 300, None
    except Exception as exc:  # noqa: BLE001 - webhook failure must not hide GitHub Issue recording
        return False, f"{type(exc).__name__}"


def process_incident(
    *,
    repo: str,
    dedup_key: str,
    status: str,
    severity: str,
    title: str,
    run_url: str,
    runbook_section: str,
    summary: str,
    webhook_url: str,
    dry_run: bool,
    client: Optional[GitHubApiClient],
    webhook_opener: Optional[Callable[..., Any]] = None,
    now_utc: Optional[dt.datetime] = None,
) -> Dict[str, Any]:
    validated_webhook = validate_webhook_url(webhook_url)
    ts = (now_utc or dt.datetime.now(dt.timezone.utc)).strftime("%Y-%m-%dT%H:%M:%SZ")
    runbook_url = runbook_url_for(repo)

    if dry_run:
        return {
            "action": "dry_run",
            "status": status,
            "severity": severity,
            "dedup_key": dedup_key,
            "issue_number": None,
            "issue_url": "",
            "webhook_configured": bool(validated_webhook),
            "webhook_sent": False,
        }

    if client is None:
        raise RuntimeError("GITHUB_TOKEN is required when --dry-run is not set")

    existing = client.find_open_incident(repo, dedup_key)
    issue_number: Optional[int] = None
    issue_url = ""
    action = "noop"
    severity_escalated = False

    if status == "failed":
        labels = ["incident", severity]
        if existing is None:
            for lbl in labels:
                client.ensure_label(repo, lbl)
            body = build_issue_body(
                repo=repo,
                dedup_key=dedup_key,
                severity=severity,
                run_url=run_url,
                runbook_section=runbook_section,
                summary=summary,
                timestamp_utc=ts,
            )
            created = client.create_issue(repo, title, body, labels)
            issue_number = int(created["number"])
            issue_url = str(created.get("html_url") or "")
            action = "created"
        else:
            issue_number = int(existing["number"])
            issue_url = str(existing.get("html_url") or "")
            if should_escalate_severity_label(existing, severity):
                client.ensure_label(repo, severity)
                client.add_labels(repo, issue_number, [severity])
                severity_escalated = True
            comment_body = build_followup_comment(
                severity=severity,
                run_url=run_url,
                summary=summary,
                timestamp_utc=ts,
            )
            client.comment_issue(repo, issue_number, comment_body)
            action = "commented"
    elif status == "recovered":
        if existing is not None:
            issue_number = int(existing["number"])
            issue_url = str(existing.get("html_url") or "")
            comment_body = build_recovery_comment(
                run_url=run_url,
                summary=summary,
                timestamp_utc=ts,
            )
            client.comment_issue(repo, issue_number, comment_body)
            action = "recovered"
        else:
            return {
                "action": "noop",
                "status": status,
                "severity": severity,
                "dedup_key": dedup_key,
                "issue_number": None,
                "issue_url": "",
                "webhook_configured": bool(validated_webhook),
                "webhook_sent": False,
            }
    else:
        raise ValueError(f"Unsupported status: {status}")

    webhook_sent = False
    webhook_error: Optional[str] = None
    if validated_webhook:
        payload = build_webhook_payload(
            validated_webhook,
            status=status,
            severity=severity,
            title=title,
            run_url=run_url,
            issue_url=issue_url,
            runbook_url=runbook_url,
            summary=summary,
        )
        webhook_sent, webhook_error = send_webhook(validated_webhook, payload, opener=webhook_opener)

    result: Dict[str, Any] = {
        "action": action,
        "status": status,
        "severity": severity,
        "severity_escalated": severity_escalated,
        "dedup_key": dedup_key,
        "issue_number": issue_number,
        "issue_url": issue_url,
        "webhook_configured": bool(validated_webhook),
        "webhook_sent": webhook_sent,
    }
    if webhook_error:
        result["webhook_error"] = webhook_error
    return result


def parse_args(argv: Optional[List[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Create/update deduplicated GitHub incident issues and optional webhooks.")
    parser.add_argument("--repo", required=True, help="GitHub repository in owner/name format")
    parser.add_argument("--dedup-key", required=True, help="Stable deduplication key for incident grouping")
    parser.add_argument("--status", required=True, choices=("failed", "recovered"))
    parser.add_argument("--severity", required=True, choices=("SEV-1", "SEV-2", "SEV-3"))
    parser.add_argument("--title", required=True, help="Incident issue and alert title")
    parser.add_argument("--run-url", required=True, help="GitHub Actions workflow run URL")
    parser.add_argument("--runbook-section", default="시나리오 1", help="Matching section in docs/runbooks/incident-response.md")
    parser.add_argument("--summary-text", default="", help="Inline failure or recovery summary text")
    parser.add_argument("--summary-file", default="", help="Optional path to file containing summary excerpt")
    parser.add_argument("--webhook-url", default=None, help="Optional HTTPS webhook URL (defaults to ALERT_WEBHOOK_URL env)")
    parser.add_argument("--dry-run", action="store_true", help="Validate inputs and print planned JSON without external calls")
    return parser.parse_args(argv)


def main(argv: Optional[List[str]] = None) -> int:
    args = parse_args(argv)
    summary = args.summary_text
    if args.summary_file:
        path = Path(args.summary_file)
        if path.is_file():
            file_text = path.read_text(encoding="utf-8", errors="replace").strip()
            summary = f"{summary}\n{file_text}".strip() if summary else file_text
    webhook_url = args.webhook_url if args.webhook_url is not None else os.environ.get("ALERT_WEBHOOK_URL", "")
    token = os.environ.get("GITHUB_TOKEN", "").strip()
    client = GitHubApiClient(token) if (token and not args.dry_run) else None
    result = process_incident(
        repo=args.repo,
        dedup_key=args.dedup_key,
        status=args.status,
        severity=args.severity,
        title=args.title,
        run_url=args.run_url,
        runbook_section=args.runbook_section,
        summary=summary,
        webhook_url=webhook_url,
        dry_run=args.dry_run,
        client=client,
    )
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
