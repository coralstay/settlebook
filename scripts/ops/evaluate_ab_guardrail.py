#!/usr/bin/env python3
# ---
# title: scripts/ops/evaluate_ab_guardrail
# description: 'OpenFeature A/B 실험 리포트(JSON 또는 라이브 API)의 전환율·분노 클릭·Web Vitals LCP 가드레일을 평가하고 회귀 시 선택적 Control 0% 자동 롤백을 수행하는 0원 워치독 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-22'
# updated_date: '2027-01-02'
# ---
# [왜] 기존 카나리 워치독은 HTTP 5xx와 서버 지연 p95만 감시하므로, HTTP 200 응답이지만 전환율 급락·
#   분노 클릭 급증·LCP 저하 같은 UX 회귀를 탐지해 자동으로 Control 0% 롤백이나 승격 후보를 판정하는 가드레일이 필요하다.
# [동작] --report-file 또는 라이브 API(--api-url + --token-env)에서 GET /api/v1/analytics/reports/ab-summary를 조회해
#   표본 충분성·전환율 유의 하락·분노 클릭 급증·LCP p95 회귀 4대 가드레일을 판정하고 JSON 및 GitHub Step Summary를 출력한다.
#   --auto-rollback 옵션이 켜지고 REGRESSION_DETECTED이면 PUT /api/v1/analytics/experiments/{key}/control로 즉시 0% 롤백한다.
# [확인] python3 -m unittest scripts/ops/test_evaluate_ab_guardrail.py 및 .github/workflows/ab-guardrail-watchdog.yml로 검증한다.
# [한계] 표본이 변형당 min_sessions(기본 30) 미만이면 INSUFFICIENT_SAMPLE(HOLD)로 보류해 소표본 오탐 롤백을 방지한다.
"""Settlebook 0원 OpenFeature UX A/B 가드레일 워치독 평가 CLI."""
from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Any


@dataclass(frozen=True)
class GuardrailThresholds:
    min_sessions_per_variant: int = 30
    max_conversion_drop_pct: float = 2.0
    max_rage_click_delta_pct: float = 5.0
    max_lcp_p95_ms: int = 2500
    max_lcp_ratio: float = 1.25


def _find_variant(variants: list[dict[str, Any]], name: str) -> dict[str, Any]:
    for item in variants:
        if str(item.get("variant", "")).lower() == name.lower():
            return item
    return {}


def evaluate_ab_report(
    report: dict[str, Any],
    thresholds: GuardrailThresholds = GuardrailThresholds(),
) -> dict[str, Any]:
    """OpenFeature A/B 리포트 JSON을 받아 가드레일 판정 결과를 반환한다."""
    experiment_key = str(report.get("experimentKey") or "dashboard_insight_layout")
    window_days = int(report.get("windowDays") or 14)
    variants = report.get("variants") or []
    comparison = report.get("comparison") or {}

    control_name = str(comparison.get("controlVariant") or "control")
    treatment_name = str(comparison.get("treatmentVariant") or "treatment")
    control = _find_variant(variants, control_name)
    treatment = _find_variant(variants, treatment_name)

    control_sessions = int(control.get("uniqueSessions") or 0)
    treatment_sessions = int(treatment.get("uniqueSessions") or 0)
    min_req = max(
        thresholds.min_sessions_per_variant,
        int(comparison.get("minSessionsPerVariant") or thresholds.min_sessions_per_variant),
    )

    if control_sessions < min_req or treatment_sessions < min_req:
        return {
            "experimentKey": experiment_key,
            "windowDays": window_days,
            "verdict": "INSUFFICIENT_SAMPLE",
            "recommendedAction": "HOLD",
            "shouldFailGate": False,
            "breaches": [],
            "metrics": {
                "controlSessions": control_sessions,
                "treatmentSessions": treatment_sessions,
                "minSessionsRequired": min_req,
            },
        }

    breaches: list[str] = []
    significant = bool(comparison.get("statisticallySignificant", False))
    abs_lift = float(comparison.get("absoluteLiftPct") or 0.0)
    p_value = float(comparison.get("pValue") if comparison.get("pValue") is not None else 1.0)
    sample_ratio_mismatch = bool(comparison.get("sampleRatioMismatchDetected", False))
    sample_ratio_p_value = float(
        comparison.get("sampleRatioPValue") if comparison.get("sampleRatioPValue") is not None else 1.0
    )

    if sample_ratio_mismatch:
        breaches.append(
            f"sample_ratio_mismatch: chi2={float(comparison.get('sampleRatioChiSquare') or 0.0):.2f} "
            f"(p={sample_ratio_p_value:.4f}, threshold<0.01)"
        )

    if significant and abs_lift <= -thresholds.max_conversion_drop_pct:
        breaches.append(
            f"conversion_regression: lift={abs_lift:.2f}% (p={p_value:.4f}, threshold<=-{thresholds.max_conversion_drop_pct:.2f}%)"
        )

    control_rage = float(control.get("rageClickRatePct") or 0.0)
    treatment_rage = float(treatment.get("rageClickRatePct") or 0.0)
    rage_delta = round(treatment_rage - control_rage, 4)
    if rage_delta >= thresholds.max_rage_click_delta_pct:
        breaches.append(
            f"rage_click_spike: treatment={treatment_rage:.2f}% vs control={control_rage:.2f}% (delta=+{rage_delta:.2f}%)"
        )

    control_lcp = control.get("p95LcpMs")
    treatment_lcp = treatment.get("p95LcpMs")
    if isinstance(control_lcp, (int, float)) and isinstance(treatment_lcp, (int, float)):
        lcp_limit = max(float(thresholds.max_lcp_p95_ms), float(control_lcp) * thresholds.max_lcp_ratio)
        if float(treatment_lcp) > lcp_limit:
            breaches.append(
                f"lcp_p95_regression: treatment={int(treatment_lcp)}ms > limit={int(lcp_limit)}ms (control={int(control_lcp)}ms)"
            )

    if breaches:
        verdict = "REGRESSION_DETECTED"
        action = "ROLLBACK_CONTROL"
        should_fail = True
    elif significant and abs_lift > 0.0:
        verdict = "PROMOTE_CANDIDATE"
        action = "PROMOTE_TREATMENT"
        should_fail = False
    else:
        verdict = "HEALTHY_MONITORING"
        action = "CONTINUE"
        should_fail = False

    return {
        "experimentKey": experiment_key,
        "windowDays": window_days,
        "verdict": verdict,
        "recommendedAction": action,
        "shouldFailGate": should_fail,
        "breaches": breaches,
        "metrics": {
            "controlSessions": control_sessions,
            "treatmentSessions": treatment_sessions,
            "controlRatePct": float(comparison.get("controlRatePct") or 0.0),
            "treatmentRatePct": float(comparison.get("treatmentRatePct") or 0.0),
            "absoluteLiftPct": abs_lift,
            "pValue": p_value,
            "rageClickDeltaPct": rage_delta,
            "controlP95LcpMs": control_lcp,
            "treatmentP95LcpMs": treatment_lcp,
        },
    }


def _validate_api_url(api_url: str) -> str:
    parsed = urllib.parse.urlparse(api_url.strip())
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise ValueError(f"유효하지 않은 api_url 형식입니다: {api_url}")
    if parsed.username or parsed.password:
        raise ValueError("api_url에 자격 증명을 포함할 수 없습니다")
    return api_url.strip().rstrip("/")


def login_for_access_token(api_url: str, email: str, password: str) -> str:
    base = _validate_api_url(api_url)
    url = f"{base}/api/v1/auth/login"
    body = json.dumps({"email": email, "password": password}).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        method="POST",
        headers={"Content-Type": "application/json", "Accept": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=15) as resp:  # noqa: S310
        payload = json.loads(resp.read().decode("utf-8"))
    token = str(payload.get("accessToken") or "").strip()
    if not token:
        raise ValueError("로그인 응답에 accessToken이 없습니다")
    return token


def logout_best_effort(api_url: str, token: str) -> None:
    try:
        base = _validate_api_url(api_url)
        req = urllib.request.Request(
            f"{base}/api/v1/auth/logout",
            method="POST",
            headers={"Authorization": f"Bearer {token}"},
        )
        with urllib.request.urlopen(req, timeout=5):  # noqa: S310
            pass
    except Exception:
        return


def fetch_live_report(api_url: str, token: str, experiment_key: str, days: int) -> dict[str, Any]:
    base = _validate_api_url(api_url)
    query = urllib.parse.urlencode({"experimentKey": experiment_key, "days": str(days)})
    url = f"{base}/api/v1/analytics/reports/ab-summary?{query}"
    req = urllib.request.Request(
        url,
        method="GET",
        headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=15) as resp:  # noqa: S310
        return json.loads(resp.read().decode("utf-8"))


def trigger_control_rollback(api_url: str, token: str, experiment_key: str, breaches: list[str]) -> dict[str, Any]:
    base = _validate_api_url(api_url)
    safe_key = urllib.parse.quote(experiment_key, safe="")
    url = f"{base}/api/v1/analytics/experiments/{safe_key}/control"
    reason = ("watchdog auto-rollback: " + "; ".join(breaches))[:240]
    body = json.dumps({"action": "ROLLBACK_CONTROL", "rolloutPercentage": 0, "reason": reason}).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        method="PUT",
        headers={
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
    )
    with urllib.request.urlopen(req, timeout=15) as resp:  # noqa: S310
        return json.loads(resp.read().decode("utf-8"))


def render_markdown_summary(result: dict[str, Any]) -> str:
    m = result.get("metrics") or {}
    lines = [
        f"### Settlebook OpenFeature A/B 가드레일 판정 (`{result['experimentKey']}` · 최근 {result['windowDays']}일)",
        "",
        f"- **판정**: `{result['verdict']}` | **권고 동작**: `{result['recommendedAction']}`",
        f"- **표본**: control `{m.get('controlSessions', 0)}`세션 · treatment `{m.get('treatmentSessions', 0)}`세션",
    ]
    if "absoluteLiftPct" in m:
        lines.append(
            f"- **전환율**: control `{m.get('controlRatePct')}%` vs treatment `{m.get('treatmentRatePct')}%` "
            f"(lift `{m.get('absoluteLiftPct')}%`, p=`{m.get('pValue')}`)"
        )
        lines.append(
            f"- **UX 안전 지표**: 분노 클릭 격차 `{m.get('rageClickDeltaPct')}%` · "
            f"LCP p95 control `{m.get('controlP95LcpMs')}`ms vs treatment `{m.get('treatmentP95LcpMs')}`ms"
        )
    breaches = result.get("breaches") or []
    if breaches:
        lines.append("- **위반 항목**:")
        for item in breaches:
            lines.append(f"  - `{item}`")
    if result.get("rollbackResult"):
        rb = result["rollbackResult"]
        lines.append(
            f"- **자동 롤백 결과**: status=`{rb.get('status')}`, rolloutPercentage=`{rb.get('rolloutPercentage')}%`, version=`{rb.get('version')}`"
        )
    lines.append("")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Settlebook OpenFeature A/B 가드레일 워치독 CLI")
    parser.add_argument("--report-file", type=Path, default=None)
    parser.add_argument("--api-url", type=str, default=None)
    parser.add_argument("--token-env", type=str, default="SETTLEBOOK_WATCHDOG_TOKEN")
    parser.add_argument("--email-env", type=str, default="SETTLEBOOK_WATCHDOG_EMAIL")
    parser.add_argument("--password-env", type=str, default="SETTLEBOOK_WATCHDOG_PASSWORD")
    parser.add_argument("--experiment-key", type=str, default="dashboard_insight_layout")
    parser.add_argument("--days", type=int, default=14)
    parser.add_argument("--min-sessions", type=int, default=30)
    parser.add_argument("--max-conversion-drop", type=float, default=2.0)
    parser.add_argument("--max-rage-delta", type=float, default=5.0)
    parser.add_argument("--max-lcp-ms", type=int, default=2500)
    parser.add_argument("--auto-rollback", action="store_true")
    parser.add_argument("--step-summary", type=Path, default=None)
    args = parser.parse_args(argv)

    thresholds = GuardrailThresholds(
        min_sessions_per_variant=args.min_sessions,
        max_conversion_drop_pct=args.max_conversion_drop,
        max_rage_click_delta_pct=args.max_rage_delta,
        max_lcp_p95_ms=args.max_lcp_ms,
    )

    token = os.environ.get(args.token_env, "").strip()
    minted_session = False
    if not token and args.api_url:
        email = os.environ.get(args.email_env, "").strip()
        password = os.environ.get(args.password_env, "").strip()
        if email and password:
            try:
                token = login_for_access_token(args.api_url, email, password)
                minted_session = True
            except (urllib.error.URLError, ValueError) as exc:
                sys.stderr.write(f"[ab-guardrail] 워치독 로그인 실패: {exc}\n")
                return 2

    try:
        if args.report_file is not None:
            report = json.loads(args.report_file.read_text(encoding="utf-8"))
        elif args.api_url:
            if not token:
                sys.stderr.write(
                    f"[ab-guardrail] {args.token_env} 또는 {args.email_env}/{args.password_env}가 비어 있어 라이브 조회를 중단합니다.\n"
                )
                return 2
            try:
                report = fetch_live_report(args.api_url, token, args.experiment_key, args.days)
            except (urllib.error.URLError, ValueError) as exc:
                sys.stderr.write(f"[ab-guardrail] 라이브 A/B 리포트 조회 실패: {exc}\n")
                return 2
        else:
            sys.stderr.write("[ab-guardrail] --report-file 또는 --api-url 중 하나를 지정해야 합니다.\n")
            return 2

        result = evaluate_ab_report(report, thresholds)
        if args.auto_rollback and result["verdict"] == "REGRESSION_DETECTED" and args.api_url and token:
            result["rollbackResult"] = trigger_control_rollback(
                args.api_url, token, result["experimentKey"], result["breaches"]
            )

        print(json.dumps(result, ensure_ascii=False, indent=2))
        if args.step_summary is not None:
            with args.step_summary.open("a", encoding="utf-8") as fh:
                fh.write(render_markdown_summary(result) + "\n")
        return 1 if result["shouldFailGate"] else 0
    finally:
        if minted_session and args.api_url and token:
            logout_best_effort(args.api_url, token)


if __name__ == "__main__":
    raise SystemExit(main())
