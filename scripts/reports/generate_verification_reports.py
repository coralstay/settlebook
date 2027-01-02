#!/usr/bin/env python3
# ---
# title: scripts/reports/generate_verification_reports
# description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON/SARIF)을 수집·파싱해 실측 리포트를 생성하는 CLI'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2027-01-02'
# ---
# [왜] 테스트·ArchUnit·JaCoCo·PIT·Trivy·gitleaks·Terraform·비용 가드레일 수치를 수작업으로 옮겨 적을 때 생기는 문서 불일치를 원천 차단한다.
# [동작] Gradle 산출물(JUnit/JaCoCo/PIT XML) 또는 공식 GitHub Actions 아티팩트와 로컬 보안·인프라 도구(gitleaks/Trivy/Terraform/비용 가드/actionlint/source-header)의
#        원시 출력을 docs/reports/raw/에 저장하고, 원시 파일만 기계 파싱해 summary.json과 VERIFICATION_REPORT.md(및 GitHub Step Summary)를 생성한다.
# [확인] python3 scripts/reports/generate_verification_reports.py --check 실행 및 GitHub Actions ci.yml 통과로 SHA-256 무결성과 파싱 정확도를 검증한다.
# [한계] 로컬에 JDK 25·Docker 데몬이 없는 환경에서는 --from-ci-artifacts로 최신 공식 CI 아티팩트를 수집하며, JaCoCo·PIT XML은 ci.yml 실행 시 자동 추출된다.
"""Settlebook 기계 생성 실측 검증 리포트 수집·파싱·검증 CLI."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import time
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

_UTC_TZ = timezone(timedelta(0))

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_OUT_DIR = REPO_ROOT / "docs" / "reports"
BIN_HUB_CANDIDATES = (REPO_ROOT.parent / "bin", REPO_ROOT.parent.parent / "bin")


def resolve_binary(name: str) -> str | None:
    """~/githubs/bin 허브와 시스템 PATH 순으로 실행 파일 절대 경로를 찾는다."""
    for bin_hub in BIN_HUB_CANDIDATES:
        hub_candidate = bin_hub / name
        if hub_candidate.is_file() and os.access(hub_candidate, os.X_OK):
            return str(hub_candidate)
    return shutil.which(name)


def sha256_file(path: Path) -> str:
    """파일의 SHA-256 16진수 해시를 계산한다."""
    return hashlib.sha256(path.read_bytes()).hexdigest()


def strip_repo_root(path: Path) -> None:
    """원시 리포트에 로컬 절대 경로가 남지 않도록 저장소 상대 경로로 정규화한다."""
    prefix = str(REPO_ROOT.resolve()) + "/"
    raw = path.read_text(encoding="utf-8")
    if prefix in raw:
        path.write_text(raw.replace(prefix, ""), encoding="utf-8")


def run_tool(cmd: list[str], *, cwd: Path = REPO_ROOT, timeout: int = 180) -> tuple[int, str, str, float]:
    """외부 검증 도구를 셸 없이 실행하고 종료 코드·출력·소요 시간을 반환한다."""
    start = time.monotonic()
    proc = subprocess.run(
        cmd,
        cwd=str(cwd),
        capture_output=True,
        text=True,
        timeout=timeout,
        check=False,
    )
    return proc.returncode, proc.stdout, proc.stderr, round(time.monotonic() - start, 3)


def git_head_sha() -> str:
    """현재 저장소 HEAD 커밋 해시를 반환한다."""
    git_bin = resolve_binary("git")
    if not git_bin:
        return "unknown"
    rc, out, _err, _elapsed = run_tool([git_bin, "rev-parse", "HEAD"], timeout=10)
    return out.strip() if rc == 0 and out.strip() else "unknown"


def probe_version(binary: str, args: list[str]) -> str:
    """도구 버전 문자열의 첫 유효 줄을 반환한다."""
    rc, out, err, _elapsed = run_tool([binary, *args], timeout=15)
    raw = out if rc == 0 and out.strip() else (out or err)
    for line in raw.splitlines():
        if line.strip():
            return line.strip()[:100]
    return "unknown"


def parse_junit_dir(xml_files: list[Path]) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    """Gradle JUnit XML 파일 목록에서 전체·스위트별 통계를 추출한다."""
    suites: list[dict[str, Any]] = []
    tests = failures = errors = skipped = arch_passed = arch_total = 0
    duration = 0.0
    for xml_path in sorted(xml_files):
        root = ET.parse(xml_path).getroot()
        name = root.attrib.get("name", xml_path.stem).split(".")[-1]
        t = int(root.attrib.get("tests", 0))
        f = int(root.attrib.get("failures", 0))
        e = int(root.attrib.get("errors", 0))
        s = int(root.attrib.get("skipped", 0))
        tm = round(float(root.attrib.get("time", 0.0)), 3)
        tests += t
        failures += f
        errors += e
        skipped += s
        duration += tm
        if name == "ArchitectureBoundaryTest":
            arch_passed = t - f - e
            arch_total = t
        suites.append({
            "suite": name,
            "tests": t,
            "passed": t - f - e - s,
            "failures": f,
            "errors": e,
            "skipped": s,
            "time_s": tm,
            "file": xml_path.name,
            "sha256": sha256_file(xml_path),
        })
    totals = {
        "suites": len(suites),
        "tests": tests,
        "passed": tests - failures - errors - skipped,
        "failures": failures,
        "errors": errors,
        "skipped": skipped,
        "duration_s": round(duration, 2),
        "archunit_passed": arch_passed,
        "archunit_total": arch_total,
    }
    return totals, suites


def parse_jacoco_xml(path: Path) -> dict[str, Any]:
    """JaCoCo XML 원시 리포트에서 전체 줄·분기 커버리지를 추출한다."""
    root = ET.parse(path).getroot()
    counters: dict[str, tuple[int, int]] = {}
    for counter in root.findall("counter"):
        ctype = counter.attrib.get("type", "")
        missed = int(counter.attrib.get("missed", 0))
        covered = int(counter.attrib.get("covered", 0))
        counters[ctype] = (covered, covered + missed)

    def pct(key: str) -> tuple[int, int, float]:
        cov, tot = counters.get(key, (0, 0))
        return cov, tot, round((cov / tot * 100.0) if tot else 0.0, 2)

    line_cov, line_tot, line_pct = pct("LINE")
    branch_cov, branch_tot, branch_pct = pct("BRANCH")
    return {
        "lines_covered": line_cov,
        "lines_total": line_tot,
        "line_percent": line_pct,
        "branches_covered": branch_cov,
        "branches_total": branch_tot,
        "branch_percent": branch_pct,
    }


def parse_pitest_xml(path: Path) -> dict[str, Any]:
    """PIT mutations.xml 원시 리포트에서 생성·사멸·생존·미커버 변이 통계를 추출한다."""
    root = ET.parse(path).getroot()
    total = killed = survived = no_cov = 0
    for mut in root.findall("mutation"):
        total += 1
        status = mut.attrib.get("status", "")
        detected = mut.attrib.get("detected", "false").lower() == "true"
        if detected or status in {"KILLED", "TIMED_OUT"}:
            killed += 1
        elif status == "NO_COVERAGE":
            no_cov += 1
        else:
            survived += 1
    score = round((killed / total * 100.0) if total else 0.0, 2)
    return {
        "generated_mutations": total,
        "killed_mutations": killed,
        "survived_mutations": survived,
        "no_coverage_mutations": no_cov,
        "mutation_coverage_percent": score,
    }


def parse_vitest_json(path: Path) -> dict[str, Any]:
    """Vitest --reporter=json 원시 출력에서 프론트엔드 테스트 통계를 추출한다."""
    data = json.loads(path.read_text(encoding="utf-8"))
    return {
        "tests": int(data.get("numTotalTests", 0)),
        "passed": int(data.get("numPassedTests", 0)),
        "failed": int(data.get("numFailedTests", 0)),
        "suites": int(data.get("numTotalTestSuites", 0)),
    }


def parse_trivy_config_json(path: Path) -> dict[str, Any]:
    """Trivy config JSON 원시 출력에서 통과·심각도별 오설정 건수를 집계한다."""
    data = json.loads(path.read_text(encoding="utf-8"))
    counts = {"CRITICAL": 0, "HIGH": 0, "MEDIUM": 0, "LOW": 0}
    passed = 0
    for result in data.get("Results") or []:
        summary = result.get("MisconfSummary") or {}
        passed += int(summary.get("Successes", 0))
        for misconf in result.get("Misconfigurations") or []:
            sev = str(misconf.get("Severity", "")).upper()
            if sev in counts:
                counts[sev] += 1
    return {
        "passed_checks": passed,
        "critical": counts["CRITICAL"],
        "high": counts["HIGH"],
        "medium": counts["MEDIUM"],
        "low": counts["LOW"],
    }


def _make_entry(
    tool_id: str,
    title: str,
    version: str,
    command: str,
    raw_path: Path,
    rc: int,
    elapsed_s: float,
    metrics: dict[str, Any],
    passed: bool,
) -> dict[str, Any]:
    strip_repo_root(raw_path)
    return {
        "id": tool_id,
        "title": title,
        "version": version,
        "command": command,
        "status": "PASS" if passed else "FAIL",
        "exit_code": rc,
        "elapsed_s": elapsed_s,
        "raw_file": str(raw_path.relative_to(REPO_ROOT)),
        "sha256": sha256_file(raw_path),
        "metrics": metrics,
    }


def collect_local_security_and_infra(raw_dir: Path) -> list[dict[str, Any]]:
    """로컬에서 실행 가능한 보안·인프라·비용·워크플로 검증 도구의 원시 JSON을 수집한다."""
    entries: list[dict[str, Any]] = []

    gl_bin = resolve_binary("gitleaks")
    if gl_bin:
        out_path = raw_dir / "gitleaks.json"
        cmd = [
            gl_bin, "detect", "--source", ".", "--no-git", "--redact",
            "--config", ".gitleaks.toml", "--report-format", "json", "--report-path", str(out_path),
        ]
        rc, _out, _err, elapsed = run_tool(cmd)
        if not out_path.exists():
            out_path.write_text("[]\n", encoding="utf-8")
        items = json.loads(out_path.read_text(encoding="utf-8"))
        findings = len(items) if isinstance(items, list) else 0
        entries.append(_make_entry(
            "gitleaks", "비밀 키 유출 감사 (gitleaks)", probe_version(gl_bin, ["version"]),
            "gitleaks detect --source . --no-git --redact --config .gitleaks.toml --report-format json",
            out_path, rc, elapsed, {"findings": findings}, rc == 0 and findings == 0,
        ))

    trivy_bin = resolve_binary("trivy")
    if trivy_bin:
        out_path = raw_dir / "trivy-config.json"
        cmd = [
            trivy_bin, "config", "--format", "json", "--output", str(out_path),
            "--exit-code", "1", "--severity", "HIGH,CRITICAL",
            "--skip-dirs", "references", "--skip-dirs", "docs/reports",
            "--skip-dirs", "infra/terraform/.terraform", "--skip-dirs", "frontend/node_modules", ".",
        ]
        rc, _out, _err, elapsed = run_tool(cmd)
        metrics = parse_trivy_config_json(out_path)
        entries.append(_make_entry(
            "trivy_config", "인프라·Helm·Dockerfile 보안 감사 (Trivy config)", probe_version(trivy_bin, ["--version"]),
            "trivy config --format json --severity HIGH,CRITICAL --exit-code 1 .",
            out_path, rc, elapsed, metrics, rc == 0 and metrics["critical"] == 0 and metrics["high"] == 0,
        ))

    tf_bin = resolve_binary("terraform")
    if tf_bin:
        init_rc, _o, _e, _el = run_tool([tf_bin, "-chdir=infra/terraform", "init", "-backend=false", "-input=false"], timeout=60)
        if init_rc == 0:
            out_path = raw_dir / "terraform-validate.json"
            rc, stdout, _err, elapsed = run_tool([tf_bin, "-chdir=infra/terraform", "validate", "-json"])
            out_path.write_text(stdout.strip() + "\n", encoding="utf-8")
            data = json.loads(out_path.read_text(encoding="utf-8"))
            metrics = {"valid": bool(data.get("valid")), "errors": int(data.get("error_count", 0)), "warnings": int(data.get("warning_count", 0))}
            entries.append(_make_entry(
                "terraform_validate", "GCP Terraform 구성 검증 (terraform validate)", probe_version(tf_bin, ["version"]),
                "terraform -chdir=infra/terraform validate -json",
                out_path, rc, elapsed, metrics, rc == 0 and metrics["valid"],
            ))

    helm_bin = resolve_binary("helm")
    if helm_bin:
        charts = [
            ("settlebook-api", "deploy/helm/settlebook-api", "deploy/helm/settlebook-api/values-prod.yaml"),
            ("external-simulator", "deploy/helm/external-simulator", "deploy/helm/external-simulator/values-prod.yaml"),
            ("settlebook-web", "deploy/helm/settlebook-web", "deploy/helm/settlebook-web/values-prod.yaml"),
        ]
        chart_results: list[dict[str, Any]] = []
        total_elapsed = 0.0
        all_ok = True
        for name, chart_dir, values_file in charts:
            rc, stdout, stderr, elapsed = run_tool([helm_bin, "lint", chart_dir, "-f", values_file])
            total_elapsed += elapsed
            ok = rc == 0
            all_ok = all_ok and ok
            chart_results.append({"chart": name, "exit_code": rc, "ok": ok, "stdout": stdout.strip(), "stderr": stderr.strip()})
        out_path = raw_dir / "helm-lint.json"
        out_path.write_text(json.dumps({"charts": chart_results}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        passed_charts = sum(1 for c in chart_results if c["ok"])
        entries.append(_make_entry(
            "helm_lint", "Helm 프로덕션 차트 린트 (helm lint)", probe_version(helm_bin, ["version", "--short"]),
            "helm lint deploy/helm/{settlebook-api,external-simulator,settlebook-web} -f values-prod.yaml",
            out_path, 0 if all_ok else 1, round(total_elapsed, 3),
            {"total": len(chart_results), "passed": passed_charts, "failed": len(chart_results) - passed_charts},
            all_ok,
        ))

    py_bin = resolve_binary("python3")
    if py_bin and (REPO_ROOT / "infra" / "terraform" / "check_cost_guardrails.py").is_file():
        out_path = raw_dir / "cost-guardrails.json"
        rc, stdout, stderr, elapsed = run_tool([py_bin, "infra/terraform/check_cost_guardrails.py"])
        out_path.write_text(json.dumps({"exit_code": rc, "stdout": stdout.strip(), "stderr": stderr.strip()}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        entries.append(_make_entry(
            "cost_guardrails", "오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)", "python3 stdlib",
            "python3 infra/terraform/check_cost_guardrails.py",
            out_path, rc, elapsed, {"exit_code": rc, "message": stdout.strip()}, rc == 0,
        ))

    al_bin = resolve_binary("actionlint")
    if al_bin:
        out_path = raw_dir / "actionlint.json"
        rc, stdout, _err, elapsed = run_tool([al_bin, "-format", "{{json .}}"])
        out_path.write_text((stdout.strip() or "[]") + "\n", encoding="utf-8")
        errs = len(json.loads(out_path.read_text(encoding="utf-8")))
        entries.append(_make_entry(
            "actionlint", "GitHub Actions 워크플로 검사 (actionlint)", probe_version(al_bin, ["-version"]),
            "actionlint -format '{{json .}}'",
            out_path, rc, elapsed, {"errors": errs}, rc == 0 and errs == 0,
        ))

    sh_bin = resolve_binary("source-header")
    if sh_bin:
        out_path = raw_dir / "source-header.json"
        rc, stdout, stderr, elapsed = run_tool([sh_bin, "lint", "--strict", "."])
        out_path.write_text(json.dumps({"exit_code": rc, "stdout": stdout.strip(), "stderr": stderr.strip()}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        entries.append(_make_entry(
            "source_header", "소스·문서 4절 헤더 정합성 (source-header)", "source-header --strict",
            "source-header lint --strict .",
            out_path, rc, elapsed, {"exit_code": rc}, rc == 0,
        ))

    return entries


def collect_backend_reports(
    raw_dir: Path,
    *,
    ci_artifacts_dir: Path | None,
    ci_meta_path: Path | None,
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Gradle 빌드 디렉터리 또는 공식 CI 아티팩트에서 JUnit·JaCoCo·PIT 원시 XML을 수집한다."""
    entries: list[dict[str, Any]] = []
    junit_dst = raw_dir / "junit"

    xml_sources = sorted((REPO_ROOT / "backend").glob("*/build/test-results/test/TEST-*.xml"))
    source_label = "local Gradle build"
    if not xml_sources and ci_artifacts_dir:
        for subdir in ("backend-verification-reports", "backend-junit-reports"):
            candidate_dir = ci_artifacts_dir / subdir
            if candidate_dir.is_dir():
                xml_sources = sorted(candidate_dir.rglob("TEST-*.xml"))
                if xml_sources:
                    source_label = "GitHub Actions official artifact"
                    break

    suites: list[dict[str, Any]] = []
    if xml_sources:
        if junit_dst.exists():
            shutil.rmtree(junit_dst)
        junit_dst.mkdir(parents=True, exist_ok=True)
        copied: list[Path] = []
        for src in xml_sources:
            dst = junit_dst / src.name
            shutil.copy2(src, dst)
            copied.append(dst)
        totals, suites = parse_junit_dir(copied)
        summary_file = raw_dir / "junit-summary.json"
        summary_file.write_text(json.dumps({"source": source_label, "totals": totals, "suites": suites}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        passed = totals["failures"] == 0 and totals["errors"] == 0 and totals["tests"] > 0
        entries.append(_make_entry(
            "junit_backend", "백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트", f"JUnit 5 ({source_label})",
            "cd backend && ./gradlew check pitest --console=plain",
            summary_file, 0 if passed else 1, totals["duration_s"], totals, passed,
        ))

    jacoco_src: Path | None = REPO_ROOT / "backend" / "settlebook-api" / "build" / "reports" / "jacoco" / "test" / "jacocoTestReport.xml"
    jacoco_label = "JaCoCo 0.8.16 (local)"
    if not jacoco_src.is_file():
        jacoco_src = None
        if ci_artifacts_dir:
            found = list(ci_artifacts_dir.rglob("jacocoTestReport.xml"))
            if found:
                jacoco_src = found[0]
                jacoco_label = "JaCoCo 0.8.16 (GitHub Actions artifact)"
    if jacoco_src and jacoco_src.is_file():
        jacoco_dst = raw_dir / "jacocoTestReport.xml"
        shutil.copy2(jacoco_src, jacoco_dst)
        metrics = parse_jacoco_xml(jacoco_dst)
        entries.append(_make_entry(
            "jacoco", "L9 줄·분기 커버리지 (JaCoCo XML)", jacoco_label,
            "cd backend && ./gradlew :settlebook-api:jacocoTestReport",
            jacoco_dst, 0, 0.0, metrics, metrics["line_percent"] >= 80.0,
        ))

    pit_src: Path | None = REPO_ROOT / "backend" / "settlebook-api" / "build" / "reports" / "pitest" / "mutations.xml"
    pit_label = "PIT 1.19.0 (local)"
    if not pit_src.is_file():
        pit_src = None
        if ci_artifacts_dir:
            found = list(ci_artifacts_dir.rglob("mutations.xml"))
            if found:
                pit_src = found[0]
                pit_label = "PIT 1.19.0 (GitHub Actions artifact)"
    if pit_src and pit_src.is_file():
        pit_dst = raw_dir / "pitest-mutations.xml"
        shutil.copy2(pit_src, pit_dst)
        metrics = parse_pitest_xml(pit_dst)
        entries.append(_make_entry(
            "pitest", "L8 변이 테스트 (PIT mutations.xml)", pit_label,
            "cd backend && ./gradlew :settlebook-api:pitest",
            pit_dst, 0, 0.0, metrics, metrics["mutation_coverage_percent"] >= 80.0,
        ))
    elif ci_meta_path and ci_meta_path.is_file():
        meta_dst = raw_dir / ci_meta_path.name
        shutil.copy2(ci_meta_path, meta_dst)
        meta = json.loads(meta_dst.read_text(encoding="utf-8"))
        pit = meta.get("pitest_ci_log") or {}
        if pit:
            entries.append(_make_entry(
                "pitest", "L8 변이 테스트 (PIT CI 실측 로그)", f"PIT 1.19.0 (CI Run #{meta.get('run_id')})",
                "cd backend && ./gradlew check pitest --console=plain",
                meta_dst, 0, 0.0, pit, float(pit.get("mutation_coverage_percent", 0)) >= 80.0,
            ))

    vitest_src: Path | None = None
    vitest_ver = "Vitest (GitHub Actions artifact)"
    if ci_artifacts_dir:
        found_vt = list(ci_artifacts_dir.rglob("vitest-report.json"))
        if found_vt:
            vitest_src = found_vt[0]
    vitest_dst = raw_dir / "frontend-vitest.json"
    if vitest_src and vitest_src.is_file():
        shutil.copy2(vitest_src, vitest_dst)
        vt_metrics = parse_vitest_json(vitest_dst)
        entries.append(_make_entry(
            "vitest_frontend", "프론트엔드 단위·컴포넌트 테스트 (Vitest)", vitest_ver,
            "cd frontend && npx vitest run --reporter=json --outputFile=vitest-report.json",
            vitest_dst, 0 if vt_metrics["failed"] == 0 else 1, 0.0, vt_metrics, vt_metrics["failed"] == 0 and vt_metrics["tests"] > 0,
        ))
    else:
        npm_bin = resolve_binary("npm")
        frontend_dir = REPO_ROOT / "frontend"
        if npm_bin and (frontend_dir / "node_modules").is_dir():
            rc, _out, _err, elapsed = run_tool(
                [npm_bin, "exec", "--", "vitest", "run", "--reporter=json", f"--outputFile={vitest_dst}"],
                cwd=frontend_dir,
                timeout=120,
            )
            if vitest_dst.is_file():
                vt_metrics = parse_vitest_json(vitest_dst)
                entries.append(_make_entry(
                    "vitest_frontend", "프론트엔드 단위·컴포넌트 테스트 (Vitest)", f"npm {probe_version(npm_bin, ['--version'])}",
                    "cd frontend && npx vitest run --reporter=json --outputFile=../docs/reports/raw/frontend-vitest.json",
                    vitest_dst, rc, elapsed, vt_metrics, rc == 0 and vt_metrics["failed"] == 0,
                ))

    return entries, suites


def format_metrics(tool_id: str, m: dict[str, Any]) -> str:
    """도구별 원시 출력에서 추출한 핵심 수치를 한 줄 문자열로 반환한다."""
    fmt = {
        "junit_backend": lambda x: f"{x['passed']}/{x['tests']} 통과 ({x['suites']} 스위트, ArchUnit {x['archunit_passed']}/{x.get('archunit_total') or x['archunit_passed']}, {x['duration_s']}s)",
        "jacoco": lambda x: f"줄 {x['line_percent']}% ({x['lines_covered']}/{x['lines_total']}) · 분기 {x['branch_percent']}% ({x['branches_covered']}/{x['branches_total']})",
        "pitest": lambda x: f"변이 {x['mutation_coverage_percent']}% ({x['killed_mutations']}/{x['generated_mutations']} 사멸, 미커버 {x.get('no_coverage_mutations', 0)})",
        "vitest_frontend": lambda x: f"{x['passed']}/{x['tests']} 통과 ({x['suites']} 스위트, 실패 {x['failed']})",
        "gitleaks": lambda x: f"비밀 유출 {x['findings']}건",
        "trivy_config": lambda x: f"통과 {x['passed_checks']}건 · CRITICAL {x['critical']} / HIGH {x['high']} / MEDIUM {x['medium']} / LOW {x['low']}",
        "terraform_validate": lambda x: f"valid={x['valid']} (오류 {x['errors']}건, 경고 {x['warnings']}건)",
        "helm_lint": lambda x: f"{x['passed']}/{x['total']} 차트 통과 (실패 {x['failed']})",
        "cost_guardrails": lambda x: f"exit {x['exit_code']} ($10 실부담 가드레일 통과)" if x["exit_code"] == 0 else f"exit {x['exit_code']}",
        "actionlint": lambda x: f"워크플로 오류 {x['errors']}건",
        "source_header": lambda x: f"exit {x['exit_code']} (엄격 모드 위반 0건)" if x["exit_code"] == 0 else f"exit {x['exit_code']}",
    }
    return fmt[tool_id](m) if tool_id in fmt else json.dumps(m, ensure_ascii=False)


def render_markdown(summary: dict[str, Any]) -> str:
    """summary.json으로부터 VERIFICATION_REPORT.md를 결정론적으로 렌더링한다."""
    date_str = str(summary["generated_at_utc"])[:10]
    updated_str = str(summary.get("rendered_date") or date_str)[:10]
    lines = [
        "---",
        "title: verification-report",
        "description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON)을 자동 파싱해 생성한 실측 리포트'",
        "authors: [coralstay]",
        "license: Apache-2.0",
        "status: draft",
        f"created_date: '{date_str}'",
        f"updated_date: '{updated_str}'",
        "---",
        "",
        "# Settlebook 기계 생성 실측 검증 리포트 (Machine-Generated Verification Report)",
        "",
        "> 이 문서는 수작업 전사 없이 [`scripts/reports/generate_verification_reports.py`](../../scripts/reports/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.",
        "",
        "- **리포트 생성 프로그램**: [`scripts/reports/generate_verification_reports.py`](../../scripts/reports/generate_verification_reports.py)",
        "- **자동 실행 워크플로**: [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml)",
        f"- **기준 커밋 (`HEAD`)**: `{summary['git_commit_sha']}`",
        f"- **생성 시각 (`UTC`)**: `{summary['generated_at_utc']}`",
        f"- **전체 판정**: **`{summary['overall_status']}`** (`{summary['passed_tools']}/{summary['total_tools']}` 도구 통과)",
        "- **무결성 검증 명령**: `python3 scripts/reports/generate_verification_reports.py --check`",
        "",
        "## 1. 도구별 기계 실측 결과 요약",
        "",
        "| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |",
        "| :--- | :---: | :--- | :--- | :--- |",
        *[
            f"| **{t['title']}** | `{t['status']}` | {format_metrics(t['id'], t['metrics'])} | [`raw/{Path(t['raw_file']).name}`](./raw/{Path(t['raw_file']).name}) | `{t['sha256'][:16]}...` |"
            for t in summary["tools"]
        ],
    ]
    suites = summary.get("junit_suites") or []
    if suites:
        lines.extend([
            "",
            f"## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`{len(suites)}`개 스위트)",
            "",
            "| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |",
            "| :--- | :---: | ---: | :--- | :--- |",
            *[
                f"| `{s['suite']}` | `{s['passed']}/{s['tests']}` | `{s['time_s']}s` | [`raw/junit/{s['file']}`](./raw/junit/{s['file']}) | `{s['sha256'][:16]}...` |"
                for s in suites
            ],
        ])
    lines.append("")
    return "\n".join(lines)


def verify_existing(out_dir: Path) -> int:
    """저장된 원시 리포트의 SHA-256과 VERIFICATION_REPORT.md 1:1 일치를 검증한다."""
    summary_path = out_dir / "summary.json"
    report_path = out_dir / "VERIFICATION_REPORT.md"
    if not summary_path.is_file() or not report_path.is_file():
        print("[report-check] FAIL: summary.json 또는 VERIFICATION_REPORT.md 누락")
        return 1
    summary = json.loads(summary_path.read_text(encoding="utf-8"))
    for item in summary.get("tools") or []:
        raw_path = REPO_ROOT / item["raw_file"]
        if not raw_path.is_file() or sha256_file(raw_path) != item["sha256"]:
            print(f"[report-check] FAIL: 원시 파일 누락 또는 SHA-256 불일치 ({item['raw_file']})")
            return 1
    for suite in summary.get("junit_suites") or []:
        xml_path = out_dir / "raw" / "junit" / suite["file"]
        if not xml_path.is_file() or sha256_file(xml_path) != suite["sha256"]:
            print(f"[report-check] FAIL: JUnit XML 누락 또는 SHA-256 불일치 ({suite['file']})")
            return 1
    if report_path.read_text(encoding="utf-8") != render_markdown(summary):
        print("[report-check] FAIL: VERIFICATION_REPORT.md 수동 변조 감지")
        return 1
    total_files = len(summary.get("tools") or []) + len(summary.get("junit_suites") or [])
    print(f"[report-check] PASS: {total_files}개 원시 리포트 SHA-256 및 마크다운 1:1 일치")
    return 0


def render_ci_backend_summary() -> str:
    """GitHub Actions backend-verify 잡 종료 직후 JUnit·JaCoCo·PIT XML을 즉시 파싱해 Step Summary 마크다운을 생성한다."""
    lines = ["## Settlebook Backend CI 기계 실측 요약 (JUnit · ArchUnit · JaCoCo · PIT)", ""]
    xml_files = sorted((REPO_ROOT / "backend").glob("*/build/test-results/test/TEST-*.xml"))
    if xml_files:
        totals, _suites = parse_junit_dir(xml_files)
        lines.append(
            f"- **JUnit / ArchUnit**: `{totals['passed']}/{totals['tests']}` 통과 "
            f"(`{totals['suites']}` 스위트, `ArchUnit {totals['archunit_passed']}/{totals.get('archunit_total') or totals['archunit_passed']}`, `{totals['duration_s']}s`)"
        )
    jacoco_xml = REPO_ROOT / "backend" / "settlebook-api" / "build" / "reports" / "jacoco" / "test" / "jacocoTestReport.xml"
    if jacoco_xml.is_file():
        jm = parse_jacoco_xml(jacoco_xml)
        lines.append(
            f"- **JaCoCo 커버리지**: 줄 `{jm['line_percent']}%` (`{jm['lines_covered']}/{jm['lines_total']}`) · "
            f"분기 `{jm['branch_percent']}%` (`{jm['branches_covered']}/{jm['branches_total']}`)"
        )
    pit_xml = REPO_ROOT / "backend" / "settlebook-api" / "build" / "reports" / "pitest" / "mutations.xml"
    if pit_xml.is_file():
        pm = parse_pitest_xml(pit_xml)
        lines.append(
            f"- **PIT 변이 테스트**: `{pm['mutation_coverage_percent']}%` "
            f"(`{pm['killed_mutations']}/{pm['generated_mutations']}` 사멸, 미커버 `{pm['no_coverage_mutations']}`)"
        )
    lines.append("")
    return "\n".join(lines)


def _merge_preserved_tools(out_dir: Path, tools: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """이전 summary.json에서 이번 실행에 도구가 없어 건너뛴 항목 중 원시 파일 SHA-256이 유효한 항목을 보존한다."""
    summary_path = out_dir / "summary.json"
    if not summary_path.is_file():
        return tools
    prev = json.loads(summary_path.read_text(encoding="utf-8"))
    fresh_ids = {t["id"] for t in tools}
    preserved: list[dict[str, Any]] = []
    for item in prev.get("tools") or []:
        if item.get("id") in fresh_ids:
            continue
        raw_path = REPO_ROOT / str(item.get("raw_file") or "")
        if raw_path.is_file() and sha256_file(raw_path) == item.get("sha256"):
            preserved.append(item)
    return [*tools, *preserved]


def _merge_preserved_suites(out_dir: Path, suites: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """이번 실행에 JUnit XML이 없을 때 이전 summary.json과 raw/junit의 SHA-256 일치 스위트를 보존한다."""
    if suites:
        return suites
    summary_path = out_dir / "summary.json"
    if not summary_path.is_file():
        return suites
    prev = json.loads(summary_path.read_text(encoding="utf-8"))
    preserved_suites: list[dict[str, Any]] = []
    for s in prev.get("junit_suites") or []:
        xml_path = out_dir / "raw" / "junit" / str(s.get("file") or "")
        if xml_path.is_file() and sha256_file(xml_path) == s.get("sha256"):
            preserved_suites.append(s)
    return preserved_suites


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Settlebook 기계 생성 실측 검증 리포트 CLI")
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    parser.add_argument("--from-ci-artifacts", type=Path, default=None)
    parser.add_argument("--ci-meta", type=Path, default=None)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--ci-summary", action="store_true")
    parser.add_argument("--step-summary", type=Path, default=None)
    parser.add_argument(
        "--preserve-missing",
        action="store_true",
        help="CI 러너에 없는 로컬 전용 도구(source-header 등)의 기존 SHA-256 검증 항목을 보존",
    )
    args = parser.parse_args(argv)

    if args.ci_summary:
        md = render_ci_backend_summary()
        print(md)
        if args.step_summary:
            with args.step_summary.open("a", encoding="utf-8") as fh:
                fh.write(md + "\n")
        return 0
    if args.check:
        return verify_existing(args.out_dir)

    raw_dir = args.out_dir / "raw"
    raw_dir.mkdir(parents=True, exist_ok=True)
    backend_entries, suites = collect_backend_reports(
        raw_dir, ci_artifacts_dir=args.from_ci_artifacts, ci_meta_path=args.ci_meta,
    )
    local_entries = collect_local_security_and_infra(raw_dir)
    tools = [*backend_entries, *local_entries]
    if args.preserve_missing:
        tools = _merge_preserved_tools(args.out_dir, tools)
        suites = _merge_preserved_suites(args.out_dir, suites)
    passed = sum(1 for t in tools if t["status"] == "PASS")
    overall = "PASS" if tools and passed == len(tools) else "FAIL"
    summary = {
        "schema_version": 1,
        "git_commit_sha": git_head_sha(),
        "generated_at_utc": datetime.now(_UTC_TZ).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "overall_status": overall,
        "passed_tools": passed,
        "total_tools": len(tools),
        "tools": tools,
        "junit_suites": suites,
    }
    (args.out_dir / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    md_text = render_markdown(summary)
    (args.out_dir / "VERIFICATION_REPORT.md").write_text(md_text, encoding="utf-8")
    if args.step_summary:
        with args.step_summary.open("a", encoding="utf-8") as fh:
            fh.write(md_text + "\n")
    print(f"[report] {overall}: {passed}/{len(tools)} tools passed -> {args.out_dir / 'VERIFICATION_REPORT.md'}")
    return 0 if overall == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
