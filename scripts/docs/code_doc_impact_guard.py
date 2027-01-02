#!/usr/bin/env python3
# ---
# title: scripts.docs.code_doc_impact_guard
# description: 코드 단일 정본(SSOT) 기준 코드 변경 시 연동 문서 탐지·동반 갱신 강제 및 문서 내 코드 경로 실존 감사 CLI
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 코드가 변경되었는데 연동된 리빙 문서(docs/specs, docs/runbooks, docs/adr, docs/specs/slices)가 갱신되지 않거나
#   문서가 삭제·개명된 코드 파일 경로를 가리키는 표류를 리뷰 기억 대신 CI 단계에서 기계적으로 차단해야 한다.
# [동작] 1) --check-refs: 리빙 문서 속 백틱 코드 경로와 상대 마크다운 링크의 실존 여부를 전수 검증한다.
#   2) --check-pr-impact / --suggest: catalog.json과 도메인 경로 매핑 규칙으로 변경 코드가 영향을 주는 문서를 계산하고,
#      동반 문서 갱신 또는 명시적 사유(Doc-Impact: none (<사유>))가 없으면 차단한다.
# [확인] python3 scripts/docs/code_doc_impact_guard.py --check-refs --json 및
#   python3 -m unittest scripts/docs/test_code_doc_impact_guard.py -v로 검증한다.
# [한계] 문서 내용의 의미적 정확성까지 추론하지는 않으며, 코드 변경과 연동 문서 갱신의 존재·참조 무결성을 기계적으로 보증한다.

"""Code-as-SSOT living-documentation reference and co-change impact CI guard."""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any

CATALOG_RELATIVE_PATH = Path("docs/specs/use-cases/catalog.json")

LIVING_DOC_ROOTS: tuple[str, ...] = (
    "README.md",
    "START_HERE.md",
    "docs/README.md",
    "docs/GUIDE.md",
    "docs/specs",
    "docs/runbooks",
    "docs/adr",
    "docs/reference",
)

IGNORED_DOC_PREFIXES: tuple[str, ...] = (
    "docs/.legacy/",
    "docs/postmortems/",
    "docs/reviews/",
    "docs/reports/",
    "docs/ops-reports/",
    "references/",
)

# Exact repository-anchored path prefixes checked inside inline backticks.
BACKTICK_REPO_PATH_RE = re.compile(
    r"`((?:backend|frontend|infra|deploy|loadtest|scripts|contracts|\.github/workflows|docs)/"
    r"[A-Za-z0-9_.\-\[\]/]+?\.[A-Za-z0-9]{1,8})(?:#L\d+(?:-L?\d+)?)?`"
)
MARKDOWN_LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")
ESCAPE_HATCH_RE = re.compile(r"Doc-Impact:\s*none\s*\(([^)]{10,})\)", re.IGNORECASE)


@dataclass(frozen=True)
class ImpactRule:
    """Maps a code path prefix to the living docs that govern its contract."""

    domain: str
    code_prefixes: tuple[str, ...]
    required_doc_candidates: tuple[str, ...]


IMPACT_RULES: tuple[ImpactRule, ...] = (
    ImpactRule(
        domain="settlement-core-and-ledger",
        code_prefixes=(
            "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/",
            "backend/settlebook-api/src/main/java/com/settlebook/api/ledger/",
            "backend/settlebook-api/src/main/java/com/settlebook/api/order/",
        ),
        required_doc_candidates=(
            "docs/specs/ZERO_ONE_KRW_PROOF.md",
            "docs/specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md",
            "docs/specs/CONCURRENCY_AND_LOCKING_STRATEGY.md",
            "docs/specs/use-cases/catalog.json",
            "docs/anatomy/01_backend_domain_core_and_settlement.md",
        ),
    ),
    ImpactRule(
        domain="ingestion-outbox-and-voucher",
        code_prefixes=(
            "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/",
            "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/",
            "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/",
            "frontend/src/app/webhooks/",
            "frontend/src/lib/webhook-",
        ),
        required_doc_candidates=(
            "docs/specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md",
            "docs/specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md",
            "docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md",
            "docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md",
            "docs/runbooks/incident-response.md",
            "docs/specs/use-cases/catalog.json",
        ),
    ),
    ImpactRule(
        domain="reconciliation-and-accounting",
        code_prefixes=(
            "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/",
            "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/",
        ),
        required_doc_candidates=(
            "docs/specs/ZERO_ONE_KRW_PROOF.md",
            "docs/specs/CONCURRENCY_AND_LOCKING_STRATEGY.md",
            "docs/adr/0004-two-tier-external-ground-truth-reconciliation.md",
            "docs/specs/use-cases/catalog.json",
        ),
    ),
    ImpactRule(
        domain="security-auth-and-proxy",
        code_prefixes=(
            "backend/settlebook-api/src/main/java/com/settlebook/api/security/",
            "frontend/src/proxy.ts",
            "frontend/src/lib/runtime-proxy.ts",
            "frontend/src/lib/csp",
        ),
        required_doc_candidates=(
            "docs/security/owasp-audit-report.md",
            "docs/specs/CONCURRENCY_AND_LOCKING_STRATEGY.md",
            "docs/specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md",
            "docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
            "docs/specs/use-cases/catalog.json",
        ),
    ),
    ImpactRule(
        domain="caching-and-valkey",
        code_prefixes=(
            "backend/settlebook-api/src/main/java/com/settlebook/api/caching/",
            "frontend/src/features/caching-lab/",
        ),
        required_doc_candidates=(
            "docs/specs/CACHING_STRATEGY.md",
            "docs/adr/0007-end-to-end-caching-strategy.md",
            "docs/specs/use-cases/catalog.json",
        ),
    ),
    ImpactRule(
        domain="database-schema-and-migrations",
        code_prefixes=("backend/settlebook-api/src/main/resources/db/migration/",),
        required_doc_candidates=(
            "docs/anatomy/02_persistence_jpa_jooq_and_schema.md",
            "docs/specs/CONCURRENCY_AND_LOCKING_STRATEGY.md",
            "docs/specs/use-cases/catalog.json",
            "docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
        ),
    ),
    ImpactRule(
        domain="openapi-contract",
        code_prefixes=("contracts/openapi/settlebook-v1.openapi.json",),
        required_doc_candidates=(
            "docs/adr/0003-http-rfc-and-rest-api-design.md",
            "docs/specs/use-cases/catalog.json",
            "docs/reference/SYSTEM_STRATEGIES_ROADMAP.md",
        ),
    ),
    ImpactRule(
        domain="terraform-and-deploy",
        code_prefixes=("infra/terraform/", "deploy/"),
        required_doc_candidates=(
            "docs/specs/DEPLOYMENT_STRATEGY.md",
            "docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md",
            "docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md",
            "docs/reference/SLA_SLO_CONTRACT.md",
            "docs/runbooks/incident-response.md",
        ),
    ),
    ImpactRule(
        domain="github-actions-workflows",
        code_prefixes=(".github/workflows/",),
        required_doc_candidates=(
            "docs/runbooks/cicd-and-code-review.md",
            "docs/runbooks/applied-tools-and-cli-inventory.md",
            "docs/specs/use-cases/catalog.json",
            "docs/specs/fitness-functions/catalog.json",
            "docs/tech-stack/catalog.json",
        ),
    ),
    ImpactRule(
        domain="formal-and-chaos-verification",
        code_prefixes=(
            "scripts/verification/verify_formal_invariants_z3.py",
            "scripts/verification/run_chaos_suite.py",
            "scripts/verification/run_llm_adversarial_chaos.py",
            "scripts/docs/sync_fitness_functions.py",
            "docs/specs/chaos/",
        ),
        required_doc_candidates=(
            "docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md",
            "docs/specs/fitness-functions/catalog.json",
            "docs/runbooks/applied-tools-and-cli-inventory.md",
            "docs/specs/use-cases/catalog.json",
        ),
    ),
    ImpactRule(
        domain="p6spy-sql-observability",
        code_prefixes=(
            "backend/settlebook-api/src/main/java/com/settlebook/api/config/P6Spy",
            "backend/settlebook-api/src/main/java/com/settlebook/api/config/SettlebookP6Spy",
            "scripts/reports/generate_sql_telemetry_report.py",
        ),
        required_doc_candidates=(
            "docs/specs/fitness-functions/catalog.json",
            "docs/tech-stack/catalog.json",
            "docs/adr/0018-code-as-ssot-cochange-fitness-reverse-coverage-and-weekly-digest.md",
            "docs/anatomy/02_persistence_jpa_jooq_and_schema.md",
        ),
    ),
)


@dataclass(frozen=True)
class ReferenceFinding:
    """Broken code or relative doc reference found inside a living markdown file."""

    code: str
    doc_path: str
    line_number: int
    reference: str
    detail: str


def iter_living_doc_files(repo_root: Path) -> list[Path]:
    """Return sorted living documentation files subject to reference validation."""
    discovered: list[Path] = []
    for entry in LIVING_DOC_ROOTS:
        target = repo_root / entry
        if target.is_file():
            discovered.append(target)
        elif target.is_dir():
            for md_file in sorted(target.rglob("*.md")):
                rel_posix = md_file.relative_to(repo_root).as_posix()
                if any(rel_posix.startswith(prefix) for prefix in IGNORED_DOC_PREFIXES):
                    continue
                discovered.append(md_file)
    return sorted(set(discovered))


def _is_placeholder_path(raw_path: str) -> bool:
    """Skip illustrative glob, template, or variable paths in documentation."""
    return any(token in raw_path for token in ("*", "{", "}", "<", ">", "...", "YYYY", "NNN", "XX"))


def audit_living_doc_references(repo_root: Path) -> list[ReferenceFinding]:
    """Validate that backtick repo paths and relative markdown links in living docs exist."""
    findings: list[ReferenceFinding] = []
    for doc_file in iter_living_doc_files(repo_root):
        rel_doc = doc_file.relative_to(repo_root).as_posix()
        lines = doc_file.read_text(encoding="utf-8").splitlines()
        in_fence = False
        for line_number, line in enumerate(lines, start=1):
            stripped = line.strip()
            if stripped.startswith("```"):
                in_fence = not in_fence
                continue
            if in_fence:
                continue

            for match in BACKTICK_REPO_PATH_RE.finditer(line):
                ref_path = match.group(1)
                if _is_placeholder_path(ref_path):
                    continue
                if ref_path.startswith("docs/specs/") and any(
                    marker in line for marker in ("예정", "추후", "신규 작성", "승격 대상", "planned")
                ):
                    continue
                candidate = repo_root / ref_path
                if not candidate.exists():
                    findings.append(
                        ReferenceFinding(
                            code="BROKEN_BACKTICK_CODE_PATH",
                            doc_path=rel_doc,
                            line_number=line_number,
                            reference=ref_path,
                            detail=f"Referenced path '{ref_path}' does not exist in repository",
                        )
                    )

            for match in MARKDOWN_LINK_RE.finditer(line):
                raw_target = match.group(1).strip()
                if not raw_target or raw_target.startswith(("#", "http://", "https://", "mailto:")):
                    continue
                target_without_anchor = raw_target.split("#", 1)[0].split("?", 1)[0].strip()
                if not target_without_anchor or _is_placeholder_path(target_without_anchor):
                    continue
                resolved = (doc_file.parent / target_without_anchor).resolve()
                try:
                    resolved.relative_to(repo_root.resolve())
                except ValueError:
                    findings.append(
                        ReferenceFinding(
                            code="LINK_ESCAPES_REPO",
                            doc_path=rel_doc,
                            line_number=line_number,
                            reference=raw_target,
                            detail="Relative markdown link escapes repository root",
                        )
                    )
                    continue
                if not resolved.exists():
                    findings.append(
                        ReferenceFinding(
                            code="BROKEN_RELATIVE_LINK",
                            doc_path=rel_doc,
                            line_number=line_number,
                            reference=raw_target,
                            detail=f"Linked target '{target_without_anchor}' does not exist",
                        )
                    )
    return findings


def load_catalog_code_to_docs_map(repo_root: Path) -> dict[str, set[str]]:
    """Build exact code-file -> living-docs map from docs/specs/use-cases/catalog.json."""
    catalog_path = repo_root / CATALOG_RELATIVE_PATH
    mapping: dict[str, set[str]] = {}
    if not catalog_path.is_file():
        return mapping
    catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
    for slice_item in catalog.get("slices", []):
        slug = slice_item.get("slug", "")
        docs_for_slice: set[str] = {str(CATALOG_RELATIVE_PATH)}
        if slug:
            docs_for_slice.add(f"docs/specs/slices/{slug}.md")
        for canonical in slice_item.get("canonical_docs", []):
            docs_for_slice.add(str(canonical))
        for code_file in slice_item.get("code_files", []):
            mapping.setdefault(str(code_file), set()).update(docs_for_slice)
    return mapping


def compute_impacted_docs(
    changed_files: list[str],
    repo_root: Path,
) -> dict[str, dict[str, Any]]:
    """Map changed code files to impacted governance domains and candidate living docs."""
    catalog_map = load_catalog_code_to_docs_map(repo_root)
    normalized_changed = sorted({path.strip().lstrip("./") for path in changed_files if path.strip()})
    impacts: dict[str, dict[str, Any]] = {}

    for changed in normalized_changed:
        # Documentation or test-only changes do not trigger code->doc co-change obligations.
        if changed.startswith(("docs/", "references/")):
            continue
        if "/src/test/" in changed or changed.endswith((".test.ts", ".test.tsx")):
            continue
        if changed.startswith("frontend/e2e/") or (
            changed.startswith("scripts/") and Path(changed).name.startswith("test_")
        ):
            continue

        matched_docs: set[str] = set()
        matched_domains: list[str] = []

        if changed in catalog_map:
            matched_domains.append("use-case-catalog")
            matched_docs.update(catalog_map[changed])

        for rule in IMPACT_RULES:
            if any(changed.startswith(prefix) for prefix in rule.code_prefixes):
                matched_domains.append(rule.domain)
                matched_docs.update(rule.required_doc_candidates)

        if not matched_domains:
            continue

        for domain in matched_domains:
            entry = impacts.setdefault(
                domain,
                {"code_files": [], "candidate_docs": set()},
            )
            entry["code_files"].append(changed)
            entry["candidate_docs"].update(matched_docs)

    return {
        domain: {
            "code_files": sorted(set(data["code_files"])),
            "candidate_docs": sorted(data["candidate_docs"]),
        }
        for domain, data in sorted(impacts.items())
    }


def evaluate_pr_doc_impact(
    changed_files: list[str],
    repo_root: Path,
    *,
    pr_context_text: str = "",
) -> dict[str, Any]:
    """Verify whether code changes in a diff have matching living doc updates or a valid escape hatch."""
    changed_set = {path.strip().lstrip("./") for path in changed_files if path.strip()}
    impacts = compute_impacted_docs(list(changed_set), repo_root)

    escape_match = ESCAPE_HATCH_RE.search(pr_context_text or "")
    escape_reason = escape_match.group(1).strip() if escape_match else None

    missing_domains: list[dict[str, Any]] = []
    satisfied_domains: list[dict[str, Any]] = []

    for domain, detail in impacts.items():
        candidate_docs = detail["candidate_docs"]
        updated_docs = sorted(doc for doc in candidate_docs if doc in changed_set)
        record = {
            "domain": domain,
            "code_files": detail["code_files"],
            "candidate_docs": candidate_docs,
            "updated_docs": updated_docs,
        }
        if updated_docs:
            satisfied_domains.append(record)
        else:
            missing_domains.append(record)

    verdict = "PASS"
    if missing_domains and not escape_reason:
        verdict = "FAIL"

    return {
        "verdict": verdict,
        "escape_hatch_reason": escape_reason,
        "impacted_domains_count": len(impacts),
        "satisfied_domains": satisfied_domains,
        "missing_domains": missing_domains,
    }


def collect_git_diff_files(repo_root: Path, base_ref: str) -> list[str]:
    """Collect changed file paths between base_ref...HEAD using git diff."""
    process = subprocess.run(
        ["git", "diff", "--name-only", f"{base_ref}...HEAD"],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    if process.returncode != 0:
        raise RuntimeError(f"git diff failed for base_ref '{base_ref}': {process.stderr.strip()}")
    return [line.strip() for line in process.stdout.splitlines() if line.strip()]


def collect_git_commit_messages(repo_root: Path, base_ref: str) -> str:
    """Collect commit messages in base_ref..HEAD to inspect Doc-Impact escape hatches."""
    process = subprocess.run(
        ["git", "log", "--format=%B", f"{base_ref}..HEAD"],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    if process.returncode != 0:
        return ""
    return process.stdout


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Code-as-SSOT living-doc reference validator and code-to-doc co-change CI guard."
    )
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--check-refs", action="store_true", help="Validate all code/doc references in living docs")
    parser.add_argument(
        "--check-pr-impact",
        action="store_true",
        help="Enforce living-doc co-change when mapped code domains change",
    )
    parser.add_argument(
        "--suggest",
        action="store_true",
        help="Print suggested living docs for changed files without failing exit code",
    )
    parser.add_argument("--base-ref", type=str, default=None, help="Git base ref for diff (e.g. origin/main)")
    parser.add_argument("--changed-file", action="append", default=[], help="Explicit changed file path(s)")
    parser.add_argument("--pr-body-file", type=Path, default=None, help="Optional file containing PR description text")
    parser.add_argument("--json", action="store_true", help="Emit machine-readable JSON output")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    repo_root = args.repo_root.resolve()
    run_refs = args.check_refs or (not args.check_pr_impact and not args.suggest)

    report: dict[str, Any] = {"verdict": "PASS"}
    exit_code = 0

    if run_refs:
        ref_findings = audit_living_doc_references(repo_root)
        report["reference_audit"] = {
            "verdict": "PASS" if not ref_findings else "FAIL",
            "findings_count": len(ref_findings),
            "findings": [
                {
                    "code": item.code,
                    "doc_path": item.doc_path,
                    "line_number": item.line_number,
                    "reference": item.reference,
                    "detail": item.detail,
                }
                for item in ref_findings
            ],
        }
        if ref_findings:
            report["verdict"] = "FAIL"
            exit_code = 1

    if args.check_pr_impact or args.suggest:
        changed_files = list(args.changed_file)
        pr_context_parts: list[str] = [os.environ.get("PR_BODY", "")]
        if args.pr_body_file is not None and args.pr_body_file.is_file():
            pr_context_parts.append(args.pr_body_file.read_text(encoding="utf-8"))
        if args.base_ref:
            changed_files.extend(collect_git_diff_files(repo_root, args.base_ref))
            pr_context_parts.append(collect_git_commit_messages(repo_root, args.base_ref))

        impact_result = evaluate_pr_doc_impact(
            changed_files,
            repo_root,
            pr_context_text="\n".join(pr_context_parts),
        )
        report["pr_impact"] = impact_result
        if args.check_pr_impact and impact_result["verdict"] != "PASS":
            report["verdict"] = "FAIL"
            exit_code = 1

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(f"[CODE-DOC SSOT GUARD {report['verdict']}]")
        ref_section = report.get("reference_audit")
        if ref_section:
            print(f"  refs: {ref_section['verdict']} (findings={ref_section['findings_count']})")
            for item in ref_section["findings"][:25]:
                print(
                    f"    - {item['code']} {item['doc_path']}:{item['line_number']} -> {item['reference']}",
                    file=sys.stderr,
                )
        pr_section = report.get("pr_impact")
        if pr_section:
            print(
                f"  pr_impact: {pr_section['verdict']} "
                f"(impacted={pr_section['impacted_domains_count']}, "
                f"missing={len(pr_section['missing_domains'])})"
            )
            for item in pr_section["missing_domains"]:
                print(
                    f"    - domain={item['domain']} code={item['code_files'][:3]} -> "
                    f"update one of: {', '.join(item['candidate_docs'][:4])}",
                    file=sys.stderr,
                )
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
