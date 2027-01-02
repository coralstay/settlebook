#!/usr/bin/env python3
# ---
# title: scripts/ops/generate_tenant_ux_ab_reports
# description: '테넌트 ID별로 UX 태깅·OpenFeature A/B 실험 통합 리포트(JSON·Markdown·CSV·가드레일 판정)를 생성해 reports/tenants/<tenant-id>/ 저장소에 기록하는 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-22'
# updated_date: '2027-01-02'
# ---
# [왜] B2B 다중 테넌트 환경에서 각 테넌트 ID가 자체 설계한 A/B 실험과 UX 추적 결과를 고객사별로 격리된
#   리포트 디렉토리(JSON·Markdown·CSV·가드레일 판정)와 일자별 스냅샷으로 보관·전달해야 한다.
# [동작] --api-url 모드에서는 GET /api/v1/analytics/tenants -> GET /api/v1/analytics/reports/tenant-bundle ->
#   실험별 .csv를 조회하고, --input-bundle 모드에서는 오프라인 JSON 번들을 읽어 각 테넌트 ID 디렉토리
#   (<out-dir>/<tenant-id>/{manifest.json, latest/*, snapshots/<YYYY-MM-DD>/*})와 최상위 index.json을 생성한다.
# [확인] python3 -m unittest scripts/ops/test_generate_tenant_ux_ab_reports.py 및 make tenant-ab-reports로 검증한다.
# [한계] 라이브 API 조회 시 단기 JWT(15분)를 사용하며 개인정보가 아닌 시맨틱 태그 집계만 저장한다.
"""Settlebook 테넌트 ID별 UX 태깅 · OpenFeature A/B 리포트 일괄 생성 CLI."""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import evaluate_ab_guardrail as guardrail_evaluator  # noqa: E402

KST_TIMEZONE = timezone(timedelta(hours=9))
SAFE_PATH_SEGMENT_PATTERN = re.compile(r"^[A-Za-z0-9._-]{1,80}$")


def sanitize_path_segment(raw_segment: str, field_label: str) -> str:
    cleaned_segment = raw_segment.strip()
    if not SAFE_PATH_SEGMENT_PATTERN.match(cleaned_segment) or cleaned_segment in (".", ".."):
        raise ValueError(f"안전하지 않은 경로 세그먼트({field_label}): {raw_segment}")
    return cleaned_segment


def fetch_json_with_bearer(request_url: str, access_token: str) -> Any:
    http_request = urllib.request.Request(
        request_url,
        method="GET",
        headers={"Authorization": f"Bearer {access_token}", "Accept": "application/json"},
    )
    with urllib.request.urlopen(http_request, timeout=20) as http_response:  # noqa: S310
        return json.loads(http_response.read().decode("utf-8"))


def fetch_text_with_bearer(request_url: str, access_token: str) -> str:
    http_request = urllib.request.Request(
        request_url,
        method="GET",
        headers={"Authorization": f"Bearer {access_token}", "Accept": "text/csv, text/plain"},
    )
    with urllib.request.urlopen(http_request, timeout=20) as http_response:  # noqa: S310
        return http_response.read().decode("utf-8")


def sanitize_csv_cell(cell_value: str) -> str:
    stripped_value = cell_value.lstrip()
    if stripped_value and stripped_value[0] in ("=", "+", "-", "@"):
        cell_value = "'" + cell_value
    if any(character in cell_value for character in (",", '"', "\n", "\r")):
        return '"' + cell_value.replace('"', '""') + '"'
    return cell_value


def render_fallback_csv(ab_report: dict[str, Any]) -> str:
    csv_lines = [
        "\ufeffsection,key,variant_or_group,sessions,page_views,clicks,conversions,conversion_rate_pct,scroll_75_rate_pct,rage_clicks,p95_lcp_ms,p95_inp_ms,detail"
    ]
    experiment_key = str(ab_report.get("experimentKey") or "")
    for variant_metrics in ab_report.get("variants") or []:
        variant_row = [
            "VARIANT",
            experiment_key,
            str(variant_metrics.get("variant") or ""),
            str(variant_metrics.get("uniqueSessions", 0)),
            str(variant_metrics.get("pageViews", 0)),
            str(variant_metrics.get("uiClicks", 0)),
            str(variant_metrics.get("ctaConversions", 0)),
            str(variant_metrics.get("conversionRatePct", 0.0)),
            str(variant_metrics.get("scrollDepth75RatePct", 0.0)),
            str(variant_metrics.get("rageClicks", 0)),
            "" if variant_metrics.get("p95LcpMs") is None else str(variant_metrics.get("p95LcpMs")),
            "" if variant_metrics.get("p95InpMs") is None else str(variant_metrics.get("p95InpMs")),
            "",
        ]
        csv_lines.append(",".join(sanitize_csv_cell(cell) for cell in variant_row))

    statistical_comparison = ab_report.get("comparison") or {}
    comparison_row = [
        "STAT_TEST",
        experiment_key,
        f"{statistical_comparison.get('controlVariant', 'control')}_vs_{statistical_comparison.get('treatmentVariant', 'treatment')}",
        str(ab_report.get("totalSessions", 0)),
        "",
        "",
        "",
        str(statistical_comparison.get("absoluteLiftPct", 0.0)),
        "",
        "",
        "",
        "",
        f"verdict={statistical_comparison.get('verdict', '')};z={statistical_comparison.get('zScore', 0.0)};p={statistical_comparison.get('pValue', 1.0)}",
    ]
    csv_lines.append(",".join(sanitize_csv_cell(cell) for cell in comparison_row))
    return "\r\n".join(csv_lines) + "\r\n"


def render_tenant_markdown(
    tenant_bundle: dict[str, Any],
    guardrail_verdicts: list[dict[str, Any]],
) -> str:
    verdict_by_experiment_key = {verdict["experimentKey"]: verdict for verdict in guardrail_verdicts}
    markdown_lines = [
        f"# 테넌트 UX · OpenFeature A/B 리포트 ({tenant_bundle['tenantCode']} · `{tenant_bundle['tenantId']}`)",
        "",
        f"- **테넌트**: {tenant_bundle['tenantName']} (`{tenant_bundle['tenantCode']}` / `{tenant_bundle['tenantId']}`)",
        f"- **집계 구간**: 최근 `{tenant_bundle['windowDays']}`일 | **생성 시각(UTC)**: `{tenant_bundle['generatedAt']}`",
        f"- **등록 실험 수**: `{len(tenant_bundle.get('experiments') or [])}`건",
        "",
        "## 실험별 요약",
        "",
        "| 실험 키 | 이름 | 대상 경로 | 트래픽 배분 | 총 세션 | 전환율 (대조 vs 실험) | 절대 상승폭 | p-value | 가드레일 판정 |",
        "| :--- | :--- | :--- | :---: | ---: | :---: | ---: | ---: | :--- |",
    ]
    for experiment_entry in tenant_bundle.get("experiments") or []:
        experiment = experiment_entry["experiment"]
        rollout_control = experiment_entry["control"]
        ab_report = experiment_entry["report"]
        statistical_comparison = ab_report.get("comparison") or {}
        guardrail_verdict = verdict_by_experiment_key.get(experiment["experimentKey"], {})
        markdown_lines.append(
            f"| `{experiment['experimentKey']}` | {experiment['name']} | `{experiment['targetRoute']}` | "
            f"`{rollout_control['rolloutPercentage']}%` ({rollout_control['status']}) | {ab_report.get('totalSessions', 0)} | "
            f"{statistical_comparison.get('controlRatePct', 0.0)}% vs {statistical_comparison.get('treatmentRatePct', 0.0)}% | "
            f"{statistical_comparison.get('absoluteLiftPct', 0.0)}% | {statistical_comparison.get('pValue', 1.0)} | "
            f"`{guardrail_verdict.get('verdict', '-')}` |"
        )

    for experiment_entry in tenant_bundle.get("experiments") or []:
        experiment = experiment_entry["experiment"]
        ab_report = experiment_entry["report"]
        guardrail_verdict = verdict_by_experiment_key.get(experiment["experimentKey"], {})
        markdown_lines.extend([
            "",
            f"### `{experiment['experimentKey']}` — {experiment['name']}",
            f"- **가설**: {experiment['hypothesis']}",
            f"- **변형**: 대조군 `{experiment['controlVariant']}` vs 실험군 `{experiment['treatmentVariant']}` | **목표 CTA**: `{experiment.get('primaryConversionTrackId') or '-'}`",
            f"- **가드레일 권고**: `{guardrail_verdict.get('recommendedAction', 'HOLD')}` (위반 {len(guardrail_verdict.get('breaches') or [])}건)",
        ])
        for breach_reason in guardrail_verdict.get("breaches") or []:
            markdown_lines.append(f"  - 위반: `{breach_reason}`")
        markdown_lines.extend([
            "",
            "| 변형 | 세션 | 페이지뷰 | 클릭 | 전환 | 전환율 | 스크롤 75% | 분노 클릭 | LCP p95(ms) | INP p95(ms) |",
            "| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
        ])
        for variant_metrics in ab_report.get("variants") or []:
            lcp_display = variant_metrics.get("p95LcpMs") if variant_metrics.get("p95LcpMs") is not None else "-"
            inp_display = variant_metrics.get("p95InpMs") if variant_metrics.get("p95InpMs") is not None else "-"
            markdown_lines.append(
                f"| `{variant_metrics['variant']}` | {variant_metrics['uniqueSessions']} | {variant_metrics['pageViews']} | "
                f"{variant_metrics['uiClicks']} | {variant_metrics['ctaConversions']} | {variant_metrics['conversionRatePct']}% | "
                f"{variant_metrics['scrollDepth75RatePct']}% | {variant_metrics['rageClicks']} ({variant_metrics['rageClickRatePct']}%) | "
                f"{lcp_display} | {inp_display} |"
            )

    markdown_lines.append("")
    return "\n".join(markdown_lines)


def write_tenant_report_bundle(
    output_root_dir: Path,
    tenant_bundle: dict[str, Any],
    csv_by_experiment_key: dict[str, str],
    snapshot_date: str,
    thresholds: guardrail_evaluator.GuardrailThresholds = guardrail_evaluator.GuardrailThresholds(),
) -> dict[str, Any]:
    """단일 테넌트 번들을 <output_root_dir>/<tenant-id>/{latest,snapshots/<date>}에 기록하고 인덱스 요약을 반환한다."""
    tenant_id = sanitize_path_segment(str(tenant_bundle["tenantId"]), "tenantId")
    safe_snapshot_date = sanitize_path_segment(snapshot_date, "snapshotDate")
    tenant_directory = output_root_dir / tenant_id
    latest_directory = tenant_directory / "latest"
    snapshot_directory = tenant_directory / "snapshots" / safe_snapshot_date
    latest_directory.mkdir(parents=True, exist_ok=True)
    snapshot_directory.mkdir(parents=True, exist_ok=True)

    guardrail_verdicts: list[dict[str, Any]] = [
        guardrail_evaluator.evaluate_ab_report(experiment_entry["report"], thresholds)
        for experiment_entry in (tenant_bundle.get("experiments") or [])
    ]

    overall_verdict = "HEALTHY_MONITORING"
    if any(verdict["verdict"] == "REGRESSION_DETECTED" for verdict in guardrail_verdicts):
        overall_verdict = "REGRESSION_DETECTED"
    elif any(verdict["verdict"] == "PROMOTE_CANDIDATE" for verdict in guardrail_verdicts):
        overall_verdict = "PROMOTE_CANDIDATE"
    elif guardrail_verdicts and all(verdict["verdict"] == "INSUFFICIENT_SAMPLE" for verdict in guardrail_verdicts):
        overall_verdict = "INSUFFICIENT_SAMPLE"

    bundle_json_text = json.dumps(tenant_bundle, ensure_ascii=False, indent=2) + "\n"
    verdict_json_text = json.dumps(
        {
            "tenantId": tenant_id,
            "tenantCode": tenant_bundle["tenantCode"],
            "generatedAt": tenant_bundle["generatedAt"],
            "overallVerdict": overall_verdict,
            "experiments": guardrail_verdicts,
        },
        ensure_ascii=False,
        indent=2,
    ) + "\n"
    markdown_report_text = render_tenant_markdown(tenant_bundle, guardrail_verdicts)

    written_csv_experiment_keys: list[str] = []
    for target_directory in (latest_directory, snapshot_directory):
        (target_directory / "ab-report.json").write_text(bundle_json_text, encoding="utf-8")
        (target_directory / "ab-report.md").write_text(markdown_report_text, encoding="utf-8")
        (target_directory / "guardrail-verdict.json").write_text(verdict_json_text, encoding="utf-8")
        for experiment_entry in tenant_bundle.get("experiments") or []:
            experiment_key = sanitize_path_segment(str(experiment_entry["experiment"]["experimentKey"]), "experimentKey")
            csv_text = csv_by_experiment_key.get(experiment_key) or render_fallback_csv(experiment_entry["report"])
            (target_directory / f"{experiment_key}.csv").write_text(csv_text, encoding="utf-8")
            if target_directory == latest_directory:
                written_csv_experiment_keys.append(experiment_key)

    manifest_path = tenant_directory / "manifest.json"
    existing_snapshot_dates: list[str] = []
    if manifest_path.is_file():
        try:
            previous_manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
            existing_snapshot_dates = [str(date_str) for date_str in (previous_manifest.get("snapshots") or [])]
        except Exception:
            existing_snapshot_dates = []
    if safe_snapshot_date not in existing_snapshot_dates:
        existing_snapshot_dates.append(safe_snapshot_date)
    ordered_snapshot_dates = sorted(set(existing_snapshot_dates), reverse=True)

    tenant_manifest = {
        "schemaVersion": 1,
        "tenantId": tenant_id,
        "tenantCode": tenant_bundle["tenantCode"],
        "tenantName": tenant_bundle["tenantName"],
        "latestSnapshotDate": safe_snapshot_date,
        "generatedAt": tenant_bundle["generatedAt"],
        "windowDays": tenant_bundle["windowDays"],
        "overallVerdict": overall_verdict,
        "experiments": [
            {
                "experimentKey": experiment_entry["experiment"]["experimentKey"],
                "name": experiment_entry["experiment"]["name"],
                "status": experiment_entry["control"]["status"],
                "rolloutPercentage": experiment_entry["control"]["rolloutPercentage"],
                "csvFile": f"latest/{experiment_entry['experiment']['experimentKey']}.csv",
            }
            for experiment_entry in (tenant_bundle.get("experiments") or [])
        ],
        "snapshots": ordered_snapshot_dates,
    }
    manifest_path.write_text(json.dumps(tenant_manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    return {
        "tenantId": tenant_id,
        "tenantCode": tenant_bundle["tenantCode"],
        "tenantName": tenant_bundle["tenantName"],
        "experimentCount": len(tenant_bundle.get("experiments") or []),
        "overallVerdict": overall_verdict,
        "latestSnapshotDate": safe_snapshot_date,
        "manifestPath": f"{tenant_id}/manifest.json",
        "latestMarkdownPath": f"{tenant_id}/latest/ab-report.md",
        "csvExports": written_csv_experiment_keys,
    }


def write_root_index(output_root_dir: Path, tenant_summaries: list[dict[str, Any]], snapshot_date: str) -> Path:
    index_path = output_root_dir / "index.json"
    summaries_by_tenant_id: dict[str, dict[str, Any]] = {}
    if index_path.is_file():
        try:
            previous_index = json.loads(index_path.read_text(encoding="utf-8"))
            for tenant_record in previous_index.get("tenants") or []:
                if isinstance(tenant_record, dict) and tenant_record.get("tenantId"):
                    summaries_by_tenant_id[str(tenant_record["tenantId"])] = tenant_record
        except Exception:
            summaries_by_tenant_id = {}
    for summary in tenant_summaries:
        summaries_by_tenant_id[summary["tenantId"]] = summary

    ordered_summaries = sorted(
        summaries_by_tenant_id.values(),
        key=lambda summary_item: (str(summary_item.get("tenantCode", "")), str(summary_item.get("tenantId", ""))),
    )
    index_payload = {
        "schemaVersion": 1,
        "updatedAtUtc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "latestRunDateKst": snapshot_date,
        "tenantCount": len(ordered_summaries),
        "tenants": ordered_summaries,
    }
    index_path.write_text(json.dumps(index_payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return index_path


def main(argv: list[str] | None = None) -> int:
    argument_parser = argparse.ArgumentParser(description="테넌트 ID별 UX · OpenFeature A/B 리포트 일괄 생성 CLI")
    argument_parser.add_argument("--api-url", type=str, default=None)
    argument_parser.add_argument("--token-env", type=str, default="SETTLEBOOK_WATCHDOG_TOKEN")
    argument_parser.add_argument("--email-env", type=str, default="SETTLEBOOK_WATCHDOG_EMAIL")
    argument_parser.add_argument("--password-env", type=str, default="SETTLEBOOK_WATCHDOG_PASSWORD")
    argument_parser.add_argument("--tenant-id", action="append", default=[], help="특정 테넌트 UUID 지정(복수 가능, 생략 시 접근 가능 전체 테넌트)")
    argument_parser.add_argument("--days", type=int, default=14)
    argument_parser.add_argument("--input-bundle", type=Path, default=None, help="오프라인 TenantUxReportBundleView JSON 파일")
    argument_parser.add_argument("--out-dir", type=Path, default=Path("reports/tenants"))
    argument_parser.add_argument("--snapshot-date", type=str, default=None, help="스냅샷 일자 YYYY-MM-DD (기본 KST 오늘)")
    parsed_args = argument_parser.parse_args(argv)

    snapshot_date = parsed_args.snapshot_date or datetime.now(KST_TIMEZONE).strftime("%Y-%m-%d")
    parsed_args.out_dir.mkdir(parents=True, exist_ok=True)

    if parsed_args.input_bundle is not None:
        raw_payload = json.loads(parsed_args.input_bundle.read_text(encoding="utf-8"))
        tenant_bundles = raw_payload if isinstance(raw_payload, list) else [raw_payload]
        tenant_summaries = [
            write_tenant_report_bundle(parsed_args.out_dir, tenant_bundle, {}, snapshot_date)
            for tenant_bundle in tenant_bundles
        ]
        index_path = write_root_index(parsed_args.out_dir, tenant_summaries, snapshot_date)
        print(f"[tenant-reports] GENERATED {len(tenant_summaries)} tenant(s) -> {index_path}")
        return 0

    if not parsed_args.api_url:
        sys.stderr.write("[tenant-reports] --api-url 또는 --input-bundle 중 하나를 지정해야 합니다.\n")
        return 2

    validated_api_base_url = guardrail_evaluator._validate_api_url(parsed_args.api_url)  # noqa: SLF001
    access_token = os.environ.get(parsed_args.token_env, "").strip()
    is_ephemeral_token = False
    if not access_token:
        login_email = os.environ.get(parsed_args.email_env, "").strip()
        login_password = os.environ.get(parsed_args.password_env, "").strip()
        if not (login_email and login_password):
            sys.stderr.write(
                f"[tenant-reports] {parsed_args.token_env} 또는 {parsed_args.email_env}/{parsed_args.password_env} 인증 환경 변수가 필요합니다.\n"
            )
            return 2
        access_token = guardrail_evaluator.login_for_access_token(validated_api_base_url, login_email, login_password)
        is_ephemeral_token = True

    try:
        target_tenant_ids: list[str]
        if parsed_args.tenant_id:
            target_tenant_ids = [sanitize_path_segment(raw_tenant_id, "tenant-id") for raw_tenant_id in parsed_args.tenant_id]
        else:
            accessible_tenants = fetch_json_with_bearer(f"{validated_api_base_url}/api/v1/analytics/tenants", access_token)
            target_tenant_ids = [
                sanitize_path_segment(str(tenant_scope["tenantId"]), "tenantId")
                for tenant_scope in accessible_tenants
            ]

        tenant_summaries: list[dict[str, Any]] = []
        for tenant_id in target_tenant_ids:
            bundle_query = urllib.parse.urlencode({"tenantId": tenant_id, "days": str(parsed_args.days)})
            tenant_bundle = fetch_json_with_bearer(
                f"{validated_api_base_url}/api/v1/analytics/reports/tenant-bundle?{bundle_query}",
                access_token,
            )
            csv_by_experiment_key: dict[str, str] = {}
            for experiment_entry in tenant_bundle.get("experiments") or []:
                experiment_key = sanitize_path_segment(str(experiment_entry["experiment"]["experimentKey"]), "experimentKey")
                csv_query = urllib.parse.urlencode(
                    {"tenantId": tenant_id, "experimentKey": experiment_key, "days": str(parsed_args.days)}
                )
                csv_by_experiment_key[experiment_key] = fetch_text_with_bearer(
                    f"{validated_api_base_url}/api/v1/analytics/reports/ab-summary.csv?{csv_query}",
                    access_token,
                )
            tenant_summaries.append(
                write_tenant_report_bundle(parsed_args.out_dir, tenant_bundle, csv_by_experiment_key, snapshot_date)
            )

        index_path = write_root_index(parsed_args.out_dir, tenant_summaries, snapshot_date)
        print(f"[tenant-reports] GENERATED {len(tenant_summaries)} tenant(s) -> {index_path}")
        return 0
    except (urllib.error.URLError, ValueError) as failure:
        sys.stderr.write(f"[tenant-reports] 리포트 생성 실패: {failure}\n")
        return 2
    finally:
        if is_ephemeral_token and access_token:
            guardrail_evaluator.logout_best_effort(validated_api_base_url, access_token)


if __name__ == "__main__":
    raise SystemExit(main())
