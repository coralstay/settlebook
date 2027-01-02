#!/usr/bin/env python3
# ---
# title: scripts.docs.test_showcase_site
# description: Settlebook GitHub Pages 정적 쇼케이스(docs/ · scripts/docs/site_data.py · scripts/docs/build_site.py) 보안·무결성·정본 동기화 단위 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] Settlebook GitHub Pages 정적 사이트와 반증 기반 코드베이스 해부 9장이
#   OWASP ASVS 정적 웹 보안(엄격 CSP · 원시 HTML 주입 0건 · 외부 자원 0건 · allowlist 링크),
#   로컬 홈 경로 비유출, 해부 상대 링크 실존, 정본 수량 동기화를 지속적으로 만족하는지 자동 검증한다.
# [동작] 입력: scripts/docs/site_data.py 순수 코어 함수 및 scripts/docs/build_site.py --check --strict --json CLI ->
#   처리: 경로 살균, CSS/JS/SVG/HTML 보안 변이 차단, data.js 탈출 검증, 실저장소 엄격 감사 통과 검증 ->
#   출력: unittest PASS/FAIL 판정.
# [확인] python3 -m unittest scripts/docs/test_showcase_site.py -v, ruff check, source-header lint.
# [한계] 정적 보안·데이터 정합성·상대 링크 계약을 오프라인으로 검증하며 실브라우저 렌더링 픽셀 검증은 별도 수행한다.

"""Unit and strict static security tests for the Settlebook GitHub Pages showcase."""

from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from build_site import render_data_js  # noqa: E402
from site_data import (  # noqa: E402
    StaticHtmlAuditor,
    _check_anatomy_markdown_links,
    _check_docs_root_classification,
    build_showcase_dataset,
    collect_codebase_counts,
    expected_static_html_fallbacks,
    has_unsafe_css_resource,
    has_unsafe_js_sink,
    has_unsafe_svg,
    is_allowlisted_external_url,
    sanitize_public_text,
    strip_inline_markdown,
    sync_static_html_fallbacks,
    verify_site_artifacts,
)


class TestShowcaseSite(unittest.TestCase):
    """Verify static showcase security guards, allowlists, and strict build parity."""

    def test_sanitize_public_text_strips_home_paths(self) -> None:
        raw_text = "local=/Users/alice/githubs/settlebook linux=/home/runner/work/settlebook"
        sanitized = sanitize_public_text(raw_text)
        self.assertNotIn("/Users/alice", sanitized)
        self.assertNotIn("/home/runner", sanitized)
        self.assertIn("~/githubs/settlebook", sanitized)
        self.assertIn("~/work/settlebook", sanitized)

    def test_unsafe_js_css_svg_detectors_block_sinks(self) -> None:
        self.assertTrue(has_unsafe_js_sink("element.innerHTML = payload;"))
        self.assertTrue(has_unsafe_js_sink("fetch('https://evil.example/data.json')"))
        self.assertFalse(has_unsafe_js_sink('fetch("./data.json")'))
        self.assertTrue(has_unsafe_css_resource("body { background: url('https://cdn.example/a.png'); }"))
        self.assertTrue(has_unsafe_css_resource("@import url('http://cdn.example/font.css');"))
        self.assertFalse(has_unsafe_css_resource("body { color: var(--ink); }"))
        self.assertTrue(has_unsafe_svg("<svg><script>alert(1)</script></svg>"))
        self.assertTrue(has_unsafe_svg('<svg onload="x()"></svg>'))
        self.assertFalse(has_unsafe_svg('<svg viewBox="0 0 64 64"><rect width="64" height="64"/></svg>'))

    def test_allowlisted_urls_and_html_auditor_and_data_js_escaping(self) -> None:
        self.assertTrue(is_allowlisted_external_url("https://github.com/coralstay/settlebook/blob/main/README.md"))
        self.assertTrue(is_allowlisted_external_url("https://settlebook-web-nwdgfa6bwq-du.a.run.app/labs"))
        self.assertFalse(is_allowlisted_external_url("https://github.com/other/repo"))
        self.assertFalse(is_allowlisted_external_url("javascript:alert(1)"))

        cleaned = strip_inline_markdown("01. 코어 ([`MoneyKrw.java`](../../MoneyKrw.java)) **bold** *italic*")
        self.assertEqual(cleaned, "01. 코어 (MoneyKrw.java) bold italic")

        auditor = StaticHtmlAuditor()
        auditor.feed('<main id="top"><a href="#top">ok</a><a href="#missing">bad</a><span id="nav-anatomy">9</span></main>')
        self.assertEqual(set(auditor.internal_anchors) - auditor.element_ids, {"missing"})
        self.assertEqual(auditor.id_texts.get("nav-anatomy"), "9")

        rendered = render_data_js({"value": "</script><!--\u2028\u2029"})
        self.assertNotIn("</", rendered)
        self.assertNotIn("<!--", rendered)
        self.assertNotIn("\u2028", rendered)
        self.assertNotIn("\u2029", rendered)

    def test_codebase_counts_match_ground_truth(self) -> None:
        counts = collect_codebase_counts(REPOSITORY_ROOT)
        self.assertGreaterEqual(counts["backend_java_main"], 300)
        self.assertEqual(counts["flyway_migrations"], 24)
        self.assertGreaterEqual(counts["frontend_src_files"], 240)
        self.assertGreaterEqual(counts["adr_files"], 8)
        self.assertGreaterEqual(counts["terraform_files"], 17)

    def test_build_site_check_strict_json_passes(self) -> None:
        process = subprocess.run(
            [
                sys.executable,
                "-B",
                str(SCRIPTS_DIR / "build_site.py"),
                "--check",
                "--strict",
                "--json",
            ],
            cwd=str(REPOSITORY_ROOT),
            capture_output=True,
            text=True,
            timeout=20.0,
            check=False,
        )
        self.assertEqual(
            process.returncode,
            0,
            f"build_site --check --strict --json failed:\n{process.stdout}\n{process.stderr}",
        )
        payload = json.loads(process.stdout)
        self.assertEqual(payload["verdict"], "PASS")
        self.assertEqual(payload["summary"]["findings"], 0)
        self.assertEqual(payload["items"], [])
        self.assertEqual(payload["summary"]["counts"]["anatomy_chapters"], 9)
        self.assertEqual(payload["summary"]["counts"]["experiments"], 8)
        self.assertEqual(payload["summary"]["counts"]["openapi_paths"], 76)
        self.assertEqual(payload["summary"]["counts"]["openapi_operations"], 82)
        self.assertEqual(payload["summary"]["counts"]["tech_stack_total"], 66)
        self.assertEqual(payload["summary"]["counts"]["onboarding_actors"], 7)
        self.assertEqual(payload["summary"]["counts"]["onboarding_viewpoints"], 4)
        self.assertEqual(payload["summary"]["counts"]["onboarding_slices"], 12)
        self.assertEqual(payload["summary"]["counts"]["flyway_tables"], 27)
        self.assertEqual(payload["summary"]["counts"]["workflows"], 19)
        self.assertEqual(payload["summary"]["counts"]["frontend_routes"], 14)

    def test_verify_site_artifacts_detects_dataset_drift_and_honors_allow_flag(self) -> None:
        mutated_dataset = build_showcase_dataset(REPOSITORY_ROOT)
        mutated_dataset["counts"] = {**mutated_dataset["counts"], "openapi_paths": 999}
        strict_findings = verify_site_artifacts(
            REPOSITORY_ROOT,
            expected_dataset=mutated_dataset,
            strict=False,
            allow_snapshot_drift=False,
        )
        self.assertIn("DATASET_DRIFT", {item["code"] for item in strict_findings})

        relaxed_findings = verify_site_artifacts(
            REPOSITORY_ROOT,
            expected_dataset=mutated_dataset,
            strict=False,
            allow_snapshot_drift=True,
        )
        self.assertNotIn("DATASET_DRIFT", {item["code"] for item in relaxed_findings})

    def test_sync_static_html_fallbacks_updates_all_tracked_spans(self) -> None:
        dataset = build_showcase_dataset(REPOSITORY_ROOT)
        expected_map = expected_static_html_fallbacks(dataset)
        stale_html = (
            '<span id="kpi-junit">0 / 0</span>'
            '<span id="kpi-vitest">0 / 0</span>'
            '<span id="kpi-monthly-net">$99.99</span>'
            '<span id="oa-pill-get">0</span>'
            '<span id="untracked-id">keep</span>'
        )
        synced_html = sync_static_html_fallbacks(stale_html, dataset)
        self.assertIn(f'<span id="kpi-junit">{expected_map["kpi-junit"]}</span>', synced_html)
        self.assertIn(f'<span id="kpi-vitest">{expected_map["kpi-vitest"]}</span>', synced_html)
        self.assertIn(f'<span id="kpi-monthly-net">{expected_map["kpi-monthly-net"]}</span>', synced_html)
        self.assertIn(f'<span id="oa-pill-get">{expected_map["oa-pill-get"]}</span>', synced_html)
        self.assertIn('<span id="untracked-id">keep</span>', synced_html)

    def test_strict_anatomy_audit_catches_line_range_and_missing_inline_file(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            fake_repo = Path(temp_dir)
            (fake_repo / "src").mkdir(parents=True)
            (fake_repo / "src" / "Sample.java").write_text("line1\nline2\nline3\n", encoding="utf-8")
            anatomy_dir = fake_repo / "docs" / "anatomy"
            anatomy_dir.mkdir(parents=True)
            (anatomy_dir / "01_test.md").write_text(
                (
                    "# Test\n"
                    "[valid](../../src/Sample.java#L1-L3)\n"
                    "[out-of-bounds](../../src/Sample.java#L1-L99)\n"
                    "Inline valid `Sample.java` and HTTP `/.well-known/jwks.json` and glob `api/{a,b}.ts`.\n"
                    "Inline broken `MissingService.java`.\n"
                    "```java\n"
                    "// Fenced `IgnoredInFence.java` must not trigger\n"
                    "```\n"
                ),
                encoding="utf-8",
            )
            findings = _check_anatomy_markdown_links(fake_repo)
            finding_codes = {item["code"] for item in findings}
            self.assertIn("BROKEN_ANATOMY_LINE_RANGE", finding_codes)
            self.assertIn("MISSING_INLINE_CODE_FILE", finding_codes)
            self.assertEqual(len(findings), 2)

    def test_strict_docs_root_classification_blocks_unclassified_markdown(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            docs_dir = Path(temp_dir) / "docs"
            docs_dir.mkdir(parents=True)
            (docs_dir / "README.md").write_text("# Index\n", encoding="utf-8")
            (docs_dir / "GUIDE.md").write_text("# Guide\n", encoding="utf-8")
            (docs_dir / "ROGUE_MIXED_DOC.md").write_text("# Mixed\n", encoding="utf-8")
            findings = _check_docs_root_classification(docs_dir)
            self.assertEqual(len(findings), 1)
            self.assertEqual(findings[0]["code"], "UNCLASSIFIED_ROOT_DOC")


if __name__ == "__main__":
    unittest.main()
