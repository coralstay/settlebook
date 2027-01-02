#!/usr/bin/env python3
# ---
# title: scripts.docs.build_site
# description: Settlebook GitHub Pages 정적 쇼케이스(docs/data.json · docs/data.js · docs/index.html 폴백) 결정론적 생성 및 엄격 검증 CLI
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] Settlebook GitHub Pages 정적 사이트 데이터와 index.html 정적 폴백 수치를 코드·OpenAPI·기술 스택·기계 실측 원장·해부 9장에서
#   자동 파생하고, --check --strict --json 게이트로 드리프트·경로 유출·OWASP ASVS 정적 웹 보안 결함을 차단한다.
# [동작] 입력: --dry-run | --check [--strict] [--json] ->
#   처리: site_data 순수 코어로 데이터 조립 및 원자적 기록(docs/data.json, docs/data.js, docs/index.html 폴백) 또는 엄격 감사 실행 ->
#   출력: 텍스트 또는 6키 표준 JSON 보고서와 결정론적 종료 코드(0 PASS, 1 FAIL).
# [확인] python3 -B scripts/docs/build_site.py --check --strict --json, scripts/docs/test_showcase_site.py, ruff check, source-header lint.
# [한계] 오프라인 저장소 정본과 정적 웹 자산을 검증하며 클라우드 라이브 엔드포인트 상태 확인은 check_deploy_status.py가 담당한다.

"""Deterministic builder and strict static security verifier for the Settlebook GitHub Pages showcase."""

from __future__ import annotations

import argparse
import json
import os
import sys
import tempfile
from collections.abc import Sequence
from pathlib import Path
from typing import Any

REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from site_data import (  # noqa: E402
    DATA_JS_PREFIX,
    SCHEMA_VERSION,
    build_showcase_dataset,
    sync_static_html_fallbacks,
    verify_site_artifacts,
)


def _atomic_write_text(target_path: Path, content: str) -> None:
    target_path.parent.mkdir(parents=True, exist_ok=True)
    file_descriptor, temp_name = tempfile.mkstemp(prefix=f".{target_path.name}.", dir=str(target_path.parent))
    try:
        with os.fdopen(file_descriptor, "w", encoding="utf-8") as handle:
            handle.write(content)
        os.chmod(temp_name, 0o644)
        os.replace(temp_name, target_path)
    except Exception:
        if os.path.exists(temp_name):
            os.unlink(temp_name)
        raise


def render_data_js(dataset: dict[str, Any]) -> str:
    """Serialize dataset into script-breakout-safe docs/data.js assignment."""
    encoded = (
        json.dumps(dataset, ensure_ascii=False, indent=2)
        .replace("</", "<\\/")
        .replace("<!--", "<\\!--")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")
    )
    return f"{DATA_JS_PREFIX}{encoded};\n"


def _emit_report(
    as_json: bool,
    command: str,
    verdict: str,
    summary: dict[str, Any],
    items: list[dict[str, Any]],
) -> None:
    if as_json:
        payload = {
            "schema_version": SCHEMA_VERSION,
            "tool": "settlebook-showcase-builder",
            "command": command,
            "verdict": verdict,
            "summary": summary,
            "items": items,
        }
        print(json.dumps(payload, ensure_ascii=False, indent=2))
        return
    print(f"[{verdict}] build_site.py {command}: {json.dumps(summary, ensure_ascii=False)}")
    for finding in items:
        print(f"  - {finding.get('code', 'INFO')}: {finding.get('message', '')} ({finding.get('path', '')})")


def main(argv: Sequence[str] | None = None) -> int:
    """Build or strictly verify docs/data.json and docs/data.js for Settlebook GitHub Pages."""
    parser = argparse.ArgumentParser(description="Build or strictly verify the Settlebook GitHub Pages showcase.")
    parser.add_argument("--dry-run", action="store_true", help="Compute dataset in memory without writing files")
    parser.add_argument("--check", action="store_true", help="Verify docs/ security, anatomy links, privacy, and SSOT parity")
    parser.add_argument("--strict", action="store_true", help="Enable strict leak, metadata, and relative link checks")
    parser.add_argument(
        "--allow-snapshot-drift",
        action="store_true",
        help="Validate static security, links, schema, and data.js parity without failing on repo-wide file-count snapshot drift",
    )
    parser.add_argument("--json", action="store_true", help="Emit canonical 6-key JSON envelope on stdout")
    parsed_args = parser.parse_args(argv)

    dataset = build_showcase_dataset(REPOSITORY_ROOT)

    if parsed_args.check:
        findings = verify_site_artifacts(
            REPOSITORY_ROOT,
            expected_dataset=dataset,
            strict=parsed_args.strict,
            allow_snapshot_drift=parsed_args.allow_snapshot_drift,
        )
        verdict = "PASS" if not findings else "FAIL"
        _emit_report(parsed_args.json, "check", verdict, {"findings": len(findings), "counts": dataset["counts"]}, findings)
        return 0 if not findings else 1

    index_html_updated = False
    if not parsed_args.dry_run:
        _atomic_write_text(
            REPOSITORY_ROOT / "docs" / "data.json",
            json.dumps(dataset, ensure_ascii=False, indent=2) + "\n",
        )
        _atomic_write_text(REPOSITORY_ROOT / "docs" / "data.js", render_data_js(dataset))
        index_html_path = REPOSITORY_ROOT / "docs" / "index.html"
        if index_html_path.is_file():
            current_html = index_html_path.read_text(encoding="utf-8")
            synced_html = sync_static_html_fallbacks(current_html, dataset)
            if synced_html != current_html:
                _atomic_write_text(index_html_path, synced_html)
                index_html_updated = True

    _emit_report(
        parsed_args.json,
        "dry-run" if parsed_args.dry_run else "build",
        "PASS",
        {"written": not parsed_args.dry_run, "index_html_updated": index_html_updated, "counts": dataset["counts"]},
        [],
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
