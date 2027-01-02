#!/usr/bin/env python3
# ---
# title: scripts.ci.check_frontend_bundle_budget
# description: Next.js 16 프로덕션 빌드(.next) 라우트별 초기 JS·CSS gzip 예산 및 차트 동적 분할 회귀 차단 게이트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 전략 14(프론트엔드 렌더링·번들 분할·웹 바이탈)에서 최적화한 초기 JS/CSS 번들과 Recharts 동적 분할이
#   후속 기능 커밋에서 정적 임포트나 배럴 누수로 되돌아가지 않도록 CI에서 기계적으로 차단해야 한다.
# [동작] 입력: frontend/.next 디렉터리(build-manifest.json, page_client-reference-manifest.js, static/chunks) ->
#   처리: Turbopack 접두어 변수 및 리터럴 청크 참조를 해석해 라우트별 초기 JS/CSS gzip(레벨 9) 크기와
#   금지 초기 모듈(recharts) 포함 여부를 검사 -> 출력: PASS/FAIL 판정 및 JSON/Markdown 요약.
# [확인] python3 scripts/ci/check_frontend_bundle_budget.py --next-dir frontend/.next --json 및
#   python3 -m unittest scripts/ci/test_check_frontend_bundle_budget.py -v로 검증한다.
# [한계] Next.js 16 프로덕션 빌드 완료 후(.next 생성 이후) 실행해야 하며, 런타임 LCP/CLS는 Playwright E2E가 보완한다.

"""Enforce Next.js 16 production bundle gzip budgets and dynamic-import invariants."""

from __future__ import annotations

import argparse
import gzip
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any

DEFAULT_MAX_SHARED_JS_KIB = 160.0
DEFAULT_MAX_ROUTE_JS_KIB = 210.0
DEFAULT_MAX_ROUTE_CSS_KIB = 50.0
DEFAULT_MAX_SINGLE_CHUNK_KIB = 150.0
FORBIDDEN_INITIAL_MODULES_BY_ROUTE: dict[str, tuple[str, ...]] = {
    "/": ("recharts",),
    "/login": ("recharts",),
}

PREFIX_ASSIGNMENT_PATTERN = re.compile(r'\b(p\d+)\s*=\s*"([^"]+)"')
PREFIX_CONCAT_PATTERN = re.compile(r'\b(p\d+)\+"([^"]+)"')
LITERAL_CHUNK_PATTERN = re.compile(r'"((?:/_next/)?static/chunks/[A-Za-z0-9_./-]+\.(?:js|css))"')


@dataclass(frozen=True)
class BundleBudgetLimits:
    """Upper bounds in KiB (gzip level 9) enforced against a Next.js build."""

    max_shared_js_kib: float = DEFAULT_MAX_SHARED_JS_KIB
    max_route_js_kib: float = DEFAULT_MAX_ROUTE_JS_KIB
    max_route_css_kib: float = DEFAULT_MAX_ROUTE_CSS_KIB
    max_single_chunk_kib: float = DEFAULT_MAX_SINGLE_CHUNK_KIB


@dataclass(frozen=True)
class BudgetFinding:
    """Single bundle budget violation."""

    code: str
    target: str
    detail: str


def normalize_chunk_relative_path(raw_reference: str) -> str | None:
    """Normalize a Next.js chunk reference to a relative path under .next/."""
    normalized = raw_reference.strip().removeprefix("/_next/")
    if not normalized.startswith("static/chunks/"):
        return None
    if ".." in Path(normalized).parts:
        return None
    return normalized


def extract_manifest_chunk_references(manifest_source: str) -> tuple[frozenset[str], frozenset[str]]:
    """Extract client JS and CSS chunk paths referenced in a Next.js client-reference manifest."""
    prefix_table = dict(PREFIX_ASSIGNMENT_PATTERN.findall(manifest_source))
    js_chunks: set[str] = set()
    css_chunks: set[str] = set()

    raw_references: list[str] = []
    for prefix_var, suffix in PREFIX_CONCAT_PATTERN.findall(manifest_source):
        prefix_value = prefix_table.get(prefix_var)
        if prefix_value is not None:
            raw_references.append(prefix_value + suffix)
    raw_references.extend(LITERAL_CHUNK_PATTERN.findall(manifest_source))

    for raw_ref in raw_references:
        normalized = normalize_chunk_relative_path(raw_ref)
        if normalized is None:
            continue
        if normalized.endswith(".js"):
            js_chunks.add(normalized)
        elif normalized.endswith(".css"):
            css_chunks.add(normalized)

    return frozenset(js_chunks), frozenset(css_chunks)


def compute_gzip_size_bytes(file_path: Path, cache: dict[Path, int]) -> int:
    """Return gzip level-9 compressed byte size of a chunk file with memoization."""
    cached = cache.get(file_path)
    if cached is not None:
        return cached
    compressed_size = len(gzip.compress(file_path.read_bytes(), compresslevel=9))
    cache[file_path] = compressed_size
    return compressed_size


def format_route_path(manifest_path: Path, server_app_dir: Path) -> str:
    """Convert a page_client-reference-manifest.js path to its App Router route string."""
    relative_parent = manifest_path.parent.relative_to(server_app_dir).as_posix()
    if relative_parent in ("", "."):
        return "/"
    return "/" + relative_parent


def audit_next_bundle(next_dir: Path, limits: BundleBudgetLimits) -> dict[str, Any]:
    """Audit a completed Next.js production build directory against bundle budgets."""
    build_manifest_path = next_dir / "build-manifest.json"
    server_app_dir = next_dir / "server" / "app"
    static_chunks_dir = next_dir / "static" / "chunks"

    if not build_manifest_path.is_file():
        return {
            "verdict": "FAIL",
            "findings": [
                {
                    "code": "MISSING_BUILD_MANIFEST",
                    "target": str(build_manifest_path),
                    "detail": "build-manifest.json not found; run next build first",
                }
            ],
            "summary": {},
            "routes": [],
        }

    build_manifest = json.loads(build_manifest_path.read_text(encoding="utf-8"))
    root_main_files = [
        normalized
        for item in build_manifest.get("rootMainFiles", [])
        if (normalized := normalize_chunk_relative_path(str(item))) is not None
    ]

    gzip_cache: dict[Path, int] = {}
    text_cache: dict[Path, str] = {}
    findings: list[BudgetFinding] = []

    shared_js_bytes = sum(
        compute_gzip_size_bytes(next_dir / rel, gzip_cache)
        for rel in root_main_files
        if (next_dir / rel).is_file()
    )
    shared_js_kib = round(shared_js_bytes / 1024.0, 2)
    if shared_js_kib > limits.max_shared_js_kib:
        findings.append(
            BudgetFinding(
                code="SHARED_JS_BUDGET_EXCEEDED",
                target="rootMainFiles",
                detail=f"{shared_js_kib:.2f} KiB > {limits.max_shared_js_kib:.2f} KiB",
            )
        )

    largest_chunk_kib = 0.0
    largest_chunk_path = ""
    if static_chunks_dir.is_dir():
        for js_file in sorted(static_chunks_dir.rglob("*.js")):
            chunk_kib = round(compute_gzip_size_bytes(js_file, gzip_cache) / 1024.0, 2)
            rel_chunk = js_file.relative_to(next_dir).as_posix()
            if chunk_kib > largest_chunk_kib:
                largest_chunk_kib = chunk_kib
                largest_chunk_path = rel_chunk
            if chunk_kib > limits.max_single_chunk_kib:
                findings.append(
                    BudgetFinding(
                        code="SINGLE_CHUNK_BUDGET_EXCEEDED",
                        target=rel_chunk,
                        detail=f"{chunk_kib:.2f} KiB > {limits.max_single_chunk_kib:.2f} KiB",
                    )
                )

    route_reports: list[dict[str, Any]] = []
    manifest_files = (
        sorted(server_app_dir.rglob("page_client-reference-manifest.js"))
        if server_app_dir.is_dir()
        else []
    )
    for manifest_file in manifest_files:
        route_path = format_route_path(manifest_file, server_app_dir)
        route_js_refs, route_css_refs = extract_manifest_chunk_references(
            manifest_file.read_text(encoding="utf-8", errors="ignore")
        )
        initial_js_refs = sorted(set(root_main_files) | set(route_js_refs))
        initial_css_refs = sorted(route_css_refs)

        initial_js_bytes = sum(
            compute_gzip_size_bytes(next_dir / rel, gzip_cache)
            for rel in initial_js_refs
            if (next_dir / rel).is_file()
        )
        initial_css_bytes = sum(
            compute_gzip_size_bytes(next_dir / rel, gzip_cache)
            for rel in initial_css_refs
            if (next_dir / rel).is_file()
        )
        initial_js_kib = round(initial_js_bytes / 1024.0, 2)
        initial_css_kib = round(initial_css_bytes / 1024.0, 2)

        if initial_js_kib > limits.max_route_js_kib:
            findings.append(
                BudgetFinding(
                    code="ROUTE_JS_BUDGET_EXCEEDED",
                    target=route_path,
                    detail=f"{initial_js_kib:.2f} KiB > {limits.max_route_js_kib:.2f} KiB",
                )
            )
        if initial_css_kib > limits.max_route_css_kib:
            findings.append(
                BudgetFinding(
                    code="ROUTE_CSS_BUDGET_EXCEEDED",
                    target=route_path,
                    detail=f"{initial_css_kib:.2f} KiB > {limits.max_route_css_kib:.2f} KiB",
                )
            )

        forbidden_tokens = FORBIDDEN_INITIAL_MODULES_BY_ROUTE.get(route_path, ())
        matched_forbidden: list[str] = []
        for token in forbidden_tokens:
            for rel in initial_js_refs:
                chunk_file = next_dir / rel
                if not chunk_file.is_file():
                    continue
                if chunk_file not in text_cache:
                    text_cache[chunk_file] = chunk_file.read_text(encoding="utf-8", errors="ignore").lower()
                if token in text_cache[chunk_file]:
                    matched_forbidden.append(f"{token} in {rel}")
                    findings.append(
                        BudgetFinding(
                            code="FORBIDDEN_INITIAL_MODULE",
                            target=route_path,
                            detail=f"forbidden synchronous module '{token}' found in {rel}",
                        )
                    )
                    break

        route_reports.append(
            {
                "route": route_path,
                "initial_js_gzip_kib": initial_js_kib,
                "initial_js_chunk_count": len(initial_js_refs),
                "initial_css_gzip_kib": initial_css_kib,
                "forbidden_initial_hits": matched_forbidden,
            }
        )

    max_route_js = max((item["initial_js_gzip_kib"] for item in route_reports), default=0.0)
    max_route_css = max((item["initial_css_gzip_kib"] for item in route_reports), default=0.0)

    return {
        "verdict": "PASS" if not findings else "FAIL",
        "limits_kib": {
            "shared_js": limits.max_shared_js_kib,
            "route_initial_js": limits.max_route_js_kib,
            "route_initial_css": limits.max_route_css_kib,
            "single_chunk_js": limits.max_single_chunk_kib,
        },
        "summary": {
            "routes_audited": len(route_reports),
            "shared_js_gzip_kib": shared_js_kib,
            "max_route_initial_js_gzip_kib": max_route_js,
            "max_route_initial_css_gzip_kib": max_route_css,
            "largest_single_js_chunk_gzip_kib": largest_chunk_kib,
            "largest_single_js_chunk_path": largest_chunk_path,
            "findings_count": len(findings),
        },
        "findings": [
            {"code": item.code, "target": item.target, "detail": item.detail} for item in findings
        ],
        "routes": route_reports,
    }


def render_markdown_summary(report: dict[str, Any]) -> str:
    """Render a compact Markdown summary suitable for GITHUB_STEP_SUMMARY."""
    summary = report.get("summary", {})
    limits = report.get("limits_kib", {})
    lines = [
        f"### Frontend Bundle Budget Gate (`{report['verdict']}`)",
        "",
        "| Metric | Measured (gzip) | Budget |",
        "| :--- | ---: | ---: |",
        f"| Shared Runtime JS (`rootMainFiles`) | `{summary.get('shared_js_gzip_kib', 0):.2f} KiB` | `<= {limits.get('shared_js', 0):.1f} KiB` |",
        f"| Max Route Initial JS ({summary.get('routes_audited', 0)} routes) | `{summary.get('max_route_initial_js_gzip_kib', 0):.2f} KiB` | `<= {limits.get('route_initial_js', 0):.1f} KiB` |",
        f"| Max Route Initial CSS | `{summary.get('max_route_initial_css_gzip_kib', 0):.2f} KiB` | `<= {limits.get('route_initial_css', 0):.1f} KiB` |",
        f"| Largest Single JS Chunk | `{summary.get('largest_single_js_chunk_gzip_kib', 0):.2f} KiB` | `<= {limits.get('single_chunk_js', 0):.1f} KiB` |",
        "",
    ]
    if report.get("findings"):
        lines.append("#### Violations")
        for item in report["findings"]:
            lines.append(f"- `{item['code']}` on `{item['target']}`: {item['detail']}")
        lines.append("")
    return "\n".join(lines)


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Enforce Next.js 16 production bundle gzip size budgets and dynamic-import invariants."
    )
    parser.add_argument("--next-dir", type=Path, default=Path("frontend/.next"))
    parser.add_argument("--max-shared-js-kib", type=float, default=DEFAULT_MAX_SHARED_JS_KIB)
    parser.add_argument("--max-route-js-kib", type=float, default=DEFAULT_MAX_ROUTE_JS_KIB)
    parser.add_argument("--max-route-css-kib", type=float, default=DEFAULT_MAX_ROUTE_CSS_KIB)
    parser.add_argument("--max-single-chunk-kib", type=float, default=DEFAULT_MAX_SINGLE_CHUNK_KIB)
    parser.add_argument("--json", action="store_true", help="Emit JSON report to stdout")
    parser.add_argument("--step-summary", type=Path, default=None, help="Append Markdown summary to file")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    limits = BundleBudgetLimits(
        max_shared_js_kib=args.max_shared_js_kib,
        max_route_js_kib=args.max_route_js_kib,
        max_route_css_kib=args.max_route_css_kib,
        max_single_chunk_kib=args.max_single_chunk_kib,
    )
    report = audit_next_bundle(args.next_dir, limits)
    if args.step_summary is not None:
        args.step_summary.parent.mkdir(parents=True, exist_ok=True)
        with args.step_summary.open("a", encoding="utf-8") as handle:
            handle.write(render_markdown_summary(report) + "\n")
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        summary = report.get("summary", {})
        print(
            f"[BUNDLE BUDGET {report['verdict']}] routes={summary.get('routes_audited', 0)} "
            f"shared_js={summary.get('shared_js_gzip_kib', 0):.2f}KiB "
            f"max_route_js={summary.get('max_route_initial_js_gzip_kib', 0):.2f}KiB "
            f"max_route_css={summary.get('max_route_initial_css_gzip_kib', 0):.2f}KiB "
            f"findings={len(report['findings'])}"
        )
        for item in report["findings"]:
            print(f"  - {item['code']} [{item['target']}]: {item['detail']}", file=sys.stderr)
    return 0 if report["verdict"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
