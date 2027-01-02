#!/usr/bin/env python3
# ---
# title: scripts.reports.generate_sql_telemetry_report
# description: P6Spy 바인딩 파라미터 비노출 JSONL 실행 로그를 집계해 SHA-256 봉인 SQL 쿼리·이상 징후 리포트(latest.json · SQL_QUERY_REPORT.md)를 생성·검증하는 CLI
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] JPA(상태 변경 CUD)·jOOQ(복잡 정산 집계 SELECT)·행 수준 보안 배관(RLS_PLUMBING)이 단일 P6DataSource로 수집된
#   실제 PostgreSQL 18 실행 기록을 사람과 주간 대규모 언어 모델(LLM) SQL 감사관(p6spy-sql-auditor)이 검증할 수 있는
#   단일 봉인 쿼리 리포트로 제공하면서 바인딩 값·개인정보·로컬 홈 경로 유출 0건을 기계적으로 강제해야 한다.
# [동작] 입력: P6Spy JSONL 파일(P6SpySqlObservabilityIntegrationTest 산출물) ->
#   처리: 민감정보·홈 경로 누출 검사, 쿼리 유형별 집계, SQL 템플릿(sqlHash)별 호출 횟수·평균/P95/최대 지연 시간·대상 테이블 집계,
#   4대 이상 징후(SLOW_QUERY·N_PLUS_ONE_SUSPECT·위험 패턴·SQL_EXECUTION_ERROR) 요약 및 SHA-256 봉인 ->
#   출력: docs/reports/sql-telemetry/latest.json 및 SQL_QUERY_REPORT.md(--check 시 1:1 무결성 검증, 위반 시 종료 코드 1).
# [확인] python3 -m unittest scripts/reports/test_generate_sql_telemetry_report.py -v, python3 scripts/reports/generate_sql_telemetry_report.py --check, ruff check, source-header lint.
# [한계] 테스트 컨테이너 실측 JSONL 기반의 스냅샷 집계이며, 운영 Cloud Run 이상 로그 조회는 weekly-adversarial-llm-chaos.yml의 읽기 전용 단계가 병행 보완한다.

"""Parameter-free P6Spy SQL telemetry aggregator, privacy gate, and sealed report generator."""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import math
import os
import re
import subprocess
import sys
import tempfile
from collections import Counter, defaultdict
from collections.abc import Mapping, Sequence
from pathlib import Path
from typing import Any

DEFAULT_OUTPUT_DIR = Path("docs/reports/sql-telemetry")
VALID_QUERY_TYPES: frozenset[str] = frozenset({"SELECT", "CUD", "DDL", "RLS_PLUMBING"})
SENSITIVE_LEAK_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("KOREAN_RRN", re.compile(r"\b\d{6}-[1-4]\d{6}\b")),
    ("BCRYPT_HASH", re.compile(r"\$2[aby]\$\d{2}\$[./A-Za-z0-9]{20,}")),
    ("EMAIL_LITERAL", re.compile(r"'[^']*@[A-Za-z0-9.-]+\.[A-Za-z]{2,}[^']*'")),
    ("LOCAL_HOME_PATH", re.compile(r"/(?:Users|home)/[A-Za-z0-9][A-Za-z0-9._-]*")),
)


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


def _detect_sensitive_leaks(text: str) -> list[str]:
    matched_kinds: list[str] = []
    for pattern_name, compiled in SENSITIVE_LEAK_PATTERNS:
        if compiled.search(text):
            matched_kinds.append(pattern_name)
    return matched_kinds


def _compute_p95(values: Sequence[int]) -> int:
    if not values:
        return 0
    ordered = sorted(values)
    index = max(0, min(len(ordered) - 1, math.ceil(0.95 * len(ordered)) - 1))
    return int(ordered[index])


def _read_head_sha(repo_root: Path) -> str:
    proc = subprocess.run(
        ["git", "rev-parse", "--short=12", "HEAD"],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    return proc.stdout.strip() if proc.returncode == 0 and proc.stdout.strip() else "unknown"


def compute_sql_report_sha256(report: Mapping[str, Any]) -> str:
    """Compute deterministic SHA-256 over the report excluding the self-seal field."""
    sealed_copy = {key: value for key, value in report.items() if key != "report_sha256"}
    canonical = json.dumps(sealed_copy, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def aggregate_p6spy_jsonl(
    raw_jsonl_text: str,
    *,
    head_sha: str,
    source_suite: str = "P6SpySqlObservabilityIntegrationTest",
    generated_at_utc: str | None = None,
) -> dict[str, Any]:
    """Parse parameter-free P6Spy JSONL records, verify privacy invariants, and build sealed summary."""
    input_sha256 = hashlib.sha256(raw_jsonl_text.encode("utf-8")).hexdigest()
    records: list[dict[str, Any]] = []
    leak_violations: list[str] = []

    for line_number, raw_line in enumerate(raw_jsonl_text.splitlines(), start=1):
        stripped = raw_line.strip()
        if not stripped:
            continue
        leaks = _detect_sensitive_leaks(stripped)
        if leaks:
            leak_violations.append(f"line {line_number}: {','.join(leaks)}")
        parsed = json.loads(stripped)
        if not isinstance(parsed, dict):
            raise TypeError(f"JSONL line {line_number} must be a JSON object")
        records.append(parsed)

    if leak_violations:
        raise ValueError("Sensitive literal or home path leak detected in P6Spy JSONL: " + "; ".join(leak_violations[:5]))
    if not records:
        raise ValueError("P6Spy JSONL input contains zero SQL telemetry records")

    query_type_counts: Counter[str] = Counter()
    anomaly_kind_counts: Counter[str] = Counter()
    table_access_counts: Counter[str] = Counter()
    template_buckets: dict[str, dict[str, Any]] = {}
    anomaly_events: list[dict[str, Any]] = []
    all_latencies_ms: list[int] = []

    for record in records:
        query_type = str(record.get("type", "SELECT")).strip().upper()
        if query_type not in VALID_QUERY_TYPES:
            query_type = "SELECT"
        sql_hash = str(record.get("sqlHash", "")).strip() or "unknown"
        elapsed_ms = max(0, int(record.get("ms", 0)))
        prepared_sql = str(record.get("preparedSql", "")).strip()
        tables = [str(table).strip().lower() for table in record.get("tables", []) if str(table).strip()]
        anomalies = [str(kind).strip().upper() for kind in record.get("anomalies", []) if str(kind).strip()]
        sql_state = str(record.get("sqlState", "")).strip()

        query_type_counts[query_type] += 1
        all_latencies_ms.append(elapsed_ms)
        for table_name in tables:
            table_access_counts[table_name] += 1
        for anomaly_kind in anomalies:
            anomaly_kind_counts[anomaly_kind] += 1

        bucket = template_buckets.get(sql_hash)
        if bucket is None:
            bucket = {
                "sql_hash": sql_hash,
                "query_type": query_type,
                "tables": list(dict.fromkeys(tables)),
                "prepared_sql": prepared_sql,
                "latencies_ms": [],
                "anomaly_counts": Counter(),
            }
            template_buckets[sql_hash] = bucket
        bucket["latencies_ms"].append(elapsed_ms)
        for anomaly_kind in anomalies:
            bucket["anomaly_counts"][anomaly_kind] += 1

        if anomalies:
            anomaly_events.append(
                {
                    "sql_hash": sql_hash,
                    "query_type": query_type,
                    "elapsed_ms": elapsed_ms,
                    "request_repeat_count": int(record.get("requestRepeatCount", 1)),
                    "sql_state": sql_state,
                    "tables": tables,
                    "anomalies": anomalies,
                    "prepared_sql": prepared_sql[:320],
                }
            )

    template_summaries: list[dict[str, Any]] = []
    for bucket in template_buckets.values():
        latencies: list[int] = bucket["latencies_ms"]
        template_summaries.append(
            {
                "sql_hash": bucket["sql_hash"],
                "query_type": bucket["query_type"],
                "execution_count": len(latencies),
                "avg_ms": round(sum(latencies) / len(latencies), 2),
                "p95_ms": _compute_p95(latencies),
                "max_ms": max(latencies),
                "tables": bucket["tables"],
                "anomalies": dict(sorted(bucket["anomaly_counts"].items())),
                "prepared_sql": bucket["prepared_sql"],
            }
        )

    top_slow_templates = sorted(
        template_summaries,
        key=lambda item: (-item["max_ms"], -item["p95_ms"], -item["execution_count"], item["sql_hash"]),
    )[:20]
    top_frequent_templates = sorted(
        template_summaries,
        key=lambda item: (-item["execution_count"], -item["max_ms"], item["sql_hash"]),
    )[:20]

    table_access_map: dict[str, list[str]] = defaultdict(list)
    for template in template_summaries:
        for table_name in template["tables"]:
            if template["query_type"] not in table_access_map[table_name]:
                table_access_map[table_name].append(template["query_type"])

    top_tables = [
        {
            "table": table_name,
            "query_count": count,
            "query_types": sorted(table_access_map[table_name]),
        }
        for table_name, count in sorted(table_access_counts.items(), key=lambda pair: (-pair[1], pair[0]))[:25]
    ]

    timestamp_utc = generated_at_utc or dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    report: dict[str, Any] = {
        "schema_version": 1,
        "title": "Settlebook P6Spy SQL 쿼리 · 이상 징후 실측 리포트",
        "generated_at_utc": timestamp_utc,
        "report_date_utc": timestamp_utc[:10],
        "head_sha": head_sha,
        "source_suite": source_suite,
        "input_jsonl_sha256": input_sha256,
        "privacy_guard": {
            "bound_values_excluded": True,
            "string_literals_redacted": True,
            "sensitive_leak_count": 0,
        },
        "summary": {
            "total_queries": len(records),
            "unique_templates": len(template_summaries),
            "total_anomalies": sum(anomaly_kind_counts.values()),
            "anomalous_query_count": len(anomaly_events),
            "avg_ms": round(sum(all_latencies_ms) / len(all_latencies_ms), 2),
            "p95_ms": _compute_p95(all_latencies_ms),
            "max_ms": max(all_latencies_ms),
            "by_query_type": {kind: int(query_type_counts.get(kind, 0)) for kind in sorted(VALID_QUERY_TYPES)},
            "by_anomaly_kind": dict(sorted(anomaly_kind_counts.items())),
        },
        "top_slow_templates": top_slow_templates,
        "top_frequent_templates": top_frequent_templates,
        "table_access_summary": top_tables,
        "anomaly_samples": anomaly_events[:30],
    }
    report["report_sha256"] = compute_sql_report_sha256(report)
    return report


def _escape_md(text: str) -> str:
    return text.replace("|", "\\|").replace("\n", " ").replace("`", "'").strip()


def render_sql_telemetry_markdown(report: Mapping[str, Any]) -> str:
    """Render deterministic Markdown report for docs/reports/sql-telemetry/SQL_QUERY_REPORT.md."""
    report_date = str(report.get("report_date_utc", "2027-01-01"))[:10]
    summary = report.get("summary", {})
    by_type = summary.get("by_query_type", {})
    by_anomaly = summary.get("by_anomaly_kind", {})
    privacy = report.get("privacy_guard", {})

    lines: list[str] = [
        "---",
        "title: Settlebook P6Spy SQL 쿼리 · 이상 징후 실측 리포트",
        "description: '단일 P6DataSource(JPA CUD + jOOQ 조회 + RLS 배관) 바인딩 파라미터 비노출 SQL 실행 통계, 테이블 접근 분포, 4대 이상 징후 및 SHA-256 봉인 리포트'",
        "authors: [coralstay, ai-antigravity]",
        "license: Apache-2.0",
        "status: draft",
        "created_date: '2027-01-01'",
        f"updated_date: '{report_date}'",
        "---",
        "",
        "# Settlebook P6Spy SQL 쿼리 · 이상 징후 실측 리포트",
        "",
        "<!-- [왜] Flyway DDL(분리 관리자 연결)·JPA(상태 변경 CUD)·jOOQ(복잡 정산 집계 SELECT)가 단일 P6DataSource에서 바인딩 값 유출 없이 관측되는지 수치로 증명하고, 주간 LLM SQL 감사관과 운영 리포트에 일관된 근거를 제공한다. -->",
        "<!-- [동작] P6SpySqlObservabilityIntegrationTest가 생성한 파라미터 비노출 JSONL을 scripts/reports/generate_sql_telemetry_report.py가 집계해 latest.json과 본 마크다운을 SHA-256 봉인 생성한다. -->",
        "<!-- [확인] python3 scripts/reports/generate_sql_telemetry_report.py --check 및 scripts/reports/test_generate_sql_telemetry_report.py로 무결성과 개인정보 비노출을 검증한다. -->",
        "<!-- [한계] Testcontainers PostgreSQL 18 통합 시나리오 실측 스냅샷이며, 운영 환경 실시간 슬로우·N+1 이상 징후는 Micrometer 지표와 P6SPY_SQL_ANOMALY JSONL 로그가 병행 감시한다. -->",
        "",
        f"- **기준 커밋 (`HEAD`)**: `{report.get('head_sha')}` · **수집 스위트**: `{report.get('source_suite')}`",
        f"- **생성 시각 (UTC)**: `{report.get('generated_at_utc')}` · **입력 JSONL SHA-256**: `{str(report.get('input_jsonl_sha256', ''))[:16]}` · **리포트 SHA-256**: `{str(report.get('report_sha256', ''))[:16]}`",
        f"- **개인정보 보호 불변식**: `bound_values_excluded={privacy.get('bound_values_excluded')}`, `string_literals_redacted={privacy.get('string_literals_redacted')}`, `sensitive_leak_count={privacy.get('sensitive_leak_count')}`",
        "",
        "## 1. 실행량 · 지연 시간 · 쿼리 유형 분포",
        "",
        "| 지표 | 수치 |",
        "| :--- | ---: |",
        f"| 총 캡처 SQL 실행 수 | `{summary.get('total_queries', 0)}` |",
        f"| 고유 SQL 템플릿 (`sqlHash`) | `{summary.get('unique_templates', 0)}` |",
        f"| 평균 / P95 / 최대 실행 시간 (ms) | `{summary.get('avg_ms', 0)}` / `{summary.get('p95_ms', 0)}` / `{summary.get('max_ms', 0)}` |",
        f"| `SELECT` (jOOQ 집계·조회 및 JPA 단건 조회) | `{by_type.get('SELECT', 0)}` |",
        f"| `CUD` (JPA 원장·전표·아웃박스 쓰기) | `{by_type.get('CUD', 0)}` |",
        f"| `RLS_PLUMBING` (`set_config` · 권고 락) | `{by_type.get('RLS_PLUMBING', 0)}` |",
        f"| `DDL` (Flyway 별도 admin 격리 확인용) | `{by_type.get('DDL', 0)}` |",
        f"| 탐지된 4대 이상 징후 총 건수 (`anomalous_query_count`) | `{summary.get('total_anomalies', 0)}` (`{summary.get('anomalous_query_count', 0)}`건) |",
        "",
        "## 2. 4대 SQL 이상 징후 집계",
        "",
    ]

    if by_anomaly:
        lines.extend(["| 이상 징후 유형 | 탐지 건수 |", "| :--- | ---: |"])
        for kind, count in by_anomaly.items():
            lines.append(f"| `{kind}` | `{count}` |")
        lines.append("")
    else:
        lines.append("- 이번 스냅샷에서 탐지된 이상 징후는 `0`건이다.")
        lines.append("")

    lines.extend(
        [
            "## 3. 상위 지연 SQL 템플릿 (Top Slow, 파라미터 비노출 원형)",
            "",
            "| `sqlHash` | 유형 | 호출 | 평균(ms) | P95(ms) | 최대(ms) | 대상 테이블 | 이상 징후 | 준비된 SQL 템플릿 |",
            "| :--- | :---: | ---: | ---: | ---: | ---: | :--- | :--- | :--- |",
        ]
    )
    for item in report.get("top_slow_templates", [])[:15]:
        tables_str = ", ".join(item.get("tables", [])) or "-"
        anomalies_str = ", ".join(f"{k}:{v}" for k, v in (item.get("anomalies") or {}).items()) or "NONE"
        snippet = _escape_md(str(item.get("prepared_sql", "")))[:140]
        lines.append(
            f"| `{item['sql_hash']}` | `{item['query_type']}` | `{item['execution_count']}` | "
            f"`{item['avg_ms']}` | `{item['p95_ms']}` | `{item['max_ms']}` | "
            f"`{tables_str}` | `{anomalies_str}` | `{snippet}` |"
        )
    lines.append("")

    lines.extend(
        [
            "## 4. 테이블별 접근 분포 (JPA CUD · jOOQ SELECT 통합 관측)",
            "",
            "| 테이블 | 실행 횟수 | 관측된 쿼리 유형 |",
            "| :--- | ---: | :--- |",
        ]
    )
    for row in report.get("table_access_summary", []):
        types_str = ", ".join(row.get("query_types", []))
        lines.append(f"| `{row['table']}` | `{row['query_count']}` | `{types_str}` |")
    lines.append("")
    return "\n".join(lines)


def verify_sql_telemetry_report(report_dir: Path) -> list[str]:
    """Verify SHA-256 self-seal, zero sensitive leaks, and 1:1 Markdown parity."""
    errors: list[str] = []
    json_path = report_dir / "latest.json"
    md_path = report_dir / "SQL_QUERY_REPORT.md"
    if not json_path.is_file():
        return [f"Missing sealed SQL telemetry JSON: {json_path}"]
    if not md_path.is_file():
        return [f"Missing SQL telemetry Markdown report: {md_path}"]

    raw_json_text = json_path.read_text(encoding="utf-8")
    leaks = _detect_sensitive_leaks(raw_json_text)
    if leaks:
        errors.append(f"Sensitive pattern leaked in {json_path}: {', '.join(leaks)}")

    report = json.loads(raw_json_text)
    expected_sha = compute_sql_report_sha256(report)
    if report.get("report_sha256") != expected_sha:
        errors.append(f"report_sha256 mismatch: recorded={report.get('report_sha256')} expected={expected_sha}")

    privacy = report.get("privacy_guard") or {}
    if privacy.get("bound_values_excluded") is not True or privacy.get("sensitive_leak_count") != 0:
        errors.append("privacy_guard invariants violated in latest.json")

    expected_md = render_sql_telemetry_markdown(report)
    actual_md = md_path.read_text(encoding="utf-8")
    if actual_md != expected_md:
        errors.append("SQL_QUERY_REPORT.md drifted from latest.json")
    return errors


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Aggregate parameter-free P6Spy JSONL telemetry into sealed SQL query reports."
    )
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--input-jsonl", type=Path, default=None)
    parser.add_argument("--output-dir", type=Path, default=None)
    parser.add_argument("--source-suite", type=str, default="P6SpySqlObservabilityIntegrationTest")
    parser.add_argument("--check", action="store_true", help="Verify committed sealed SQL report integrity")
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    repo_root = args.repo_root.resolve()
    output_dir = (args.output_dir or (repo_root / DEFAULT_OUTPUT_DIR)).resolve()

    if args.check:
        errors = verify_sql_telemetry_report(output_dir)
        if errors:
            print(f"[SQL TELEMETRY CHECK FAIL] errors={len(errors)}", file=sys.stderr)
            for error_text in errors:
                print(f"  - {error_text}", file=sys.stderr)
            return 1
        print(f"[SQL TELEMETRY CHECK PASS] dir={output_dir}")
        return 0

    if args.input_jsonl is None or not args.input_jsonl.is_file():
        print("[SQL TELEMETRY FAIL] --input-jsonl is required and must point to an existing JSONL file", file=sys.stderr)
        return 1

    raw_jsonl = args.input_jsonl.read_text(encoding="utf-8")
    report = aggregate_p6spy_jsonl(
        raw_jsonl,
        head_sha=_read_head_sha(repo_root),
        source_suite=args.source_suite,
    )
    markdown = render_sql_telemetry_markdown(report)
    _atomic_write_text(output_dir / "latest.json", json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    _atomic_write_text(output_dir / "SQL_QUERY_REPORT.md", markdown)

    summary = report["summary"]
    print(
        f"[SQL TELEMETRY GENERATED] queries={summary['total_queries']} "
        f"templates={summary['unique_templates']} anomalies={summary['total_anomalies']} "
        f"sha256={report['report_sha256'][:16]}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
