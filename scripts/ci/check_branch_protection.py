#!/usr/bin/env python3
# ---
# title: scripts/ci/check_branch_protection
# description: 'GitHub main 브랜치 보호 설정(필수 상태 검사 8종·enforce_admins·서명·직선 이력·강제 푸시 차단) 및 production 환경 필수 리뷰어 승인 게이트 드리프트를 검증하는 CLI'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2027-01-02'
# ---
# [왜] 워크플로 파일이 완벽해도 GitHub 저장소 설정에서 필수 상태 검사·관리자 적용(enforce_admins)·
#   커밋 서명 강제 또는 production 환경 필수 리뷰어 승인 게이트가 풀려 있으면 우회 병합·무승인 운영 배포가 가능하므로 서버 설정 드리프트를 검증해야 한다.
# [동작] gh api로 대상 저장소의 main 브랜치 보호 JSON과 production 환경 보호 JSON을 조회한 뒤 순수 평가 함수로
#   필수 검사 8종(비용 게이트 포함), strict 최신화, enforce_admins, required_signatures, required_linear_history,
#   강제 푸시/삭제 차단, production required_reviewers >= 1 및 branch_policy를 대조한다.
# [확인] scripts/ci/test_check_branch_protection.py 단위 테스트 및 실제 coralstay/settlebook 라이브 조회로 검증한다.
# [한계] 읽기 전용 감시 도구이며, 보호 규칙 변경은 저장소 관리자 권한으로 별도 적용해야 한다.
"""GitHub main 브랜치 보호 정책 드리프트 점검 CLI."""
from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
from typing import Any

DEFAULT_REPO = "coralstay/settlebook"
DEFAULT_BRANCH = "main"
DEFAULT_PROD_ENV = "production"
EXPECTED_REQUIRED_CHECKS: tuple[str, ...] = (
    "Backend (Java 25, ArchUnit, jOOQ, Testcontainers)",
    "Frontend (Next.js 16, React 19, TypeScript, Playwright)",
    "Infrastructure & Security (Terraform, Helm, Cost Guard, Reports, Trivy)",
    "Secret Scan & Frontend Dependency Audit",
    "IaC, Container CVE Gate, SARIF & CycloneDX SBOM",
    "SonarQube Community Quality Gate (Java 25 + JaCoCo + TypeScript)",
    "Source Header (YAML header + [왜][동작][확인][한계] strict lint)",
    "Terraform Cost Policy & Infracost ($10 Net Cash Gate)",
)


def evaluate_branch_protection(
    protection: dict[str, Any],
    *,
    expected_checks: tuple[str, ...] = EXPECTED_REQUIRED_CHECKS,
) -> dict[str, Any]:
    """GitHub 브랜치 보호 응답 JSON이 필수 보안·품질 정책을 모두 강제하는지 평가한다."""
    failures: list[str] = []

    rsc = protection.get("required_status_checks") or {}
    if not bool(rsc.get("strict")):
        failures.append("required_status_checks.strict가 false입니다(병합 전 main 최신화 미강제).")

    actual_contexts = set(rsc.get("contexts") or [])
    for check in rsc.get("checks") or []:
        if isinstance(check, dict) and check.get("context"):
            actual_contexts.add(str(check["context"]))

    missing_checks = [name for name in expected_checks if name not in actual_contexts]
    if missing_checks:
        failures.append(f"필수 상태 검사 누락({len(missing_checks)}건): {', '.join(missing_checks)}")

    if not bool((protection.get("enforce_admins") or {}).get("enabled")):
        failures.append("enforce_admins.enabled가 false입니다(관리자 우회 병합 허용 상태).")
    if not bool((protection.get("required_signatures") or {}).get("enabled")):
        failures.append("required_signatures.enabled가 false입니다(서명 없는 커밋 허용 상태).")
    if not bool((protection.get("required_linear_history") or {}).get("enabled")):
        failures.append("required_linear_history.enabled가 false입니다(직선 이력 미강제).")
    if bool((protection.get("allow_force_pushes") or {}).get("enabled")):
        failures.append("allow_force_pushes.enabled가 true입니다(강제 푸시 허용 상태).")
    if bool((protection.get("allow_deletions") or {}).get("enabled")):
        failures.append("allow_deletions.enabled가 true입니다(브랜치 삭제 허용 상태).")

    return {
        "overall_status": "FAIL" if failures else "PASS",
        "expected_checks_count": len(expected_checks),
        "actual_checks_count": len(actual_contexts),
        "missing_checks": missing_checks,
        "enforce_admins": bool((protection.get("enforce_admins") or {}).get("enabled")),
        "required_signatures": bool((protection.get("required_signatures") or {}).get("enabled")),
        "required_linear_history": bool((protection.get("required_linear_history") or {}).get("enabled")),
        "strict": bool(rsc.get("strict")),
        "failures": failures,
    }


def evaluate_production_environment(env_data: dict[str, Any]) -> dict[str, Any]:
    """GitHub Environment(production)가 사람 필수 리뷰어 승인 게이트와 브랜치 정책을 강제하는지 평가한다."""
    failures: list[str] = []
    rules = env_data.get("protection_rules") or []
    reviewers_rule = next(
        (r for r in rules if isinstance(r, dict) and r.get("type") == "required_reviewers"),
        None,
    )
    reviewer_logins: list[str] = []
    if reviewers_rule is None:
        failures.append("production 환경에 required_reviewers 보호 규칙이 없습니다(사람 승인 없는 운영 배포 가능).")
    else:
        for entry in reviewers_rule.get("reviewers") or []:
            if isinstance(entry, dict):
                rev = entry.get("reviewer") or {}
                login = rev.get("login") or rev.get("slug") or rev.get("name")
                if login:
                    reviewer_logins.append(str(login))
        if not reviewer_logins:
            failures.append("production 환경 required_reviewers 목록이 비어 있습니다(최소 1명의 승인자 필요).")

    has_branch_policy = any(isinstance(r, dict) and r.get("type") == "branch_policy" for r in rules)
    if not has_branch_policy:
        failures.append("production 환경에 branch_policy(main 브랜치 제한)가 설정되어 있지 않습니다.")

    return {
        "overall_status": "FAIL" if failures else "PASS",
        "environment": str(env_data.get("name") or DEFAULT_PROD_ENV),
        "reviewers": reviewer_logins,
        "has_branch_policy": has_branch_policy,
        "failures": failures,
    }


def fetch_production_environment(repo: str, env_name: str = DEFAULT_PROD_ENV) -> dict[str, Any]:
    """gh api를 사용해 GitHub Environment 보호 설정 JSON을 읽기 전용으로 조회한다."""
    gh_bin = shutil.which("gh")
    if not gh_bin:
        raise RuntimeError("gh CLI를 찾을 수 없습니다.")
    proc = subprocess.run(
        [gh_bin, "api", f"repos/{repo}/environments/{env_name}"],
        stdin=subprocess.DEVNULL,
        capture_output=True,
        text=True,
        encoding="utf-8",
        timeout=30,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"gh api 환경({env_name}) 보호 조회 실패: {proc.stderr.strip()}")
    parsed = json.loads(proc.stdout)
    if not isinstance(parsed, dict):
        raise RuntimeError(f"환경({env_name}) 보호 응답이 JSON 객체가 아닙니다.")
    return parsed


def fetch_branch_protection(repo: str, branch: str) -> dict[str, Any]:
    """gh api를 사용해 GitHub 브랜치 보호 설정 JSON을 읽기 전용으로 조회한다."""
    gh_bin = shutil.which("gh")
    if not gh_bin:
        raise RuntimeError("gh CLI를 찾을 수 없습니다.")
    proc = subprocess.run(
        [gh_bin, "api", f"repos/{repo}/branches/{branch}/protection"],
        stdin=subprocess.DEVNULL,
        capture_output=True,
        text=True,
        encoding="utf-8",
        timeout=30,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"gh api 브랜치 보호 조회 실패: {proc.stderr.strip()}")
    parsed = json.loads(proc.stdout)
    if not isinstance(parsed, dict):
        raise RuntimeError("브랜치 보호 응답이 JSON 객체가 아닙니다.")
    return parsed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="GitHub main 브랜치 및 production 환경 보호 정책 드리프트 점검 도구")
    parser.add_argument("--repo", default=DEFAULT_REPO, help="owner/repo 이름")
    parser.add_argument("--branch", default=DEFAULT_BRANCH, help="점검할 보호 브랜치 이름")
    parser.add_argument("--prod-env", default=DEFAULT_PROD_ENV, help="점검할 운영 GitHub Environment 이름")
    parser.add_argument("--json", action="store_true", help="JSON 형식으로 출력")
    args = parser.parse_args(argv)

    try:
        raw = fetch_branch_protection(args.repo, args.branch)
        env_raw = fetch_production_environment(args.repo, args.prod_env)
    except RuntimeError as exc:
        print(f"[BRANCH PROTECTION ERROR] {exc}", file=sys.stderr)
        return 2

    report = evaluate_branch_protection(raw)
    env_report = evaluate_production_environment(env_raw)
    combined_failures = [*report["failures"], *env_report["failures"]]
    overall_status = "FAIL" if combined_failures else "PASS"
    report["production_environment"] = env_report
    report["failures"] = combined_failures
    report["overall_status"] = overall_status

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    elif overall_status == "PASS":
        reviewers_str = ", ".join(env_report["reviewers"])
        print(
            f"[BRANCH PROTECTION PASS] {args.repo}:{args.branch} — "
            f"필수 검사 {report['expected_checks_count']}종 · strict · enforce_admins · 서명 · 직선 이력 · "
            f"{args.prod_env} 필수 리뷰어({reviewers_str}) 모두 활성"
        )
    else:
        print(f"[BRANCH PROTECTION FAIL] {args.repo}:{args.branch}", file=sys.stderr)
        for item in combined_failures:
            print(f"  - {item}", file=sys.stderr)
    return 0 if overall_status == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
