#!/usr/bin/env python3
# ---
# title: scripts.sync_fitness_functions
# description: Settlebook 전체 아키텍처 피트니스 함수 단일 정본(catalog.json) 100% 역방향 커버리지·워크플로 의미 바인딩 검증 및 근거 링크 매트릭스 생성 CLI
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-01'
# ---
# [왜] 백엔드·정형 검증·k6 부하·프론트엔드·API 계약·인프라·보안·비용·카오스·SQL 관측·문서 정본 게이트가 저장소 곳곳에 흩어져 있어
#   특정 지표나 판정이 어떤 코드·워크플로·1차 표준 근거·봉인 산출물에서 도출되었는지 추적 누락이나 과대 분류가 생길 수 있으므로,
#   단일 정본 카탈로그와 100% 역방향 커버리지·워크플로 명령 바인딩 CI 게이트로 모든 피트니스 함수의 5중 근거 계보를 강제해야 한다.
# [동작] 입력: docs/specs/fitness-functions/catalog.json 및 실제 저장소의 검증 스크립트·Git 훅·ArchUnit·핵심 백엔드 회귀/검증 테스트·
#   TLA+(.tla/.cfg)·k6(.js)·Terraform·프론트엔드 게이트·GitHub Actions 워크플로(.yml/.yaml) ->
#   처리: 스키마·엄격 정수 줄 범위 실존·bool 줄번호 차단·1차 근거 비공백·자기참조 차단·홈 경로 비유출·제외 남용 차단·
#   PR 차단 워크플로의 pull_request 트리거·명령어 바인딩·오류 삼킴(|| true / continue-on-error) 금지 및 7대 코드베이스 영역 100% 역방향 커버리지 검증 ->
#   출력: --write 시 README.md 생성, --check [--strict] [--json] 시 누락·표류·줄 범위 이탈·바인딩 위반 1건 이상이면 종료 코드 1 반환.
# [확인] python3 scripts/sync_fitness_functions.py --check --strict --json, python3 -m unittest scripts/test_sync_fitness_functions.py -v, ruff check, source-header lint.
# [한계] 정적 줄 범위·워크플로 명령 바인딩·7대 영역 역방향 커버리지를 기계적으로 검증하며, 각 테스트 내부 단언의 의미적 적정성은 적대적 감사와 CI 실행 결과가 보완한다.

"""Single-source Architectural Fitness Functions catalog verifier and provenance hub generator."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any

CATALOG_RELATIVE_PATH = Path("docs/specs/fitness-functions/catalog.json")
HUB_OUTPUT_RELATIVE_PATH = Path("docs/specs/fitness-functions/README.md")

VALID_ENFORCEMENTS: frozenset[str] = frozenset(
    {
        "ci-pr-blocking",
        "ci-unit-tested-cli",
        "ci-scheduled",
        "ci-release-blocking",
        "local-hook-blocking",
        "manual-cli",
    }
)
VALID_EVIDENCE_KINDS: frozenset[str] = frozenset(
    {
        "raw-artifact",
        "facts-ledger",
        "report",
        "spec-ssot",
        "ci-gate-only",
    }
)
CORE_NON_EXCLUDABLE_WORKFLOWS: frozenset[str] = frozenset(
    {
        ".github/workflows/ci.yml",
        ".github/workflows/security.yml",
        ".github/workflows/cost.yml",
        ".github/workflows/codeql.yml",
    }
)
CORE_BACKEND_GATE_PATHS: tuple[str, ...] = (
    "backend/config/checkstyle/checkstyle.xml",
    "backend/settlebook-api/build.gradle.kts",
    "backend/settlebook-api/src/test/java/com/settlebook/api/SettlementIntegrityRegressionTest.java",
    "backend/settlebook-api/src/test/java/com/settlebook/api/P0AndP1HardeningIntegrationTest.java",
    "backend/settlebook-api/src/test/java/com/settlebook/api/ProductionResilienceIntegrationTest.java",
    "backend/settlebook-api/src/test/java/com/settlebook/api/SafeguardLiveVerificationIntegrationTest.java",
    "backend/settlebook-api/src/test/java/com/settlebook/api/experiment/infra/grpc/ExperimentGrpcIntegrationTest.java",
)
REQUIRED_TERRAFORM_GATE_PATHS: tuple[str, ...] = (
    "infra/terraform/checks.tf",
    "infra/terraform/.tflint.hcl",
    "infra/terraform/check_cost_guardrails.py",
)
REQUIRED_FRONTEND_CONFIG_GATES: tuple[str, ...] = (
    "frontend/eslint.config.mjs",
    "frontend/tsconfig.json",
    "frontend/vitest.config.mts",
    "frontend/src/test/contract.ts",
)
HOME_PATH_LEAK_RE = re.compile(r"/(?:Users|home)/[A-Za-z0-9][A-Za-z0-9._-]*")
FITNESS_ID_RE = re.compile(r"^FF-[A-Z]+-\d{2}$")
DIRECT_SCRIPT_INVOCATION_RE = re.compile(r"\b(?:scripts/[A-Za-z0-9_/-]+\.py|infra/terraform/check_cost_guardrails\.py)\b")
ERROR_SWALLOW_RE = re.compile(r"(?:\|\|\s*true\b|continue-on-error\s*:\s*true\b)", re.IGNORECASE)
PR_TRIGGER_RE = re.compile(r"^\s*pull_request(?:_target)?\s*:", re.MULTILINE)
TOOL_ANCHOR_TOKENS: tuple[str, ...] = (
    "gradlew",
    "checkstyle",
    "pitest",
    "jacoco",
    "archunit",
    "exportruntimelicenses",
    "vitest",
    "playwright",
    "eslint",
    "typecheck",
    "npm run build",
    "npm ci",
    "npm audit",
    "terraform",
    "tflint",
    "helm",
    "gitleaks",
    "actionlint",
    "trivy",
    "checkov",
    "infracost",
    "codeql",
    "sonar",
    "docsync",
    "source-header",
    "sql_migration_guard",
    "unittest",
    "z3",
    "tla2tools",
    "syft",
    "cosign",
    "slsa",
    "canary_rollout",
    "k6",
    "weekly-report",
    "weekly-ops-report",
    "weekly-copilot-review",
    "weekly-email-digest",
    "weekly-adversarial-llm-chaos",
    "drift-check",
    "synthetic-traffic",
)


@dataclass(frozen=True)
class FitnessAuditFinding:
    """Structured finding emitted when catalog provenance or reverse coverage fails."""

    code: str
    severity: str
    target: str
    message: str

    def to_dict(self) -> dict[str, str]:
        return {
            "code": self.code,
            "severity": self.severity,
            "target": self.target,
            "message": self.message,
        }


@dataclass(frozen=True)
class FitnessCodebaseInventory:
    """Live codebase assets that must achieve 100% reverse coverage in catalog.json."""

    guard_scripts: frozenset[str]
    workflows: frozenset[str]
    arch_and_verification_tests: frozenset[str]
    formal_specs: frozenset[str]
    k6_load_gates: frozenset[str]
    terraform_gates: frozenset[str]
    frontend_gates: frozenset[str]


def _is_strict_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _atomic_write_text(target_path: Path, content: str) -> None:
    target_path.parent.mkdir(parents=True, exist_ok=True)
    file_descriptor, temp_path = tempfile.mkstemp(prefix=f".{target_path.name}.", dir=str(target_path.parent))
    try:
        with os.fdopen(file_descriptor, "w", encoding="utf-8") as handle:
            handle.write(content)
        os.replace(temp_path, target_path)
    except Exception:
        if os.path.exists(temp_path):
            os.unlink(temp_path)
        raise


def _audit_gitignored_catalog_refs(
    repo_root: Path,
    fitness_items: Sequence[Any],
    findings: list[FitnessAuditFinding],
) -> None:
    """Reject catalog paths ignored by Git so local-only artifacts cannot break clean CI checkouts."""
    if not (repo_root / ".git").exists():
        return
    path_targets: dict[str, list[str]] = {}
    for item in fitness_items:
        if not isinstance(item, Mapping):
            continue
        fitness_id = str(item.get("id", "UNKNOWN"))
        for field_name in ("code_refs", "workflow_refs", "rationale_refs", "evidence_refs"):
            entries = item.get(field_name)
            if not isinstance(entries, list):
                continue
            for index, entry in enumerate(entries):
                if isinstance(entry, Mapping):
                    rel_path = str(entry.get("path", "")).strip()
                    if rel_path:
                        path_targets.setdefault(rel_path, []).append(f"{fitness_id}.{field_name}[{index}]")
    if not path_targets:
        return
    result = subprocess.run(
        ["git", "check-ignore", "--stdin"],
        cwd=str(repo_root),
        input="\n".join(sorted(path_targets)) + "\n",
        capture_output=True,
        text=True,
        check=False,
    )
    if result.returncode not in (0, 1):
        return
    for ignored_path in (line.strip() for line in result.stdout.splitlines() if line.strip()):
        for target in path_targets.get(ignored_path, ()):
            findings.append(
                FitnessAuditFinding(
                    code="GITIGNORED_REFERENCE",
                    severity="error",
                    target=target,
                    message=f"Catalog references a gitignored local-only path: '{ignored_path}'",
                )
            )


def _escape_markdown_cell(text: str) -> str:
    return text.replace("|", "\\|").replace("\n", " ").strip()


def _read_lines_cached(repo_root: Path, relative_path: str, cache: dict[str, list[str]]) -> list[str]:
    if relative_path not in cache:
        target_file = repo_root / relative_path
        cache[relative_path] = target_file.read_text(encoding="utf-8", errors="ignore").splitlines()
    return cache[relative_path]


def _resolve_repo_file(repo_root: Path, relative_path: str) -> Path | None:
    cleaned = relative_path.strip()
    if not cleaned or cleaned.startswith("/") or ".." in Path(cleaned).parts or cleaned.endswith(".bak"):
        return None
    resolved_root = repo_root.resolve()
    candidate = (resolved_root / cleaned).resolve()
    try:
        candidate.relative_to(resolved_root)
    except ValueError:
        return None
    return candidate if candidate.is_file() else None


def _workflow_has_pull_request_trigger(workflow_lines: Sequence[str]) -> bool:
    header_slice = "\n".join(workflow_lines[:60])
    return bool(PR_TRIGGER_RE.search(header_slice))


def _collect_active_pr_workflow_scripts(repo_root: Path, workflows: frozenset[str]) -> set[str]:
    active_scripts: set[str] = set()
    for wf_rel in workflows:
        wf_path = repo_root / wf_rel
        if not wf_path.is_file():
            continue
        wf_lines = wf_path.read_text(encoding="utf-8", errors="ignore").splitlines()
        if not _workflow_has_pull_request_trigger(wf_lines):
            continue
        text = "\n".join(wf_lines)
        for match in DIRECT_SCRIPT_INVOCATION_RE.finditer(text):
            active_scripts.add(match.group(0))
    return active_scripts


def collect_fitness_codebase_inventory(repo_root: Path) -> FitnessCodebaseInventory:
    """Discover all active verification scripts, hooks, workflows, ArchUnit/formal/k6/IaC/frontend gates."""
    scripts_dir = repo_root / "scripts"
    discovered_scripts: set[str] = set()
    if scripts_dir.is_dir():
        for script_file in sorted(scripts_dir.rglob("*.py")):
            if (
                script_file.is_file()
                and "__pycache__" not in script_file.parts
                and not script_file.name.startswith("test_")
                and script_file.name != "__init__.py"
            ):
                discovered_scripts.add(script_file.relative_to(repo_root).as_posix())
    for extra_script in ("infra/terraform/check_cost_guardrails.py", "references/sync_references.py"):
        if (repo_root / extra_script).is_file():
            discovered_scripts.add(extra_script)
    hooks_dir = repo_root / ".githooks"
    if hooks_dir.is_dir():
        for hook_file in sorted(hooks_dir.iterdir()):
            if hook_file.is_file() and not hook_file.name.endswith(".bak"):
                discovered_scripts.add(hook_file.relative_to(repo_root).as_posix())

    workflows_dir = repo_root / ".github" / "workflows"
    discovered_workflows: set[str] = set()
    if workflows_dir.is_dir():
        for pattern in ("*.yml", "*.yaml"):
            for workflow_file in sorted(workflows_dir.glob(pattern)):
                if workflow_file.is_file():
                    discovered_workflows.add(workflow_file.relative_to(repo_root).as_posix())

    discovered_java_gates: set[str] = set()
    backend_dir = repo_root / "backend"
    if backend_dir.is_dir():
        for arch_test in sorted(backend_dir.rglob("*Architecture*Test.java")):
            if arch_test.is_file():
                discovered_java_gates.add(arch_test.relative_to(repo_root).as_posix())
    verification_dir = (
        repo_root
        / "backend"
        / "settlebook-api"
        / "src"
        / "test"
        / "java"
        / "com"
        / "settlebook"
        / "api"
        / "verification"
    )
    if verification_dir.is_dir():
        for verification_test in sorted(verification_dir.glob("*Test.java")):
            if verification_test.is_file():
                discovered_java_gates.add(verification_test.relative_to(repo_root).as_posix())
    for core_backend_path in CORE_BACKEND_GATE_PATHS:
        if (repo_root / core_backend_path).is_file():
            discovered_java_gates.add(core_backend_path)

    tla_dir = repo_root / "formal" / "tla"
    discovered_formal: set[str] = set()
    if tla_dir.is_dir():
        for pattern in ("*.tla", "*.cfg"):
            for formal_file in sorted(tla_dir.glob(pattern)):
                if formal_file.is_file():
                    discovered_formal.add(formal_file.relative_to(repo_root).as_posix())

    k6_dir = repo_root / "loadtest" / "k6"
    discovered_k6: set[str] = set()
    if k6_dir.is_dir():
        for k6_file in sorted(k6_dir.glob("*.js")):
            if k6_file.is_file():
                discovered_k6.add(k6_file.relative_to(repo_root).as_posix())

    discovered_terraform: set[str] = set()
    for tf_path in REQUIRED_TERRAFORM_GATE_PATHS:
        if (repo_root / tf_path).is_file():
            discovered_terraform.add(tf_path)
    tf_tests_dir = repo_root / "infra" / "terraform" / "tests"
    if tf_tests_dir.is_dir():
        for tf_test in sorted(tf_tests_dir.glob("*.tftest.hcl")):
            if tf_test.is_file():
                discovered_terraform.add(tf_test.relative_to(repo_root).as_posix())

    discovered_frontend: set[str] = {
        gate_path for gate_path in REQUIRED_FRONTEND_CONFIG_GATES if (repo_root / gate_path).is_file()
    }
    fe_test_dir = repo_root / "frontend" / "src" / "test"
    if fe_test_dir.is_dir():
        for fe_test in sorted(fe_test_dir.glob("*.test.ts")):
            if fe_test.is_file():
                discovered_frontend.add(fe_test.relative_to(repo_root).as_posix())
    fe_e2e_dir = repo_root / "frontend" / "e2e"
    if fe_e2e_dir.is_dir():
        for fe_spec in sorted(fe_e2e_dir.glob("*.spec.ts")):
            if fe_spec.is_file():
                discovered_frontend.add(fe_spec.relative_to(repo_root).as_posix())

    return FitnessCodebaseInventory(
        guard_scripts=frozenset(discovered_scripts),
        workflows=frozenset(discovered_workflows),
        arch_and_verification_tests=frozenset(discovered_java_gates),
        formal_specs=frozenset(discovered_formal),
        k6_load_gates=frozenset(discovered_k6),
        terraform_gates=frozenset(discovered_terraform),
        frontend_gates=frozenset(discovered_frontend),
    )


def _scan_home_path_leaks(value: Any, field_path: str, findings: list[FitnessAuditFinding]) -> None:
    if isinstance(value, str):
        if HOME_PATH_LEAK_RE.search(value):
            findings.append(
                FitnessAuditFinding(
                    code="HOME_PATH_LEAK",
                    severity="error",
                    target=field_path,
                    message=f"Local user home path leaked in {field_path}",
                )
            )
    elif isinstance(value, list):
        for index, item in enumerate(value):
            _scan_home_path_leaks(item, f"{field_path}[{index}]", findings)
    elif isinstance(value, dict):
        for key, item in value.items():
            _scan_home_path_leaks(item, f"{field_path}.{key}", findings)


def _extract_expected_workflow_anchors(item: Mapping[str, Any]) -> set[str]:
    anchors: set[str] = set()
    verify_cmd = str(item.get("verify_command", "")).lower()
    for token in TOOL_ANCHOR_TOKENS:
        if token in verify_cmd:
            anchors.add(token)
    for code_ref in item.get("code_refs", []):
        if not isinstance(code_ref, Mapping):
            continue
        rel_path = str(code_ref.get("path", "")).strip()
        if not rel_path:
            continue
        base = Path(rel_path).name.lower()
        if base.endswith(".py"):
            anchors.add(base)
            if base == "live_pricing.py":
                anchors.update({"generate_ops_report.py", "test_live_pricing.py"})
        elif base.endswith((".java", ".sql")) or base == "build.gradle.kts":
            anchors.update({"gradlew", "check", "pitest", "checkstyle", "exportruntimelicenses", "sql_migration_guard"})
        elif base.endswith((".tla", ".cfg")):
            anchors.update({"verify_tla_protocol.py", "tla2tools"})
        elif base.endswith((".tf", ".hcl")):
            anchors.update({"terraform", "tflint", "trivy", "checkov", "infracost"})
        elif base.endswith((".ts", ".tsx", ".mjs", ".json")):
            anchors.update(
                {"vitest", "playwright", "eslint", "typecheck", "npm", "openapi", "build_site.py", "docsync"}
            )
    return anchors


def _audit_ranged_refs(
    repo_root: Path,
    fitness_id: str,
    field_name: str,
    entries: Any,
    *,
    required_prefix: str | None,
    file_lines_cache: dict[str, list[str]],
    findings: list[FitnessAuditFinding],
) -> tuple[set[str], list[tuple[str, int, int, list[str]]]]:
    referenced_paths: set[str] = set()
    valid_slices: list[tuple[str, int, int, list[str]]] = []
    if not isinstance(entries, list):
        findings.append(
            FitnessAuditFinding(
                code="INVALID_REF_LIST",
                severity="error",
                target=f"{fitness_id}.{field_name}",
                message=f"{field_name} must be a JSON array",
            )
        )
        return referenced_paths, valid_slices

    for index, ref_item in enumerate(entries):
        ref_target = f"{fitness_id}.{field_name}[{index}]"
        if not isinstance(ref_item, Mapping):
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_REF_ENTRY",
                    severity="error",
                    target=ref_target,
                    message="Reference entry must be a JSON object",
                )
            )
            continue
        rel_path = str(ref_item.get("path", "")).strip()
        note = str(ref_item.get("note", "")).strip()
        if not rel_path or not note:
            findings.append(
                FitnessAuditFinding(
                    code="MISSING_REF_FIELDS",
                    severity="error",
                    target=ref_target,
                    message="Reference entry requires non-empty path and note",
                )
            )
            continue
        if required_prefix and not rel_path.startswith(required_prefix):
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_REF_PREFIX",
                    severity="error",
                    target=ref_target,
                    message=f"Path '{rel_path}' must start with '{required_prefix}'",
                )
            )
            continue
        resolved_file = _resolve_repo_file(repo_root, rel_path)
        if resolved_file is None:
            findings.append(
                FitnessAuditFinding(
                    code="MISSING_REFERENCED_FILE",
                    severity="error",
                    target=ref_target,
                    message=f"Referenced file does not exist inside repo: '{rel_path}'",
                )
            )
            continue
        referenced_paths.add(rel_path)

        start_line = ref_item.get("start_line")
        end_line = ref_item.get("end_line")
        if not _is_strict_int(start_line) or not _is_strict_int(end_line):
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_LINE_RANGE_TYPE",
                    severity="error",
                    target=ref_target,
                    message=f"start_line and end_line must be strict integers (non-bool) for '{rel_path}'",
                )
            )
            continue
        lines = _read_lines_cached(repo_root, rel_path, file_lines_cache)
        total_lines = len(lines)
        if start_line < 1 or end_line < start_line or end_line > total_lines:
            findings.append(
                FitnessAuditFinding(
                    code="OUT_OF_BOUNDS_LINE_RANGE",
                    severity="error",
                    target=ref_target,
                    message=(
                        f"Line range L{start_line}-L{end_line} is out of bounds for '{rel_path}' "
                        f"(actual lines: {total_lines})"
                    ),
                )
            )
            continue
        valid_slices.append((rel_path, start_line, end_line, lines[start_line - 1 : end_line]))
    return referenced_paths, valid_slices


def _audit_workflow_semantic_binding(
    repo_root: Path,
    item: Mapping[str, Any],
    fitness_id: str,
    enforcement: str,
    valid_wf_slices: Sequence[tuple[str, int, int, list[str]]],
    file_lines_cache: dict[str, list[str]],
    findings: list[FitnessAuditFinding],
) -> None:
    if not valid_wf_slices:
        return

    if enforcement == "ci-pr-blocking":
        has_pr_trigger = any(
            _workflow_has_pull_request_trigger(_read_lines_cached(repo_root, wf_path, file_lines_cache))
            for wf_path, _, _, _ in valid_wf_slices
        )
        if not has_pr_trigger:
            findings.append(
                FitnessAuditFinding(
                    code="CI_PR_BLOCKING_NO_PR_TRIGGER",
                    severity="warning",
                    target=f"{fitness_id}.workflow_refs",
                    message=(
                        f"'{fitness_id}' is marked ci-pr-blocking but none of its workflow_refs declare on: pull_request"
                    ),
                )
            )

    expected_anchors = _extract_expected_workflow_anchors(item)
    combined_slice_text = "\n".join(line for _, _, _, snippet in valid_wf_slices for line in snippet).lower()
    if enforcement in {"ci-pr-blocking", "ci-release-blocking"}:
        for wf_path, start_line, end_line, snippet in valid_wf_slices:
            snippet_text = "\n".join(snippet)
            if ERROR_SWALLOW_RE.search(snippet_text):
                findings.append(
                    FitnessAuditFinding(
                        code="BLOCKING_WORKFLOW_SWALLOWS_FAILURE",
                        severity="warning",
                        target=f"{fitness_id}.workflow_refs({wf_path}#L{start_line}-L{end_line})",
                        message="Blocking workflow slice contains '|| true' or 'continue-on-error: true'",
                    )
                )

    if (
        expected_anchors
        and not any(anchor in combined_slice_text for anchor in expected_anchors)
        and not (enforcement == "ci-unit-tested-cli" and "unittest" in combined_slice_text)
    ):
        findings.append(
            FitnessAuditFinding(
                code="WORKFLOW_REF_UNBOUND_TO_GATE",
                severity="warning",
                target=f"{fitness_id}.workflow_refs",
                message=(
                    f"Cited workflow_refs lines do not reference any expected gate token from "
                    f"{sorted(expected_anchors)[:6]}"
                ),
            )
        )


def _audit_rationale_and_evidence_refs(
    repo_root: Path,
    fitness_id: str,
    rationale_refs: Any,
    evidence_refs: Any,
    findings: list[FitnessAuditFinding],
) -> None:
    if not isinstance(rationale_refs, list) or not rationale_refs:
        findings.append(
            FitnessAuditFinding(
                code="MISSING_RATIONALE_REFS",
                severity="error",
                target=f"{fitness_id}.rationale_refs",
                message="Every fitness function must cite at least one existing rationale/standard/ADR document",
            )
        )
    else:
        for index, rationale_item in enumerate(rationale_refs):
            target = f"{fitness_id}.rationale_refs[{index}]"
            if not isinstance(rationale_item, Mapping):
                findings.append(
                    FitnessAuditFinding(
                        code="INVALID_RATIONALE_ENTRY",
                        severity="error",
                        target=target,
                        message="rationale_refs entry must be a JSON object",
                    )
                )
                continue
            rel_path = str(rationale_item.get("path", "")).strip()
            reason = str(rationale_item.get("reason", "")).strip()
            if not rel_path or not reason:
                findings.append(
                    FitnessAuditFinding(
                        code="MISSING_RATIONALE_FIELDS",
                        severity="error",
                        target=target,
                        message="rationale_refs entry requires non-empty path and reason",
                    )
                )
                continue
            if _resolve_repo_file(repo_root, rel_path) is None:
                findings.append(
                    FitnessAuditFinding(
                        code="MISSING_RATIONALE_FILE",
                        severity="error",
                        target=target,
                        message=f"Rationale file does not exist: '{rel_path}'",
                    )
                )

    if not isinstance(evidence_refs, list) or not evidence_refs:
        findings.append(
            FitnessAuditFinding(
                code="MISSING_EVIDENCE_REFS",
                severity="error",
                target=f"{fitness_id}.evidence_refs",
                message="Every fitness function must cite at least one existing evidence or SSOT artifact",
            )
        )
    else:
        for index, evidence_item in enumerate(evidence_refs):
            target = f"{fitness_id}.evidence_refs[{index}]"
            if not isinstance(evidence_item, Mapping):
                findings.append(
                    FitnessAuditFinding(
                        code="INVALID_EVIDENCE_ENTRY",
                        severity="error",
                        target=target,
                        message="evidence_refs entry must be a JSON object",
                    )
                )
                continue
            rel_path = str(evidence_item.get("path", "")).strip()
            kind = str(evidence_item.get("kind", "")).strip()
            note = str(evidence_item.get("note", "")).strip()
            if not rel_path or kind not in VALID_EVIDENCE_KINDS or not note:
                findings.append(
                    FitnessAuditFinding(
                        code="INVALID_EVIDENCE_FIELDS",
                        severity="error",
                        target=target,
                        message=(
                            f"evidence_refs entry requires valid path, kind in {sorted(VALID_EVIDENCE_KINDS)}, and note"
                        ),
                    )
                )
                continue
            if rel_path == CATALOG_RELATIVE_PATH.as_posix():
                findings.append(
                    FitnessAuditFinding(
                        code="SELF_REFERENTIAL_EVIDENCE_REF",
                        severity="warning",
                        target=target,
                        message="Fitness function must not self-cite catalog.json as its own evidence_refs",
                    )
                )
                continue
            if _resolve_repo_file(repo_root, rel_path) is None:
                findings.append(
                    FitnessAuditFinding(
                        code="MISSING_EVIDENCE_FILE",
                        severity="error",
                        target=target,
                        message=f"Evidence file does not exist: '{rel_path}'",
                    )
                )


def _audit_exclusion_map(
    repo_root: Path,
    raw_exclusions: Any,
    *,
    field_name: str,
    covered_paths: set[str],
    live_paths: frozenset[str],
    forbidden_paths: set[str],
    findings: list[FitnessAuditFinding],
) -> set[str]:
    excluded_paths: set[str] = set()
    if raw_exclusions is None:
        return excluded_paths
    if not isinstance(raw_exclusions, list):
        findings.append(
            FitnessAuditFinding(
                code="INVALID_EXCLUSION_LIST",
                severity="error",
                target=field_name,
                message=f"{field_name} must be a list of {{path, reason}} objects",
            )
        )
        return excluded_paths

    for index, item in enumerate(raw_exclusions):
        target = f"{field_name}[{index}]"
        if not isinstance(item, Mapping):
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_EXCLUSION_ENTRY",
                    severity="error",
                    target=target,
                    message="Exclusion entry must be a JSON object",
                )
            )
            continue
        rel_path = str(item.get("path", "")).strip()
        reason = str(item.get("reason", "")).strip()
        if not rel_path or len(reason) < 10:
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_EXCLUSION_REASON",
                    severity="error",
                    target=target,
                    message="Exclusion entry requires path and reason (>= 10 chars)",
                )
            )
            continue
        if rel_path in excluded_paths:
            findings.append(
                FitnessAuditFinding(
                    code="DUPLICATE_EXCLUSION_PATH",
                    severity="error",
                    target=target,
                    message=f"Duplicate excluded path '{rel_path}'",
                )
            )
            continue
        if rel_path in forbidden_paths:
            findings.append(
                FitnessAuditFinding(
                    code="FORBIDDEN_EXCLUSION_ACTIVE_CI_GATE",
                    severity="error",
                    target=target,
                    message=f"Active PR CI gate or core workflow '{rel_path}' cannot be placed in exclusions",
                )
            )
            continue
        if _resolve_repo_file(repo_root, rel_path) is None or rel_path not in live_paths:
            findings.append(
                FitnessAuditFinding(
                    code="STALE_EXCLUSION_PATH",
                    severity="error",
                    target=target,
                    message=f"Excluded path '{rel_path}' no longer exists in live inventory",
                )
            )
            continue
        if rel_path in covered_paths:
            findings.append(
                FitnessAuditFinding(
                    code="EXCLUSION_OVERLAPS_COVERED",
                    severity="error",
                    target=target,
                    message=f"Excluded path '{rel_path}' is already registered in fitness_functions",
                )
            )
            continue
        excluded_paths.add(rel_path)
    return excluded_paths


def audit_fitness_catalog(
    catalog: Mapping[str, Any],
    inventory: FitnessCodebaseInventory,
    repo_root: Path,
) -> tuple[list[FitnessAuditFinding], dict[str, Any]]:
    """Audit catalog schema, line-range provenance, workflow binding, and 100% reverse coverage."""
    findings: list[FitnessAuditFinding] = []
    _scan_home_path_leaks(catalog, "catalog", findings)

    for required_key in ("schema_version", "updated_date", "title", "description", "categories", "fitness_functions"):
        if not catalog.get(required_key):
            findings.append(
                FitnessAuditFinding(
                    code="MISSING_TOP_LEVEL_KEY",
                    severity="error",
                    target=required_key,
                    message=f"Missing required top-level key '{required_key}'",
                )
            )

    category_ids: set[str] = set()
    for index, category in enumerate(catalog.get("categories", [])):
        if not isinstance(category, Mapping):
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_CATEGORY",
                    severity="error",
                    target=f"categories[{index}]",
                    message="Category entry must be a JSON object",
                )
            )
            continue
        category_id = str(category.get("id", "")).strip()
        if not category_id or not str(category.get("title", "")).strip() or not str(category.get("summary", "")).strip():
            findings.append(
                FitnessAuditFinding(
                    code="MISSING_CATEGORY_FIELDS",
                    severity="error",
                    target=f"categories[{index}]",
                    message="Category requires non-empty id, title, and summary",
                )
            )
            continue
        if category_id in category_ids:
            findings.append(
                FitnessAuditFinding(
                    code="DUPLICATE_CATEGORY_ID",
                    severity="error",
                    target=category_id,
                    message=f"Duplicate category id '{category_id}'",
                )
            )
        category_ids.add(category_id)

    file_lines_cache: dict[str, list[str]] = {}
    seen_ids: set[str] = set()
    covered_code_paths: set[str] = set()
    covered_workflow_paths: set[str] = set()
    enforcement_counts: dict[str, int] = {}
    category_counts: dict[str, int] = {}

    fitness_items = catalog.get("fitness_functions", [])
    if not isinstance(fitness_items, list) or not fitness_items:
        findings.append(
            FitnessAuditFinding(
                code="EMPTY_FITNESS_LIST",
                severity="error",
                target="fitness_functions",
                message="fitness_functions must be a non-empty JSON array",
            )
        )
        fitness_items = []

    for index, item in enumerate(fitness_items):
        if not isinstance(item, Mapping):
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_FITNESS_ENTRY",
                    severity="error",
                    target=f"fitness_functions[{index}]",
                    message="Fitness function entry must be a JSON object",
                )
            )
            continue

        fitness_id = str(item.get("id", "")).strip()
        if not FITNESS_ID_RE.match(fitness_id):
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_FITNESS_ID",
                    severity="error",
                    target=f"fitness_functions[{index}]",
                    message=f"Fitness function id '{fitness_id}' must match FF-<DOMAIN>-<NN>",
                )
            )
        if fitness_id in seen_ids:
            findings.append(
                FitnessAuditFinding(
                    code="DUPLICATE_FITNESS_ID",
                    severity="error",
                    target=fitness_id,
                    message=f"Duplicate fitness function id '{fitness_id}'",
                )
            )
        seen_ids.add(fitness_id)

        category_id = str(item.get("category", "")).strip()
        if category_id not in category_ids:
            findings.append(
                FitnessAuditFinding(
                    code="UNKNOWN_CATEGORY_REF",
                    severity="error",
                    target=fitness_id,
                    message=f"Unknown category '{category_id}'",
                )
            )
        else:
            category_counts[category_id] = category_counts.get(category_id, 0) + 1

        enforcement = str(item.get("enforcement", "")).strip()
        if enforcement not in VALID_ENFORCEMENTS:
            findings.append(
                FitnessAuditFinding(
                    code="INVALID_ENFORCEMENT",
                    severity="error",
                    target=fitness_id,
                    message=f"Invalid enforcement '{enforcement}'; expected one of {sorted(VALID_ENFORCEMENTS)}",
                )
            )
        else:
            enforcement_counts[enforcement] = enforcement_counts.get(enforcement, 0) + 1

        for required_text_key in ("name", "dimension", "threshold_or_invariant", "failure_behavior", "verify_command"):
            if not str(item.get(required_text_key, "")).strip():
                findings.append(
                    FitnessAuditFinding(
                        code="MISSING_FITNESS_FIELD",
                        severity="error",
                        target=f"{fitness_id}.{required_text_key}",
                        message=f"Missing required field '{required_text_key}'",
                    )
                )

        code_refs = item.get("code_refs")
        if not isinstance(code_refs, list) or not code_refs:
            findings.append(
                FitnessAuditFinding(
                    code="MISSING_CODE_REFS",
                    severity="error",
                    target=f"{fitness_id}.code_refs",
                    message="Every fitness function must include at least one code_refs entry",
                )
            )
        else:
            ref_paths, _ = _audit_ranged_refs(
                repo_root,
                fitness_id,
                "code_refs",
                code_refs,
                required_prefix=None,
                file_lines_cache=file_lines_cache,
                findings=findings,
            )
            covered_code_paths.update(ref_paths)

        workflow_refs = item.get("workflow_refs", [])
        if enforcement.startswith("ci-") and (not isinstance(workflow_refs, list) or not workflow_refs):
            findings.append(
                FitnessAuditFinding(
                    code="MISSING_WORKFLOW_REFS_FOR_CI_GATE",
                    severity="error",
                    target=f"{fitness_id}.workflow_refs",
                    message=f"CI-enforced fitness function ({enforcement}) must cite at least one workflow_refs entry",
                )
            )
        wf_paths, valid_wf_slices = _audit_ranged_refs(
            repo_root,
            fitness_id,
            "workflow_refs",
            workflow_refs,
            required_prefix=".github/workflows/",
            file_lines_cache=file_lines_cache,
            findings=findings,
        )
        covered_workflow_paths.update(wf_paths)
        _audit_workflow_semantic_binding(
            repo_root,
            item,
            fitness_id,
            enforcement,
            valid_wf_slices,
            file_lines_cache,
            findings,
        )

        _audit_rationale_and_evidence_refs(
            repo_root,
            fitness_id,
            item.get("rationale_refs"),
            item.get("evidence_refs"),
            findings,
        )

    active_pr_scripts = _collect_active_pr_workflow_scripts(repo_root, inventory.workflows)
    excluded_scripts = _audit_exclusion_map(
        repo_root,
        catalog.get("excluded_non_fitness_scripts", []),
        field_name="excluded_non_fitness_scripts",
        covered_paths=covered_code_paths,
        live_paths=inventory.guard_scripts,
        forbidden_paths=active_pr_scripts,
        findings=findings,
    )
    excluded_workflows = _audit_exclusion_map(
        repo_root,
        catalog.get("excluded_non_fitness_workflows", []),
        field_name="excluded_non_fitness_workflows",
        covered_paths=covered_workflow_paths,
        live_paths=inventory.workflows,
        forbidden_paths=set(CORE_NON_EXCLUDABLE_WORKFLOWS),
        findings=findings,
    )

    # 100% reverse coverage checks across all 7 codebase domains.
    for unmapped_script in sorted(inventory.guard_scripts - covered_code_paths - excluded_scripts):
        findings.append(
            FitnessAuditFinding(
                code="UNMAPPED_GUARD_SCRIPT",
                severity="error",
                target=unmapped_script,
                message=(
                    f"Executable script/hook '{unmapped_script}' is missing from fitness_functions[].code_refs "
                    "and excluded_non_fitness_scripts"
                ),
            )
        )
    for unmapped_workflow in sorted(inventory.workflows - covered_workflow_paths - excluded_workflows):
        findings.append(
            FitnessAuditFinding(
                code="UNMAPPED_WORKFLOW",
                severity="error",
                target=unmapped_workflow,
                message=(
                    f"Workflow '{unmapped_workflow}' is missing from fitness_functions[].workflow_refs "
                    "and excluded_non_fitness_workflows"
                ),
            )
        )
    for unmapped_java_gate in sorted(inventory.arch_and_verification_tests - covered_code_paths):
        findings.append(
            FitnessAuditFinding(
                code="UNMAPPED_ARCH_OR_VERIFICATION_TEST",
                severity="error",
                target=unmapped_java_gate,
                message=f"Backend quality/ArchUnit/verification gate '{unmapped_java_gate}' is not registered in catalog.json",
            )
        )
    for unmapped_formal_spec in sorted(inventory.formal_specs - covered_code_paths):
        findings.append(
            FitnessAuditFinding(
                code="UNMAPPED_FORMAL_SPEC",
                severity="error",
                target=unmapped_formal_spec,
                message=f"Formal TLA+ spec/cfg '{unmapped_formal_spec}' is not registered in catalog.json",
            )
        )
    for unmapped_k6_gate in sorted(inventory.k6_load_gates - covered_code_paths):
        findings.append(
            FitnessAuditFinding(
                code="UNMAPPED_K6_LOAD_GATE",
                severity="error",
                target=unmapped_k6_gate,
                message=f"k6 threshold/load gate '{unmapped_k6_gate}' is not registered in catalog.json",
            )
        )
    for unmapped_tf_gate in sorted(inventory.terraform_gates - covered_code_paths):
        findings.append(
            FitnessAuditFinding(
                code="UNMAPPED_TERRAFORM_GATE",
                severity="error",
                target=unmapped_tf_gate,
                message=f"Terraform validation/test gate '{unmapped_tf_gate}' is not registered in catalog.json",
            )
        )
    for unmapped_fe_gate in sorted(inventory.frontend_gates - covered_code_paths):
        findings.append(
            FitnessAuditFinding(
                code="UNMAPPED_FRONTEND_GATE",
                severity="error",
                target=unmapped_fe_gate,
                message=f"Frontend static/contract/E2E gate '{unmapped_fe_gate}' is not registered in catalog.json",
            )
        )

    _audit_gitignored_catalog_refs(repo_root, fitness_items, findings)

    summary = {
        "fitness_functions_total": len(fitness_items),
        "categories_total": len(category_ids),
        "enforcement_counts": dict(sorted(enforcement_counts.items())),
        "category_counts": dict(sorted(category_counts.items())),
        "reverse_coverage": {
            "guard_scripts_live": len(inventory.guard_scripts),
            "guard_scripts_covered": len(inventory.guard_scripts & covered_code_paths),
            "guard_scripts_excluded": len(excluded_scripts),
            "workflows_live": len(inventory.workflows),
            "workflows_covered": len(inventory.workflows & covered_workflow_paths),
            "workflows_excluded": len(excluded_workflows),
            "arch_and_verification_tests_live": len(inventory.arch_and_verification_tests),
            "arch_and_verification_tests_covered": len(inventory.arch_and_verification_tests & covered_code_paths),
            "formal_specs_live": len(inventory.formal_specs),
            "formal_specs_covered": len(inventory.formal_specs & covered_code_paths),
            "k6_load_gates_live": len(inventory.k6_load_gates),
            "k6_load_gates_covered": len(inventory.k6_load_gates & covered_code_paths),
            "terraform_gates_live": len(inventory.terraform_gates),
            "terraform_gates_covered": len(inventory.terraform_gates & covered_code_paths),
            "frontend_gates_live": len(inventory.frontend_gates),
            "frontend_gates_covered": len(inventory.frontend_gates & covered_code_paths),
        },
        "findings_count": len(findings),
        "error_count": sum(1 for item in findings if item.severity == "error"),
        "warning_count": sum(1 for item in findings if item.severity == "warning"),
    }
    return findings, summary


def _format_ranged_link(entry: Mapping[str, Any]) -> str:
    rel_path = str(entry["path"])
    start_line = int(entry["start_line"])
    end_line = int(entry["end_line"])
    basename = Path(rel_path).name
    line_label = f"L{start_line}" if start_line == end_line else f"L{start_line}-L{end_line}"
    return f"[`{basename}#{line_label}`](../../../{rel_path}#{line_label})"


def _format_doc_link(rel_path: str) -> str:
    basename = Path(rel_path).name
    return f"[`{basename}`](../../../{rel_path})"


def _coverage_row(label: str, live: int, covered: int, excluded: int = 0) -> str:
    unmapped = max(0, live - covered - excluded)
    return f"| {label} | `{live}` | `{covered}` | `{excluded}` | `{unmapped}` |"


def render_fitness_hub_markdown(
    catalog: Mapping[str, Any],
    summary: Mapping[str, Any],
) -> str:
    """Render deterministic Living Markdown provenance hub for docs/specs/fitness-functions/README.md."""
    updated_date = str(catalog.get("updated_date", "2027-01-01"))
    title = str(catalog.get("title", "Settlebook 아키텍처 피트니스 함수 단일 정본"))
    description = str(catalog.get("description", ""))
    safe_description = description.replace("'", "''")
    reverse_cov = summary["reverse_coverage"]
    enforcement_counts = summary["enforcement_counts"]
    catalog_canonical = json.dumps(catalog, ensure_ascii=False, sort_keys=True)
    catalog_sha256 = hashlib.sha256(catalog_canonical.encode("utf-8")).hexdigest()[:16]

    lines: list[str] = [
        "---",
        f"title: {title}",
        f"description: '{safe_description}'",
        "authors: [coralstay, ai-antigravity]",
        "license: Apache-2.0",
        "status: draft",
        "created_date: '2027-01-01'",
        f"updated_date: '{updated_date}'",
        "---",
        "",
        f"# {title} (`docs/specs/fitness-functions/`)",
        "",
        "<!-- [왜] 리포트와 게이트의 신뢰성을 확보하기 위해 저장소의 모든 아키텍처 피트니스 함수를 코드 줄 범위·워크플로·1차 표준/ADR 근거·봉인 산출물 5중 링크로 단일 정본화한다. -->",
        "<!-- [동작] docs/specs/fitness-functions/catalog.json에서 scripts/sync_fitness_functions.py가 7대 영역 100% 역방향 커버리지와 워크플로 명령 바인딩·줄 범위 실존을 검증한 뒤 본 마크다운 매트릭스를 결정론적으로 생성한다. -->",
        "<!-- [확인] python3 scripts/sync_fitness_functions.py --check --strict --json 및 .github/workflows/ci.yml의 infra-and-security 잡으로 매 PR마다 검증한다. -->",
        "<!-- [한계] 본 문서는 수동 편집 금지 자동 생성본이며, 개별 검증 임계치나 게이트 변경 시 catalog.json을 먼저 갱신하고 --write로 재생성해야 한다. -->",
        "",
        "> 상위 색인: [`docs/specs/README.md`](../README.md) · 기계 정본: [`catalog.json`](catalog.json) · 생성·검증기: [`scripts/sync_fitness_functions.py`](../../../scripts/sync_fitness_functions.py)",
        "",
        "## 1. 역방향 100% 커버리지 및 집행 계층 요약",
        "",
        f"- **등록된 아키텍처 피트니스 함수**: 총 **`{summary['fitness_functions_total']}종`** (`{summary['categories_total']}`개 영역, 카탈로그 SHA-256 앞 16자리 `{catalog_sha256}`)",
        (
            f"- **집행 계층 분포**: PR 병합 차단(`ci-pr-blocking`) `{enforcement_counts.get('ci-pr-blocking', 0)}`종 · "
            f"PR 단위 테스트 검증 CLI(`ci-unit-tested-cli`) `{enforcement_counts.get('ci-unit-tested-cli', 0)}`종 · "
            f"정기 감시(`ci-scheduled`) `{enforcement_counts.get('ci-scheduled', 0)}`종 · "
            f"릴리스 차단(`ci-release-blocking`) `{enforcement_counts.get('ci-release-blocking', 0)}`종 · "
            f"로컬 훅 차단(`local-hook-blocking`) `{enforcement_counts.get('local-hook-blocking', 0)}`종 · "
            f"수동/운영 CLI(`manual-cli`) `{enforcement_counts.get('manual-cli', 0)}`종"
        ),
        "",
        "| 역방향 감사 대상 영역 | 실저장소 전수 | 피트니스 함수 매핑 | 비피트니스 명시 제외 | 미매핑 누락 |",
        "| :--- | ---: | ---: | ---: | ---: |",
        _coverage_row(
            "실행 검증 스크립트 · Git 훅 (`scripts/**/*.py`, `.githooks/*`, 비용 가드, 레퍼런스 동기화)",
            int(reverse_cov["guard_scripts_live"]),
            int(reverse_cov["guard_scripts_covered"]),
            int(reverse_cov["guard_scripts_excluded"]),
        ),
        _coverage_row(
            "GitHub Actions 워크플로 (`.github/workflows/*.yml`, `*.yaml`)",
            int(reverse_cov["workflows_live"]),
            int(reverse_cov["workflows_covered"]),
            int(reverse_cov["workflows_excluded"]),
        ),
        _coverage_row(
            "백엔드 ArchUnit · Checkstyle · 빌드 · 핵심 회귀/검증 스위트",
            int(reverse_cov["arch_and_verification_tests_live"]),
            int(reverse_cov["arch_and_verification_tests_covered"]),
        ),
        _coverage_row(
            "정형 명세 (`formal/tla/*.tla`, `*.cfg`)",
            int(reverse_cov["formal_specs_live"]),
            int(reverse_cov["formal_specs_covered"]),
        ),
        _coverage_row(
            "k6 부하 · 무중단 임계치 게이트 (`loadtest/k6/*.js`)",
            int(reverse_cov["k6_load_gates_live"]),
            int(reverse_cov["k6_load_gates_covered"]),
        ),
        _coverage_row(
            "인프라 검증·모의 테스트 (`checks.tf`, `.tflint.hcl`, `*.tftest.hcl`, 비용 가드)",
            int(reverse_cov["terraform_gates_live"]),
            int(reverse_cov["terraform_gates_covered"]),
        ),
        _coverage_row(
            "프론트엔드 정적·계약·예산·E2E 게이트 (`eslint`, `tsconfig`, `vitest`, `src/test/*.test.ts`, `e2e/*.spec.ts`)",
            int(reverse_cov["frontend_gates_live"]),
            int(reverse_cov["frontend_gates_covered"]),
        ),
        "",
        "## 2. 영역별 전체 피트니스 함수 5중 근거 계보 매트릭스",
        "",
    ]

    categories: Sequence[Mapping[str, Any]] = catalog.get("categories", [])
    fitness_items: Sequence[Mapping[str, Any]] = catalog.get("fitness_functions", [])

    for cat_index, category in enumerate(categories, start=1):
        category_id = str(category["id"])
        category_items = [item for item in fitness_items if str(item.get("category")) == category_id]
        lines.extend(
            [
                f"### 2.{cat_index}. {category['title']} (`{len(category_items)}종`)",
                "",
                f"{category['summary']}",
                "",
                "| ID | 피트니스 함수 · 집행 | 검증 임계치 · 불변식 · 실패 동작 | 코드·테스트 근거 (줄 범위) | CI 워크플로 근거 | 산출 근거 (표준·ADR·명세) | 실측 증거 |",
                "| :--- | :--- | :--- | :--- | :--- | :--- | :--- |",
            ]
        )
        for item in category_items:
            code_links = "<br>".join(_format_ranged_link(ref) for ref in item.get("code_refs", []))
            wf_refs = item.get("workflow_refs", [])
            wf_links = "<br>".join(_format_ranged_link(ref) for ref in wf_refs) if wf_refs else "`로컬/수동 실행`"
            rationale_links = "<br>".join(
                _format_doc_link(str(ref["path"])) for ref in item.get("rationale_refs", [])
            )
            evidence_links = "<br>".join(
                f"{_format_doc_link(str(ref['path']))} (`{ref['kind']}`)" for ref in item.get("evidence_refs", [])
            )
            name_cell = f"**{_escape_markdown_cell(str(item['name']))}**<br>`{item['enforcement']}`"
            threshold_cell = (
                f"{_escape_markdown_cell(str(item['threshold_or_invariant']))}"
                f"<br>**실패 시**: {_escape_markdown_cell(str(item['failure_behavior']))}"
                f"<br>**검증**: `{_escape_markdown_cell(str(item['verify_command']))}`"
            )
            lines.append(
                f"| `{item['id']}` | {name_cell} | {threshold_cell} | {code_links} | "
                f"{wf_links} | {rationale_links} | {evidence_links} |"
            )
        lines.append("")

    excluded_scripts = catalog.get("excluded_non_fitness_scripts", [])
    excluded_workflows = catalog.get("excluded_non_fitness_workflows", [])
    lines.extend(
        [
            "## 3. 비피트니스 보조 스크립트 · 워크플로 명시적 제외 표 (역방향 커버리지 투명성)",
            "",
            "| 대상 경로 | 구분 | 제외 사유 |",
            "| :--- | :---: | :--- |",
        ]
    )
    for entry in excluded_scripts:
        lines.append(
            f"| {_format_doc_link(str(entry['path']))} | `helper-script` | {_escape_markdown_cell(str(entry['reason']))} |"
        )
    for entry in excluded_workflows:
        lines.append(
            f"| {_format_doc_link(str(entry['path']))} | `ops-workflow` | {_escape_markdown_cell(str(entry['reason']))} |"
        )
    lines.append("")
    return "\n".join(lines)


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Verify 100% reverse coverage and provenance links for Settlebook Architectural Fitness Functions."
    )
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parent.parent)
    parser.add_argument("--write", action="store_true", help="Regenerate docs/specs/fitness-functions/README.md")
    parser.add_argument("--check", action="store_true", help="Audit catalog and generated README.md 1:1 parity")
    parser.add_argument(
        "--strict",
        action="store_true",
        help="Fail closed on warnings (workflow trigger/command binding, failure swallowing, self-citation) as well as errors",
    )
    parser.add_argument("--json", action="store_true", help="Emit machine-readable JSON output")
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    if args.write and args.check:
        print("[FITNESS SSOT FAIL] --write and --check cannot be combined", file=sys.stderr)
        return 2

    repo_root = args.repo_root.resolve()
    catalog_path = repo_root / CATALOG_RELATIVE_PATH
    hub_path = repo_root / HUB_OUTPUT_RELATIVE_PATH

    if not catalog_path.is_file():
        print(f"[FITNESS SSOT FAIL] Missing catalog: {catalog_path}", file=sys.stderr)
        return 1

    catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
    inventory = collect_fitness_codebase_inventory(repo_root)
    findings, summary = audit_fitness_catalog(catalog, inventory, repo_root)
    rendered_hub = render_fitness_hub_markdown(catalog, summary)

    blocking_findings = [
        item for item in findings if item.severity == "error" or (args.strict and item.severity == "warning")
    ]

    if args.write:
        if blocking_findings:
            payload = {
                "verdict": "FAIL",
                "summary": summary,
                "findings": [item.to_dict() for item in findings],
            }
            if args.json:
                print(json.dumps(payload, ensure_ascii=False, indent=2))
            else:
                print(f"[FITNESS SSOT WRITE BLOCKED] blocking_findings={len(blocking_findings)}", file=sys.stderr)
                for item in blocking_findings[:30]:
                    print(f"  - [{item.severity}] {item.code} ({item.target}): {item.message}", file=sys.stderr)
            return 1
        _atomic_write_text(hub_path, rendered_hub)
    else:
        if not hub_path.is_file():
            findings.append(
                FitnessAuditFinding(
                    code="MISSING_GENERATED_HUB",
                    severity="error",
                    target=HUB_OUTPUT_RELATIVE_PATH.as_posix(),
                    message="Generated docs/specs/fitness-functions/README.md is missing (run --write)",
                )
            )
        else:
            existing_hub = hub_path.read_text(encoding="utf-8")
            if existing_hub != rendered_hub:
                findings.append(
                    FitnessAuditFinding(
                        code="STALE_GENERATED_HUB",
                        severity="error",
                        target=HUB_OUTPUT_RELATIVE_PATH.as_posix(),
                        message="docs/specs/fitness-functions/README.md drifted from catalog.json (run --write)",
                    )
                )

    blocking_findings = [
        item for item in findings if item.severity == "error" or (args.strict and item.severity == "warning")
    ]
    summary["findings_count"] = len(findings)
    summary["error_count"] = sum(1 for item in findings if item.severity == "error")
    summary["warning_count"] = sum(1 for item in findings if item.severity == "warning")
    verdict = "PASS" if not blocking_findings else "FAIL"
    if args.json:
        print(
            json.dumps(
                {
                    "verdict": verdict,
                    "strict": bool(args.strict),
                    "summary": summary,
                    "findings": [item.to_dict() for item in findings],
                },
                ensure_ascii=False,
                indent=2,
            )
        )
    else:
        print(
            f"[FITNESS SSOT {verdict}] total={summary['fitness_functions_total']} "
            f"categories={summary['categories_total']} errors={summary['error_count']} "
            f"warnings={summary['warning_count']}"
        )
        for item in findings[:30]:
            print(f"  - [{item.severity}] {item.code} ({item.target}): {item.message}", file=sys.stderr)
    return 0 if verdict == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
