#!/usr/bin/env python3
# ---
# title: scripts.docs.doc_dedup_guard
# description: 리빙 문서 내 폐기된 구 수치·구 경로 재유입 및 다중 파일 중복 복사 블록을 자동 차단하는 문서 중복 가드 CLI
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 동일한 표나 정책 문단을 여러 문서에 복사해 두면 코드 변경 시 한쪽만 갱신되어 구 경로·구 수치가 남고
#   AI 에이전트와 신규 개발자의 문맥이 오염되므로, 폐기 용어 차단과 중복 블록 탐지를 CI에서 강제해야 한다.
# [동작] 입력: 리빙 문서(README.md, docs/README.md, docs/specs, docs/runbooks, docs/reference, docs/adr, docs/anatomy) ->
#   처리: 1) 폐기된 구 경로·구 수치 정규식 스캔, 2) 코드 펜스 제외 연속 6줄(>=260자) 정규화 블록 해시 중복 탐지 ->
#   출력: PASS/FAIL 판정 및 JSON/텍스트 위반 목록.
# [확인] python3 scripts/docs/doc_dedup_guard.py --check --json 및
#   python3 -m unittest scripts/docs/test_doc_dedup_guard.py -v로 검증한다.
# [한계] 표현을 완전히 바꿔 의역한 의미적 중복까지는 잡지 않으며, 구 수치·구 경로와 구조적 복사-붙여넣기 중복을 차단한다.

"""Documentation deduplication and retired-term regression guard."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any

LIVING_SCAN_TARGETS: tuple[str, ...] = (
    "README.md",
    "START_HERE.md",
    "docs/README.md",
    "docs/GUIDE.md",
    "docs/specs",
    "docs/runbooks",
    "docs/reference",
    "docs/adr",
    "docs/anatomy",
)

# Historical records and generated slice mirrors are excluded from duplicate-block checks.
DUPLICATE_SKIP_PREFIXES: tuple[str, ...] = (
    "docs/specs/slices/",
    "docs/adr/",
    "docs/anatomy/",
)

MIN_DUPLICATE_BLOCK_LINES = 6
MIN_DUPLICATE_BLOCK_CHARS = 260


@dataclass(frozen=True)
class RetiredPattern:
    """A retired path or superseded count that must not reappear in living docs."""

    code: str
    pattern: re.Pattern[str]
    guidance: str
    exempt_prefixes: tuple[str, ...] = ()


RETIRED_PATTERNS: tuple[RetiredPattern, ...] = (
    RetiredPattern(
        code="RETIRED_ROOT_DOC_PATH",
        pattern=re.compile(
            r"\bdocs/(?:DEPLOYMENT_STRATEGY|CACHING_STRATEGY|ZERO_ONE_KRW_PROOF|"
            r"SLA_SLO_CONTRACT|SRE_OPERATIONS_STANDARD|SYSTEM_STRATEGIES_ROADMAP|"
            r"SAAS_COMPLIANCE_AND_DELIVERY_STANDARD)\.md\b"
        ),
        guidance="Use docs/specs/<NAME>.md or docs/reference/<NAME>.md instead of retired docs/ root paths",
        exempt_prefixes=("docs/adr/0013-",),
    ),
    RetiredPattern(
        code="BROKEN_OUTAGE_TEST_NAME",
        pattern=re.compile(r"\bscripts/(?:verification/)?test_outage_resilience_drills\.py\b"),
        guidance="Use actual file name scripts/verification/test_run_outage_resilience_drills.py",
    ),
    RetiredPattern(
        code="RETIRED_ANATOMY_COUNT",
        pattern=re.compile(r"16대\s*파괴\s*반증|22문항\s*(?:자가\s*)?점검"),
        guidance="Update retired anatomy counts to 47선 파괴 반증 / 42문항 자가 점검",
    ),
    RetiredPattern(
        code="RETIRED_NPM_AUDIT_LEVEL_HIGH",
        pattern=re.compile(r"npm\s+audit\s+--audit-level=high\b"),
        guidance="security.yml enforces --audit-level=moderate; update doc reference",
    ),
    RetiredPattern(
        code="RETIRED_TLA_REFERENCE",
        pattern=re.compile(
            r"\b(?:TLA\+|tla2tools|verify_tla_protocol\.py|TlaProtocolTraceValidationTest|formal/tla/)\b",
            re.IGNORECASE,
        ),
        guidance="TLA+ artifacts were removed; rely on Z3 SMT, jqwik ActionChain, and Testcontainers",
    ),
)


@dataclass(frozen=True)
class DedupFinding:
    """A retired-term hit or duplicated normative block across living docs."""

    code: str
    paths: tuple[str, ...]
    detail: str


def iter_scan_files(repo_root: Path) -> list[Path]:
    """Return sorted living markdown files in scope."""
    files: list[Path] = []
    for rel_target in LIVING_SCAN_TARGETS:
        path = repo_root / rel_target
        if path.is_file():
            files.append(path)
        elif path.is_dir():
            files.extend(sorted(path.rglob("*.md")))
    return sorted(set(files))


def scan_retired_terms(repo_root: Path) -> list[DedupFinding]:
    """Scan living docs for retired paths and superseded numeric assertions."""
    findings: list[DedupFinding] = []
    for md_file in iter_scan_files(repo_root):
        rel = md_file.relative_to(repo_root).as_posix()
        lines = md_file.read_text(encoding="utf-8").splitlines()
        for line_no, line in enumerate(lines, start=1):
            for rule in RETIRED_PATTERNS:
                if any(rel.startswith(prefix) for prefix in rule.exempt_prefixes):
                    continue
                match = rule.pattern.search(line)
                if match:
                    findings.append(
                        DedupFinding(
                            code=rule.code,
                            paths=(f"{rel}:{line_no}",),
                            detail=f"Matched '{match.group(0)}' — {rule.guidance}",
                        )
                    )
    return findings


def _extract_normalized_prose_lines(markdown_text: str) -> list[tuple[int, str]]:
    """Extract normalized non-frontmatter, non-code-fence content lines with line numbers."""
    lines = markdown_text.splitlines()
    result: list[tuple[int, str]] = []
    in_frontmatter = len(lines) > 0 and lines[0].strip() == "---"
    in_fence = False

    for index, raw_line in enumerate(lines, start=1):
        stripped = raw_line.strip()
        if in_frontmatter:
            if index > 1 and stripped == "---":
                in_frontmatter = False
            continue
        if stripped.startswith("```"):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        if not stripped or stripped.startswith(("<!--", "---", "> 상위 색인:")):
            continue
        if re.fullmatch(r"[\|\s:\-]+", stripped):
            continue
        normalized = re.sub(r"\s+", " ", stripped)
        result.append((index, normalized))
    return result


def scan_duplicate_blocks(
    repo_root: Path,
    *,
    min_lines: int = MIN_DUPLICATE_BLOCK_LINES,
    min_chars: int = MIN_DUPLICATE_BLOCK_CHARS,
) -> list[DedupFinding]:
    """Detect identical multi-line prose/table blocks duplicated across distinct living docs."""
    block_occurrences: dict[str, list[tuple[str, int, str]]] = {}

    for md_file in iter_scan_files(repo_root):
        rel = md_file.relative_to(repo_root).as_posix()
        if any(rel.startswith(prefix) for prefix in DUPLICATE_SKIP_PREFIXES):
            continue
        norm_lines = _extract_normalized_prose_lines(md_file.read_text(encoding="utf-8"))
        if len(norm_lines) < min_lines:
            continue
        seen_in_file: set[str] = set()
        for start in range(len(norm_lines) - min_lines + 1):
            window = norm_lines[start : start + min_lines]
            joined = "\n".join(text for _, text in window)
            if len(joined) < min_chars:
                continue
            digest = hashlib.sha256(joined.encode("utf-8")).hexdigest()[:16]
            if digest in seen_in_file:
                continue
            seen_in_file.add(digest)
            preview = window[0][1][:80]
            block_occurrences.setdefault(digest, []).append((rel, window[0][0], preview))

    findings: list[DedupFinding] = []
    reported_file_pairs: set[tuple[str, str]] = set()
    for digest, locations in sorted(block_occurrences.items()):
        unique_files = sorted({loc[0] for loc in locations})
        if len(unique_files) < 2:
            continue
        pair_key = (unique_files[0], unique_files[1])
        if pair_key in reported_file_pairs:
            continue
        reported_file_pairs.add(pair_key)
        formatted_locs = tuple(f"{rel}:{line}" for rel, line, _ in locations[:4])
        preview = locations[0][2]
        findings.append(
            DedupFinding(
                code="DUPLICATE_DOC_BLOCK",
                paths=formatted_locs,
                detail=f"Duplicated {min_lines}-line block [{digest}] starting with '{preview}' — keep single SSOT home and link",
            )
        )
    return findings


def run_audit(repo_root: Path) -> dict[str, Any]:
    """Run both retired-term and cross-file duplicate block checks."""
    retired = scan_retired_terms(repo_root)
    duplicates = scan_duplicate_blocks(repo_root)
    all_findings = retired + duplicates
    return {
        "verdict": "PASS" if not all_findings else "FAIL",
        "summary": {
            "retired_term_findings": len(retired),
            "duplicate_block_findings": len(duplicates),
            "total_findings": len(all_findings),
        },
        "findings": [
            {"code": item.code, "paths": list(item.paths), "detail": item.detail}
            for item in all_findings
        ],
    }


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Enforce living-doc single-home ownership and block retired paths/counts."
    )
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--check", action="store_true", help="Exit non-zero if any violation is found")
    parser.add_argument("--json", action="store_true", help="Emit machine-readable JSON output")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    report = run_audit(args.repo_root.resolve())
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        summary = report["summary"]
        print(
            f"[DOC DEDUP GUARD {report['verdict']}] "
            f"retired={summary['retired_term_findings']} "
            f"duplicates={summary['duplicate_block_findings']}"
        )
        for item in report["findings"]:
            print(
                f"  - {item['code']} ({', '.join(item['paths'])}): {item['detail']}",
                file=sys.stderr,
            )
    if args.check and report["verdict"] != "PASS":
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
