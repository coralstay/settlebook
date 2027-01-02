#!/usr/bin/env python3
# ---
# title: scripts/infra/check_terraform_plan_safety
# description: 'Terraform 이전 Git 태그(infra-prod-*) 롤백 플랜 JSON의 파괴적 변경·보호 자원 교체·Cloud SQL 디스크 축소를 사전 차단하는 순수 코어 및 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-27'
# updated_date: '2027-01-02'
# ---
# [왜] Terraform 코드를 이전 Git 태그로 되돌려 적용할 때 Cloud SQL 인스턴스 교체·디스크 축소·VPC/IAM/시크릿 삭제 같은
#   비가역 파괴를 사전에 탐지·차단하고, 애플리케이션 태그(app-prod-*) 교차 오입력을 원천 봉쇄해야 한다.
# [동작] 입력: --validate-ref <ref> 또는 --plan-json <path|-> [--target-ref <ref>] [--allow-destructive] [--allow-protected-destructive] ->
#   처리: infra-prod-YYYYMMDD-N 또는 40자 커밋 해시 형식 검증, Terraform plan JSON의 resource_changes 분류(create/update/delete/replace),
#   보호 자원(Cloud SQL·VPC·WIF·Secret·Artifact Registry·Storage) 삭제/교체 및 Cloud SQL 디스크 축소 탐지 ->
#   출력: NO_CHANGES | SAFE_TO_APPLY | BLOCKED_DESTRUCTIVE | BLOCKED_PROTECTED_RESOURCE 판정 JSON, 마크다운 요약 및 종료 코드(0 안전, 1 차단).
# [확인] python3 -m unittest scripts/infra/test_terraform_tag_rollback.py -v, ruff check, source-header lint --strict .로 검증한다.
# [한계] Terraform show -json 출력에 포함된 계획 차분만 정적 판정하며, 클라우드 API 할당량·실시간 권한 오류는 실제 terraform plan/apply에서 확인한다.
"""Pure functional safety evaluator and CLI for Terraform Git-tag rollback plans."""

from __future__ import annotations

import argparse
import json
import re
import sys
from collections.abc import Mapping, Sequence
from pathlib import Path
from typing import Any

SCHEMA_VERSION = 1

INFRA_TAG_PATTERN = re.compile(r"^infra-prod-(20\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])-([1-9]\d*)$")
FULL_COMMIT_SHA_PATTERN = re.compile(r"^[0-9a-f]{40}$")

PROTECTED_RESOURCE_TYPES: frozenset[str] = frozenset({
    "google_sql_database_instance",
    "google_sql_database",
    "google_sql_user",
    "google_compute_network",
    "google_service_networking_connection",
    "google_secret_manager_secret",
    "google_iam_workload_identity_pool",
    "google_iam_workload_identity_pool_provider",
    "google_artifact_registry_repository",
    "google_storage_bucket",
})


def validate_infra_target_ref(raw_target_ref: str) -> str:
    """Validate that a rollback target reference is an infra-prod-* tag or a 40-char lowercase commit SHA."""
    normalized_ref = raw_target_ref.strip()
    if not normalized_ref:
        raise ValueError("target_ref must not be empty")
    if normalized_ref.startswith("-"):
        raise ValueError(f"target_ref must not start with '-': {raw_target_ref!r}")
    if normalized_ref.startswith("app-prod-"):
        raise ValueError(
            f"Application tag {normalized_ref!r} is rejected by Terraform infrastructure rollback; "
            "use rollout-control.yml (action=rollback) for Cloud Run application recovery"
        )
    if INFRA_TAG_PATTERN.match(normalized_ref) or FULL_COMMIT_SHA_PATTERN.match(normalized_ref):
        return normalized_ref
    raise ValueError(
        f"Invalid infrastructure target_ref {raw_target_ref!r}: expected 'infra-prod-YYYYMMDD-N' "
        "or a 40-character lowercase hexadecimal Git commit SHA"
    )


def classify_change_actions(actions: Sequence[str]) -> str:
    """Map Terraform resource_changes.change.actions into a single canonical change kind."""
    action_list = [str(action).strip().lower() for action in actions]
    if not action_list or action_list == ["no-op"] or action_list == ["read"]:
        return "no-op"
    if "delete" in action_list and "create" in action_list:
        return "replace"
    if action_list == ["delete"]:
        return "delete"
    if action_list == ["create"]:
        return "create"
    if action_list == ["update"]:
        return "update"
    return "other"


def _extract_cloudsql_disk_size_gb(state_object: Any) -> int | None:
    if not isinstance(state_object, Mapping):
        return None
    settings_list = state_object.get("settings")
    if not isinstance(settings_list, list) or not settings_list:
        return None
    primary_settings = settings_list[0]
    if not isinstance(primary_settings, Mapping):
        return None
    raw_disk_size = primary_settings.get("disk_size")
    if isinstance(raw_disk_size, (int, float)) and raw_disk_size > 0:
        return int(raw_disk_size)
    return None


def evaluate_terraform_plan_safety(
    plan_document: Mapping[str, Any],
    *,
    target_ref: str = "",
    allow_destructive: bool = False,
    allow_protected_destructive: bool = False,
) -> dict[str, Any]:
    """Evaluate Terraform plan JSON for destructive actions, protected-resource impact, and Cloud SQL disk shrink."""
    validated_ref = validate_infra_target_ref(target_ref) if target_ref else ""
    resource_changes = plan_document.get("resource_changes")
    if not isinstance(resource_changes, list):
        raise TypeError("Terraform plan JSON must contain a list field 'resource_changes'")

    created_addresses: list[str] = []
    updated_addresses: list[str] = []
    deleted_addresses: list[str] = []
    replaced_addresses: list[str] = []
    protected_hazards: list[dict[str, str]] = []
    disk_shrink_hazards: list[dict[str, Any]] = []
    change_records: list[dict[str, Any]] = []

    for resource_entry in resource_changes:
        if not isinstance(resource_entry, Mapping):
            continue
        address = str(resource_entry.get("address") or "")
        resource_type = str(resource_entry.get("type") or "")
        change_payload = resource_entry.get("change")
        if not isinstance(change_payload, Mapping):
            continue
        raw_actions = change_payload.get("actions")
        if not isinstance(raw_actions, list):
            continue
        change_kind = classify_change_actions(raw_actions)
        if change_kind == "no-op":
            continue

        is_protected_type = resource_type in PROTECTED_RESOURCE_TYPES
        change_records.append({
            "address": address,
            "type": resource_type,
            "kind": change_kind,
            "actions": [str(item) for item in raw_actions],
            "protected": is_protected_type,
        })

        if change_kind == "create":
            created_addresses.append(address)
        elif change_kind == "update":
            updated_addresses.append(address)
        elif change_kind == "delete":
            deleted_addresses.append(address)
        elif change_kind == "replace":
            replaced_addresses.append(address)

        if is_protected_type and change_kind in {"delete", "replace"}:
            protected_hazards.append({
                "address": address,
                "type": resource_type,
                "kind": change_kind,
                "reason": f"Protected stateful/control-plane resource would be {change_kind}d",
            })

        if resource_type == "google_sql_database_instance":
            before_disk_gb = _extract_cloudsql_disk_size_gb(change_payload.get("before"))
            after_disk_gb = _extract_cloudsql_disk_size_gb(change_payload.get("after"))
            if before_disk_gb is not None and after_disk_gb is not None and after_disk_gb < before_disk_gb:
                disk_shrink_hazards.append({
                    "address": address,
                    "before_disk_size_gb": before_disk_gb,
                    "after_disk_size_gb": after_disk_gb,
                    "remediation": (
                        f"Pass -var='db_disk_size_gb_override={before_disk_gb}' to prevent "
                        "Cloud SQL disk-shrink failure or downtime"
                    ),
                })

    blocking_reasons: list[str] = []
    if disk_shrink_hazards:
        for shrink_item in disk_shrink_hazards:
            blocking_reasons.append(
                f"Cloud SQL disk shrink detected on {shrink_item['address']}: "
                f"{shrink_item['before_disk_size_gb']}GB -> {shrink_item['after_disk_size_gb']}GB "
                f"({shrink_item['remediation']})"
            )

    if protected_hazards and not allow_protected_destructive:
        for hazard in protected_hazards:
            blocking_reasons.append(
                f"Protected resource {hazard['kind']} blocked: {hazard['address']} ({hazard['type']})"
            )

    non_protected_destructive = [
        record["address"]
        for record in change_records
        if record["kind"] in {"delete", "replace"} and not record["protected"]
    ]
    if non_protected_destructive and not allow_destructive:
        blocking_reasons.append(
            "Destructive Terraform changes require explicit --allow-destructive: "
            + ", ".join(non_protected_destructive)
        )

    has_any_changes = bool(change_records)
    if disk_shrink_hazards or (protected_hazards and not allow_protected_destructive):
        verdict = "BLOCKED_PROTECTED_RESOURCE"
        passed = False
    elif non_protected_destructive and not allow_destructive:
        verdict = "BLOCKED_DESTRUCTIVE"
        passed = False
    elif not has_any_changes:
        verdict = "NO_CHANGES"
        passed = True
    else:
        verdict = "SAFE_TO_APPLY"
        passed = True

    return {
        "schema_version": SCHEMA_VERSION,
        "tool": "settlebook-terraform-plan-safety",
        "target_ref": validated_ref,
        "verdict": verdict,
        "passed": passed,
        "allow_destructive": allow_destructive,
        "allow_protected_destructive": allow_protected_destructive,
        "counts": {
            "create": len(created_addresses),
            "update": len(updated_addresses),
            "delete": len(deleted_addresses),
            "replace": len(replaced_addresses),
            "protected_hazards": len(protected_hazards),
            "disk_shrink_hazards": len(disk_shrink_hazards),
        },
        "blocking_reasons": blocking_reasons,
        "protected_hazards": protected_hazards,
        "disk_shrink_hazards": disk_shrink_hazards,
        "changes": change_records,
    }


def render_plan_safety_markdown(report: Mapping[str, Any]) -> str:
    """Render a deterministic Markdown summary suitable for GitHub Step Summary and operator review."""
    counts = report.get("counts", {})
    target_ref = str(report.get("target_ref") or "(current working tree)")
    verdict = str(report.get("verdict") or "UNKNOWN")
    lines = [
        f"## Terraform Git 태그 롤백 플랜 안전성 판정 (`{target_ref}`)",
        "",
        f"- **최종 판정**: `{verdict}` (`passed={report.get('passed')}`)",
        (
            f"- **변경 요약**: create `{counts.get('create', 0)}`, "
            f"update `{counts.get('update', 0)}`, "
            f"delete `{counts.get('delete', 0)}`, "
            f"replace `{counts.get('replace', 0)}`, "
            f"protected_hazards `{counts.get('protected_hazards', 0)}`, "
            f"disk_shrink_hazards `{counts.get('disk_shrink_hazards', 0)}`"
        ),
    ]

    blocking_reasons = report.get("blocking_reasons") or []
    if blocking_reasons:
        lines.extend(["", "### 차단 사유"])
        for reason in blocking_reasons:
            lines.append(f"- {reason}")

    changes = report.get("changes") or []
    if changes:
        lines.extend([
            "",
            "| 리소스 주소 | 유형 | 동작 | 보호 자원 |",
            "| :--- | :--- | :---: | :---: |",
        ])
        for item in changes:
            protected_mark = "YES" if item.get("protected") else "no"
            lines.append(
                f"| `{item.get('address')}` | `{item.get('type')}` | `{item.get('kind')}` | `{protected_mark}` |"
            )

    if report.get("passed") and target_ref != "(current working tree)":
        extra_flag = " --allow-destructive" if report.get("allow_destructive") else ""
        lines.extend([
            "",
            "### 운영자 로컬 실행 명령 (GitHub Actions 자동 적용 금지 정책 준수)",
            "```bash",
            (
                f"python3 scripts/infra/terraform_tag_rollback.py apply "
                f"--ref {target_ref} --confirm-ref {target_ref}{extra_flag}"
            ),
            "```",
        ])

    lines.append("")
    return "\n".join(lines)


def _load_plan_json(plan_json_arg: str) -> dict[str, Any]:
    raw_text = sys.stdin.read() if plan_json_arg == "-" else Path(plan_json_arg).read_text(encoding="utf-8")
    parsed = json.loads(raw_text)
    if not isinstance(parsed, dict):
        raise TypeError("Terraform plan JSON root must be a JSON object")
    return parsed


def main(argv: Sequence[str] | None = None) -> int:
    """Validate an infrastructure rollback target ref or evaluate a Terraform JSON plan."""
    parser = argparse.ArgumentParser(
        description="Validate infra-prod-* rollback refs and block destructive Terraform rollback plans."
    )
    parser.add_argument(
        "--validate-ref",
        default="",
        help="Validate an infrastructure target ref (infra-prod-YYYYMMDD-N or 40-char SHA) and exit",
    )
    parser.add_argument(
        "--plan-json",
        default="",
        help="Path to 'terraform show -json <planfile>' output (or '-' for stdin)",
    )
    parser.add_argument(
        "--target-ref",
        default="",
        help="Optional infra-prod-* tag or 40-char commit SHA associated with this rollback plan",
    )
    parser.add_argument(
        "--allow-destructive",
        action="store_true",
        help="Allow deletion/replacement of non-protected resources (protected stateful resources stay blocked)",
    )
    parser.add_argument(
        "--allow-protected-destructive",
        action="store_true",
        help="Break-glass override allowing deletion/replacement of protected resources (never overrides disk shrink)",
    )
    parser.add_argument("--json", action="store_true", help="Emit canonical JSON report on stdout")
    parser.add_argument("--step-summary", default="", help="Optional path to append Markdown summary")
    parsed_args = parser.parse_args(argv)

    if parsed_args.validate_ref:
        try:
            validated = validate_infra_target_ref(parsed_args.validate_ref)
        except ValueError as validation_error:
            print(f"[TERRAFORM REF INVALID] {validation_error}", file=sys.stderr)
            return 1
        if parsed_args.json:
            print(json.dumps({"verdict": "PASS", "target_ref": validated}, ensure_ascii=False))
        else:
            print(validated)
        return 0

    if not parsed_args.plan_json:
        parser.error("Either --validate-ref or --plan-json is required")

    try:
        plan_document = _load_plan_json(parsed_args.plan_json)
        report = evaluate_terraform_plan_safety(
            plan_document,
            target_ref=parsed_args.target_ref,
            allow_destructive=parsed_args.allow_destructive,
            allow_protected_destructive=parsed_args.allow_protected_destructive,
        )
    except (OSError, TypeError, ValueError, json.JSONDecodeError) as load_error:
        print(f"[TERRAFORM PLAN SAFETY ERROR] {load_error}", file=sys.stderr)
        return 1

    markdown_summary = render_plan_safety_markdown(report)
    if parsed_args.step_summary:
        with Path(parsed_args.step_summary).open("a", encoding="utf-8") as summary_handle:
            summary_handle.write(markdown_summary)

    if parsed_args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(markdown_summary)

    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
