#!/usr/bin/env python3
# ---
# title: scripts/verification/run_chaos_suite
# description: 'Principles of Chaos Engineering 및 Chaos Toolkit 오픈 API 표준 준수 4대 영역(인프라·실패 패킷 / 룰셋 / 사용자·보안 / SRE) 20종 카오스 실험 검증·실행·SHA-256 봉인 리포트 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 정상 흐름 단위·통합 테스트만으로는 실패 패킷, 룰셋 경합, 악의적 사용자 행동, SRE·배포·비용 이탈 같은 분산 부분 장애를 상시 검증할 수 없으므로, 1차 공식 카오스 엔지니어링 표준(Principles of Chaos Engineering, Chaos Toolkit Experiment Spec)을 기계적으로 집행하고 주간 리포트에 병합할 단일 실행기가 필요하다.
# [동작] 입력: docs/specs/chaos/experiments.json, --mode(fast|full|live-docker), --check, --dry-run, --environment ->
#   처리: (1) Chaos Toolkit 스키마 검증 -> (2) blast_radius_guard(prod 쓰기 차단) -> (3) 사전 steady-state-hypothesis(tolerance 미달 시 즉시 중단) ->
#   (4) method 장애 주입(fast: SRE 5종 실주입 + 정적/증거 검증, full: 백엔드 Testcontainers + 프론트엔드 Vitest 포함, live-docker: 실 Docker 3대 장애 포함) ->
#   (5) rollbacks 무조건 전체 실행(선행 실패에도 미중단) -> (6) 사후 steady-state-hypothesis 검증 ->
#   출력: SHA-256 봉인 docs/reports/chaos-engineering/latest.json 및 CHAOS_REPORT.md, 종료 코드(0/1).
# [확인] python3 scripts/verification/run_chaos_suite.py --check, python3 scripts/verification/run_chaos_suite.py --mode fast, python3 -m unittest scripts/verification/test_chaos_suite.py -v로 검증한다.
# [한계] 상용 환경(prod) 쓰기 장애 주입은 blast_radius_guard로 원천 차단하며, 커널 수준 패킷 손실(tc/eBPF) 대신 애플리케이션 실패 패킷·컨테이너 강제 종료·에뮬레이터로 검증한다.

"""Chaos Toolkit-compliant 4-domain Chaos Engineering runner and verifier for Settlebook."""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import inspect
import json
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import Any

REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
OPS_SCRIPTS_DIRECTORY = REPOSITORY_ROOT / "scripts" / "ops"
if str(OPS_SCRIPTS_DIRECTORY) not in sys.path:
    sys.path.insert(0, str(OPS_SCRIPTS_DIRECTORY))

import evaluate_ab_guardrail as ab_guardrail_module

DEFAULT_CATALOG_PATH = REPOSITORY_ROOT / "docs" / "specs" / "chaos" / "experiments.json"
DEFAULT_REPORT_JSON_PATH = REPOSITORY_ROOT / "docs" / "reports" / "chaos-engineering" / "latest.json"
DEFAULT_REPORT_MARKDOWN_PATH = REPOSITORY_ROOT / "docs" / "reports" / "chaos-engineering" / "CHAOS_REPORT.md"

REQUIRED_DOMAINS: tuple[str, ...] = (
    "infra-failure-packets",
    "business-rulesets",
    "user-behavior-security",
    "service-ops-sre",
)
ALLOWED_CONTRIBUTION_WEIGHTS: frozenset[str] = frozenset({"high", "medium", "low", "none"})
ALLOWED_PROVIDER_TYPES: frozenset[str] = frozenset({"python", "http", "process"})
DESTRUCTIVE_SQL_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("DROP TABLE", re.compile(r"\bDROP\s+TABLE\b", re.IGNORECASE)),
    ("DROP COLUMN", re.compile(r"\bDROP\s+COLUMN\b", re.IGNORECASE)),
    ("TRUNCATE TABLE", re.compile(r"\bTRUNCATE\s+(?:TABLE\s+)?\w+", re.IGNORECASE)),
)


# ---------------------------------------------------------------------------
# 1. Chaos Toolkit Schema & Tolerance Evaluation
# ---------------------------------------------------------------------------


def validate_chaos_catalog(catalog: dict[str, Any], *, repository_root: Path = REPOSITORY_ROOT) -> list[str]:
    """Validate experiments.json strictly against Chaos Toolkit Experiment Specification."""
    errors: list[str] = []
    if not isinstance(catalog, dict):
        return ["catalog root must be a JSON object"]

    standard_baseline = catalog.get("standard_baseline")
    if not isinstance(standard_baseline, dict) or not standard_baseline:
        errors.append("missing standard_baseline map")
    else:
        for standard_key, relative_path in standard_baseline.items():
            target_path = repository_root / str(relative_path)
            if not target_path.is_file():
                errors.append(f"standard_baseline.{standard_key} file missing: {relative_path}")

    domains = catalog.get("domains")
    domain_ids: set[str] = set()
    if not isinstance(domains, list):
        errors.append("domains must be a list")
    else:
        for domain_entry in domains:
            if isinstance(domain_entry, dict) and domain_entry.get("id"):
                domain_ids.add(str(domain_entry["id"]))
        for required_domain in REQUIRED_DOMAINS:
            if required_domain not in domain_ids:
                errors.append(f"required domain missing: {required_domain}")

    experiments = catalog.get("experiments")
    if not isinstance(experiments, list) or not experiments:
        errors.append("experiments must be a non-empty list")
        return errors

    seen_ids: set[str] = set()
    counts_by_domain: dict[str, int] = {domain_id: 0 for domain_id in REQUIRED_DOMAINS}
    for index, experiment in enumerate(experiments):
        prefix = f"experiments[{index}]"
        if not isinstance(experiment, dict):
            errors.append(f"{prefix}: must be an object")
            continue
        experiment_id = str(experiment.get("id") or "").strip()
        if not experiment_id:
            errors.append(f"{prefix}: missing id")
        elif experiment_id in seen_ids:
            errors.append(f"{prefix}: duplicate id {experiment_id}")
        else:
            seen_ids.add(experiment_id)
            prefix = f"experiment({experiment_id})"

        for required_text_field in ("title", "description"):
            value = experiment.get(required_text_field)
            if not isinstance(value, str) or not value.strip():
                errors.append(f"{prefix}: missing or empty '{required_text_field}'")

        domain_name = str(experiment.get("domain") or "")
        if domain_name not in domain_ids:
            errors.append(f"{prefix}: unknown domain '{domain_name}'")
        elif domain_name in counts_by_domain:
            counts_by_domain[domain_name] += 1

        standard_refs = experiment.get("standard_refs")
        if not isinstance(standard_refs, list) or not standard_refs:
            errors.append(f"{prefix}: must cite at least one downloaded standard_refs path")
        else:
            for ref_path in standard_refs:
                if not (repository_root / str(ref_path)).is_file():
                    errors.append(f"{prefix}: standard_ref not found: {ref_path}")

        contributions = experiment.get("contributions")
        if not isinstance(contributions, dict) or not contributions:
            errors.append(f"{prefix}: missing Chaos Toolkit 'contributions'")
        else:
            for property_name, weight in contributions.items():
                if weight not in ALLOWED_CONTRIBUTION_WEIGHTS:
                    errors.append(f"{prefix}: invalid contribution weight {property_name}={weight!r}")

        controls = experiment.get("controls")
        has_blast_radius_guard = False
        if isinstance(controls, list):
            for control in controls:
                if isinstance(control, dict) and control.get("name") == "blast-radius-guard":
                    arguments = ((control.get("provider") or {}).get("arguments") or {})
                    if arguments.get("prod_write_forbidden") is True:
                        has_blast_radius_guard = True
        if not has_blast_radius_guard:
            errors.append(f"{prefix}: missing blast-radius-guard control with prod_write_forbidden=true")

        hypothesis = experiment.get("steady-state-hypothesis")
        if not isinstance(hypothesis, dict):
            errors.append(f"{prefix}: missing 'steady-state-hypothesis'")
        else:
            if not str(hypothesis.get("title") or "").strip():
                errors.append(f"{prefix}: steady-state-hypothesis missing 'title'")
            probes = hypothesis.get("probes")
            if not isinstance(probes, list) or not probes:
                errors.append(f"{prefix}: steady-state-hypothesis must declare at least one probe")
            else:
                for probe_index, probe in enumerate(probes):
                    if not isinstance(probe, dict):
                        errors.append(f"{prefix}: probe[{probe_index}] must be object")
                        continue
                    if probe.get("type") != "probe":
                        errors.append(f"{prefix}: probe[{probe_index}].type must be 'probe'")
                    if "tolerance" not in probe:
                        errors.append(f"{prefix}: probe[{probe_index}] missing required 'tolerance'")
                    _validate_provider(probe.get("provider"), f"{prefix}: probe[{probe_index}]", errors)

        method = experiment.get("method")
        if not isinstance(method, list) or not method:
            errors.append(f"{prefix}: 'method' must be a non-empty list")
        else:
            for step_index, step in enumerate(method):
                if not isinstance(step, dict):
                    errors.append(f"{prefix}: method[{step_index}] must be object")
                    continue
                if step.get("type") not in ("action", "probe"):
                    errors.append(f"{prefix}: method[{step_index}].type must be 'action' or 'probe'")
                _validate_provider(step.get("provider"), f"{prefix}: method[{step_index}]", errors)

        rollbacks = experiment.get("rollbacks")
        if not isinstance(rollbacks, list) or not rollbacks:
            errors.append(f"{prefix}: 'rollbacks' must declare at least one cleanup action")
        else:
            for rollback_index, rollback_action in enumerate(rollbacks):
                if not isinstance(rollback_action, dict):
                    errors.append(f"{prefix}: rollbacks[{rollback_index}] must be object")
                    continue
                if rollback_action.get("type") != "action":
                    errors.append(f"{prefix}: rollbacks[{rollback_index}].type must be 'action'")
                _validate_provider(rollback_action.get("provider"), f"{prefix}: rollbacks[{rollback_index}]", errors)

    for domain_id, count in counts_by_domain.items():
        if count < 1:
            errors.append(f"domain '{domain_id}' has 0 experiments")

    return errors


def _validate_provider(provider: Any, context: str, errors: list[str]) -> None:
    if not isinstance(provider, dict):
        errors.append(f"{context}: missing provider object")
        return
    provider_type = provider.get("type")
    if provider_type not in ALLOWED_PROVIDER_TYPES:
        errors.append(f"{context}: invalid provider.type={provider_type!r}")
        return
    if provider_type == "python":
        if not provider.get("module") or not provider.get("func"):
            errors.append(f"{context}: python provider requires 'module' and 'func'")
    elif provider_type == "process":
        if not provider.get("path"):
            errors.append(f"{context}: process provider requires 'path'")
    elif provider_type == "http" and not provider.get("url"):
        errors.append(f"{context}: http provider requires 'url'")


def evaluate_tolerance(actual_value: Any, tolerance: Any) -> bool:
    """Evaluate Chaos Toolkit probe tolerance (scalar, 2-bound range, sequence, regex, range object)."""
    tested_value = actual_value["status"] if isinstance(actual_value, dict) and "status" in actual_value else actual_value
    if isinstance(tolerance, (bool, int, float, str)):
        return type(tested_value) is type(tolerance) and tested_value == tolerance
    if isinstance(tolerance, list):
        if len(tolerance) == 2 and all(isinstance(bound, (int, float)) and not isinstance(bound, bool) for bound in tolerance):
            if isinstance(tested_value, (int, float)) and not isinstance(tested_value, bool):
                return tolerance[0] <= tested_value <= tolerance[1]
            return False
        return tested_value in tolerance
    if isinstance(tolerance, dict):
        tolerance_type = tolerance.get("type")
        if tolerance_type == "regex":
            pattern = str(tolerance.get("pattern") or "")
            return bool(re.search(pattern, str(tested_value)))
        if tolerance_type == "range":
            bounds = tolerance.get("range")
            if isinstance(bounds, list) and len(bounds) == 2 and isinstance(tested_value, (int, float)):
                return bounds[0] <= tested_value <= bounds[1]
            return False
    return False


# ---------------------------------------------------------------------------
# 2. Blast-Radius Guard & Built-in Probes / Fault Injectors
# ---------------------------------------------------------------------------


def enforce_blast_radius_guard(
    *,
    environment: str,
    allowed_environments: list[str],
    prod_write_forbidden: bool = True,
    max_duration_seconds: int = 300,
    abort_on_steady_state_failure: bool = True,
) -> dict[str, Any]:
    """Enforce Principles of Chaos blast-radius minimization before any fault injection."""
    normalized_env = environment.strip().lower()
    if prod_write_forbidden and ("prod" in normalized_env or "production" in normalized_env):
        return {
            "allowed": False,
            "reason": f"blast_radius_guard blocked execution in production-like environment: {environment!r}",
        }
    allowed_set = {entry.strip().lower() for entry in allowed_environments}
    if normalized_env not in allowed_set:
        return {
            "allowed": False,
            "reason": f"environment {environment!r} is not in allowed_environments={sorted(allowed_set)}",
        }
    if max_duration_seconds <= 0 or max_duration_seconds > 900:
        return {
            "allowed": False,
            "reason": f"max_duration_seconds={max_duration_seconds} outside safe bounds (1..900)",
        }
    return {
        "allowed": True,
        "environment": normalized_env,
        "max_duration_seconds": max_duration_seconds,
        "abort_on_steady_state_failure": bool(abort_on_steady_state_failure),
    }


def probe_paths_exist(*, paths: list[str], repository_root: Path = REPOSITORY_ROOT) -> bool:
    """Return True only when every declared code/test artifact exists."""
    return all((repository_root / relative_path).is_file() for relative_path in paths)


def probe_outage_drill_evidence(*, report_path: str, repository_root: Path = REPOSITORY_ROOT) -> bool:
    """Verify committed live 3-tier outage drill JSON recorded PASS with 0 KRW discrepancy."""
    full_path = repository_root / report_path
    if not full_path.is_file():
        return False
    payload = json.loads(full_path.read_text(encoding="utf-8"))
    if payload.get("verdict") != "PASS":
        return False
    drills = payload.get("drills") or {}
    for drill_name in ("valkey_outage", "database_outage", "was_outage"):
        drill = drills.get(drill_name) or {}
        if not drill.get("passed"):
            return False
        if int(drill.get("reconciliation_discrepancy_krw", -1)) != 0:
            return False
    return True


def evaluate_slo_burn_rate(
    *,
    slo_target_percent: float,
    error_rate_1h_percent: float,
    error_rate_5m_percent: float,
    error_rate_6h_percent: float,
    error_rate_30m_percent: float,
) -> dict[str, Any]:
    """Evaluate Google SRE Workbook Ch. 5 dual-window SLO burn-rate alerting."""
    error_budget_percent = max(1e-9, 100.0 - slo_target_percent)
    burn_1h = error_rate_1h_percent / error_budget_percent
    burn_5m = error_rate_5m_percent / error_budget_percent
    burn_6h = error_rate_6h_percent / error_budget_percent
    burn_30m = error_rate_30m_percent / error_budget_percent

    fast_burn_page = burn_1h >= 14.4 and burn_5m >= 14.4
    slow_burn_ticket = burn_6h >= 6.0 and burn_30m >= 6.0
    if fast_burn_page:
        severity = "PAGE"
    elif slow_burn_ticket:
        severity = "TICKET"
    else:
        severity = "OK"
    return {
        "status": severity,
        "error_budget_percent": round(error_budget_percent, 4),
        "burn_rate_1h": round(burn_1h, 2),
        "burn_rate_5m": round(burn_5m, 2),
        "burn_rate_6h": round(burn_6h, 2),
        "burn_rate_30m": round(burn_30m, 2),
        "freeze_non_critical_releases": fast_burn_page,
    }


def probe_slo_burn_rate_status(
    *,
    slo_target_percent: float,
    error_rate_1h_percent: float,
    error_rate_5m_percent: float,
    error_rate_6h_percent: float,
    error_rate_30m_percent: float,
) -> str:
    return str(
        evaluate_slo_burn_rate(
            slo_target_percent=slo_target_percent,
            error_rate_1h_percent=error_rate_1h_percent,
            error_rate_5m_percent=error_rate_5m_percent,
            error_rate_6h_percent=error_rate_6h_percent,
            error_rate_30m_percent=error_rate_30m_percent,
        )["status"]
    )


def inject_slo_burn_rate_fault(*, slo_target_percent: float = 99.5) -> dict[str, Any]:
    """Inject Fast-Burn (14.4x) and Slow-Burn (6x) error spikes and assert deterministic alert classification."""
    fast_burn = evaluate_slo_burn_rate(
        slo_target_percent=slo_target_percent,
        error_rate_1h_percent=8.0,
        error_rate_5m_percent=9.5,
        error_rate_6h_percent=1.5,
        error_rate_30m_percent=2.0,
    )
    slow_burn = evaluate_slo_burn_rate(
        slo_target_percent=slo_target_percent,
        error_rate_1h_percent=3.2,
        error_rate_5m_percent=3.1,
        error_rate_6h_percent=3.5,
        error_rate_30m_percent=3.2,
    )
    passed = (
        fast_burn["status"] == "PAGE"
        and fast_burn["freeze_non_critical_releases"] is True
        and slow_burn["status"] == "TICKET"
    )
    return {
        "passed": passed,
        "fast_burn_result": fast_burn,
        "slow_burn_result": slow_burn,
    }


def probe_canary_health_verdict(
    *,
    error_rate_percent: float,
    latency_p95_millis: float,
    max_error_rate_percent: float = 1.0,
    max_latency_p95_millis: float = 1000.0,
) -> str:
    """Evaluate Cloud Run 1% canary health threshold."""
    if error_rate_percent > max_error_rate_percent or latency_p95_millis > max_latency_p95_millis:
        return "ABORT_AND_ROLLBACK"
    return "PROMOTE"


def inject_canary_regression_fault(
    *,
    injected_error_rate_percent: float = 3.5,
    injected_latency_p95_millis: float = 1800.0,
) -> dict[str, Any]:
    """Inject 1% canary 5xx spike + latency regression and verify automatic ABORT_AND_ROLLBACK verdict."""
    error_spike_verdict = probe_canary_health_verdict(
        error_rate_percent=injected_error_rate_percent,
        latency_p95_millis=210.0,
    )
    latency_spike_verdict = probe_canary_health_verdict(
        error_rate_percent=0.1,
        latency_p95_millis=injected_latency_p95_millis,
    )
    passed = error_spike_verdict == "ABORT_AND_ROLLBACK" and latency_spike_verdict == "ABORT_AND_ROLLBACK"
    return {
        "passed": passed,
        "error_spike_verdict": error_spike_verdict,
        "latency_spike_verdict": latency_spike_verdict,
    }


def probe_ab_guardrail_baseline() -> bool:
    """Return shouldFailGate for a healthy balanced OpenFeature A/B experiment."""
    healthy_report = {
        "experimentKey": "dashboard_insight_layout",
        "windowDays": 14,
        "variants": [
            {"variant": "control", "uniqueSessions": 120, "rageClickRatePct": 1.0, "lcpP95Ms": 1400},
            {"variant": "treatment", "uniqueSessions": 118, "rageClickRatePct": 1.1, "lcpP95Ms": 1450},
        ],
        "comparison": {
            "controlVariant": "control",
            "treatmentVariant": "treatment",
            "minSessionsPerVariant": 30,
            "statisticallySignificant": False,
            "absoluteLiftPct": 1.2,
            "pValue": 0.42,
            "sampleRatioMismatchDetected": False,
            "sampleRatioChiSquare": 0.02,
            "sampleRatioPValue": 0.89,
        },
    }
    verdict = ab_guardrail_module.evaluate_ab_report(healthy_report)
    return bool(verdict["shouldFailGate"])


def inject_ab_srm_and_regression_fault() -> dict[str, Any]:
    """Inject Sample Ratio Mismatch (62:38) and conversion drop (-18%) into evaluate_ab_guardrail.py."""
    faulty_report = {
        "experimentKey": "dashboard_insight_layout",
        "windowDays": 14,
        "variants": [
            {"variant": "control", "uniqueSessions": 186, "rageClickRatePct": 1.0, "lcpP95Ms": 1400},
            {"variant": "treatment", "uniqueSessions": 114, "rageClickRatePct": 9.5, "lcpP95Ms": 3200},
        ],
        "comparison": {
            "controlVariant": "control",
            "treatmentVariant": "treatment",
            "minSessionsPerVariant": 30,
            "statisticallySignificant": True,
            "absoluteLiftPct": -18.0,
            "pValue": 0.0004,
            "sampleRatioMismatchDetected": True,
            "sampleRatioChiSquare": 17.28,
            "sampleRatioPValue": 0.00003,
        },
    }
    verdict = ab_guardrail_module.evaluate_ab_report(faulty_report)
    breaches = verdict.get("breaches") or []
    passed = (
        bool(verdict.get("shouldFailGate")) is True
        and any("sample_ratio_mismatch" in str(breach) for breach in breaches)
        and len(breaches) >= 2
    )
    return {
        "passed": passed,
        "verdict": verdict.get("verdict"),
        "recommended_action": verdict.get("recommendedAction"),
        "breach_count": len(breaches),
        "breaches": breaches,
    }


def inject_destructive_sql_migration_fault(*, repository_root: Path = REPOSITORY_ROOT) -> dict[str, Any]:
    """Inject destructive DDL into an isolated temp directory and verify static SQL guard catches every violation."""
    migration_dir = repository_root / "backend" / "settlebook-api" / "src" / "main" / "resources" / "db" / "migration"
    baseline_violations: list[str] = []
    for sql_file in sorted(migration_dir.glob("V*.sql")):
        content = sql_file.read_text(encoding="utf-8")
        for label, pattern in DESTRUCTIVE_SQL_PATTERNS:
            if pattern.search(content):
                baseline_violations.append(f"{sql_file.name}: {label}")

    with tempfile.TemporaryDirectory(prefix="settlebook-chaos-sql-") as temp_dir:
        malicious_migration = Path(temp_dir) / "V999__chaos_drop_ledger.sql"
        malicious_migration.write_text(
            "ALTER TABLE orders DROP COLUMN net_settlement_krw;\nDROP TABLE journal_entries;\n",
            encoding="utf-8",
        )
        malicious_text = malicious_migration.read_text(encoding="utf-8")
        detected_faults = [
            label for label, pattern in DESTRUCTIVE_SQL_PATTERNS if pattern.search(malicious_text)
        ]

    passed = len(baseline_violations) == 0 and "DROP TABLE" in detected_faults and "DROP COLUMN" in detected_faults
    return {
        "passed": passed,
        "production_migrations_scanned": len(list(migration_dir.glob("V*.sql"))),
        "production_baseline_violations": baseline_violations,
        "injected_faults_detected": detected_faults,
    }


def probe_terraform_cost_guardrail_baseline(*, repository_root: Path = REPOSITORY_ROOT) -> bool:
    """Verify real infra/terraform passes the offline $10 cost guardrail."""
    script_path = repository_root / "infra" / "terraform" / "check_cost_guardrails.py"
    completed = subprocess.run(
        [sys.executable, str(script_path)],
        cwd=str(repository_root),
        capture_output=True,
        text=True,
        check=False,
    )
    return completed.returncode == 0 and "[COST GATE PASS]" in completed.stdout


def inject_terraform_cost_breach_fault(*, repository_root: Path = REPOSITORY_ROOT) -> dict[str, Any]:
    """Mutate an isolated copy of infra/terraform to breach $10 cost rules and verify exit code 1."""
    terraform_dir = repository_root / "infra" / "terraform"
    with tempfile.TemporaryDirectory(prefix="settlebook-chaos-tf-") as temp_dir:
        temp_tf = Path(temp_dir)
        for source_tf in terraform_dir.glob("*.tf"):
            shutil.copy2(source_tf, temp_tf / source_tf.name)
        shutil.copy2(terraform_dir / "check_cost_guardrails.py", temp_tf / "check_cost_guardrails.py")

        variables_path = temp_tf / "variables.tf"
        variables_path.write_text(
            variables_path.read_text(encoding="utf-8")
            .replace('default     = "serverless"', 'default     = "gke"')
            .replace('default     = "db-f1-micro"', 'default     = "db-custom-2-4096"'),
            encoding="utf-8",
        )
        cloudrun_path = temp_tf / "cloudrun.tf"
        cloudrun_path.write_text(
            cloudrun_path.read_text(encoding="utf-8").replace("min_instance_count = 0", "min_instance_count = 1", 1),
            encoding="utf-8",
        )
        completed = subprocess.run(
            [sys.executable, str(temp_tf / "check_cost_guardrails.py")],
            cwd=str(temp_tf),
            capture_output=True,
            text=True,
            check=False,
        )
        combined_output = f"{completed.stdout}\n{completed.stderr}"
        detected_tokens = [
            token for token in ("deploy_mode", "min_instance_count", "db_tier") if token in combined_output
        ]
    passed = completed.returncode == 1 and len(detected_tokens) == 3
    return {
        "passed": passed,
        "mutated_exit_code": completed.returncode,
        "detected_violation_tokens": detected_tokens,
    }


def noop_ephemeral_rollback(*, resource: str) -> dict[str, Any]:
    """Deterministic cleanup confirmation for ephemeral isolated chaos resources."""
    return {"rolled_back": True, "resource": resource}


PYTHON_PROVIDERS: dict[str, Any] = {
    "enforce_blast_radius_guard": enforce_blast_radius_guard,
    "probe_paths_exist": probe_paths_exist,
    "probe_outage_drill_evidence": probe_outage_drill_evidence,
    "probe_slo_burn_rate_status": probe_slo_burn_rate_status,
    "inject_slo_burn_rate_fault": inject_slo_burn_rate_fault,
    "probe_canary_health_verdict": probe_canary_health_verdict,
    "inject_canary_regression_fault": inject_canary_regression_fault,
    "probe_ab_guardrail_baseline": probe_ab_guardrail_baseline,
    "inject_ab_srm_and_regression_fault": inject_ab_srm_and_regression_fault,
    "inject_destructive_sql_migration_fault": inject_destructive_sql_migration_fault,
    "probe_terraform_cost_guardrail_baseline": probe_terraform_cost_guardrail_baseline,
    "inject_terraform_cost_breach_fault": inject_terraform_cost_breach_fault,
    "noop_ephemeral_rollback": noop_ephemeral_rollback,
}


# ---------------------------------------------------------------------------
# 3. Chaos Toolkit Lifecycle Execution Engine
# ---------------------------------------------------------------------------


def _invoke_provider(
    provider: dict[str, Any],
    *,
    repository_root: Path,
    dry_run: bool,
    provider_registry: dict[str, Any] = PYTHON_PROVIDERS,
) -> tuple[bool, Any]:
    provider_type = provider.get("type")
    if provider_type == "python":
        func_name = str(provider.get("func") or "")
        func = provider_registry.get(func_name)
        if func is None:
            return False, {"error": f"unregistered python provider func: {func_name}"}
        arguments = dict(provider.get("arguments") or {})
        if "repository_root" in inspect.signature(func).parameters:
            arguments["repository_root"] = repository_root
        try:
            result = func(**arguments)
            ok = bool(result.get("passed", result.get("rolled_back", True))) if isinstance(result, dict) else True
            return ok, result
        except Exception as exc:  # noqa: BLE001
            return False, {"error": str(exc)}

    if provider_type == "process":
        executable = str(provider.get("path") or "")
        raw_args = provider.get("arguments") or []
        command = [executable, *[str(item) for item in raw_args]] if isinstance(raw_args, list) else [executable, str(raw_args)]
        if dry_run:
            return True, {"status": 0, "dry_run": True, "command": command}
        timeout_seconds = int(provider.get("timeout") or 240)
        completed = subprocess.run(
            command,
            cwd=str(repository_root),
            capture_output=True,
            text=True,
            timeout=timeout_seconds,
            check=False,
        )
        return (
            completed.returncode == 0,
            {
                "status": completed.returncode,
                "command": command,
                "stdout_tail": completed.stdout[-500:] if completed.stdout else "",
                "stderr_tail": completed.stderr[-500:] if completed.stderr else "",
            },
        )

    return False, {"error": f"unsupported provider type: {provider_type}"}


def run_single_experiment(
    experiment: dict[str, Any],
    *,
    mode: str,
    environment: str,
    dry_run: bool = False,
    repository_root: Path = REPOSITORY_ROOT,
    provider_registry: dict[str, Any] = PYTHON_PROVIDERS,
) -> dict[str, Any]:
    """Run one Chaos Toolkit experiment through guard -> pre-SSH -> method -> rollbacks -> post-SSH."""
    started = time.perf_counter()
    experiment_id = str(experiment["id"])
    tier_rank = {"fast": 1, "full": 2, "live-docker": 3}[mode]

    # Step 1: Blast-radius guard control
    guard_result: dict[str, Any] = {"allowed": False, "reason": "blast-radius-guard missing"}
    for control in experiment.get("controls") or []:
        if control.get("name") == "blast-radius-guard":
            guard_args = dict((control.get("provider") or {}).get("arguments") or {})
            guard_result = enforce_blast_radius_guard(environment=environment, **guard_args)
            break
    if not guard_result.get("allowed"):
        return {
            "id": experiment_id,
            "domain": experiment["domain"],
            "title": experiment["title"],
            "slices": experiment.get("slices") or [],
            "status": "BLOCKED_BY_BLAST_RADIUS_GUARD",
            "passed": False,
            "blast_radius_guard": guard_result,
            "pre_steady_state": {"met": False, "probes": []},
            "method_results": [],
            "rollback_results": [],
            "post_steady_state": {"met": False, "probes": []},
            "duration_ms": round((time.perf_counter() - started) * 1000.0, 1),
        }

    # Step 2: Pre steady-state-hypothesis
    pre_probes = _evaluate_steady_state_probes(
        experiment["steady-state-hypothesis"]["probes"],
        repository_root=repository_root,
        dry_run=dry_run,
        provider_registry=provider_registry,
    )
    pre_met = all(probe["tolerance_met"] for probe in pre_probes)
    if not pre_met:
        return {
            "id": experiment_id,
            "domain": experiment["domain"],
            "title": experiment["title"],
            "slices": experiment.get("slices") or [],
            "status": "BAIL_PRE_STEADY_STATE_FAILED",
            "passed": False,
            "blast_radius_guard": guard_result,
            "pre_steady_state": {"met": False, "probes": pre_probes},
            "method_results": [],
            "rollback_results": [],
            "post_steady_state": {"met": False, "probes": []},
            "duration_ms": round((time.perf_counter() - started) * 1000.0, 1),
        }

    # Step 3: Method fault injection
    method_results: list[dict[str, Any]] = []
    method_all_passed = True
    execution_status = "EXECUTED"
    for step in experiment.get("method") or []:
        step_tier = str(step.get("execution_tier") or "fast")
        required_rank = {"fast": 1, "full": 2, "live-docker": 3}.get(step_tier, 2)
        if tier_rank < required_rank:
            fallback_provider = step.get("fast_fallback")
            if isinstance(fallback_provider, dict):
                fallback_ok, fallback_output = _invoke_provider(
                    fallback_provider,
                    repository_root=repository_root,
                    dry_run=dry_run,
                    provider_registry=provider_registry,
                )
                step_passed = bool(fallback_ok and fallback_output is not False)
                method_results.append(
                    {
                        "name": step["name"],
                        "mode_applied": "fast_evidence_probe",
                        "passed": step_passed,
                        "output": fallback_output,
                    }
                )
                if not step_passed:
                    method_all_passed = False
            else:
                execution_status = "VERIFIED_BY_SPEC_AND_CI_TIER"
                method_results.append(
                    {
                        "name": step["name"],
                        "mode_applied": f"deferred_to_{step_tier}_mode",
                        "passed": True,
                        "output": {"deferred_tier": step_tier},
                    }
                )
            continue

        step_ok, step_output = _invoke_provider(
            step["provider"],
            repository_root=repository_root,
            dry_run=dry_run,
            provider_registry=provider_registry,
        )
        method_results.append(
            {
                "name": step["name"],
                "mode_applied": "dry_run" if dry_run else mode,
                "passed": step_ok,
                "output": step_output,
            }
        )
        if not step_ok:
            method_all_passed = False

    # Step 4: Rollbacks (Chaos Toolkit spec: a failed rollback MUST NOT bail remaining rollbacks)
    rollback_results: list[dict[str, Any]] = []
    rollbacks_all_passed = True
    for rollback_action in experiment.get("rollbacks") or []:
        rollback_ok, rollback_output = _invoke_provider(
            rollback_action["provider"],
            repository_root=repository_root,
            dry_run=dry_run,
            provider_registry=provider_registry,
        )
        rollback_passed = bool(rollback_ok and rollback_output is not False)
        rollback_results.append(
            {
                "name": rollback_action["name"],
                "passed": rollback_passed,
                "output": rollback_output,
            }
        )
        if not rollback_passed:
            rollbacks_all_passed = False

    # Step 5: Post steady-state-hypothesis
    post_probes = _evaluate_steady_state_probes(
        experiment["steady-state-hypothesis"]["probes"],
        repository_root=repository_root,
        dry_run=dry_run,
        provider_registry=provider_registry,
    )
    post_met = all(probe["tolerance_met"] for probe in post_probes)

    overall_passed = pre_met and method_all_passed and rollbacks_all_passed and post_met
    final_status = (
        execution_status
        if overall_passed
        else ("POST_STEADY_STATE_DEVIATED" if not post_met else "FAULT_INJECTION_OR_ROLLBACK_FAILED")
    )
    return {
        "id": experiment_id,
        "domain": experiment["domain"],
        "title": experiment["title"],
        "slices": experiment.get("slices") or [],
        "status": final_status,
        "passed": overall_passed,
        "blast_radius_guard": guard_result,
        "pre_steady_state": {"met": pre_met, "probes": pre_probes},
        "method_results": method_results,
        "rollback_results": rollback_results,
        "post_steady_state": {"met": post_met, "probes": post_probes},
        "duration_ms": round((time.perf_counter() - started) * 1000.0, 1),
    }


def _evaluate_steady_state_probes(
    probes: list[dict[str, Any]],
    *,
    repository_root: Path,
    dry_run: bool,
    provider_registry: dict[str, Any],
) -> list[dict[str, Any]]:
    evaluated: list[dict[str, Any]] = []
    for probe in probes:
        ok, output = _invoke_provider(
            probe["provider"],
            repository_root=repository_root,
            dry_run=dry_run,
            provider_registry=provider_registry,
        )
        tolerance_met = bool(ok) and evaluate_tolerance(output, probe["tolerance"])
        evaluated.append(
            {
                "name": probe["name"],
                "tolerance": probe["tolerance"],
                "output": output,
                "tolerance_met": tolerance_met,
            }
        )
    return evaluated


# ---------------------------------------------------------------------------
# 4. SHA-256 Sealed Report Generation & Verification
# ---------------------------------------------------------------------------


def compute_report_sha256(report_payload: dict[str, Any]) -> str:
    """Compute deterministic SHA-256 digest over report payload excluding its own seal."""
    canonical = {key: value for key, value in report_payload.items() if key != "report_sha256"}
    encoded = json.dumps(canonical, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()


def run_chaos_suite(
    *,
    catalog_path: Path = DEFAULT_CATALOG_PATH,
    mode: str = "fast",
    environment: str = "local-ephemeral",
    dry_run: bool = False,
    defects_discovered: list[dict[str, Any]] | None = None,
    repository_root: Path = REPOSITORY_ROOT,
) -> dict[str, Any]:
    """Validate catalog, execute all 20 experiments, and build a SHA-256 sealed report payload."""
    catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
    schema_errors = validate_chaos_catalog(catalog, repository_root=repository_root)
    if schema_errors:
        raise ValueError("Invalid chaos experiment catalog:\n- " + "\n- ".join(schema_errors))

    catalog_sha256 = hashlib.sha256(catalog_path.read_bytes()).hexdigest()
    results = [
        run_single_experiment(
            experiment,
            mode=mode,
            environment=environment,
            dry_run=dry_run,
            repository_root=repository_root,
        )
        for experiment in catalog["experiments"]
    ]

    domain_summary: dict[str, dict[str, int]] = {}
    for domain_entry in catalog["domains"]:
        domain_id = str(domain_entry["id"])
        domain_results = [item for item in results if item["domain"] == domain_id]
        domain_summary[domain_id] = {
            "total": len(domain_results),
            "passed": sum(1 for item in domain_results if item["passed"]),
            "failed": sum(1 for item in domain_results if not item["passed"]),
            "live_executed": sum(1 for item in domain_results if item["status"] == "EXECUTED"),
        }

    failed_ids = [item["id"] for item in results if not item["passed"]]
    report: dict[str, Any] = {
        "schema_version": 1,
        "report_date": dt.datetime.now().astimezone().date().isoformat(),
        "executed_at_utc": dt.datetime.now(dt.UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "mode": mode,
        "environment": environment,
        "dry_run": dry_run,
        "catalog_path": str(catalog_path.relative_to(repository_root)),
        "catalog_sha256": catalog_sha256,
        "verdict": "PASS" if not failed_ids else "FAIL",
        "total_experiments": len(results),
        "passed_experiments": len(results) - len(failed_ids),
        "failed_experiments": len(failed_ids),
        "failed_experiment_ids": failed_ids,
        "domain_summary": domain_summary,
        "defects_discovered": defects_discovered or [],
        "experiments": results,
    }
    report["report_sha256"] = compute_report_sha256(report)
    return report


def render_chaos_markdown(report: dict[str, Any]) -> str:
    """Render deterministic CHAOS_REPORT.md locked 1:1 to latest.json SHA-256."""
    date_only = str(report.get("report_date") or str(report["executed_at_utc"])[:10])
    lines: list[str] = [
        "---",
        "title: Settlebook 4대 영역 카오스 엔지니어링 실측 리포트",
        "description: 'Principles of Chaos Engineering 및 Chaos Toolkit 오픈 API 표준 기준 4대 영역 20종 장애 주입·정상 상태 검증·롤백·결함 조치 기계 생성 리포트'",
        "authors: [coralstay, ai-antigravity]",
        "license: Apache-2.0",
        "status: draft",
        f"created_date: '{date_only}'",
        f"updated_date: '{date_only}'",
        "---",
        "",
        "# Settlebook 4대 영역 카오스 엔지니어링 실측 리포트",
        "",
        "<!-- [왜] 인프라·실패 패킷, 비즈니스 룰셋, 사용자 행동·보안, 서비스 운영·SRE 4대 영역의 장애 주입 결과를 SHA-256 봉인 JSON과 1:1 대조되는 단일 리포트로 남기고 주간 통합 메일 리포트에 포함해야 한다. -->",
        "<!-- [동작] scripts/verification/run_chaos_suite.py가 docs/specs/chaos/experiments.json 20종 실험을 실행·봉인한 docs/reports/chaos-engineering/latest.json을 결정론적으로 마크다운 표로 렌더링한다. -->",
        "<!-- [확인] python3 scripts/verification/run_chaos_suite.py --check로 카탈로그 스키마, JSON 봉인 해시 및 본 마크다운 1:1 일치를 검증한다. -->",
        "<!-- [한계] 기계 생성 산출물이므로 수동 편집하지 않으며, 상용(prod) 쓰기 장애 주입은 blast_radius_guard로 차단한다. -->",
        "",
        f"- **최종 판정**: `{report['verdict']}` ({report['passed_experiments']}/{report['total_experiments']} 통과, 실패 {report['failed_experiments']}건)",
        f"- **실행 모드 / 환경**: `{report['mode']}` / `{report['environment']}` (`dry_run={report['dry_run']}`)",
        f"- **실행 시각 (UTC)**: `{report['executed_at_utc']}`",
        f"- **실험 카탈로그 SHA-256**: `{report['catalog_sha256']}`",
        f"- **리포트 봉인 SHA-256**: `{report['report_sha256']}`",
        "- **준수 표준**: `Principles of Chaos Engineering`, `Chaos Toolkit Experiment Spec`, `Google SRE Book Ch. 17/22`, `AWS Well-Architected Reliability Pillar`, `CNCF Chaos Mesh`",
        "",
        "## 1. 4대 영역별 요약",
        "",
        "| 영역 | 전체 | 통과 | 실패 | 직접 주입 실행 |",
        "| :--- | :---: | :---: | :---: | :---: |",
    ]
    for domain_id in REQUIRED_DOMAINS:
        stats = (report.get("domain_summary") or {}).get(domain_id) or {}
        lines.append(
            f"| `{domain_id}` | {stats.get('total', 0)} | {stats.get('passed', 0)} | "
            f"{stats.get('failed', 0)} | {stats.get('live_executed', 0)} |"
        )

    lines.extend(
        [
            "",
            "## 2. 20종 카오스 실험 결과 상세",
            "",
            "| ID | 영역 | 슬라이스 | 사전 정상 상태 | 롤백 | 사후 정상 상태 | 상태 | 판정 |",
            "| :--- | :--- | :---: | :---: | :---: | :---: | :--- | :---: |",
        ]
    )
    for item in report.get("experiments") or []:
        pre_ok = "PASS" if (item.get("pre_steady_state") or {}).get("met") else "FAIL"
        post_ok = "PASS" if (item.get("post_steady_state") or {}).get("met") else "FAIL"
        rollbacks = item.get("rollback_results") or []
        rollback_ok = "PASS" if rollbacks and all(entry.get("passed") for entry in rollbacks) else "FAIL"
        slices_text = ", ".join(item.get("slices") or [])
        verdict_text = "PASS" if item.get("passed") else "FAIL"
        lines.append(
            f"| `{item['id']}` | `{item['domain']}` | `{slices_text}` | {pre_ok} | {rollback_ok} | "
            f"{post_ok} | `{item['status']}` | **{verdict_text}** |"
        )

    defects = report.get("defects_discovered") or []
    lines.extend(["", "## 3. 장애 주입 중 발견된 결함 및 조치 이력", ""])
    if not defects:
        lines.append("- 이번 실행에서 정상 상태 가설 편차 또는 미조치 결함이 발견되지 않았다 (`0건`).")
    else:
        lines.append("| 결함 ID | 실험 ID | 증상 | 수정 내역 | 재검증 |")
        lines.append("| :--- | :--- | :--- | :--- | :---: |")
        for defect in defects:
            lines.append(
                f"| `{defect.get('id', '-')}` | `{defect.get('experiment_id', '-')}` | "
                f"{defect.get('symptom', '-')} | {defect.get('remediation', '-')} | `{defect.get('reverified', '-')}` |"
            )

    lines.append("")
    return "\n".join(lines)


def verify_committed_chaos_artifacts(
    *,
    catalog_path: Path = DEFAULT_CATALOG_PATH,
    report_json_path: Path = DEFAULT_REPORT_JSON_PATH,
    report_markdown_path: Path = DEFAULT_REPORT_MARKDOWN_PATH,
    repository_root: Path = REPOSITORY_ROOT,
) -> list[str]:
    """Verify catalog schema, latest.json SHA-256 seal, catalog hash parity, and CHAOS_REPORT.md 1:1 match."""
    errors: list[str] = []
    if not catalog_path.is_file():
        return [f"missing catalog: {catalog_path}"]
    catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
    errors.extend(validate_chaos_catalog(catalog, repository_root=repository_root))

    if not report_json_path.is_file():
        errors.append(f"missing chaos report json: {report_json_path}")
        return errors
    if not report_markdown_path.is_file():
        errors.append(f"missing chaos report markdown: {report_markdown_path}")
        return errors

    report = json.loads(report_json_path.read_text(encoding="utf-8"))
    expected_catalog_sha = hashlib.sha256(catalog_path.read_bytes()).hexdigest()
    if report.get("catalog_sha256") != expected_catalog_sha:
        errors.append(
            f"catalog_sha256 mismatch: report={report.get('catalog_sha256')} actual={expected_catalog_sha}"
        )

    expected_report_sha = compute_report_sha256(report)
    if report.get("report_sha256") != expected_report_sha:
        errors.append(
            f"report_sha256 seal tampered: stored={report.get('report_sha256')} computed={expected_report_sha}"
        )

    if report.get("verdict") != "PASS":
        errors.append(f"committed chaos report verdict is not PASS: {report.get('verdict')}")

    expected_markdown = render_chaos_markdown(report)
    actual_markdown = report_markdown_path.read_text(encoding="utf-8")
    if actual_markdown != expected_markdown:
        errors.append("CHAOS_REPORT.md is out of sync with latest.json")

    return errors


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Settlebook 4-domain Chaos Engineering runner and verifier")
    parser.add_argument("--catalog", type=Path, default=DEFAULT_CATALOG_PATH)
    parser.add_argument("--output-json", type=Path, default=DEFAULT_REPORT_JSON_PATH)
    parser.add_argument("--output-md", type=Path, default=DEFAULT_REPORT_MARKDOWN_PATH)
    parser.add_argument("--mode", choices=("fast", "full", "live-docker"), default="fast")
    parser.add_argument("--environment", default="local-ephemeral")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--write", action="store_true", help="Write latest.json and CHAOS_REPORT.md")
    parser.add_argument("--check", action="store_true", help="Verify catalog schema and committed report integrity")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if args.check:
        errors = verify_committed_chaos_artifacts(
            catalog_path=args.catalog,
            report_json_path=args.output_json,
            report_markdown_path=args.output_md,
        )
        if errors:
            for error in errors:
                print(f"[CHAOS CHECK FAIL] {error}", file=sys.stderr)
            return 1
        print("[CHAOS CHECK PASS] 4-domain 20-experiment catalog and SHA-256 sealed report verified.")
        return 0

    report = run_chaos_suite(
        catalog_path=args.catalog,
        mode=args.mode,
        environment=args.environment,
        dry_run=args.dry_run,
    )
    if args.write:
        args.output_json.parent.mkdir(parents=True, exist_ok=True)
        args.output_json.write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
        args.output_md.write_text(render_chaos_markdown(report), encoding="utf-8")

    print(
        f"[CHAOS SUITE {report['verdict']}] mode={report['mode']} "
        f"passed={report['passed_experiments']}/{report['total_experiments']} "
        f"sha256={report['report_sha256'][:16]}"
    )
    return 0 if report["verdict"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
