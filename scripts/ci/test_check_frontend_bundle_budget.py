#!/usr/bin/env python3
# ---
# title: scripts.ci.test_check_frontend_bundle_budget
# description: Next.js 16 프론트엔드 번들 예산 및 동적 분할 회귀 차단 게이트 단위·반증 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] check_frontend_bundle_budget.py가 실제 Next.js 16 Turbopack 매니페스트 구조를 정확히 해석하고
#   예산 초과·금지 초기 모듈(recharts) 누수·단일 대형 청크·누락 매니페스트를 빠짐없이 차단하는지 검증한다.
# [동작] 합성 .next 디렉터리 픽스처 5종에 대해 정상 통과, 라우트 JS/CSS 초과, Recharts 초기 누수,
#   단일 청크 초과, 매니페스트 누락 판정 코드를 단언한다.
# [확인] python3 -m unittest scripts/ci/test_check_frontend_bundle_budget.py -v 및 ruff check로 검증한다.
# [한계] 실제 프로덕션 빌드 측정은 frontend-verify CI 잡에서 next build 직후 실행해 검증한다.

"""Unit and falsification tests for scripts/ci/check_frontend_bundle_budget.py."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import check_frontend_bundle_budget as budget_gate


def _write_incompressible_payload(path: Path, target_raw_bytes: int, prefix: str = "") -> None:
    """Create deterministic pseudo-random ASCII bytes so gzip size is predictable."""
    path.parent.mkdir(parents=True, exist_ok=True)
    state = 0x12345678
    alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_$"
    chars = list(prefix)
    while len(chars) < target_raw_bytes:
        state = (1103515245 * state + 12345) & 0x7FFFFFFF
        chars.append(alphabet[(state >> 16) & 63])
    path.write_text("".join(chars), encoding="utf-8")


def _build_synthetic_next_dir(
    root: Path,
    *,
    root_chunk_bytes: int = 1024,
    dashboard_chunk_bytes: int = 1024,
    dashboard_css_bytes: int = 512,
    lazy_chart_bytes: int = 2048,
    include_recharts_in_dashboard: bool = False,
) -> Path:
    next_dir = root / ".next"
    chunks_dir = next_dir / "static" / "chunks"
    chunks_dir.mkdir(parents=True, exist_ok=True)

    _write_incompressible_payload(chunks_dir / "shared.js", root_chunk_bytes)
    prefix = "/* recharts synchronous leak */" if include_recharts_in_dashboard else "/* dashboard */"
    _write_incompressible_payload(chunks_dir / "dashboard.js", dashboard_chunk_bytes, prefix=prefix)
    _write_incompressible_payload(chunks_dir / "app.css", dashboard_css_bytes)
    _write_incompressible_payload(chunks_dir / "lazy-recharts.js", lazy_chart_bytes, prefix="/* recharts lazy */")

    (next_dir / "build-manifest.json").write_text(
        json.dumps({"rootMainFiles": ["static/chunks/shared.js"]}),
        encoding="utf-8",
    )

    manifest_dir = next_dir / "server" / "app"
    manifest_dir.mkdir(parents=True, exist_ok=True)
    (manifest_dir / "page_client-reference-manifest.js").write_text(
        '(() => { const p0 = "/_next/static/chunks/", p2 = "static/chunks/"; '
        'const s = [p0+"dashboard.js", p2+"app.css", p2+"dashboard.js"]; })();',
        encoding="utf-8",
    )
    return next_dir


class FrontendBundleBudgetTest(unittest.TestCase):
    """Verify bundle budget gate passes clean builds and blocks regressions."""

    def test_clean_synthetic_build_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            next_dir = _build_synthetic_next_dir(Path(tmp))
            report = budget_gate.audit_next_bundle(
                next_dir,
                budget_gate.BundleBudgetLimits(
                    max_shared_js_kib=10.0,
                    max_route_js_kib=20.0,
                    max_route_css_kib=10.0,
                    max_single_chunk_kib=20.0,
                ),
            )
            self.assertEqual("PASS", report["verdict"])
            self.assertEqual([], report["findings"])
            self.assertEqual(1, report["summary"]["routes_audited"])
            self.assertEqual("/", report["routes"][0]["route"])

    def test_blocks_recharts_synchronous_leak_in_dashboard_route(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            next_dir = _build_synthetic_next_dir(Path(tmp), include_recharts_in_dashboard=True)
            report = budget_gate.audit_next_bundle(next_dir, budget_gate.BundleBudgetLimits())
            self.assertEqual("FAIL", report["verdict"])
            codes = {item["code"] for item in report["findings"]}
            self.assertIn("FORBIDDEN_INITIAL_MODULE", codes)

    def test_blocks_route_js_css_and_single_chunk_budget_overruns(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            next_dir = _build_synthetic_next_dir(
                Path(tmp),
                root_chunk_bytes=6_000,
                dashboard_chunk_bytes=6_000,
                dashboard_css_bytes=4_000,
                lazy_chart_bytes=9_000,
            )
            report = budget_gate.audit_next_bundle(
                next_dir,
                budget_gate.BundleBudgetLimits(
                    max_shared_js_kib=2.0,
                    max_route_js_kib=4.0,
                    max_route_css_kib=1.0,
                    max_single_chunk_kib=3.0,
                ),
            )
            self.assertEqual("FAIL", report["verdict"])
            codes = {item["code"] for item in report["findings"]}
            self.assertEqual(
                {
                    "SHARED_JS_BUDGET_EXCEEDED",
                    "ROUTE_JS_BUDGET_EXCEEDED",
                    "ROUTE_CSS_BUDGET_EXCEEDED",
                    "SINGLE_CHUNK_BUDGET_EXCEEDED",
                },
                codes,
            )

    def test_missing_build_manifest_fails_closed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report = budget_gate.audit_next_bundle(Path(tmp) / ".next", budget_gate.BundleBudgetLimits())
            self.assertEqual("FAIL", report["verdict"])
            self.assertEqual("MISSING_BUILD_MANIFEST", report["findings"][0]["code"])


if __name__ == "__main__":
    unittest.main()
