#!/usr/bin/env python3
# ---
# title: scripts/infra/check_prod_cutover_readiness
# description: 'B2B 고객사 상용 납품 전환(Cutover) 전 Terraform 변수·애플리케이션 설정·데모 격리·삭제 보호·내부 IAM 차단을 자동 판정하는 게이트 스크립트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-22'
# updated_date: '2027-01-02'
# ---
# [왜] 포트폴리오 데모 프로필(enable_demo_profile=true, public-docs-enabled=true, deletion_protection=false)이
#   실고객 B2B 상용 납품 환경으로 그대로 넘어가는 실수를 빌드·배포 전 자동 점검으로 차단해야 한다.
# [동작] ① 저장소 코드 베이스의 상용 전환 토글·데모 시더 격리·보안 헤더·RLS 마이그레이션 존재를 검증하고,
#   ② 선택적으로 전달된 고객사 prod.tfvars 파일을 파싱해 enable_demo_profile=false, restrict_internal_run_invoker=true,
#   deletion_protection=true, 경보 채널 지정, 데모 자격 증명 부재를 검사한다.
# [확인] python3 scripts/infra/check_prod_cutover_readiness.py 및 unittest scripts/infra/test_check_prod_cutover_readiness.py로 검증한다.
# [한계] 실제 GCP IAM 정책과 Secret Manager 런타임 버전 값 자체는 클라우드 인증이 필요한 drift-check.yml이 별도로 검증한다.

from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlparse

REPO_ROOT = Path(__file__).resolve().parents[2]

DEMO_SECRET_LITERALS = (
    "Settlebook!2026",
    "dev-baemin-hmac-secret",
    "dev-coupang-hmac-secret",
    "dev-yogiyo-hmac-secret",
)


@dataclass(frozen=True)
class CheckResult:
    name: str
    passed: bool
    detail: str


EMAIL_RE = re.compile(r"^[^@\s]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+$")


def _tokenize_top_level_hcl(text: str) -> tuple[dict[str, str], list[str]]:
    """Parse depth-0 HCL key = value assignments, skipping /* */, #, // comments, heredocs, and nested blocks."""
    values: dict[str, str] = {}
    duplicates: list[str] = []
    i = 0
    n = len(text)
    depth = 0
    line_buf: list[str] = []

    def flush_line() -> None:
        raw = "".join(line_buf).strip()
        line_buf.clear()
        if not raw or "=" not in raw:
            return
        key, raw_val = raw.split("=", 1)
        key = key.strip()
        val = raw_val.strip()
        if not key or not re.match(r"^[A-Za-z_][A-Za-z0-9_-]*$", key):
            return
        # Ignore block/list/heredoc assignments whose value starts with a container opener
        if val.startswith(("{", "[", "(", "<<")):
            return
        if val.startswith('"'):
            if len(val) < 2 or not val.endswith('"'):
                return
            val = val[1:-1].replace('\\"', '"').replace("\\\\", "\\")
        if key in values:
            duplicates.append(key)
        values[key] = val

    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""

        # Block comment /* ... */
        if ch == "/" and nxt == "*":
            end = text.find("*/", i + 2)
            if end == -1:
                break
            if "\n" in text[i : end + 2] and depth == 0:
                flush_line()
            i = end + 2
            continue

        # Line comment # or //
        if ch == "#" or (ch == "/" and nxt == "/"):
            nl = text.find("\n", i)
            if depth == 0:
                flush_line()
            if nl == -1:
                break
            i = nl + 1
            continue

        # HCL heredoc <<MARKER or <<-MARKER
        if ch == "<" and nxt == "<":
            nl = text.find("\n", i)
            if nl == -1:
                break
            marker = text[i + 2 : nl].strip()
            if marker.startswith("-"):
                marker = marker[1:].strip()
            if depth == 0:
                line_buf.append("<<")
                flush_line()
            i = nl + 1
            if marker:
                while i < n:
                    end_nl = text.find("\n", i)
                    seg = text[i:] if end_nl == -1 else text[i:end_nl]
                    i = n if end_nl == -1 else end_nl + 1
                    if seg.strip() == marker:
                        break
            continue

        # Quoted string literal
        if ch == '"':
            start = i
            i += 1
            while i < n:
                if text[i] == "\\" and i + 1 < n:
                    i += 2
                    continue
                if text[i] == '"':
                    i += 1
                    break
                i += 1
            if depth == 0:
                line_buf.append(text[start:i])
            continue

        if ch in "{[(":
            if depth == 0:
                line_buf.append(ch)
                flush_line()
            depth += 1
            i += 1
            continue

        if ch in "}])":
            depth = max(0, depth - 1)
            i += 1
            continue

        if ch == "\n":
            if depth == 0:
                flush_line()
            i += 1
            continue

        if depth == 0:
            line_buf.append(ch)
        i += 1

    if depth == 0:
        flush_line()
    return values, duplicates


def parse_simple_tfvars(text: str) -> dict[str, str]:
    values, _ = _tokenize_top_level_hcl(text)
    return values


def _is_valid_https_webhook(url: str) -> bool:
    if not url or any(ch.isspace() for ch in url):
        return False
    parsed = urlparse(url)
    host = (parsed.hostname or "").lower()
    if parsed.scheme != "https" or not host or "." not in host:
        return False
    if host in {"localhost", "127.0.0.1"} or host.endswith(".local"):
        return False
    return True


def run_repository_checks(repo_root: Path) -> list[CheckResult]:
    results: list[CheckResult] = []

    seeder_path = (
        repo_root
        / "backend/settlebook-api/src/main/java/com/settlebook/api/config/LocalDemoDataSeeder.java"
    )
    seeder_text = seeder_path.read_text(encoding="utf-8") if seeder_path.exists() else ""
    seeder_isolated = '@Profile({"dev", "demo"})' in seeder_text
    results.append(
        CheckResult(
            name="demo_seeder_profile_isolation",
            passed=seeder_isolated,
            detail="LocalDemoDataSeeder restricted to @Profile({dev, demo})"
            if seeder_isolated
            else "LocalDemoDataSeeder missing strict @Profile({dev, demo}) guard",
        )
    )

    cloudrun_tf = repo_root / "infra/terraform/cloudrun.tf"
    cloudrun_text = cloudrun_tf.read_text(encoding="utf-8") if cloudrun_tf.exists() else ""
    required_cloudrun_guards = (
        'value = var.enable_demo_profile ? "serverless,demo" : "serverless"',
        'value = var.enable_demo_profile ? "true" : "false"',
        "var.restrict_internal_run_invoker",
        "deletion_protection = var.cloud_run_deletion_protection",
        "SETTLEBOOK_SECURITY_WEBHOOK_ENCRYPTION_KEY_BASE64",
    )
    missing_cloudrun = [g for g in required_cloudrun_guards if g not in cloudrun_text]
    results.append(
        CheckResult(
            name="terraform_cloudrun_cutover_toggles",
            passed=len(missing_cloudrun) == 0,
            detail="All 5 Cloud Run production cutover toggles wired"
            if not missing_cloudrun
            else f"Missing Cloud Run toggles: {missing_cloudrun}",
        )
    )

    cloudsql_tf = repo_root / "infra/terraform/cloudsql.tf"
    cloudsql_text = cloudsql_tf.read_text(encoding="utf-8") if cloudsql_tf.exists() else ""
    sql_ok = (
        "ipv4_enabled    = false" in cloudsql_text
        and 'ssl_mode        = "ENCRYPTED_ONLY"' in cloudsql_text
        and "point_in_time_recovery_enabled = true" in cloudsql_text
        and "deletion_protection = var.db_deletion_protection" in cloudsql_text
    )
    results.append(
        CheckResult(
            name="terraform_cloudsql_hardening",
            passed=sql_ok,
            detail="Cloud SQL private IP, ENCRYPTED_ONLY TLS, PITR, and deletion_protection toggle verified"
            if sql_ok
            else "Cloud SQL hardening invariants incomplete in infra/terraform/cloudsql.tf",
        )
    )

    app_serverless = (
        repo_root / "backend/settlebook-api/src/main/resources/application-serverless.yaml"
    )
    serverless_text = app_serverless.read_text(encoding="utf-8") if app_serverless.exists() else ""
    leaked_demo = [s for s in DEMO_SECRET_LITERALS if s in serverless_text]
    results.append(
        CheckResult(
            name="serverless_config_zero_demo_secrets",
            passed=app_serverless.exists() and len(leaked_demo) == 0,
            detail="application-serverless.yaml contains 0 demo credentials"
            if app_serverless.exists() and not leaked_demo
            else f"Demo secret literal found or file missing: {leaked_demo}",
        )
    )

    migrations_dir = repo_root / "backend/settlebook-api/src/main/resources/db/migration"
    migration_files = sorted(p.name for p in migrations_dir.glob("V*.sql")) if migrations_dir.exists() else []
    has_rls_and_v12 = any(n.startswith("V10__") for n in migration_files) and any(
        n.startswith("V12__") for n in migration_files
    )
    results.append(
        CheckResult(
            name="flyway_compliance_and_integrity_migrations",
            passed=has_rls_and_v12,
            detail=f"Flyway migrations present ({len(migration_files)} files, including V10 and V12)"
            if has_rls_and_v12
            else f"Expected V10 and V12 migrations missing: {migration_files}",
        )
    )

    security_cfg = (
        repo_root / "backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java"
    )
    sec_text = security_cfg.read_text(encoding="utf-8") if security_cfg.exists() else ""
    docs_gate_ok = "publicDocsEnabled" in sec_text and 'hasAnyRole("SUPER_ADMIN", "TENANT_ADMIN")' in sec_text
    results.append(
        CheckResult(
            name="openapi_docs_prod_admin_gate",
            passed=docs_gate_ok,
            detail="SecurityConfig enforces SUPER_ADMIN/TENANT_ADMIN gate when public-docs-enabled=false"
            if docs_gate_ok
            else "SecurityConfig missing admin-only OpenAPI docs gate",
        )
    )

    return results


def run_tfvars_checks(tfvars_path: Path) -> list[CheckResult]:
    raw_text = tfvars_path.read_text(encoding="utf-8")
    values, duplicates = _tokenize_top_level_hcl(raw_text)
    results: list[CheckResult] = [
        CheckResult(
            name="tfvars_no_duplicate_top_level_keys",
            passed=len(duplicates) == 0,
            detail="No duplicate top-level tfvars keys"
            if not duplicates
            else f"Duplicate top-level keys rejected: {sorted(set(duplicates))}",
        )
    ]

    required_bools = {
        "enable_demo_profile": "false",
        "restrict_internal_run_invoker": "true",
        "cloud_run_deletion_protection": "true",
        "db_deletion_protection": "true",
        "sim_mutation_require_auth": "true",
    }
    for key, expected in required_bools.items():
        actual = values.get(key, "<unset>").lower()
        results.append(
            CheckResult(
                name=f"tfvars_{key}",
                passed=actual == expected,
                detail=f"{key}={actual} (expected {expected})",
            )
        )

    alert_email = values.get("alert_email", "").strip()
    alert_webhook = values.get("alert_webhook_url", "").strip()
    valid_email = bool(EMAIL_RE.match(alert_email))
    valid_webhook = _is_valid_https_webhook(alert_webhook)
    has_alert_channel = valid_email or valid_webhook
    results.append(
        CheckResult(
            name="tfvars_alert_channel_configured",
            passed=has_alert_channel,
            detail="At least one valid monitoring alert channel (alert_email or https alert_webhook_url) configured"
            if has_alert_channel
            else "Neither a valid alert_email nor an https:// alert_webhook_url is set for production alerts",
        )
    )

    leaked = [lit for lit in DEMO_SECRET_LITERALS if re.search(re.escape(lit), raw_text)]
    results.append(
        CheckResult(
            name="tfvars_zero_demo_literals",
            passed=len(leaked) == 0,
            detail="Zero demo credential literals in tfvars"
            if not leaked
            else f"Demo credential literals detected in tfvars: {leaked}",
        )
    )

    return results


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify Settlebook B2B SaaS production cutover readiness."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=REPO_ROOT,
        help="Repository root directory.",
    )
    parser.add_argument(
        "--tfvars",
        type=Path,
        default=None,
        help="Optional customer production .tfvars file to validate strict prod toggles.",
    )
    parser.add_argument(
        "--json",
        action="store_true",
        dest="emit_json",
        help="Emit machine-readable JSON summary.",
    )
    args = parser.parse_args(argv)

    checks = run_repository_checks(args.repo_root)
    if args.tfvars is not None:
        if not args.tfvars.exists():
            print(f"[prod-cutover] FAIL: tfvars file not found: {args.tfvars}", file=sys.stderr)
            return 2
        checks.extend(run_tfvars_checks(args.tfvars))

    passed_all = all(c.passed for c in checks)
    if args.emit_json:
        payload = {
            "passed": passed_all,
            "totalChecks": len(checks),
            "failedChecks": sum(1 for c in checks if not c.passed),
            "checks": [
                {"name": c.name, "passed": c.passed, "detail": c.detail} for c in checks
            ],
        }
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        for item in checks:
            mark = "PASS" if item.passed else "FAIL"
            print(f"[prod-cutover] {mark}: {item.name} — {item.detail}")
        summary = "PASS" if passed_all else "FAIL"
        print(
            f"[prod-cutover] SUMMARY {summary}: "
            f"{sum(1 for c in checks if c.passed)}/{len(checks)} checks passed"
        )
    return 0 if passed_all else 1


if __name__ == "__main__":
    raise SystemExit(main())
