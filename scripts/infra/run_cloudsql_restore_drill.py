#!/usr/bin/env python3
# ---
# title: scripts/infra/run_cloudsql_restore_drill
# description: 'Cloud SQL PostgreSQL 18 자동 백업·시점 복구(PITR) 설정 점검 및 임시 복제·정합 검증·강제 삭제(고아 자원 $0) 재해 복구 훈련 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-20'
# updated_date: '2027-01-02'
# ---
# [왜] Google SRE DiRT(Disaster Recovery Testing) 원칙에 따라 "복원해 보지 않은 백업은 백업이 아니다."
#   Cloud SQL PostgreSQL 18의 자동 백업·7일 시점 복구(PITR) 활성화 상태만 점검하거나, 실제 임시 복제본을 생성·검증한 뒤
#   finally 블록에서 즉시 삭제해 고아 과금 자원 $0.00을 보장하면서 복구 목표 시간(RTO)을 실측해야 한다.
# [동작] 입력: --project, --instance, --execute-clone(임시 PITR 복제·검증·강제 삭제 실행), --dry-run →
#   처리: ① gcloud sql instances describe · backups list로 PITR·TLS 전용·비공개 IP·최근 48시간 성공 백업 확인,
#   ② --execute-clone 지정 시 gcloud sql instances clone으로 임시 복제본 생성 후 RUNNABLE·POSTGRES_18·비공개 IP·ENCRYPTED_ONLY를
#   확인하고 finally 블록에서 무조건 gcloud sql instances delete --quiet으로 삭제·소멸 확인 →
#   출력: 실측 소요 시간(RTO)·검증 판정 JSON 및 마크다운 요약과 종료 코드(0=PASS, 1=FAIL).
# [확인] python3 -m unittest scripts/infra/test_run_cloudsql_restore_drill.py -v 및 settlebook-coralstay 라이브 --execute-clone 실행으로 검증한다.
# [한계] 임시 복제 인스턴스 내부 SQL 쿼리 직접 실행은 비공개 VPC(PRIVATE_ONLY) 격리 때문에 배스천·Cloud Run Job이 필요하며,
#   본 도구는 제어면 복원 성공·엔진 버전·네트워크 격리·SSL 강제·실측 복구 시간 및 즉시 정리까지 검증한다.
"""Settlebook Cloud SQL PostgreSQL 18 백업·시점 복구(PITR) 재해 복구 훈련 CLI (표준 라이브러리 전용)."""
from __future__ import annotations

import argparse
import datetime as dt
import json
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Sequence, Tuple

DEFAULT_PROJECT_ID = "settlebook-coralstay"
DEFAULT_INSTANCE_NAME = "settlebook-pg-9623ed"
MIN_PITR_RETENTION_DAYS = 7
MAX_BACKUP_AGE_HOURS = 48.0
DEFAULT_CLONE_WAIT_TIMEOUT_SECONDS = 1800
DRILL_CLONE_PREFIX = "settlebook-pitr-drill-"
SAFE_INSTANCE_RE = re.compile(r"^[a-z][a-z0-9-]{2,60}$")


def validate_instance_name(name: str) -> str:
    cleaned = name.strip()
    if not SAFE_INSTANCE_RE.match(cleaned):
        raise ValueError(f"Invalid Cloud SQL instance name: {name!r}")
    return cleaned


def evaluate_source_readiness(
    instance_doc: Dict[str, Any],
    backups: Sequence[Dict[str, Any]],
    *,
    now_utc: dt.datetime,
) -> Dict[str, Any]:
    """원본 Cloud SQL 인스턴스의 PITR·비공개 네트워크·TLS 전용·최신 성공 백업 준비 상태를 순수 판정한다."""
    failures: List[str] = []
    settings = instance_doc.get("settings") or {}
    ip_cfg = settings.get("ipConfiguration") or {}
    backup_cfg = settings.get("backupConfiguration") or {}

    state = str(instance_doc.get("state") or "UNKNOWN")
    version = str(instance_doc.get("databaseVersion") or "")
    tier = str(settings.get("tier") or "")
    ipv4_enabled = bool(ip_cfg.get("ipv4Enabled", True))
    ssl_mode = str(ip_cfg.get("sslMode") or "")
    backup_enabled = bool(backup_cfg.get("enabled", False))
    pitr_enabled = bool(backup_cfg.get("pointInTimeRecoveryEnabled", False))
    retention_days = int(backup_cfg.get("transactionLogRetentionDays") or 0)
    deletion_protection = bool(settings.get("deletionProtectionEnabled", False))

    if state != "RUNNABLE":
        failures.append(f"source instance state={state} (expected RUNNABLE)")
    if version != "POSTGRES_18":
        failures.append(f"databaseVersion={version} (expected POSTGRES_18)")
    if ipv4_enabled:
        failures.append("source instance has public IPv4 enabled (must stay PRIVATE_ONLY)")
    if ssl_mode != "ENCRYPTED_ONLY":
        failures.append(f"sslMode={ssl_mode} (expected ENCRYPTED_ONLY)")
    if not backup_enabled:
        failures.append("automated backups are disabled")
    if not pitr_enabled:
        failures.append("pointInTimeRecoveryEnabled is false")
    if retention_days < MIN_PITR_RETENTION_DAYS:
        failures.append(f"transactionLogRetentionDays={retention_days} < {MIN_PITR_RETENTION_DAYS}")

    successful_backups = [b for b in backups if str(b.get("status") or "").upper() == "SUCCESSFUL"]
    latest_backup_utc = ""
    latest_backup_age_hours: Optional[float] = None
    if not successful_backups:
        failures.append("no SUCCESSFUL Cloud SQL backup found")
    else:
        parsed_times: List[Tuple[dt.datetime, str]] = []
        for item in successful_backups:
            raw_ts = str(item.get("endTime") or item.get("startTime") or "")
            if not raw_ts:
                continue
            try:
                ts = dt.datetime.fromisoformat(raw_ts.replace("Z", "+00:00")).astimezone(dt.timezone.utc)
                parsed_times.append((ts, raw_ts))
            except ValueError:
                continue
        if not parsed_times:
            failures.append("unable to parse timestamp on SUCCESSFUL backups")
        else:
            parsed_times.sort(key=lambda pair: pair[0], reverse=True)
            newest_dt, newest_raw = parsed_times[0]
            latest_backup_utc = newest_raw
            latest_backup_age_hours = round((now_utc - newest_dt).total_seconds() / 3600.0, 2)
            if latest_backup_age_hours > MAX_BACKUP_AGE_HOURS:
                failures.append(
                    f"latest backup is {latest_backup_age_hours}h old (> {MAX_BACKUP_AGE_HOURS}h threshold)"
                )

    return {
        "passed": len(failures) == 0,
        "instance_name": str(instance_doc.get("name") or ""),
        "state": state,
        "database_version": version,
        "tier": tier,
        "ipv4_enabled": ipv4_enabled,
        "ssl_mode": ssl_mode,
        "backup_enabled": backup_enabled,
        "pitr_enabled": pitr_enabled,
        "transaction_log_retention_days": retention_days,
        "deletion_protection_enabled": deletion_protection,
        "successful_backups_count": len(successful_backups),
        "latest_backup_utc": latest_backup_utc,
        "latest_backup_age_hours": latest_backup_age_hours,
        "failures": failures,
    }


def evaluate_clone_verification(clone_doc: Dict[str, Any]) -> Dict[str, Any]:
    """복원된 임시 Cloud SQL 복제 인스턴스의 상태·버전·비공개 격리·TLS 강제를 판정한다."""
    failures: List[str] = []
    settings = clone_doc.get("settings") or {}
    ip_cfg = settings.get("ipConfiguration") or {}
    state = str(clone_doc.get("state") or "UNKNOWN")
    version = str(clone_doc.get("databaseVersion") or "")
    ipv4_enabled = bool(ip_cfg.get("ipv4Enabled", True))
    ssl_mode = str(ip_cfg.get("sslMode") or "")
    private_ip = ""
    for addr in clone_doc.get("ipAddresses") or []:
        if str(addr.get("type") or "").upper() == "PRIVATE":
            private_ip = str(addr.get("ipAddress") or "")
            break

    if state != "RUNNABLE":
        failures.append(f"clone state={state} (expected RUNNABLE)")
    if version != "POSTGRES_18":
        failures.append(f"clone databaseVersion={version} (expected POSTGRES_18)")
    if ipv4_enabled:
        failures.append("clone unexpectedly exposed public IPv4")
    if ssl_mode != "ENCRYPTED_ONLY":
        failures.append(f"clone sslMode={ssl_mode} (expected ENCRYPTED_ONLY)")
    if not private_ip:
        failures.append("clone missing private VPC IP address")

    return {
        "passed": len(failures) == 0,
        "clone_name": str(clone_doc.get("name") or ""),
        "state": state,
        "database_version": version,
        "ipv4_enabled": ipv4_enabled,
        "ssl_mode": ssl_mode,
        "private_ip": private_ip,
        "failures": failures,
    }


def _default_gcloud_runner(args: Sequence[str]) -> Tuple[int, str, str]:
    gcloud_bin = shutil.which("gcloud")
    if not gcloud_bin:
        raise RuntimeError("gcloud CLI not found in PATH")
    proc = subprocess.run(
        [gcloud_bin, *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    return proc.returncode, proc.stdout, proc.stderr


def run_restore_drill(
    *,
    project_id: str,
    source_instance: str,
    execute_clone: bool = False,
    wait_timeout_seconds: int = DEFAULT_CLONE_WAIT_TIMEOUT_SECONDS,
    runner: Callable[[Sequence[str]], Tuple[int, str, str]] = _default_gcloud_runner,
    now_fn: Callable[[], dt.datetime] = lambda: dt.datetime.now(dt.timezone.utc),
    monotonic_fn: Callable[[], float] = time.perf_counter,
) -> Dict[str, Any]:
    validated_source = validate_instance_name(source_instance)
    now_utc = now_fn().astimezone(dt.timezone.utc)
    failures: List[str] = []

    rc_desc, out_desc, err_desc = runner(
        ["sql", "instances", "describe", validated_source, f"--project={project_id}", "--format=json", "--quiet"]
    )
    if rc_desc != 0:
        raise RuntimeError(f"Failed to describe Cloud SQL instance {validated_source}: {err_desc.strip()}")
    source_doc = json.loads(out_desc)

    rc_bak, out_bak, err_bak = runner(
        ["sql", "backups", "list", f"--instance={validated_source}", f"--project={project_id}", "--format=json", "--quiet"]
    )
    if rc_bak != 0:
        raise RuntimeError(f"Failed to list backups for {validated_source}: {err_bak.strip()}")
    backups = json.loads(out_bak) if out_bak.strip() else []

    readiness = evaluate_source_readiness(source_doc, backups, now_utc=now_utc)
    failures.extend(readiness["failures"])

    clone_report: Optional[Dict[str, Any]] = None
    if execute_clone and readiness["passed"]:
        clone_name = f"{DRILL_CLONE_PREFIX}{now_utc.strftime('%Y%m%d%H%M%S')}"
        clone_created = False
        clone_deleted = False
        clone_operation = ""
        clone_elapsed_s = 0.0
        delete_elapsed_s = 0.0
        clone_verification: Dict[str, Any] = {}
        try:
            t0 = monotonic_fn()
            # Use --async + operations wait so db-f1-micro clones exceeding gcloud's default 600s client timeout complete cleanly
            rc_clone, out_clone, err_clone = runner(
                [
                    "sql",
                    "instances",
                    "clone",
                    validated_source,
                    clone_name,
                    f"--project={project_id}",
                    "--async",
                    "--format=value(name)",
                    "--quiet",
                ]
            )
            if rc_clone != 0:
                clone_elapsed_s = round(monotonic_fn() - t0, 1)
                failures.append(f"clone start failed (rc={rc_clone}): {err_clone.strip()}")
            else:
                clone_operation = out_clone.strip().splitlines()[-1].strip() if out_clone.strip() else ""
                if not clone_operation:
                    clone_elapsed_s = round(monotonic_fn() - t0, 1)
                    failures.append("clone --async did not return an operation ID")
                else:
                    rc_wait, _, err_wait = runner(
                        [
                            "sql",
                            "operations",
                            "wait",
                            clone_operation,
                            f"--project={project_id}",
                            f"--timeout={wait_timeout_seconds}",
                            "--quiet",
                        ]
                    )
                    clone_elapsed_s = round(monotonic_fn() - t0, 1)
                    if rc_wait != 0:
                        failures.append(f"clone wait failed (op={clone_operation}, rc={rc_wait}): {err_wait.strip()}")
                    else:
                        clone_created = True
                        rc_cdesc, out_cdesc, err_cdesc = runner(
                            [
                                "sql",
                                "instances",
                                "describe",
                                clone_name,
                                f"--project={project_id}",
                                "--format=json",
                                "--quiet",
                            ]
                        )
                        if rc_cdesc != 0:
                            failures.append(f"clone describe failed: {err_cdesc.strip()}")
                        else:
                            clone_doc = json.loads(out_cdesc)
                            clone_verification = evaluate_clone_verification(clone_doc)
                            failures.extend(clone_verification["failures"])
        finally:
            # Guaranteed cleanup: ALWAYS attempt to delete the drill clone so orphan leak stays $0.00
            t_del = monotonic_fn()
            rc_del, out_del, err_del = runner(
                [
                    "sql",
                    "instances",
                    "delete",
                    clone_name,
                    f"--project={project_id}",
                    "--async",
                    "--format=value(name)",
                    "--quiet",
                ]
            )
            del_op = out_del.strip().splitlines()[-1].strip() if rc_del == 0 and out_del.strip() else ""
            if rc_del == 0 and del_op:
                rc_del, _, err_del = runner(
                    [
                        "sql",
                        "operations",
                        "wait",
                        del_op,
                        f"--project={project_id}",
                        f"--timeout={wait_timeout_seconds}",
                        "--quiet",
                    ]
                )
            delete_elapsed_s = round(monotonic_fn() - t_del, 1)
            if rc_del == 0:
                clone_deleted = True
            elif clone_created:
                failures.append(f"CRITICAL: failed to delete temporary drill clone {clone_name}: {err_del.strip()}")
            else:
                # Clone never finished creating; verify it is absent
                rc_chk, _, _ = runner(
                    ["sql", "instances", "describe", clone_name, f"--project={project_id}", "--format=json", "--quiet"]
                )
                clone_deleted = rc_chk != 0
                if not clone_deleted:
                    failures.append(f"CRITICAL: temporary drill clone {clone_name} still exists after failed clone")

        clone_report = {
            "clone_name": clone_name,
            "clone_operation": clone_operation,
            "clone_created": clone_created,
            "clone_elapsed_seconds": clone_elapsed_s,
            "clone_verification": clone_verification,
            "clone_deleted": clone_deleted,
            "delete_elapsed_seconds": delete_elapsed_s,
        }

    return {
        "schema_version": 1,
        "status": "PASS" if len(failures) == 0 else "FAIL",
        "executed_at_utc": now_utc.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "project_id": project_id,
        "source_instance": validated_source,
        "mode": "pitr-clone-drill" if execute_clone else "backup-readiness-audit",
        "source_readiness": readiness,
        "clone_drill": clone_report,
        "failures": failures,
    }


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Cloud SQL PostgreSQL 18 PITR backup readiness & clone restore drill CLI")
    parser.add_argument("--project", default=DEFAULT_PROJECT_ID, help="Google Cloud project ID")
    parser.add_argument("--instance", default=DEFAULT_INSTANCE_NAME, help="Source Cloud SQL instance name")
    parser.add_argument(
        "--execute-clone",
        action="store_true",
        help="Execute real PITR temporary clone, verify private RUNNABLE state, and unconditionally delete in finally",
    )
    parser.add_argument("--dry-run", action="store_true", help="Validate inputs and print planned drill steps")
    parser.add_argument("--json-out", default="", help="Optional path to write JSON report")
    return parser.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    try:
        validated = validate_instance_name(args.instance)
    except ValueError as exc:
        print(f"[CLOUDSQL DRILL ERROR] {exc}", file=sys.stderr)
        return 2

    if args.dry_run:
        plan = {
            "schema_version": 1,
            "status": "DRY_RUN",
            "project_id": args.project,
            "source_instance": validated,
            "mode": "pitr-clone-drill" if args.execute_clone else "backup-readiness-audit",
            "planned_steps": [
                f"gcloud sql instances describe {validated}",
                f"gcloud sql backups list --instance={validated}",
                *(
                    [
                        f"gcloud sql instances clone {validated} {DRILL_CLONE_PREFIX}<timestamp>",
                        "verify clone RUNNABLE + POSTGRES_18 + PRIVATE_ONLY + ENCRYPTED_ONLY",
                        f"finally: gcloud sql instances delete {DRILL_CLONE_PREFIX}<timestamp> --quiet",
                    ]
                    if args.execute_clone
                    else []
                ),
            ],
        }
        encoded = json.dumps(plan, ensure_ascii=False, indent=2)
        if args.json_out:
            Path(args.json_out).write_text(encoded + "\n", encoding="utf-8")
        print(encoded)
        return 0

    try:
        report = run_restore_drill(
            project_id=args.project,
            source_instance=validated,
            execute_clone=args.execute_clone,
        )
    except RuntimeError as exc:
        print(f"[CLOUDSQL DRILL ERROR] {exc}", file=sys.stderr)
        return 2

    encoded = json.dumps(report, ensure_ascii=False, indent=2)
    if args.json_out:
        Path(args.json_out).write_text(encoded + "\n", encoding="utf-8")
    print(encoded)
    return 0 if report["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
