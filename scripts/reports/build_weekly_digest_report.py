#!/usr/bin/env python3
# ---
# title: scripts.reports.build_weekly_digest_report
# description: 운영·검증·카오스 엔지니어링 4대 영역·3대 장애 훈련·주간 리뷰·오픈 이슈/보안 경보를 단일 파일로 통합하는 주간 다이제스트 생성기
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 주간 운영 리포트, 검증 리포트, 카오스 엔지니어링 20시나리오 결과, 3대 장애 훈련, 주간 리뷰, GitHub 오픈 이슈·보안 경보가
#   여러 문서와 탭에 흩어져 있어 매주 한눈에 점검하기 어려우므로, 제목 'settlebook 주간 운영 리포트 및 이슈' 단일 파일로 통합해야 한다.
# [동작] 입력: OPS_REPORT/raw JSON, VERIFICATION_REPORT/facts.v1.json, chaos-engineering/latest.json,
#   outage-drills/latest.json, reviews/LATEST.md, GitHub 오픈 이슈·PR·보안 경보 JSON(라이브 또는 스냅샷) ->
#   처리: 섹션별 핵심 지표·판정·조치 필요 항목 추출 -> 출력: 통합 단일 Markdown 파일 및 HTML 본문 파일.
# [확인] python3 scripts/reports/build_weekly_digest_report.py --output-md /tmp/digest.md --output-html /tmp/digest.html 및
#   python3 -m unittest scripts/reports/test_weekly_email_digest.py -v로 검증한다.
# [한계] GitHub REST API 호출 시 GITHUB_TOKEN이 없거나 오프라인 환경이면 오픈 이슈/경보 섹션을 미조회로 표기하고 나머지 커밋 정본을 통합한다.

"""Build a single consolidated weekly report ('settlebook 주간 운영 리포트 및 이슈')."""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import html
import json
import os
import re
import subprocess
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

REPORT_TITLE = "settlebook 주간 운영 리포트 및 이슈"
KST = dt.timezone(dt.timedelta(hours=9))
DEFAULT_REPO_SLUG = "coralstay/settlebook"


def _read_json_safe(path: Path | None) -> dict[str, Any] | list[Any] | None:
    if path is None or not path.is_file():
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return None


def _read_text_safe(path: Path | None) -> str:
    if path is None or not path.is_file():
        return ""
    try:
        return path.read_text(encoding="utf-8")
    except OSError:
        return ""


def _resolve_git_head_sha(repo_root: Path) -> str:
    process = subprocess.run(
        ["git", "rev-parse", "--short=12", "HEAD"],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    if process.returncode == 0 and process.stdout.strip():
        return process.stdout.strip()
    return os.environ.get("GITHUB_SHA", "unknown")[:12]


def _github_api_get(url: str, token: str) -> Any | None:
    request = urllib.request.Request(
        url,
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "settlebook-weekly-digest/1.0",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=10.0) as response:
            return json.loads(response.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, OSError):
        return None


def collect_github_issues_and_alerts(
    repo_slug: str,
    *,
    github_token: str | None = None,
    snapshot_json: Path | None = None,
) -> dict[str, Any]:
    """Collect open issues, open PRs, and security alerts from snapshot file or GitHub API."""
    if snapshot_json is not None and snapshot_json.is_file():
        loaded = _read_json_safe(snapshot_json)
        if isinstance(loaded, dict):
            return loaded

    token = (github_token or os.environ.get("GITHUB_TOKEN") or "").strip()
    if not token:
        return {
            "source": "offline-unavailable",
            "open_issues": [],
            "open_prs": [],
            "dependabot_alerts": None,
            "codeql_alerts": None,
        }

    base = f"https://api.github.com/repos/{repo_slug}"
    raw_items = _github_api_get(f"{base}/issues?state=open&per_page=100", token)
    open_issues: list[dict[str, Any]] = []
    open_prs: list[dict[str, Any]] = []
    if isinstance(raw_items, list):
        for item in raw_items:
            if not isinstance(item, dict):
                continue
            entry = {
                "number": item.get("number"),
                "title": str(item.get("title", "")),
                "labels": [str(lbl.get("name", "")) for lbl in item.get("labels", []) if isinstance(lbl, dict)],
                "created_at": str(item.get("created_at", ""))[:10],
                "html_url": str(item.get("html_url", "")),
            }
            if "pull_request" in item:
                open_prs.append(entry)
            else:
                open_issues.append(entry)

    dep_raw = _github_api_get(f"{base}/dependabot/alerts?state=open&per_page=100", token)
    codeql_raw = _github_api_get(f"{base}/code-scanning/alerts?state=open&per_page=100", token)
    return {
        "source": "github-rest-api",
        "open_issues": open_issues,
        "open_prs": open_prs,
        "dependabot_alerts": len(dep_raw) if isinstance(dep_raw, list) else None,
        "codeql_alerts": len(codeql_raw) if isinstance(codeql_raw, list) else None,
    }


def _extract_markdown_table_rows(markdown_text: str) -> list[list[str]]:
    """Extract data rows from the first markdown summary table."""
    rows: list[list[str]] = []
    in_table = False
    for raw_line in markdown_text.splitlines():
        stripped = raw_line.strip()
        if stripped.startswith("|") and stripped.endswith("|"):
            cells = [cell.strip() for cell in stripped.strip("|").split("|")]
            if all(re.fullmatch(r":?-+:?", cell) for cell in cells):
                in_table = True
                continue
            if in_table:
                rows.append(cells)
        elif in_table:
            break
    return rows


def collect_weekly_digest_data(
    repo_root: Path,
    *,
    repo_slug: str = DEFAULT_REPO_SLUG,
    chaos_json_path: Path | None = None,
    adversarial_llm_json_path: Path | None = None,
    sql_telemetry_json_path: Path | None = None,
    issues_snapshot_path: Path | None = None,
    github_token: str | None = None,
    report_date: str | None = None,
) -> dict[str, Any]:
    """Gather all weekly operational, quality, chaos, LLM red-team, P6Spy SQL, fitness, outage, review, and issue signals."""
    resolved_date = report_date or dt.datetime.now(KST).date().isoformat()
    head_sha = _resolve_git_head_sha(repo_root)

    ops_md = _read_text_safe(repo_root / "docs" / "ops-reports" / "OPS_REPORT.md")
    ops_rows = _extract_markdown_table_rows(ops_md)
    ops_verdict = "PASS" if ("`PASS`" in ops_md and "`FAIL`" not in ops_md) else ("MISSING" if not ops_md else "WARN")

    verify_md = _read_text_safe(repo_root / "docs" / "reports" / "VERIFICATION_REPORT.md")
    verify_rows = _extract_markdown_table_rows(verify_md)
    verify_verdict = (
        "PASS" if ("`PASS`" in verify_md and "`FAIL`" not in verify_md) else ("MISSING" if not verify_md else "WARN")
    )

    chaos_path = chaos_json_path or (repo_root / "docs" / "reports" / "chaos-engineering" / "latest.json")
    chaos_data = _read_json_safe(chaos_path)
    chaos_summary: dict[str, Any] = {
        "available": isinstance(chaos_data, dict),
        "verdict": "MISSING",
        "total": 0,
        "passed": 0,
        "failed": 0,
        "mode": "unknown",
        "by_domain": {},
        "failed_ids": [],
    }
    if isinstance(chaos_data, dict):
        summary_block = chaos_data.get("summary", {})
        experiments = chaos_data.get("experiments", [])
        by_domain: dict[str, dict[str, int]] = {}
        failed_ids: list[str] = []
        if isinstance(experiments, list):
            for exp in experiments:
                if not isinstance(exp, dict):
                    continue
                domain = str(exp.get("domain", "unknown"))
                bucket = by_domain.setdefault(domain, {"passed": 0, "total": 0})
                bucket["total"] += 1
                if str(exp.get("verdict", "")).upper() == "PASS" or exp.get("passed") is True:
                    bucket["passed"] += 1
                else:
                    failed_ids.append(str(exp.get("id", "unknown")))
        chaos_summary = {
            "available": True,
            "verdict": str(chaos_data.get("verdict", "UNKNOWN")),
            "total": int(summary_block.get("total", len(experiments) if isinstance(experiments, list) else 0)),
            "passed": int(summary_block.get("passed", sum(item["passed"] for item in by_domain.values()))),
            "failed": int(summary_block.get("failed", len(failed_ids))),
            "mode": str(chaos_data.get("mode", "fast")),
            "executed_at_utc": str(chaos_data.get("executed_at_utc", "")),
            "by_domain": by_domain,
            "failed_ids": failed_ids,
        }

    outage_data = _read_json_safe(repo_root / "docs" / "reports" / "outage-drills" / "latest.json")
    outage_summary: dict[str, Any] = {
        "available": isinstance(outage_data, dict),
        "verdict": str(outage_data.get("verdict", "MISSING")) if isinstance(outage_data, dict) else "MISSING",
        "executed_at_utc": str(outage_data.get("executed_at_utc", "")) if isinstance(outage_data, dict) else "",
        "drills": outage_data.get("drills", {}) if isinstance(outage_data, dict) else {},
    }

    adversarial_path = adversarial_llm_json_path or (
        repo_root / "docs" / "reports" / "chaos-engineering" / "adversarial-llm" / "latest.json"
    )
    adversarial_data = _read_json_safe(adversarial_path)
    adversarial_summary: dict[str, Any] = {
        "available": isinstance(adversarial_data, dict),
        "execution_status": str(adversarial_data.get("execution_status", "MISSING"))
        if isinstance(adversarial_data, dict)
        else "MISSING",
        "provider": str((adversarial_data.get("provider") or {}).get("name", "none"))
        if isinstance(adversarial_data, dict)
        else "none",
        "summary": adversarial_data.get("summary", {}) if isinstance(adversarial_data, dict) else {},
        "scenarios": adversarial_data.get("scenarios", []) if isinstance(adversarial_data, dict) else [],
        "report_sha256": str(adversarial_data.get("report_sha256", "")) if isinstance(adversarial_data, dict) else "",
    }

    sql_path = sql_telemetry_json_path or (repo_root / "docs" / "reports" / "sql-telemetry" / "latest.json")
    sql_data = _read_json_safe(sql_path)
    sql_telemetry_summary: dict[str, Any] = {
        "available": isinstance(sql_data, dict),
        "summary": sql_data.get("summary", {}) if isinstance(sql_data, dict) else {},
        "privacy_guard": sql_data.get("privacy_guard", {}) if isinstance(sql_data, dict) else {},
        "top_slow_templates": list(sql_data.get("top_slow_templates", []))[:5] if isinstance(sql_data, dict) else [],
        "report_sha256": str(sql_data.get("report_sha256", "")) if isinstance(sql_data, dict) else "",
    }

    fitness_catalog = _read_json_safe(repo_root / "docs" / "specs" / "fitness-functions" / "catalog.json")
    fitness_summary: dict[str, Any] = {
        "available": isinstance(fitness_catalog, dict),
        "total": 0,
        "categories": 0,
        "enforcement_counts": {},
    }
    if isinstance(fitness_catalog, dict):
        ff_items = fitness_catalog.get("fitness_functions", [])
        enf_counts: dict[str, int] = {}
        if isinstance(ff_items, list):
            for ff in ff_items:
                if isinstance(ff, dict):
                    enf = str(ff.get("enforcement", "unknown"))
                    enf_counts[enf] = enf_counts.get(enf, 0) + 1
        fitness_summary = {
            "available": True,
            "total": len(ff_items) if isinstance(ff_items, list) else 0,
            "categories": len(fitness_catalog.get("categories", []))
            if isinstance(fitness_catalog.get("categories"), list)
            else 0,
            "enforcement_counts": dict(sorted(enf_counts.items())),
        }

    review_md = _read_text_safe(repo_root / "docs" / "reviews" / "LATEST.md")
    review_rows = _extract_markdown_table_rows(review_md)

    github_state = collect_github_issues_and_alerts(
        repo_slug,
        github_token=github_token,
        snapshot_json=issues_snapshot_path,
    )

    action_items: list[str] = []
    if ops_verdict != "PASS":
        action_items.append(f"주간 서비스 운영 리포트 상태 확인 필요 (`{ops_verdict}`)")
    if verify_verdict != "PASS":
        action_items.append(f"기계 검증 리포트 상태 확인 필요 (`{verify_verdict}`)")
    if chaos_summary["available"] and chaos_summary["verdict"] != "PASS":
        action_items.append(
            f"카오스 엔지니어링 실패 시나리오 수정 필요: {', '.join(chaos_summary['failed_ids']) or '상세 로그 확인'}"
        )
    if not chaos_summary["available"]:
        action_items.append("카오스 엔지니어링 스냅샷 미존재 — `python3 scripts/verification/run_chaos_suite.py --mode fast` 실행 필요")
    if outage_summary["available"] and outage_summary["verdict"] != "PASS":
        action_items.append(f"3대 장애 복구 훈련 실패 항목 점검 필요 (`{outage_summary['verdict']}`)")
    if adversarial_summary["available"]:
        eligible_adv = [
            s
            for s in adversarial_summary.get("scenarios", [])
            if isinstance(s, dict) and s.get("issue_eligible") is True
        ]
        if eligible_adv:
            action_items.append(
                f"LLM 적대적 카오스('이 시스템이 고장나는 순간') 고위험 미검증 가설 {len(eligible_adv)}건 추적 필요: "
                + ", ".join(str(s.get("scenario_id", "")) for s in eligible_adv[:5])
            )
    if sql_telemetry_summary["available"]:
        privacy = sql_telemetry_summary.get("privacy_guard") or {}
        if privacy.get("sensitive_leak_count", 0) != 0:
            action_items.append("P6Spy SQL 텔레메트리 민감정보 비노출 가드 위반 감지 — 즉시 차단 점검 필요")
    for issue in github_state.get("open_issues", []):
        labels = ", ".join(issue.get("labels", []))
        label_suffix = f" [{labels}]" if labels else ""
        action_items.append(f"오픈 이슈 #{issue.get('number')}: {issue.get('title')}{label_suffix}")
    dep_alerts = github_state.get("dependabot_alerts")
    if isinstance(dep_alerts, int) and dep_alerts > 0:
        action_items.append(f"Dependabot 미해결 보안 경보 {dep_alerts}건 패치 필요")
    codeql_alerts = github_state.get("codeql_alerts")
    if isinstance(codeql_alerts, int) and codeql_alerts > 0:
        action_items.append(f"CodeQL 정적 보안 경보 {codeql_alerts}건 점검 필요")

    overall_verdict = "PASS"
    if (
        ops_verdict == "FAIL"
        or verify_verdict == "FAIL"
        or (chaos_summary["available"] and chaos_summary["verdict"] != "PASS")
        or (isinstance(dep_alerts, int) and dep_alerts > 0)
        or (isinstance(codeql_alerts, int) and codeql_alerts > 0)
    ):
        overall_verdict = "ACTION_REQUIRED"
    elif action_items:
        overall_verdict = "WARN"

    return {
        "title": REPORT_TITLE,
        "repo_slug": repo_slug,
        "report_date_kst": resolved_date,
        "generated_at_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "head_sha": head_sha,
        "overall_verdict": overall_verdict,
        "ops": {"verdict": ops_verdict, "rows": ops_rows},
        "verification": {"verdict": verify_verdict, "rows": verify_rows},
        "chaos": chaos_summary,
        "adversarial_llm": adversarial_summary,
        "sql_telemetry": sql_telemetry_summary,
        "fitness_functions": fitness_summary,
        "outage_drills": outage_summary,
        "weekly_review": {"rows": review_rows},
        "github": github_state,
        "action_items": action_items,
    }


def render_weekly_digest_markdown(data: dict[str, Any]) -> str:
    """Render all weekly report sections into ONE single standalone Markdown document."""
    lines: list[str] = [
        f"# {data['title']}",
        "",
        f"- **저장소**: `{data['repo_slug']}`",
        f"- **리포트 기준일 (KST)**: `{data['report_date_kst']}`",
        f"- **기준 커밋 (`HEAD`)**: `{data['head_sha']}`",
        f"- **종합 판정**: **`{data['overall_verdict']}`**",
        "",
        "## 1. 종합 현황 요약",
        "",
        "| 영역 | 판정 | 핵심 지표 |",
        "| :--- | :---: | :--- |",
        f"| 서비스 운영 (`OPS_REPORT`) | `{data['ops']['verdict']}` | 점검 항목 {len(data['ops']['rows'])}건 |",
        f"| 품질·보안 검증 (`VERIFICATION_REPORT`) | `{data['verification']['verdict']}` | 검증 도구 {len(data['verification']['rows'])}종 |",
        (
            f"| 카오스 엔지니어링 (4대 영역) | `{data['chaos']['verdict']}` | "
            f"{data['chaos']['passed']}/{data['chaos']['total']} 통과 (모드: `{data['chaos']['mode']}`) |"
        ),
        (
            f"| 주간 LLM 적대적 카오스 ('이 시스템이 고장나는 순간') | `{data['adversarial_llm']['execution_status']}` | "
            f"근거 검증 {data['adversarial_llm']['summary'].get('grounded_count', 0)}/{data['adversarial_llm']['summary'].get('total_scenarios', 0)} · "
            f"완화 {data['adversarial_llm']['summary'].get('mitigated_count', 0)} · "
            f"고위험 미검증 {data['adversarial_llm']['summary'].get('issue_eligible_count', 0)}건 |"
        ),
        (
            f"| P6Spy SQL 쿼리 · 4대 이상 징후 리포트 | `{'PASS' if data['sql_telemetry']['available'] else 'MISSING'}` | "
            f"캡처 {data['sql_telemetry']['summary'].get('total_queries', 0)}건 · "
            f"고유 템플릿 {data['sql_telemetry']['summary'].get('unique_templates', 0)}종 · "
            f"민감정보 유출 {data['sql_telemetry']['privacy_guard'].get('sensitive_leak_count', 0)}건 |"
        ),
        (
            f"| 아키텍처 피트니스 함수 단일 정본 | `{'PASS' if data['fitness_functions']['available'] else 'MISSING'}` | "
            f"총 {data['fitness_functions']['total']}종 ({data['fitness_functions']['categories']}개 영역, 5중 근거 계보) |"
        ),
        (
            f"| 3대 장애 복구 훈련 (`Valkey·DB·WAS`) | `{data['outage_drills']['verdict']}` | "
            f"실행 일시 `{data['outage_drills']['executed_at_utc'] or '미기록'}` |"
        ),
        (
            f"| GitHub 이슈 · 풀 리퀘스트 · 보안 경보 | `{data['github']['source']}` | "
            f"이슈 {len(data['github'].get('open_issues', []))}건 · "
            f"PR {len(data['github'].get('open_prs', []))}건 · "
            f"Dependabot {data['github'].get('dependabot_alerts') if data['github'].get('dependabot_alerts') is not None else '미조회'}건 · "
            f"CodeQL {data['github'].get('codeql_alerts') if data['github'].get('codeql_alerts') is not None else '미조회'}건 |"
        ),
        "",
        "## 2. 조치 필요 항목 (Action Items)",
        "",
    ]

    if data["action_items"]:
        for item in data["action_items"]:
            lines.append(f"- {item}")
    else:
        lines.append("- 즉시 조치가 필요한 장애·실패·보안 경보 항목 0건.")

    lines.extend(["", "## 3. 서비스 운영 실측 (`OPS_REPORT`)", ""])
    if data["ops"]["rows"]:
        lines.append("| 운영 점검 영역 | 판정 | 수집 출처 | 실측 수치 |")
        lines.append("| :--- | :---: | :---: | :--- |")
        for row in data["ops"]["rows"]:
            if len(row) >= 5:
                lines.append(f"| {row[0]} | {row[1]} | {row[2]} | {row[4]} |")
    else:
        lines.append("- 운영 리포트 원시 데이터 미수집.")

    lines.extend(["", "## 4. 카오스 엔지니어링 4대 영역 20시나리오 결과", ""])
    if data["chaos"]["available"]:
        lines.append(
            f"- 전체 판정: **`{data['chaos']['verdict']}`** "
            f"(`{data['chaos']['passed']}/{data['chaos']['total']}` 통과, 실패 `{data['chaos']['failed']}`건, 모드 `{data['chaos']['mode']}`)"
        )
        lines.append("")
        lines.append("| 카오스 영역 | 통과 / 전체 |")
        lines.append("| :--- | :---: |")
        for domain, counts in sorted(data["chaos"]["by_domain"].items()):
            lines.append(f"| `{domain}` | `{counts['passed']}/{counts['total']}` |")
        if data["chaos"]["failed_ids"]:
            lines.append("")
            lines.append(f"- 실패 시나리오 ID: `{', '.join(data['chaos']['failed_ids'])}`")
    else:
        lines.append("- 카오스 엔지니어링 결과 JSON 미수집.")

    lines.extend(["", "## 4-2. 주간 LLM 적대적 카오스 ('이 시스템이 고장나는 순간')", ""])
    adv = data["adversarial_llm"]
    if adv["available"]:
        adv_sum = adv.get("summary") or {}
        lines.append(
            f"- 실행 상태: `{adv['execution_status']}` (프로바이더 `{adv['provider']}`, "
            f"근거 검증 `{adv_sum.get('grounded_count', 0)}/{adv_sum.get('total_scenarios', 0)}`, "
            f"환각 격리 `{adv_sum.get('ungrounded_count', 0)}`, "
            f"완화 완료 `{adv_sum.get('mitigated_count', 0)}`, "
            f"고위험 미검증 `{adv_sum.get('issue_eligible_count', 0)}`, "
            f"SHA-256 `{adv['report_sha256'][:16]}`)"
        )
        lines.append("")
        lines.append("| ID | 심각도 | 페르소나 | 근거 | 상태 | 제목 |")
        lines.append("| :--- | :---: | :--- | :---: | :---: | :--- |")
        for sc in adv.get("scenarios", [])[:12]:
            if isinstance(sc, dict):
                safe_title = str(sc.get("title", "")).replace("|", "\\|")
                lines.append(
                    f"| `{sc.get('scenario_id')}` | `{sc.get('severity')}` | `{sc.get('persona')}` | "
                    f"`{sc.get('grounding_status')}` | `{sc.get('verification_status')}` | {safe_title} |"
                )
    else:
        lines.append("- 주간 LLM 적대적 카오스 스냅샷 미수집.")

    lines.extend(["", "## 4-3. P6Spy SQL 쿼리 · 4대 이상 징후 리포트 (바인딩 파라미터 비노출)", ""])
    sql_tel = data["sql_telemetry"]
    if sql_tel["available"]:
        s_sum = sql_tel.get("summary") or {}
        by_type = s_sum.get("by_query_type") or {}
        by_anom = s_sum.get("by_anomaly_kind") or {}
        lines.append(
            f"- 총 캡처 SQL `{s_sum.get('total_queries', 0)}`건 (고유 템플릿 `{s_sum.get('unique_templates', 0)}`종, "
            f"SELECT `{by_type.get('SELECT', 0)}` / CUD `{by_type.get('CUD', 0)}` / RLS_PLUMBING `{by_type.get('RLS_PLUMBING', 0)}`, "
            f"P95 `{s_sum.get('p95_ms', 0)}ms` / 최대 `{s_sum.get('max_ms', 0)}ms`, "
            f"민감정보 유출 `{sql_tel['privacy_guard'].get('sensitive_leak_count', 0)}`건, "
            f"SHA-256 `{sql_tel['report_sha256'][:16]}`)"
        )
        if by_anom:
            anom_text = ", ".join(f"`{k}`={v}" for k, v in sorted(by_anom.items()))
            lines.append(f"- 4대 이상 징후 집계: {anom_text}")
        if sql_tel.get("top_slow_templates"):
            lines.append("")
            lines.append("| `sqlHash` | 유형 | 호출 | 최대(ms) | 테이블 | 이상 징후 |")
            lines.append("| :--- | :---: | ---: | ---: | :--- | :--- |")
            for tpl in sql_tel["top_slow_templates"][:5]:
                tbls = ", ".join(tpl.get("tables", [])) or "-"
                anoms = ", ".join(f"{k}:{v}" for k, v in (tpl.get("anomalies") or {}).items()) or "NONE"
                lines.append(
                    f"| `{tpl.get('sql_hash')}` | `{tpl.get('query_type')}` | `{tpl.get('execution_count')}` | "
                    f"`{tpl.get('max_ms')}` | `{tbls}` | `{anoms}` |"
                )
    else:
        lines.append("- P6Spy SQL 텔레메트리 리포트 미수집.")

    lines.extend(["", "## 5. 3대 장애 복구 훈련 (`Valkey · PostgreSQL 18 · WAS`)", ""])
    if data["outage_drills"]["available"]:
        lines.append("| 장애 대상 | 통과 여부 | 핵심 복구 지표 |")
        lines.append("| :--- | :---: | :--- |")
        for drill_name, detail in sorted(data["outage_drills"]["drills"].items()):
            if not isinstance(detail, dict):
                continue
            passed_str = "PASS" if detail.get("passed") else "FAIL"
            discrepancy = detail.get("reconciliation_discrepancy_krw", "n/a")
            elapsed = detail.get("drain_elapsed_seconds")
            metric = f"대사 차액 {discrepancy}원"
            if elapsed is not None:
                metric += f" · 드레인 {elapsed}s"
            lines.append(f"| `{drill_name}` | `{passed_str}` | {metric} |")
    else:
        lines.append("- 3대 장애 훈련 결과 미수집.")

    lines.extend(["", "## 6. 품질 · 보안 기계 검증 실측 (`VERIFICATION_REPORT`) 및 피트니스 함수 정본", ""])
    ff_info = data["fitness_functions"]
    if ff_info["available"]:
        enf_str = ", ".join(f"`{k}`={v}" for k, v in sorted(ff_info["enforcement_counts"].items()))
        lines.append(
            f"- **아키텍처 피트니스 함수 단일 정본 (`docs/specs/fitness-functions/README.md`)**: "
            f"총 `{ff_info['total']}`종 (`{ff_info['categories']}`개 영역, 집행 분포: {enf_str})"
        )
        lines.append("")
    if data["verification"]["rows"]:
        lines.append("| 검증 항목 | 판정 | 기계 추출 실측 수치 |")
        lines.append("| :--- | :---: | :--- |")
        for row in data["verification"]["rows"]:
            if len(row) >= 3:
                lines.append(f"| {row[0]} | {row[1]} | {row[2]} |")
    else:
        lines.append("- 검증 리포트 미수집.")

    lines.extend(["", "## 7. 오픈 이슈 · 풀 리퀘스트 · 보안 경보", ""])
    open_issues = data["github"].get("open_issues", [])
    open_prs = data["github"].get("open_prs", [])
    if open_issues:
        lines.append("### 7-1. 오픈 이슈")
        lines.append("")
        for issue in open_issues:
            labels = ", ".join(issue.get("labels", [])) or "-"
            lines.append(f"- #{issue['number']} [{labels}] {issue['title']} ({issue['created_at']})")
        lines.append("")
    else:
        lines.append("- 오픈 이슈: `0건`")
        lines.append("")

    if open_prs:
        lines.append("### 7-2. 오픈 풀 리퀘스트")
        lines.append("")
        for pr in open_prs:
            lines.append(f"- PR #{pr['number']}: {pr['title']} ({pr['created_at']})")
        lines.append("")
    else:
        lines.append("- 오픈 풀 리퀘스트: `0건`")
        lines.append("")

    lines.extend(["## 8. 최신 주간 코드 리뷰 인덱스 (`docs/reviews/LATEST.md`)", ""])
    if data["weekly_review"]["rows"]:
        for row in data["weekly_review"]["rows"][:5]:
            lines.append(f"- {' | '.join(row)}")
    else:
        lines.append("- 주간 코드 리뷰 기록 없음.")

    body = "\n".join(lines).rstrip() + "\n"
    digest_sha = hashlib.sha256(body.encode("utf-8")).hexdigest()[:16]
    return body + f"\n---\n- 통합 리포트 SHA-256 (앞 16자리): `{digest_sha}`\n"


def render_weekly_digest_html(data: dict[str, Any], markdown_body: str) -> str:
    """Render a clean, self-contained HTML email body without external asset dependencies."""
    verdict = html.escape(str(data["overall_verdict"]))
    badge_bg = "#166534" if verdict == "PASS" else ("#92400e" if verdict == "WARN" else "#991b1b")

    action_items_html = (
        "".join(f"<li>{html.escape(item)}</li>" for item in data["action_items"])
        if data["action_items"]
        else "<li>즉시 조치가 필요한 장애·실패·보안 경보 항목 0건.</li>"
    )
    chaos = data["chaos"]
    chaos_rows_html = "".join(
        f"<tr><td style='padding:6px 10px;border:1px solid #d1d5db;'><code>{html.escape(domain)}</code></td>"
        f"<td style='padding:6px 10px;border:1px solid #d1d5db;text-align:center;'>{counts['passed']}/{counts['total']}</td></tr>"
        for domain, counts in sorted(chaos.get("by_domain", {}).items())
    )
    if not chaos_rows_html:
        chaos_rows_html = "<tr><td colspan='2' style='padding:6px 10px;border:1px solid #d1d5db;'>카오스 스냅샷 미수집</td></tr>"

    escaped_markdown = html.escape(markdown_body)
    return (
        "<!DOCTYPE html>\n"
        "<html lang='ko'>\n"
        "<head><meta charset='utf-8'><title>"
        f"{html.escape(data['title'])}"
        "</title></head>\n"
        "<body style='font-family:-apple-system,BlinkMacSystemFont,Segoe UI,sans-serif;color:#111827;line-height:1.55;max-width:860px;margin:0 auto;padding:20px;'>\n"
        f"<h1 style='font-size:20px;margin:0 0 8px 0;'>{html.escape(data['title'])}</h1>\n"
        f"<p style='margin:0 0 16px 0;color:#4b5563;font-size:13px;'>저장소: <code>{html.escape(data['repo_slug'])}</code> · "
        f"기준일(KST): <code>{html.escape(data['report_date_kst'])}</code> · "
        f"커밋: <code>{html.escape(data['head_sha'])}</code> · "
        f"<span style='display:inline-block;padding:2px 8px;border-radius:4px;background:{badge_bg};color:#ffffff;font-weight:700;'>{verdict}</span></p>\n"
        "<h2 style='font-size:16px;border-bottom:1px solid #e5e7eb;padding-bottom:4px;'>조치 필요 항목</h2>\n"
        f"<ul style='margin:8px 0 16px 20px;padding:0;'>{action_items_html}</ul>\n"
        "<h2 style='font-size:16px;border-bottom:1px solid #e5e7eb;padding-bottom:4px;'>카오스 엔지니어링 4대 영역 요약</h2>\n"
        f"<p style='margin:6px 0;font-size:13px;'>판정: <strong>{html.escape(str(chaos['verdict']))}</strong> "
        f"({chaos['passed']}/{chaos['total']} 통과, 실패 {chaos['failed']}건)</p>\n"
        "<table style='border-collapse:collapse;width:100%;font-size:13px;margin-bottom:16px;'>"
        "<thead><tr style='background:#f3f4f6;'><th style='padding:6px 10px;border:1px solid #d1d5db;text-align:left;'>영역</th>"
        "<th style='padding:6px 10px;border:1px solid #d1d5db;text-align:center;'>통과/전체</th></tr></thead>"
        f"<tbody>{chaos_rows_html}</tbody></table>\n"
        "<h2 style='font-size:16px;border-bottom:1px solid #e5e7eb;padding-bottom:4px;'>통합 리포트 전문 (단일 첨부 파일 동일)</h2>\n"
        f"<pre style='white-space:pre-wrap;background:#f9fafb;border:1px solid #e5e7eb;padding:12px;border-radius:6px;font-size:12px;'>{escaped_markdown}</pre>\n"
        "</body>\n</html>\n"
    )


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Build ONE consolidated weekly operational, chaos, verification, and issues report."
    )
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--repo-slug", type=str, default=DEFAULT_REPO_SLUG)
    parser.add_argument("--chaos-json", type=Path, default=None, help="Optional fresh chaos latest.json path")
    parser.add_argument("--adversarial-llm-json", type=Path, default=None, help="Optional adversarial LLM latest.json path")
    parser.add_argument("--sql-telemetry-json", type=Path, default=None, help="Optional P6Spy SQL telemetry latest.json path")
    parser.add_argument("--issues-json", type=Path, default=None, help="Optional pre-fetched GitHub issues/alerts JSON")
    parser.add_argument("--report-date", type=str, default=None, help="Override KST date (YYYY-MM-DD)")
    parser.add_argument("--output-md", type=Path, required=True, help="Output consolidated Markdown path")
    parser.add_argument("--output-html", type=Path, default=None, help="Optional output HTML email body path")
    parser.add_argument("--output-json", type=Path, default=None, help="Optional structured digest JSON path")
    parser.add_argument("--step-summary", type=Path, default=None, help="Optional GITHUB_STEP_SUMMARY path")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    data = collect_weekly_digest_data(
        args.repo_root.resolve(),
        repo_slug=args.repo_slug,
        chaos_json_path=args.chaos_json,
        adversarial_llm_json_path=args.adversarial_llm_json,
        sql_telemetry_json_path=args.sql_telemetry_json,
        issues_snapshot_path=args.issues_json,
        report_date=args.report_date,
    )
    markdown_body = render_weekly_digest_markdown(data)
    html_body = render_weekly_digest_html(data, markdown_body)

    args.output_md.parent.mkdir(parents=True, exist_ok=True)
    args.output_md.write_text(markdown_body, encoding="utf-8")

    if args.output_html is not None:
        args.output_html.parent.mkdir(parents=True, exist_ok=True)
        args.output_html.write_text(html_body, encoding="utf-8")

    if args.output_json is not None:
        args.output_json.parent.mkdir(parents=True, exist_ok=True)
        args.output_json.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    if args.step_summary is not None:
        args.step_summary.parent.mkdir(parents=True, exist_ok=True)
        with args.step_summary.open("a", encoding="utf-8") as handle:
            handle.write(markdown_body + "\n")

    print(
        f"[WEEKLY DIGEST BUILT] verdict={data['overall_verdict']} date={data['report_date_kst']} "
        f"md={args.output_md} action_items={len(data['action_items'])}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
