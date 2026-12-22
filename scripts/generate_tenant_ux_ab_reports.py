#!/usr/bin/env python3
# ---
# title: scripts/generate_tenant_ux_ab_reports
# description: '테넌트 ID별로 UX 태깅·OpenFeature A/B 실험 통합 리포트(JSON·Markdown·CSV·가드레일 판정)를 생성해 reports/tenants/<tenant-id>/ 저장소에 기록하는 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-22'
# updated_date: '2026-12-22'
# ---
# [왜] B2B 다중 테넌트 환경에서 각 테넌트 ID가 자체 설계한 A/B 실험과 UX 추적 결과를 고객사별로 격리된
#   리포트 디렉토리(JSON·Markdown·CSV·가드레일 판정)와 일자별 스냅샷으로 보관·전달해야 한다.
# [동작] --api-url 모드에서는 GET /api/v1/analytics/tenants -> GET /api/v1/analytics/reports/tenant-bundle ->
#   실험별 .csv를 조회하고, --input-bundle 모드에서는 오프라인 JSON 번들을 읽어 각 테넌트 ID 디렉토리
#   (<out-dir>/<tenant-id>/{manifest.json, latest/*, snapshots/<YYYY-MM-DD>/*})와 최상위 index.json을 생성한다.
# [확인] python3 -m unittest scripts/test_generate_tenant_ux_ab_reports.py 및 make tenant-ab-reports로 검증한다.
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

import evaluate_ab_guardrail as guardrail  # noqa: E402

_KST = timezone(timedelta(hours=9))
_SAFE_SEGMENT_RE = re.compile(r"^[A-Za-z0-9._-]{1,80}$")


def _safe_segment(raw: str, label: str) -> str:
    cleaned = raw.strip()
    if not _SAFE_SEGMENT_RE.match(cleaned) or cleaned in (".", ".."):
        raise ValueError(f"안전하지 않은 경로 세그먼트({label}): {raw}")
    return cleaned


def _http_get_json(url: str, token: str) -> Any:
    req = urllib.request.Request(
        url,
        method="GET",
        headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=20) as resp:  # noqa: S310
        return json.loads(resp.read().decode("utf-8"))


def _http_get_text(url: str, token: str) -> str:
    req = urllib.request.Request(
        url,
        method="GET",
        headers={"Authorization": f"Bearer {token}", "Accept": "text/csv, text/plain"},
    )
    with urllib.request.urlopen(req, timeout=20) as resp:  # noqa: S310
        return resp.read().decode("utf-8")


def _sanitize_csv_cell(value: str) -> str:
    stripped = value.lstrip()
    if stripped and stripped[0] in ("=", "+", "-", "@"):
        value = "'" + value
    if any(ch in value for ch in (",", '"', "\n", "\r")):
        return '"' + value.replace('"', '""') + '"'
    return value


def render_fallback_csv(report: dict[str, Any]) -> str:
    lines = [
        "\ufeffsection,key,variant_or_group,sessions,page_views,clicks,conversions,conversion_rate_pct,scroll_75_rate_pct,rage_clicks,p95_lcp_ms,p95_inp_ms,detail"
    ]
    exp_key = str(report.get("experimentKey") or "")
    for v in report.get("variants") or []:
        row = [
            "VARIANT",
            exp_key,
            str(v.get("variant") or ""),
            str(v.get("uniqueSessions", 0)),
            str(v.get("pageViews", 0)),
            str(v.get("uiClicks", 0)),
            str(v.get("ctaConversions", 0)),
            str(v.get("conversionRatePct", 0.0)),
            str(v.get("scrollDepth75RatePct", 0.0)),
            str(v.get("rageClicks", 0)),
            "" if v.get("p95LcpMs") is None else str(v.get("p95LcpMs")),
            "" if v.get("p95InpMs") is None else str(v.get("p95InpMs")),
            "",
        ]
        lines.append(",".join(_sanitize_csv_cell(c) for c in row))
    cmp = report.get("comparison") or {}
    stat_row = [
        "STAT_TEST",
        exp_key,
        f"{cmp.get('controlVariant', 'control')}_vs_{cmp.get('treatmentVariant', 'treatment')}",
        str(report.get("totalSessions", 0)),
        "",
        "",
        "",
        str(cmp.get("absoluteLiftPct", 0.0)),
        "",
        "",
        "",
        "",
        f"verdict={cmp.get('verdict', '')};z={cmp.get('zScore', 0.0)};p={cmp.get('pValue', 1.0)}",
    ]
    lines.append(",".join(_sanitize_csv_cell(c) for c in stat_row))
    return "\r\n".join(lines) + "\r\n"


def render_tenant_markdown(
    bundle: dict[str, Any],
    verdicts: list[dict[str, Any]],
) -> str:
    verdict_by_key = {v["experimentKey"]: v for v in verdicts}
    lines = [
        f"# 테넌트 UX · OpenFeature A/B 리포트 ({bundle['tenantCode']} · `{bundle['tenantId']}`)",
        "",
        f"- **테넌트**: {bundle['tenantName']} (`{bundle['tenantCode']}` / `{bundle['tenantId']}`)",
        f"- **집계 구간**: 최근 `{bundle['windowDays']}`일 | **생성 시각(UTC)**: `{bundle['generatedAt']}`",
        f"- **등록 실험 수**: `{len(bundle.get('experiments') or [])}`건",
        "",
        "## 실험별 요약",
        "",
        "| 실험 키 | 이름 | 대상 경로 | 트래픽 배분 | 총 세션 | 전환율 (대조 vs 실험) | 절대 상승폭 | p-value | 가드레일 판정 |",
        "| :--- | :--- | :--- | :---: | ---: | :---: | ---: | ---: | :--- |",
    ]
    for entry in bundle.get("experiments") or []:
        exp = entry["experiment"]
        ctrl = entry["control"]
        rep = entry["report"]
        cmp = rep.get("comparison") or {}
        gv = verdict_by_key.get(exp["experimentKey"], {})
        lines.append(
            f"| `{exp['experimentKey']}` | {exp['name']} | `{exp['targetRoute']}` | "
            f"`{ctrl['rolloutPercentage']}%` ({ctrl['status']}) | {rep.get('totalSessions', 0)} | "
            f"{cmp.get('controlRatePct', 0.0)}% vs {cmp.get('treatmentRatePct', 0.0)}% | "
            f"{cmp.get('absoluteLiftPct', 0.0)}% | {cmp.get('pValue', 1.0)} | `{gv.get('verdict', '-')}` |"
        )

    for entry in bundle.get("experiments") or []:
        exp = entry["experiment"]
        rep = entry["report"]
        gv = verdict_by_key.get(exp["experimentKey"], {})
        lines.extend([
            "",
            f"### `{exp['experimentKey']}` — {exp['name']}",
            f"- **가설**: {exp['hypothesis']}",
            f"- **변형**: 대조군 `{exp['controlVariant']}` vs 실험군 `{exp['treatmentVariant']}` | **목표 CTA**: `{exp.get('primaryConversionTrackId') or '-'}`",
            f"- **가드레일 권고**: `{gv.get('recommendedAction', 'HOLD')}` (위반 {len(gv.get('breaches') or [])}건)",
        ])
        for breach in gv.get("breaches") or []:
            lines.append(f"  - 위반: `{breach}`")
        lines.extend([
            "",
            "| 변형 | 세션 | 페이지뷰 | 클릭 | 전환 | 전환율 | 스크롤 75% | 분노 클릭 | LCP p95(ms) | INP p95(ms) |",
            "| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
        ])
        for v in rep.get("variants") or []:
            lines.append(
                f"| `{v['variant']}` | {v['uniqueSessions']} | {v['pageViews']} | {v['uiClicks']} | "
                f"{v['ctaConversions']} | {v['conversionRatePct']}% | {v['scrollDepth75RatePct']}% | "
                f"{v['rageClicks']} ({v['rageClickRatePct']}%) | {v.get('p95LcpMs') if v.get('p95LcpMs') is not None else '-'} | "
                f"{v.get('p95InpMs') if v.get('p95InpMs') is not None else '-'} |"
            )

    lines.append("")
    return "\n".join(lines)


def write_tenant_report_bundle(
    out_dir: Path,
    bundle: dict[str, Any],
    csv_by_experiment: dict[str, str],
    snapshot_date: str,
    thresholds: guardrail.GuardrailThresholds = guardrail.GuardrailThresholds(),
) -> dict[str, Any]:
    """단일 테넌트 번들을 <out_dir>/<tenant-id>/{latest,snapshots/<date>}에 기록하고 인덱스 요약을 반환한다."""
    tenant_id = _safe_segment(str(bundle["tenantId"]), "tenantId")
    safe_date = _safe_segment(snapshot_date, "snapshotDate")
    tenant_dir = out_dir / tenant_id
    latest_dir = tenant_dir / "latest"
    snap_dir = tenant_dir / "snapshots" / safe_date
    latest_dir.mkdir(parents=True, exist_ok=True)
    snap_dir.mkdir(parents=True, exist_ok=True)

    verdicts: list[dict[str, Any]] = []
    for entry in bundle.get("experiments") or []:
        verdicts.append(guardrail.evaluate_ab_report(entry["report"], thresholds))

    overall_verdict = "HEALTHY_MONITORING"
    if any(v["verdict"] == "REGRESSION_DETECTED" for v in verdicts):
        overall_verdict = "REGRESSION_DETECTED"
    elif any(v["verdict"] == "PROMOTE_CANDIDATE" for v in verdicts):
        overall_verdict = "PROMOTE_CANDIDATE"
    elif verdicts and all(v["verdict"] == "INSUFFICIENT_SAMPLE" for v in verdicts):
        overall_verdict = "INSUFFICIENT_SAMPLE"

    bundle_json = json.dumps(bundle, ensure_ascii=False, indent=2) + "\n"
    verdict_json = json.dumps(
        {
            "tenantId": tenant_id,
            "tenantCode": bundle["tenantCode"],
            "generatedAt": bundle["generatedAt"],
            "overallVerdict": overall_verdict,
            "experiments": verdicts,
        },
        ensure_ascii=False,
        indent=2,
    ) + "\n"
    md_text = render_tenant_markdown(bundle, verdicts)

    written_csv_keys: list[str] = []
    for target_dir in (latest_dir, snap_dir):
        (target_dir / "ab-report.json").write_text(bundle_json, encoding="utf-8")
        (target_dir / "ab-report.md").write_text(md_text, encoding="utf-8")
        (target_dir / "guardrail-verdict.json").write_text(verdict_json, encoding="utf-8")
        for entry in bundle.get("experiments") or []:
            exp_key = _safe_segment(str(entry["experiment"]["experimentKey"]), "experimentKey")
            csv_text = csv_by_experiment.get(exp_key) or render_fallback_csv(entry["report"])
            (target_dir / f"{exp_key}.csv").write_text(csv_text, encoding="utf-8")
            if target_dir == latest_dir:
                written_csv_keys.append(exp_key)

    manifest_path = tenant_dir / "manifest.json"
    existing_snapshots: list[str] = []
    if manifest_path.is_file():
        try:
            prev = json.loads(manifest_path.read_text(encoding="utf-8"))
            existing_snapshots = [str(x) for x in (prev.get("snapshots") or [])]
        except Exception:
            existing_snapshots = []
    if safe_date not in existing_snapshots:
        existing_snapshots.append(safe_date)
    existing_snapshots = sorted(set(existing_snapshots), reverse=True)

    manifest = {
        "schemaVersion": 1,
        "tenantId": tenant_id,
        "tenantCode": bundle["tenantCode"],
        "tenantName": bundle["tenantName"],
        "latestSnapshotDate": safe_date,
        "generatedAt": bundle["generatedAt"],
        "windowDays": bundle["windowDays"],
        "overallVerdict": overall_verdict,
        "experiments": [
            {
                "experimentKey": entry["experiment"]["experimentKey"],
                "name": entry["experiment"]["name"],
                "status": entry["control"]["status"],
                "rolloutPercentage": entry["control"]["rolloutPercentage"],
                "csvFile": f"latest/{entry['experiment']['experimentKey']}.csv",
            }
            for entry in (bundle.get("experiments") or [])
        ],
        "snapshots": existing_snapshots,
    }
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    return {
        "tenantId": tenant_id,
        "tenantCode": bundle["tenantCode"],
        "tenantName": bundle["tenantName"],
        "experimentCount": len(bundle.get("experiments") or []),
        "overallVerdict": overall_verdict,
        "latestSnapshotDate": safe_date,
        "manifestPath": f"{tenant_id}/manifest.json",
        "latestMarkdownPath": f"{tenant_id}/latest/ab-report.md",
        "csvExports": written_csv_keys,
    }


def write_root_index(out_dir: Path, tenant_summaries: list[dict[str, Any]], snapshot_date: str) -> Path:
    index_path = out_dir / "index.json"
    by_id: dict[str, dict[str, Any]] = {}
    if index_path.is_file():
        try:
            prev = json.loads(index_path.read_text(encoding="utf-8"))
            for item in prev.get("tenants") or []:
                if isinstance(item, dict) and item.get("tenantId"):
                    by_id[str(item["tenantId"])] = item
        except Exception:
            by_id = {}
    for summary in tenant_summaries:
        by_id[summary["tenantId"]] = summary

    ordered = sorted(by_id.values(), key=lambda x: (str(x.get("tenantCode", "")), str(x.get("tenantId", ""))))
    payload = {
        "schemaVersion": 1,
        "updatedAtUtc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "latestRunDateKst": snapshot_date,
        "tenantCount": len(ordered),
        "tenants": ordered,
    }
    index_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return index_path


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="테넌트 ID별 UX · OpenFeature A/B 리포트 일괄 생성 CLI")
    parser.add_argument("--api-url", type=str, default=None)
    parser.add_argument("--token-env", type=str, default="SETTLEBOOK_WATCHDOG_TOKEN")
    parser.add_argument("--email-env", type=str, default="SETTLEBOOK_WATCHDOG_EMAIL")
    parser.add_argument("--password-env", type=str, default="SETTLEBOOK_WATCHDOG_PASSWORD")
    parser.add_argument("--tenant-id", action="append", default=[], help="특정 테넌트 UUID 지정(복수 가능, 생략 시 접근 가능 전체 테넌트)")
    parser.add_argument("--days", type=int, default=14)
    parser.add_argument("--input-bundle", type=Path, default=None, help="오프라인 TenantUxReportBundleView JSON 파일")
    parser.add_argument("--out-dir", type=Path, default=Path("reports/tenants"))
    parser.add_argument("--snapshot-date", type=str, default=None, help="스냅샷 일자 YYYY-MM-DD (기본 KST 오늘)")
    args = parser.parse_args(argv)

    snapshot_date = args.snapshot_date or datetime.now(_KST).strftime("%Y-%m-%d")
    args.out_dir.mkdir(parents=True, exist_ok=True)

    if args.input_bundle is not None:
        raw = json.loads(args.input_bundle.read_text(encoding="utf-8"))
        bundles = raw if isinstance(raw, list) else [raw]
        summaries = [
            write_tenant_report_bundle(args.out_dir, b, {}, snapshot_date)
            for b in bundles
        ]
        index_path = write_root_index(args.out_dir, summaries, snapshot_date)
        print(f"[tenant-reports] GENERATED {len(summaries)} tenant(s) -> {index_path}")
        return 0

    if not args.api_url:
        sys.stderr.write("[tenant-reports] --api-url 또는 --input-bundle 중 하나를 지정해야 합니다.\n")
        return 2

    base = guardrail._validate_api_url(args.api_url)  # noqa: SLF001
    token = os.environ.get(args.token_env, "").strip()
    minted = False
    if not token:
        email = os.environ.get(args.email_env, "").strip()
        password = os.environ.get(args.password_env, "").strip()
        if not (email and password):
            sys.stderr.write(
                f"[tenant-reports] {args.token_env} 또는 {args.email_env}/{args.password_env} 인증 환경 변수가 필요합니다.\n"
            )
            return 2
        token = guardrail.login_for_access_token(base, email, password)
        minted = True

    try:
        target_ids: list[str]
        if args.tenant_id:
            target_ids = [_safe_segment(t, "tenant-id") for t in args.tenant_id]
        else:
            tenants = _http_get_json(f"{base}/api/v1/analytics/tenants", token)
            target_ids = [_safe_segment(str(t["tenantId"]), "tenantId") for t in tenants]

        summaries: list[dict[str, Any]] = []
        for tid in target_ids:
            q = urllib.parse.urlencode({"tenantId": tid, "days": str(args.days)})
            bundle = _http_get_json(f"{base}/api/v1/analytics/reports/tenant-bundle?{q}", token)
            csv_map: dict[str, str] = {}
            for entry in bundle.get("experiments") or []:
                exp_key = _safe_segment(str(entry["experiment"]["experimentKey"]), "experimentKey")
                csv_q = urllib.parse.urlencode({"tenantId": tid, "experimentKey": exp_key, "days": str(args.days)})
                csv_map[exp_key] = _http_get_text(f"{base}/api/v1/analytics/reports/ab-summary.csv?{csv_q}", token)
            summaries.append(write_tenant_report_bundle(args.out_dir, bundle, csv_map, snapshot_date))

        index_path = write_root_index(args.out_dir, summaries, snapshot_date)
        print(f"[tenant-reports] GENERATED {len(summaries)} tenant(s) -> {index_path}")
        return 0
    except (urllib.error.URLError, ValueError) as exc:
        sys.stderr.write(f"[tenant-reports] 리포트 생성 실패: {exc}\n")
        return 2
    finally:
        if minted and token:
            guardrail.logout_best_effort(base, token)


if __name__ == "__main__":
    raise SystemExit(main())
