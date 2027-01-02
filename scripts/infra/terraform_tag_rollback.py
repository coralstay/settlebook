#!/usr/bin/env python3
# ---
# title: scripts/infra/terraform_tag_rollback
# description: 'Terraform 기준점 서명 Git 태그(infra-prod-YYYYMMDD-N) 생성 및 격리 git worktree 기반 이전 태그 롤백 플랜·적용 운영자 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-27'
# updated_date: '2027-01-02'
# ---
# [왜] GitHub Actions에는 최소 권한 원칙상 Terraform 쓰기(roles/editor·IAM) 권한을 부여하지 않으므로,
#   운영자가 정상 적용 시점마다 서명된 기준점 태그(infra-prod-*)를 남기고, 장애 시 현재 작업 트리를 오염시키지 않는
#   격리 git worktree에서 안전성 게이트를 통과한 플랜만 결정론적으로 적용·검증할 수 있는 전용 CLI가 필요하다.
# [동작] 입력: tag-baseline [--date YYYYMMDD] [--execute] | plan --ref <infra-prod-*> | apply --ref <infra-prod-*> --confirm-ref <infra-prod-*> ->
#   처리: ① tag-baseline: 깨끗한 main 작업 트리·PLAN_RC=0 검증 후 다음 순번 infra-prod-YYYYMMDD-N 서명 주석 태그 생성,
#   ② plan/apply: 임시 git worktree에 대상 태그 체크아웃 -> terraform init/plan/show -json -> check_terraform_plan_safety 게이트 통과 확인 ->
#   apply 시 동일 .tfplan 적용 및 사후 PLAN_RC=0 확인 후 finally 블록에서 임시 worktree 무조건 제거 ->
#   출력: 판정 JSON 및 실행 요약과 결정론적 종료 코드(0 성공, 1 차단/실패).
# [확인] python3 -m unittest scripts/infra/test_terraform_tag_rollback.py -v, ruff check, source-header lint --strict .로 검증한다.
# [한계] 실제 GCP apply와 사후 PLAN_RC=0 확인은 로컬 gcloud/ADC 운영자 인증 및 원격 GCS tfstate 접근 권한을 전제로 한다.
"""Operator CLI for signed infra-prod-* baseline tagging and isolated git-worktree Terraform rollbacks."""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import subprocess
import sys
import tempfile
from collections.abc import Callable, Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any

REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from check_terraform_plan_safety import (
    INFRA_TAG_PATTERN,
    evaluate_terraform_plan_safety,
    render_plan_safety_markdown,
    validate_infra_target_ref,
)

DEFAULT_PROJECT_ID = "settlebook-coralstay"
DEFAULT_REGION = "asia-northeast3"
DEFAULT_TFSTATE_PREFIX = "settlebook/prod"
DEFAULT_BILLING_ACCOUNT_ID = "011993-8376E4-60BCF2"
DEFAULT_BUDGET_CURRENCY = "KRW"
DEFAULT_MONTHLY_BUDGET_AMOUNT = "15000"


@dataclass(frozen=True)
class TerraformRuntimeVariables:
    """Explicit Terraform variable bundle aligned with .github/workflows/drift-check.yml defaults."""

    project_id: str = DEFAULT_PROJECT_ID
    region: str = DEFAULT_REGION
    tfstate_bucket: str = f"{DEFAULT_PROJECT_ID}-tfstate"
    tfstate_prefix: str = DEFAULT_TFSTATE_PREFIX
    deploy_mode: str = "serverless"
    capacity_tier: str = "tier0"
    db_tier: str = "db-f1-micro"
    enable_demo_profile: str = "true"
    enable_frontend_cdn: str = "false"
    frontend_cdn_host: str = ""
    restrict_internal_run_invoker: str = "false"
    enable_otlp_export: str = "false"
    otlp_endpoint_url: str = ""
    db_deletion_protection: str = "false"
    cloud_run_deletion_protection: str = "false"
    erp_base_url: str = ""
    billing_account_id: str = DEFAULT_BILLING_ACCOUNT_ID
    budget_currency: str = DEFAULT_BUDGET_CURRENCY
    monthly_budget_amount: str = DEFAULT_MONTHLY_BUDGET_AMOUNT
    alert_email: str = ""
    alert_webhook_url: str = ""
    db_disk_size_gb_override: str = ""
    valkey_shard_count_override: str = ""
    db_read_pool_node_count_override: str = ""


CommandRunner = Callable[[Sequence[str], Path], subprocess.CompletedProcess[str]]


def _default_command_runner(command: Sequence[str], working_directory: Path) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        list(command),
        cwd=str(working_directory),
        capture_output=True,
        text=True,
        check=False,
    )


def compute_next_infra_baseline_tag(existing_tags: Sequence[str], date_yyyymmdd: str) -> str:
    """Compute the next sequential infra-prod-YYYYMMDD-N tag for the requested UTC/KST date."""
    if not (len(date_yyyymmdd) == 8 and date_yyyymmdd.isdigit()):
        raise ValueError(f"date_yyyymmdd must be 8 digits (YYYYMMDD), got {date_yyyymmdd!r}")
    highest_sequence = 0
    for tag_name in existing_tags:
        matched = INFRA_TAG_PATTERN.match(tag_name.strip())
        if not matched:
            continue
        tag_date = f"{matched.group(1)}{matched.group(2)}{matched.group(3)}"
        if tag_date == date_yyyymmdd:
            highest_sequence = max(highest_sequence, int(matched.group(4)))
    candidate_tag = f"infra-prod-{date_yyyymmdd}-{highest_sequence + 1}"
    return validate_infra_target_ref(candidate_tag)


def build_terraform_var_arguments(runtime_vars: TerraformRuntimeVariables) -> list[str]:
    """Build deterministic -var=... CLI arguments matching drift-check.yml."""
    arguments = [
        f"-var=project_id={runtime_vars.project_id}",
        f"-var=region={runtime_vars.region}",
        f"-var=deploy_mode={runtime_vars.deploy_mode}",
        f"-var=capacity_tier={runtime_vars.capacity_tier}",
        f"-var=db_tier={runtime_vars.db_tier}",
        f"-var=enable_demo_profile={runtime_vars.enable_demo_profile}",
        f"-var=enable_frontend_cdn={runtime_vars.enable_frontend_cdn}",
        f"-var=frontend_cdn_host={runtime_vars.frontend_cdn_host}",
        f"-var=restrict_internal_run_invoker={runtime_vars.restrict_internal_run_invoker}",
        f"-var=enable_otlp_export={runtime_vars.enable_otlp_export}",
        f"-var=otlp_endpoint_url={runtime_vars.otlp_endpoint_url}",
        f"-var=db_deletion_protection={runtime_vars.db_deletion_protection}",
        f"-var=cloud_run_deletion_protection={runtime_vars.cloud_run_deletion_protection}",
        f"-var=erp_base_url={runtime_vars.erp_base_url}",
        f"-var=tfstate_bucket={runtime_vars.tfstate_bucket}",
        f"-var=billing_account_id={runtime_vars.billing_account_id}",
        f"-var=budget_currency={runtime_vars.budget_currency}",
        f"-var=monthly_budget_amount={runtime_vars.monthly_budget_amount}",
        f"-var=alert_email={runtime_vars.alert_email}",
        f"-var=alert_webhook_url={runtime_vars.alert_webhook_url}",
    ]
    if runtime_vars.db_disk_size_gb_override:
        arguments.append(f"-var=db_disk_size_gb_override={runtime_vars.db_disk_size_gb_override}")
    if runtime_vars.valkey_shard_count_override:
        arguments.append(f"-var=valkey_shard_count_override={runtime_vars.valkey_shard_count_override}")
    if runtime_vars.db_read_pool_node_count_override:
        arguments.append(f"-var=db_read_pool_node_count_override={runtime_vars.db_read_pool_node_count_override}")
    return arguments


def run_tag_baseline(
    repository_root: Path,
    *,
    runtime_vars: TerraformRuntimeVariables,
    date_yyyymmdd: str,
    explicit_tag: str = "",
    note: str = "",
    execute: bool = False,
    skip_live_plan_check: bool = False,
    runner: CommandRunner = _default_command_runner,
) -> dict[str, Any]:
    """Verify clean tree (and optionally PLAN_RC=0) and create a signed infra-prod-* baseline tag."""
    status_proc = runner(["git", "status", "--porcelain"], repository_root)
    if status_proc.returncode != 0:
        raise RuntimeError(f"git status failed: {status_proc.stderr.strip()}")
    if status_proc.stdout.strip():
        raise RuntimeError("Working tree is dirty; commit or stash changes before creating an infra baseline tag")

    head_proc = runner(["git", "rev-parse", "HEAD"], repository_root)
    if head_proc.returncode != 0:
        raise RuntimeError(f"git rev-parse HEAD failed: {head_proc.stderr.strip()}")
    head_commit_sha = head_proc.stdout.strip()

    tags_proc = runner(["git", "tag", "-l", "infra-prod-*"], repository_root)
    if tags_proc.returncode != 0:
        raise RuntimeError(f"git tag -l failed: {tags_proc.stderr.strip()}")
    existing_tags = [line.strip() for line in tags_proc.stdout.splitlines() if line.strip()]

    target_tag = (
        validate_infra_target_ref(explicit_tag)
        if explicit_tag
        else compute_next_infra_baseline_tag(existing_tags, date_yyyymmdd)
    )
    if target_tag in existing_tags:
        raise RuntimeError(f"Tag already exists: {target_tag}")

    live_plan_exit_code: int | None = None
    if not skip_live_plan_check:
        terraform_dir = repository_root / "infra" / "terraform"
        init_cmd = [
            "terraform",
            f"-chdir={terraform_dir}",
            "init",
            "-input=false",
            f"-backend-config=bucket={runtime_vars.tfstate_bucket}",
            f"-backend-config=prefix={runtime_vars.tfstate_prefix}",
        ]
        init_proc = runner(init_cmd, repository_root)
        if init_proc.returncode != 0:
            raise RuntimeError(f"terraform init failed: {init_proc.stderr.strip() or init_proc.stdout.strip()}")

        plan_cmd = [
            "terraform",
            f"-chdir={terraform_dir}",
            "plan",
            "-detailed-exitcode",
            "-lock=false",
            "-input=false",
            "-no-color",
            *build_terraform_var_arguments(runtime_vars),
        ]
        plan_proc = runner(plan_cmd, repository_root)
        live_plan_exit_code = plan_proc.returncode
        if plan_proc.returncode != 0:
            raise RuntimeError(
                f"Cannot create baseline tag when live Terraform drift exists (PLAN_RC={plan_proc.returncode})"
            )

    tag_message = note.strip() or (
        f"Verified Terraform prod baseline ({runtime_vars.project_id}, PLAN_RC=0, commit={head_commit_sha[:12]})"
    )
    tag_command = ["git", "tag", "-s", target_tag, "-m", tag_message, head_commit_sha]

    if execute:
        create_proc = runner(tag_command, repository_root)
        if create_proc.returncode != 0:
            raise RuntimeError(f"git tag -s failed: {create_proc.stderr.strip() or create_proc.stdout.strip()}")

    return {
        "mode": "tag-baseline",
        "executed": execute,
        "tag": target_tag,
        "commit_sha": head_commit_sha,
        "live_plan_exit_code": live_plan_exit_code,
        "tag_message": tag_message,
        "push_command": f"git push origin {target_tag}",
    }


def run_worktree_rollback(
    repository_root: Path,
    *,
    target_ref: str,
    runtime_vars: TerraformRuntimeVariables,
    apply_changes: bool = False,
    confirm_ref: str = "",
    allow_destructive: bool = False,
    allow_protected_destructive: bool = False,
    dry_run: bool = False,
    runner: CommandRunner = _default_command_runner,
) -> dict[str, Any]:
    """Plan or apply a prior infra-prod-* Terraform baseline inside an isolated temporary git worktree."""
    validated_ref = validate_infra_target_ref(target_ref)
    if apply_changes and confirm_ref.strip() != validated_ref:
        raise ValueError(
            f"apply mode requires --confirm-ref matching --ref exactly (expected {validated_ref!r}, got {confirm_ref!r})"
        )

    resolve_proc = runner(["git", "rev-parse", "--verify", f"{validated_ref}^{{commit}}"], repository_root)
    if resolve_proc.returncode != 0:
        raise RuntimeError(f"Unable to resolve Git ref {validated_ref!r}: {resolve_proc.stderr.strip()}")
    resolved_commit_sha = resolve_proc.stdout.strip()

    if dry_run:
        return {
            "mode": "apply" if apply_changes else "plan",
            "status": "DRY_RUN",
            "target_ref": validated_ref,
            "resolved_commit_sha": resolved_commit_sha,
            "allow_destructive": allow_destructive,
            "allow_protected_destructive": allow_protected_destructive,
            "planned_steps": [
                f"git worktree add --detach <temp_worktree> {resolved_commit_sha}",
                "terraform -chdir=<temp_worktree>/infra/terraform init -input=false -backend-config=...",
                "terraform plan -detailed-exitcode -out=<temp_plan>",
                "terraform show -json <temp_plan> -> check_terraform_plan_safety",
                *(
                    [
                        "terraform apply -input=false -no-color <temp_plan>",
                        "terraform plan -detailed-exitcode -lock=false (verify post-apply PLAN_RC=0)",
                    ]
                    if apply_changes
                    else []
                ),
                "finally: git worktree remove --force <temp_worktree>",
            ],
        }

    with tempfile.TemporaryDirectory(prefix="settlebook-tf-rollback-") as temporary_parent_dir:
        worktree_dir = Path(temporary_parent_dir) / "worktree"
        plan_file_path = Path(temporary_parent_dir) / "rollback.tfplan"
        add_proc = runner(["git", "worktree", "add", "--detach", str(worktree_dir), resolved_commit_sha], repository_root)
        if add_proc.returncode != 0:
            raise RuntimeError(f"git worktree add failed: {add_proc.stderr.strip()}")

        try:
            terraform_dir = worktree_dir / "infra" / "terraform"
            if not terraform_dir.is_dir():
                raise RuntimeError(f"Target ref {validated_ref} does not contain infra/terraform directory")

            init_proc = runner(
                [
                    "terraform",
                    f"-chdir={terraform_dir}",
                    "init",
                    "-input=false",
                    f"-backend-config=bucket={runtime_vars.tfstate_bucket}",
                    f"-backend-config=prefix={runtime_vars.tfstate_prefix}",
                ],
                repository_root,
            )
            if init_proc.returncode != 0:
                raise RuntimeError(f"terraform init failed: {init_proc.stderr.strip() or init_proc.stdout.strip()}")

            var_arguments = build_terraform_var_arguments(runtime_vars)
            plan_command = [
                "terraform",
                f"-chdir={terraform_dir}",
                "plan",
                "-detailed-exitcode",
                "-input=false",
                "-no-color",
                f"-out={plan_file_path}",
                *var_arguments,
            ]
            if not apply_changes:
                plan_command.insert(4, "-lock=false")
            plan_proc = runner(plan_command, repository_root)
            if plan_proc.returncode not in (0, 2):
                raise RuntimeError(
                    f"terraform plan failed (exit {plan_proc.returncode}): "
                    f"{plan_proc.stderr.strip() or plan_proc.stdout.strip()}"
                )

            show_proc = runner(
                ["terraform", f"-chdir={terraform_dir}", "show", "-json", str(plan_file_path)],
                repository_root,
            )
            if show_proc.returncode != 0:
                raise RuntimeError(f"terraform show -json failed: {show_proc.stderr.strip()}")
            plan_document = json.loads(show_proc.stdout)
            safety_report = evaluate_terraform_plan_safety(
                plan_document,
                target_ref=validated_ref,
                allow_destructive=allow_destructive,
                allow_protected_destructive=allow_protected_destructive,
            )

            applied = False
            post_apply_plan_exit_code: int | None = None
            if apply_changes:
                if not safety_report["passed"]:
                    return {
                        "mode": "apply",
                        "status": "BLOCKED",
                        "target_ref": validated_ref,
                        "resolved_commit_sha": resolved_commit_sha,
                        "plan_exit_code": plan_proc.returncode,
                        "applied": False,
                        "post_apply_plan_exit_code": None,
                        "safety_report": safety_report,
                    }
                if plan_proc.returncode == 2:
                    apply_proc = runner(
                        [
                            "terraform",
                            f"-chdir={terraform_dir}",
                            "apply",
                            "-input=false",
                            "-no-color",
                            str(plan_file_path),
                        ],
                        repository_root,
                    )
                    if apply_proc.returncode != 0:
                        raise RuntimeError(
                            f"terraform apply failed: {apply_proc.stderr.strip() or apply_proc.stdout.strip()}"
                        )
                    applied = True

                verify_proc = runner(
                    [
                        "terraform",
                        f"-chdir={terraform_dir}",
                        "plan",
                        "-detailed-exitcode",
                        "-lock=false",
                        "-input=false",
                        "-no-color",
                        *var_arguments,
                    ],
                    repository_root,
                )
                post_apply_plan_exit_code = verify_proc.returncode
                if verify_proc.returncode != 0:
                    raise RuntimeError(
                        f"Post-apply verification drift remains (PLAN_RC={verify_proc.returncode})"
                    )

            return {
                "mode": "apply" if apply_changes else "plan",
                "status": "PASS" if safety_report["passed"] else "BLOCKED",
                "target_ref": validated_ref,
                "resolved_commit_sha": resolved_commit_sha,
                "plan_exit_code": plan_proc.returncode,
                "applied": applied,
                "post_apply_plan_exit_code": post_apply_plan_exit_code,
                "safety_report": safety_report,
            }
        finally:
            runner(["git", "worktree", "remove", "--force", str(worktree_dir)], repository_root)


def _add_runtime_var_args(subparser: argparse.ArgumentParser) -> None:
    subparser.add_argument("--project-id", default=os.environ.get("GCP_PROJECT_ID", DEFAULT_PROJECT_ID))
    subparser.add_argument("--region", default=os.environ.get("GCP_REGION", DEFAULT_REGION))
    subparser.add_argument("--tfstate-bucket", default="")
    subparser.add_argument("--tfstate-prefix", default=DEFAULT_TFSTATE_PREFIX)
    subparser.add_argument("--capacity-tier", default=os.environ.get("CAPACITY_TIER", "tier0"))
    subparser.add_argument("--db-tier", default=os.environ.get("DB_TIER", "db-f1-micro"))
    subparser.add_argument("--billing-account-id", default=os.environ.get("GCP_BILLING_ACCOUNT_ID", DEFAULT_BILLING_ACCOUNT_ID))
    subparser.add_argument("--budget-currency", default=os.environ.get("BUDGET_CURRENCY", DEFAULT_BUDGET_CURRENCY))
    subparser.add_argument("--monthly-budget-amount", default=os.environ.get("MONTHLY_BUDGET_AMOUNT", DEFAULT_MONTHLY_BUDGET_AMOUNT))
    subparser.add_argument("--db-disk-size-gb-override", default=os.environ.get("DB_DISK_SIZE_GB_OVERRIDE", ""))
    subparser.add_argument("--valkey-shard-count-override", default=os.environ.get("VALKEY_SHARD_COUNT_OVERRIDE", ""))
    subparser.add_argument("--db-read-pool-node-count-override", default=os.environ.get("DB_READ_POOL_NODE_COUNT_OVERRIDE", ""))
    subparser.add_argument("--json", action="store_true", help="Emit JSON output")


def _extract_runtime_vars(parsed_args: argparse.Namespace) -> TerraformRuntimeVariables:
    tfstate_bucket = parsed_args.tfstate_bucket or f"{parsed_args.project_id}-tfstate"
    return TerraformRuntimeVariables(
        project_id=parsed_args.project_id,
        region=parsed_args.region,
        tfstate_bucket=tfstate_bucket,
        tfstate_prefix=parsed_args.tfstate_prefix,
        capacity_tier=parsed_args.capacity_tier,
        db_tier=parsed_args.db_tier,
        billing_account_id=parsed_args.billing_account_id,
        budget_currency=parsed_args.budget_currency,
        monthly_budget_amount=parsed_args.monthly_budget_amount,
        alert_email=os.environ.get("GCP_ALERT_EMAIL", ""),
        alert_webhook_url=os.environ.get("GCP_ALERT_WEBHOOK_URL", ""),
        db_disk_size_gb_override=parsed_args.db_disk_size_gb_override,
        valkey_shard_count_override=parsed_args.valkey_shard_count_override,
        db_read_pool_node_count_override=parsed_args.db_read_pool_node_count_override,
    )


def main(argv: Sequence[str] | None = None) -> int:
    """CLI entry point for Terraform Git-tag baseline creation and isolated rollback plan/apply."""
    parser = argparse.ArgumentParser(description="Settlebook Terraform Git-tag baseline and rollback CLI.")
    subparsers = parser.add_subparsers(dest="subcommand", required=True)

    tag_parser = subparsers.add_parser("tag-baseline", help="Create a signed infra-prod-YYYYMMDD-N baseline tag")
    _add_runtime_var_args(tag_parser)
    tag_parser.add_argument("--date", default=dt.datetime.now(dt.timezone.utc).strftime("%Y%m%d"))
    tag_parser.add_argument("--tag", default="", help="Optional explicit infra-prod-YYYYMMDD-N tag name")
    tag_parser.add_argument("--note", default="", help="Optional signed tag annotation message")
    tag_parser.add_argument("--execute", action="store_true", help="Actually create the signed Git tag (default dry-run)")
    tag_parser.add_argument("--skip-live-plan-check", action="store_true", help="Skip live terraform plan verification")

    for mode_name in ("plan", "apply"):
        rollback_parser = subparsers.add_parser(mode_name, help=f"Run isolated worktree Terraform rollback {mode_name}")
        _add_runtime_var_args(rollback_parser)
        rollback_parser.add_argument("--ref", required=True, help="Target infra-prod-YYYYMMDD-N tag or 40-char commit SHA")
        rollback_parser.add_argument("--confirm-ref", default="", help="Must match --ref exactly when subcommand is apply")
        rollback_parser.add_argument("--allow-destructive", action="store_true", help="Allow non-protected delete/replace")
        rollback_parser.add_argument(
            "--allow-protected-destructive",
            action="store_true",
            help="Break-glass override for protected resource delete/replace",
        )
        rollback_parser.add_argument("--dry-run", action="store_true", help="Print planned worktree steps without running Terraform")

    parsed_args = parser.parse_args(argv)
    runtime_vars = _extract_runtime_vars(parsed_args)

    try:
        if parsed_args.subcommand == "tag-baseline":
            result = run_tag_baseline(
                REPOSITORY_ROOT,
                runtime_vars=runtime_vars,
                date_yyyymmdd=parsed_args.date,
                explicit_tag=parsed_args.tag,
                note=parsed_args.note,
                execute=parsed_args.execute,
                skip_live_plan_check=parsed_args.skip_live_plan_check,
            )
            print(json.dumps(result, ensure_ascii=False, indent=2))
            return 0

        result = run_worktree_rollback(
            REPOSITORY_ROOT,
            target_ref=parsed_args.ref,
            runtime_vars=runtime_vars,
            apply_changes=(parsed_args.subcommand == "apply"),
            confirm_ref=parsed_args.confirm_ref,
            allow_destructive=parsed_args.allow_destructive,
            allow_protected_destructive=parsed_args.allow_protected_destructive,
            dry_run=parsed_args.dry_run,
        )
    except (RuntimeError, ValueError, OSError, json.JSONDecodeError) as execution_error:
        print(f"[TERRAFORM TAG ROLLBACK ERROR] {execution_error}", file=sys.stderr)
        return 1

    if parsed_args.json or result.get("status") == "DRY_RUN":
        print(json.dumps(result, ensure_ascii=False, indent=2))
    else:
        safety_report = result.get("safety_report")
        if isinstance(safety_report, dict):
            print(render_plan_safety_markdown(safety_report))
        else:
            print(json.dumps(result, ensure_ascii=False, indent=2))

    return 0 if result.get("status") in {"PASS", "DRY_RUN"} else 1


if __name__ == "__main__":
    raise SystemExit(main())
