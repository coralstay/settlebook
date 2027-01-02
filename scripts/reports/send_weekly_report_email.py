#!/usr/bin/env python3
# ---
# title: scripts.reports.send_weekly_report_email
# description: 통합 주간 운영 리포트 및 이슈 단일 파일을 Python 표준 smtplib(TLS/STARTTLS)로 이메일 발송하는 전송기
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 외부 유료 메일 SaaS 의존 없이 GitHub Actions SMTP 비밀값과 Python 표준 라이브러리만으로
#   제목 'settlebook 주간 운영 리포트 및 이슈'와 단일 통합 리포트 첨부 파일을 안전하게 매주 발송해야 한다.
# [동작] 입력: 통합 Markdown/HTML 파일 및 SMTP 환경 변수(SMTP_HOST, SMTP_PORT, SMTP_USERNAME, SMTP_PASSWORD,
#   SMTP_FROM, REPORT_MAIL_TO) -> 처리: UTF-8 multipart/alternative + 단일 .md 첨부 MIME 구성 후
#   포트 465(SMTP_SSL) 또는 587(STARTTLS) TLS 전송(또는 --mock-smtp 로컬 루프백 실전송 검증) -> 출력: 발송 판정.
# [확인] python3 scripts/reports/send_weekly_report_email.py --markdown <파일> --mock-smtp 및
#   python3 -m unittest scripts/reports/test_weekly_email_digest.py -v로 검증한다.
# [한계] 실제 메일함 수신 확인은 저장소 Actions Secrets에 SMTP 계정을 등록한 뒤 workflow_dispatch로 1회 발송해 검증한다.

"""Send the consolidated weekly digest email via Python stdlib smtplib over TLS."""

from __future__ import annotations

import argparse
import datetime as dt
import email.policy
import json
import os
import smtplib
import socketserver
import ssl
import sys
import threading
from dataclasses import dataclass
from email.message import EmailMessage
from pathlib import Path
from typing import Any

DEFAULT_SUBJECT = "settlebook 주간 운영 리포트 및 이슈"
REQUIRED_SMTP_ENV_VARS: tuple[str, ...] = (
    "SMTP_HOST",
    "SMTP_USERNAME",
    "SMTP_PASSWORD",
    "SMTP_FROM",
    "REPORT_MAIL_TO",
)


@dataclass(frozen=True)
class SmtpConfig:
    """Validated SMTP delivery parameters loaded from environment variables."""

    host: str
    port: int
    username: str
    password: str
    mail_from: str
    recipients: tuple[str, ...]
    use_ssl: bool


def parse_recipients(raw_recipients: str) -> tuple[str, ...]:
    """Parse comma- or semicolon-separated email addresses."""
    normalized = raw_recipients.replace(";", ",")
    return tuple(addr.strip() for addr in normalized.split(",") if addr.strip())


def load_smtp_config_from_env(
    env: dict[str, str] | None = None,
    *,
    recipient_override: str | None = None,
) -> tuple[SmtpConfig | None, list[str]]:
    """Load SMTP settings from environment variables and report any missing keys."""
    source = env if env is not None else dict(os.environ)
    effective_recipients = (recipient_override or source.get("REPORT_MAIL_TO") or "").strip()
    missing: list[str] = []
    for key in REQUIRED_SMTP_ENV_VARS:
        value = effective_recipients if key == "REPORT_MAIL_TO" else (source.get(key) or "").strip()
        if not value:
            missing.append(key)
    if missing:
        return None, missing

    raw_port = (source.get("SMTP_PORT") or "587").strip()
    port = int(raw_port)
    recipients = parse_recipients(effective_recipients)
    if not recipients:
        return None, ["REPORT_MAIL_TO"]

    return (
        SmtpConfig(
            host=source["SMTP_HOST"].strip(),
            port=port,
            username=source["SMTP_USERNAME"].strip(),
            password=source["SMTP_PASSWORD"],
            mail_from=source["SMTP_FROM"].strip(),
            recipients=recipients,
            use_ssl=(port == 465),
        ),
        [],
    )


def build_digest_email_message(
    *,
    subject: str,
    mail_from: str,
    recipients: tuple[str, ...],
    markdown_text: str,
    html_text: str | None,
    attachment_filename: str,
) -> EmailMessage:
    """Build a UTF-8 MIME email with text/plain + optional text/html and ONE single file attachment."""
    message = EmailMessage(policy=email.policy.SMTPUTF8)
    message["Subject"] = subject
    message["From"] = mail_from
    message["To"] = ", ".join(recipients)
    message.set_content(markdown_text, subtype="plain", charset="utf-8")

    if html_text:
        message.add_alternative(html_text, subtype="html", charset="utf-8")

    message.add_attachment(
        markdown_text.encode("utf-8"),
        maintype="text",
        subtype="markdown",
        filename=attachment_filename,
        params={"charset": "utf-8"},
    )
    return message


def send_via_smtp(
    message: EmailMessage,
    config: SmtpConfig,
    *,
    allow_insecure_local: bool = False,
    timeout_seconds: float = 20.0,
) -> None:
    """Deliver EmailMessage via SMTP_SSL (465) or STARTTLS (587) with strict TLS verification."""
    tls_context = ssl.create_default_context()
    if allow_insecure_local:
        if config.host not in ("127.0.0.1", "localhost"):
            raise ValueError("allow_insecure_local is strictly limited to localhost/127.0.0.1")
        with smtplib.SMTP(config.host, config.port, timeout=timeout_seconds) as client:
            client.ehlo()
            client.send_message(message, from_addr=config.mail_from, to_addrs=list(config.recipients))
        return

    if config.use_ssl:
        with smtplib.SMTP_SSL(config.host, config.port, timeout=timeout_seconds, context=tls_context) as client:
            client.login(config.username, config.password)
            client.send_message(message, from_addr=config.mail_from, to_addrs=list(config.recipients))
    else:
        with smtplib.SMTP(config.host, config.port, timeout=timeout_seconds) as client:
            client.ehlo()
            client.starttls(context=tls_context)
            client.ehlo()
            client.login(config.username, config.password)
            client.send_message(message, from_addr=config.mail_from, to_addrs=list(config.recipients))


class _CapturedMailStore:
    """In-memory capture store for local loopback mock SMTP verification."""

    def __init__(self) -> None:
        self.mail_from: str = ""
        self.rcpt_to: list[str] = []
        self.raw_data: bytes = b""


def run_mock_smtp_delivery_test(message: EmailMessage, recipients: tuple[str, ...]) -> dict[str, Any]:
    """Spin up an ephemeral 127.0.0.1 SMTP server, send the real MIME payload, and verify receipt."""
    store = _CapturedMailStore()

    class MockSmtpHandler(socketserver.StreamRequestHandler):
        def handle(self) -> None:
            self.wfile.write(b"220 settlebook-mock-smtp ESMTP\r\n")
            self.wfile.flush()
            in_data = False
            data_chunks: list[bytes] = []
            while True:
                line = self.rfile.readline()
                if not line:
                    break
                if in_data:
                    if line in (b".\r\n", b".\n"):
                        store.raw_data = b"".join(data_chunks)
                        in_data = False
                        self.wfile.write(b"250 2.0.0 OK queued\r\n")
                        self.wfile.flush()
                    else:
                        data_chunks.append(line[1:] if line.startswith(b"..") else line)
                    continue

                upper = line.decode("utf-8", errors="replace").strip().upper()
                if upper.startswith(("EHLO", "HELO")):
                    self.wfile.write(b"250-settlebook-mock-smtp\r\n250 SMTPUTF8\r\n")
                elif upper.startswith("MAIL FROM:"):
                    store.mail_from = line.decode("utf-8", errors="replace").split(":", 1)[1].strip()
                    self.wfile.write(b"250 2.1.0 OK\r\n")
                elif upper.startswith("RCPT TO:"):
                    store.rcpt_to.append(line.decode("utf-8", errors="replace").split(":", 1)[1].strip())
                    self.wfile.write(b"250 2.1.5 OK\r\n")
                elif upper == "DATA":
                    in_data = True
                    self.wfile.write(b"354 End data with <CR><LF>.<CR><LF>\r\n")
                elif upper == "QUIT":
                    self.wfile.write(b"221 Bye\r\n")
                    self.wfile.flush()
                    break
                else:
                    self.wfile.write(b"250 OK\r\n")
                self.wfile.flush()

    class ReusableTcpServer(socketserver.TCPServer):
        allow_reuse_address = True

    server = ReusableTcpServer(("127.0.0.1", 0), MockSmtpHandler)
    port = server.server_address[1]
    thread = threading.Thread(target=server.handle_request, daemon=True)
    thread.start()
    try:
        local_config = SmtpConfig(
            host="127.0.0.1",
            port=port,
            username="mock",
            password="mock",
            mail_from=str(message["From"]),
            recipients=recipients,
            use_ssl=False,
        )
        send_via_smtp(message, local_config, allow_insecure_local=True, timeout_seconds=5.0)
    finally:
        thread.join(timeout=5.0)
        server.server_close()

    parsed = email.message_from_bytes(store.raw_data, policy=email.policy.SMTPUTF8)
    attachments = [
        part.get_filename()
        for part in parsed.walk()
        if part.get_content_disposition() == "attachment"
    ]
    return {
        "verdict": "PASS" if store.raw_data and len(attachments) == 1 else "FAIL",
        "mock_smtp_port": port,
        "mail_from": store.mail_from,
        "rcpt_to": store.rcpt_to,
        "subject": str(parsed["Subject"]),
        "attachments": attachments,
        "raw_bytes": len(store.raw_data),
    }


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Send the consolidated weekly Settlebook report email with ONE attached file."
    )
    parser.add_argument("--markdown", type=Path, required=True, help="Path to consolidated Markdown report")
    parser.add_argument("--html", type=Path, default=None, help="Optional HTML email body path")
    parser.add_argument("--subject", type=str, default=DEFAULT_SUBJECT)
    parser.add_argument("--attachment-name", type=str, default=None)
    parser.add_argument("--recipient-override", type=str, default=None)
    parser.add_argument("--dry-run", action="store_true", help="Build MIME message without sending")
    parser.add_argument("--mock-smtp", action="store_true", help="Test full SMTP send over loopback 127.0.0.1")
    parser.add_argument(
        "--skip-if-unconfigured",
        action="store_true",
        help="Exit 0 with clear diagnostic when SMTP secrets are not yet configured",
    )
    parser.add_argument("--json", action="store_true", help="Emit JSON delivery summary")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if not args.markdown.is_file():
        print(f"ERROR: Markdown report file not found: {args.markdown}", file=sys.stderr)
        return 1

    markdown_text = args.markdown.read_text(encoding="utf-8")
    html_text = args.html.read_text(encoding="utf-8") if args.html and args.html.is_file() else None
    kst_today = dt.datetime.now(dt.timezone(dt.timedelta(hours=9))).date().isoformat()
    attachment_name = args.attachment_name or f"settlebook-weekly-report-{kst_today}.md"

    if args.mock_smtp:
        recipients = parse_recipients(args.recipient_override or "ops-test@settlebook.local")
        message = build_digest_email_message(
            subject=args.subject,
            mail_from="noreply@settlebook.local",
            recipients=recipients,
            markdown_text=markdown_text,
            html_text=html_text,
            attachment_filename=attachment_name,
        )
        result = run_mock_smtp_delivery_test(message, recipients)
        if args.json:
            print(json.dumps(result, ensure_ascii=False, indent=2))
        else:
            print(
                f"[MOCK SMTP {result['verdict']}] subject='{result['subject']}' "
                f"attachments={result['attachments']} bytes={result['raw_bytes']}"
            )
        return 0 if result["verdict"] == "PASS" else 1

    if args.dry_run:
        recipients = parse_recipients(args.recipient_override or os.environ.get("REPORT_MAIL_TO") or "dry-run@settlebook.local")
        message = build_digest_email_message(
            subject=args.subject,
            mail_from=os.environ.get("SMTP_FROM") or "dry-run@settlebook.local",
            recipients=recipients,
            markdown_text=markdown_text,
            html_text=html_text,
            attachment_filename=attachment_name,
        )
        serialized = message.as_bytes()
        payload = {
            "verdict": "DRY_RUN",
            "subject": args.subject,
            "attachment": attachment_name,
            "recipients_count": len(recipients),
            "mime_bytes": len(serialized),
        }
        print(json.dumps(payload, ensure_ascii=False, indent=2) if args.json else f"[EMAIL DRY-RUN] {payload}")
        return 0

    config, missing = load_smtp_config_from_env(recipient_override=args.recipient_override)
    if config is None:
        payload = {
            "verdict": "SKIPPED_MISSING_SECRETS" if args.skip_if_unconfigured else "FAIL_MISSING_SECRETS",
            "missing_env_vars": missing,
        }
        if args.json:
            print(json.dumps(payload, ensure_ascii=False, indent=2))
        else:
            print(
                f"[WEEKLY EMAIL {payload['verdict']}] missing={', '.join(missing)}",
                file=sys.stdout if args.skip_if_unconfigured else sys.stderr,
            )
        return 0 if args.skip_if_unconfigured else 1

    message = build_digest_email_message(
        subject=args.subject,
        mail_from=config.mail_from,
        recipients=config.recipients,
        markdown_text=markdown_text,
        html_text=html_text,
        attachment_filename=attachment_name,
    )
    send_via_smtp(message, config)
    result_payload = {
        "verdict": "SENT",
        "subject": args.subject,
        "smtp_host": config.host,
        "smtp_port": config.port,
        "recipients_count": len(config.recipients),
        "attachment": attachment_name,
    }
    if args.json:
        print(json.dumps(result_payload, ensure_ascii=False, indent=2))
    else:
        print(
            f"[WEEKLY EMAIL SENT] subject='{args.subject}' host={config.host}:{config.port} "
            f"recipients={len(config.recipients)} attachment={attachment_name}"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
