#!/usr/bin/env python3
# ---
# title: scripts/ops/check_deploy_status
# description: '실제 Google Cloud 라이브 배포 상태(Cloud Run·Cloud SQL)와 Infracost가 못 보는 고아 과금 자원(GKE·고정 IP·포워딩 규칙·VPC 커넥터·1분 스케줄러)을 원클릭 검증하는 CLI'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2027-01-02'
# ---
# [왜] Infracost는 저장소 Terraform 코드만 정적 분석하므로, 실제 Google Cloud 계정에 삭제되지 않고 남은
#   Google Kubernetes Engine 클러스터·전역 고정 주소·로드밸런서·고빈도 스케줄러 같은 고아 과금 자원과
#   Cloud Run 리비전·비공개 격리·라이브 응답 상태를 한 번에 감시할 실행 도구가 필요하다.
# [동작] 읽기 전용 gcloud JSON 조회와 비파괴 HTTPS 프로브로 Cloud Run 3종(min=0·cpu-throttling·ingress 격리),
#   Cloud SQL(db-f1-micro·ZONAL·비공개 IP), 고아 과금 자원 5종, 공개·내부 엔드포인트를 수집한 뒤
#   순수 판정 함수로 PASS/WARN/FAIL과 추정 누수 비용을 계산해 마크다운 표 또는 --json으로 출력한다.
# [확인] scripts/ops/test_check_deploy_status.py 단위 테스트 및 settlebook-coralstay 라이브 실행으로 검증한다.
# [한계] 실제 월말 청구서 정산(부가세·크레딧 잔액)은 Google Cloud Billing 콘솔·예산 경보에 위임하며,
#   라이브 조회에는 로컬 gcloud 읽기 인증이 필요하다.
"""Settlebook 실시간 Google Cloud 서버리스 배포 상태 및 고아 과금 자원 점검 CLI."""
from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import UTC, datetime
from typing import Any

DEFAULT_PROJECT_ID = "settlebook-coralstay"
DEFAULT_REGION = "asia-northeast3"
DEFAULT_WEB_URL = "https://settlebook-web-nwdgfa6bwq-du.a.run.app"
ALLOWED_DB_TIERS_BY_CAPACITY: dict[str, set[str]] = {
    "tier0": {"db-f1-micro", "db-g1-small"},
    "tier1": {"db-f1-micro", "db-g1-small", "db-custom-2-8192"},
    "tier2": {"db-custom-2-8192", "db-perf-optimized-N-4"},
}
ALLOWED_DB_TIERS = ALLOWED_DB_TIERS_BY_CAPACITY["tier0"]
HTTP_TIMEOUT_SECONDS = 45

EXPECTED_CLOUD_RUN_INGRESS: dict[str, str] = {
    "settlebook-web": "all",
    "settlebook-api": "internal",
    "external-simulator": "internal",
}
ALLOWED_WEB_INGRESS_BY_CAPACITY: dict[str, set[str]] = {
    "tier0": {"all", "internal-and-cloud-load-balancing"},
    "tier1": {"all", "internal-and-cloud-load-balancing"},
    "tier2": {"all", "internal-and-cloud-load-balancing"},
}
MANAGED_CDN_ADDRESS_NAMES = {"settlebook-frontend-cdn-ip"}
MANAGED_CDN_FORWARDING_RULES = {"settlebook-frontend-cdn-https-rule"}
CLOUD_RUN_GFE_RESERVED_EXACT_PATHS = frozenset({"/quitquitquit", "/abortabortabort"})


# ---------------------------------------------------------------------------
# Functional Core: 순수 상태·고아 과금 자원 판정 및 마크다운 렌더링
# ---------------------------------------------------------------------------


def is_cloud_run_reserved_external_path(path_or_url: str) -> bool:
    """Google Cloud Run Google Frontend(GFE)가 외부 요청을 404로 가로채는 예약 경로인지 판별한다."""
    parsed = urllib.parse.urlparse(path_or_url.strip())
    normalized_path = (parsed.path or "/").lower()
    if normalized_path.startswith("/_ah/") or normalized_path == "/_ah":
        return True
    if normalized_path in CLOUD_RUN_GFE_RESERVED_EXACT_PATHS:
        return True
    stripped_segments = [segment for segment in normalized_path.split("/") if segment]
    return len(stripped_segments) == 1 and stripped_segments[0].endswith("z")


def _extract_cloud_run_summary(raw_service: dict[str, Any]) -> dict[str, Any]:
    meta = raw_service.get("metadata") or {}
    meta_ann = meta.get("annotations") or {}
    spec_tpl = ((raw_service.get("spec") or {}).get("template") or {})
    tpl_ann = (spec_tpl.get("metadata") or {}).get("annotations") or {}
    status = raw_service.get("status") or {}
    conditions = status.get("conditions") or []
    ready_cond = next((c for c in conditions if c.get("type") == "Ready"), {})
    traffic = status.get("traffic") or []

    min_scale = int(str(tpl_ann.get("autoscaling.knative.dev/minScale") or "0"))
    max_scale = int(str(tpl_ann.get("autoscaling.knative.dev/maxScale") or "0"))
    cpu_throttling = str(tpl_ann.get("run.googleapis.com/cpu-throttling") or "true").lower() == "true"
    ingress = str(meta_ann.get("run.googleapis.com/ingress") or "unknown")
    ready = str(ready_cond.get("status") or "False") == "True"
    tags = [str(t.get("tag")) for t in traffic if t.get("tag")]

    return {
        "name": str(meta.get("name") or "unknown"),
        "url": str(status.get("url") or ""),
        "ready": ready,
        "latest_revision": str(status.get("latestReadyRevisionName") or ""),
        "ingress": ingress,
        "min_instances": min_scale,
        "max_instances": max_scale,
        "cpu_throttling": cpu_throttling,
        "traffic_tags": tags,
    }


def _extract_cloud_sql_summary(raw_instance: dict[str, Any]) -> dict[str, Any]:
    settings = raw_instance.get("settings") or {}
    ip_cfg = settings.get("ipConfiguration") or {}
    return {
        "name": str(raw_instance.get("name") or "unknown"),
        "version": str(raw_instance.get("databaseVersion") or ""),
        "tier": str(settings.get("tier") or "unknown"),
        "availability_type": str(settings.get("availabilityType") or "unknown"),
        "ipv4_enabled": bool(ip_cfg.get("ipv4Enabled", False)),
        "state": str(raw_instance.get("state") or "unknown"),
    }


def evaluate_deploy_status(snapshot: dict[str, Any]) -> dict[str, Any]:
    """수집된 라이브 GCP 스냅샷을 평가해 FAIL/WARN/PASS 판정과 누수 비용 추정을 반환한다."""
    failures: list[str] = []
    warnings: list[str] = []
    capacity_tier = str(snapshot.get("capacity_tier") or "tier0").strip().lower()
    is_tier0 = capacity_tier == "tier0"
    allowed_db_tiers = ALLOWED_DB_TIERS_BY_CAPACITY.get(capacity_tier, ALLOWED_DB_TIERS)

    raw_services = snapshot.get("cloud_run_services") or []
    services = [_extract_cloud_run_summary(item) for item in raw_services]
    by_name = {svc["name"]: svc for svc in services}

    for svc_name, expected_ingress in EXPECTED_CLOUD_RUN_INGRESS.items():
        svc = by_name.get(svc_name)
        if svc is None:
            failures.append(f"필수 Cloud Run 서비스 누락: {svc_name}")
            continue
        if not svc["ready"]:
            failures.append(f"Cloud Run 서비스 비정상(Ready!=True): {svc_name}")
        if is_tier0 and svc["min_instances"] > 0:
            failures.append(f"Cloud Run 유휴 과금 위험(min_instances={svc['min_instances']} > 0): {svc_name}")
        if is_tier0 and not svc["cpu_throttling"]:
            failures.append(f"Cloud Run 상시 CPU 과금 위험(cpu_throttling=false): {svc_name}")
        allowed_ingresses = (
            ALLOWED_WEB_INGRESS_BY_CAPACITY.get(capacity_tier, {expected_ingress})
            if svc_name == "settlebook-web"
            else {expected_ingress}
        )
        if svc["ingress"] not in allowed_ingresses:
            failures.append(
                f"Cloud Run 인그레스 격리 불일치({svc_name}: 실제={svc['ingress']}, 기대={expected_ingress})"
            )

    raw_sql = snapshot.get("cloud_sql_instances") or []
    sql_instances = [_extract_cloud_sql_summary(item) for item in raw_sql]
    if not sql_instances:
        failures.append("Cloud SQL 인스턴스가 존재하지 않습니다.")
    for db in sql_instances:
        if db["state"] != "RUNNABLE":
            failures.append(f"Cloud SQL 상태 비정상({db['name']}: {db['state']})")
        if db["tier"] not in allowed_db_tiers:
            failures.append(f"Cloud SQL 과금 상한 초과 사양({db['name']}: {db['tier']})")
        if is_tier0 and db["availability_type"] != "ZONAL":
            failures.append(f"Cloud SQL 이중 과금(HA) 감지({db['name']}: {db['availability_type']})")
        if db["ipv4_enabled"]:
            warnings.append(f"Cloud SQL 공인 IPv4 활성화됨({db['name']})")

    gke_clusters = [
        {"name": str(c.get("name") or "unknown"), "status": str(c.get("status") or "UNKNOWN")}
        for c in (snapshot.get("gke_clusters") or [])
    ]
    external_ips = [
        {"name": str(a.get("name") or "unknown"), "address": str(a.get("address") or ""), "status": str(a.get("status") or "")}
        for a in (snapshot.get("external_ips") or [])
        if is_tier0 or str(a.get("name") or "") not in MANAGED_CDN_ADDRESS_NAMES
    ]
    forwarding_rules = [
        str(f.get("name") or "unknown")
        for f in (snapshot.get("forwarding_rules") or [])
        if is_tier0 or str(f.get("name") or "") not in MANAGED_CDN_FORWARDING_RULES
    ]
    vpc_connectors = [str(v.get("name") or "unknown") for v in (snapshot.get("vpc_connectors") or [])]
    high_freq_schedulers = [
        {"name": str(j.get("name") or "").rsplit("/", 1)[-1], "schedule": str(j.get("schedule") or "")}
        for j in (snapshot.get("scheduler_jobs") or [])
        if str(j.get("state") or "").upper() == "ENABLED" and str(j.get("schedule") or "").strip() == "* * * * *"
    ]

    estimated_leak_usd = 0.0
    if gke_clusters:
        estimated_leak_usd += 122.91 * len(gke_clusters)
        desc = ", ".join(f"{c['name']}({c['status']})" for c in gke_clusters)
        failures.append(f"고아 Google Kubernetes Engine 클러스터 잔존({len(gke_clusters)}건: {desc}, 추정 +$122.91/월)")
    if external_ips:
        estimated_leak_usd += 10.95 * len(external_ips)
        desc = ", ".join(f"{a['name']}({a['address']})" for a in external_ips)
        failures.append(f"고아 외부 고정 IP 주소 잔존({len(external_ips)}건: {desc}, 추정 +$10.95/월)")
    if forwarding_rules:
        estimated_leak_usd += 18.00 * len(forwarding_rules)
        failures.append(f"고아 로드밸런서 포워딩 규칙 잔존({len(forwarding_rules)}건: {', '.join(forwarding_rules)}, 추정 +$18.00/월)")
    if vpc_connectors:
        estimated_leak_usd += 15.00 * len(vpc_connectors)
        failures.append(f"유료 Serverless VPC Connector 잔존({len(vpc_connectors)}건: {', '.join(vpc_connectors)}, 추정 +$15.00/월)")
    if high_freq_schedulers:
        names = ", ".join(j["name"] for j in high_freq_schedulers)
        warnings.append(f"매분(* * * * *) 실행 중인 Cloud Scheduler 감지({names}) — Cloud Run 유휴 절전을 방해합니다.")

    probes = list(snapshot.get("http_probes") or [])
    for probe in probes:
        if not probe.get("ok"):
            failures.append(
                f"라이브 HTTP 프로브 실패({probe.get('name')}: HTTP {probe.get('status_code')}, 기대={probe.get('expected_statuses')})"
            )

    if failures:
        overall = "FAIL"
    elif warnings:
        overall = "WARN"
    else:
        overall = "PASS"

    return {
        "checked_at_utc": str(snapshot.get("checked_at_utc") or datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")),
        "project_id": str(snapshot.get("project_id") or DEFAULT_PROJECT_ID),
        "region": str(snapshot.get("region") or DEFAULT_REGION),
        "overall_status": overall,
        "estimated_orphan_leak_usd_per_month": round(estimated_leak_usd, 2),
        "baseline_serverless_gross_usd_per_month": 15.25,
        "cloud_run_services": services,
        "cloud_sql_instances": sql_instances,
        "orphan_checks": {
            "gke_clusters": gke_clusters,
            "external_ips": external_ips,
            "forwarding_rules": forwarding_rules,
            "vpc_connectors": vpc_connectors,
            "high_freq_schedulers": high_freq_schedulers,
        },
        "http_probes": probes,
        "failures": failures,
        "warnings": warnings,
    }


def render_markdown(report: dict[str, Any]) -> str:
    """판정 결과를 사람이 바로 읽는 마크다운 요약표로 렌더링한다."""
    orph = report["orphan_checks"]
    leak = report["estimated_orphan_leak_usd_per_month"]
    base = report["baseline_serverless_gross_usd_per_month"]
    lines = [
        f"# Settlebook 라이브 배포 및 고아 과금 자원 점검 ({report['project_id']} · {report['region']})",
        f"- 점검 시각 (UTC): `{report['checked_at_utc']}`",
        f"- 종합 판정: **`{report['overall_status']}`** | 기준 서버리스 월 정가: `~${base:.2f} USD/월` (크레딧 적용 시 `$0.00`) | 고아 자원 추정 누수: **`${leak:.2f} USD/월`**",
        "",
        "## 1. Cloud Run 서비스 상태 (스케일-투-제로 · 격리)",
        "| 서비스 | 상태 | 인그레스 | 최소/최대 인스턴스 | 유휴 CPU 절전 | 최신 리비전 | 공개/내부 주소 |",
        "| :--- | :---: | :---: | :---: | :---: | :--- | :--- |",
    ]
    for svc in report["cloud_run_services"]:
        ready_str = "READY" if svc["ready"] else "NOT_READY"
        idle_str = "ON" if svc["cpu_throttling"] else "OFF"
        lines.append(
            f"| `{svc['name']}` | `{ready_str}` | `{svc['ingress']}` | "
            f"`{svc['min_instances']} / {svc['max_instances']}` | `{idle_str}` | `{svc['latest_revision']}` | {svc['url']} |"
        )

    lines.extend(
        [
            "",
            "## 2. Cloud SQL 데이터베이스 상태",
            "| 인스턴스 | 버전 | 사양 | 가용성 | 공인 IP | 상태 |",
            "| :--- | :---: | :---: | :---: | :---: | :---: |",
        ]
    )
    for db in report["cloud_sql_instances"]:
        pub = "ENABLED" if db["ipv4_enabled"] else "PRIVATE_ONLY"
        lines.append(
            f"| `{db['name']}` | `{db['version']}` | `{db['tier']}` | `{db['availability_type']}` | `{pub}` | `{db['state']}` |"
        )

    lines.extend(
        [
            "",
            "## 3. 고아 과금 자원 점검 (Infracost 사각지대 감시)",
            "| 점검 항목 | 잔존 수량 | 판정 | 비고 |",
            "| :--- | ---: | :---: | :--- |",
            f"| Google Kubernetes Engine 클러스터 | `{len(orph['gke_clusters'])}` | `{'PASS' if not orph['gke_clusters'] else 'FAIL'}` | 상시 클러스터 잔존 시 약 `$122.91/월` 누수 |",
            f"| 외부 고정 IP 주소 | `{len(orph['external_ips'])}` | `{'PASS' if not orph['external_ips'] else 'FAIL'}` | 잔존 시 약 `$10.95/월` 누수 |",
            f"| 로드밸런서 포워딩 규칙 | `{len(orph['forwarding_rules'])}` | `{'PASS' if not orph['forwarding_rules'] else 'FAIL'}` | 잔존 시 약 `$18+/월` 누수 |",
            f"| Serverless VPC Access Connector | `{len(orph['vpc_connectors'])}` | `{'PASS' if not orph['vpc_connectors'] else 'FAIL'}` | Direct VPC Egress(`$0`)만 사용 |",
            f"| 매분(`* * * * *`) 활성 Cloud Scheduler | `{len(orph['high_freq_schedulers'])}` | `{'PASS' if not orph['high_freq_schedulers'] else 'WARN'}` | 유휴 Cloud Run 강제 기상 방지 |",
        ]
    )

    if report["http_probes"]:
        lines.extend(
            [
                "",
                "## 4. 라이브 HTTPS 엔드포인트 및 내부 격리 프로브",
                "| 대상 | HTTP 상태 | 기대 코드 | 지연(ms) | 판정 |",
                "| :--- | ---: | :---: | ---: | :---: |",
            ]
        )
        for p in report["http_probes"]:
            exp = "/".join(str(c) for c in p["expected_statuses"])
            lines.append(
                f"| `{p['name']}` | `{p['status_code']}` | `{exp}` | `{p['latency_ms']}` | `{'PASS' if p['ok'] else 'FAIL'}` |"
            )

    if report["failures"]:
        lines.extend(["", "### 차단 항목 (FAIL)"])
        lines.extend(f"- {item}" for item in report["failures"])
    if report["warnings"]:
        lines.extend(["", "### 경고 항목 (WARN)"])
        lines.extend(f"- {item}" for item in report["warnings"])

    return "\n".join(lines) + "\n"


# ---------------------------------------------------------------------------
# Imperative Shell: 읽기 전용 gcloud JSON 수집 및 HTTPS 프로브
# ---------------------------------------------------------------------------


def _run_gcloud_json(args: list[str], *, allow_api_disabled: bool = False) -> list[dict[str, Any]]:
    gcloud_bin = shutil.which("gcloud")
    if not gcloud_bin:
        raise RuntimeError("gcloud CLI를 찾을 수 없습니다.")
    try:
        proc = subprocess.run(
            [gcloud_bin, *args, "--quiet", "--format=json"],
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            encoding="utf-8",
            timeout=45,
            check=False,
        )
    except subprocess.TimeoutExpired as exc:
        raise RuntimeError(f"gcloud {' '.join(args)} 시간 초과(45초)") from exc
    if proc.returncode != 0:
        stderr = proc.stderr.strip()
        disabled_markers = (
            "not enabled",
            "has not been used",
            "SERVICE_DISABLED",
            "NOT_FOUND",
            "PERMISSION_DENIED",
        )
        if allow_api_disabled and any(marker in stderr for marker in disabled_markers):
            return []
        raise RuntimeError(f"gcloud {' '.join(args)} 실패: {stderr}")
    raw = proc.stdout.strip()
    if not raw:
        return []
    parsed = json.loads(raw)
    return parsed if isinstance(parsed, list) else []


def _probe_http(name: str, url: str, expected_statuses: tuple[int, ...]) -> dict[str, Any]:
    start = time.perf_counter()
    req = urllib.request.Request(url, headers={"User-Agent": "settlebook-deploy-status/1.0"})
    status = 0
    error = ""
    try:
        with urllib.request.urlopen(req, timeout=HTTP_TIMEOUT_SECONDS) as resp:
            status = int(resp.status)
    except urllib.error.HTTPError as exc:
        status = int(exc.code)
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        error = str(exc)
    latency_ms = round((time.perf_counter() - start) * 1000.0, 1)
    result: dict[str, Any] = {
        "name": name,
        "url": url,
        "status_code": status,
        "expected_statuses": list(expected_statuses),
        "latency_ms": latency_ms,
        "ok": status in expected_statuses,
    }
    if error:
        result["error"] = error
    return result


def collect_live_snapshot(
    *,
    project_id: str,
    region: str,
    web_url: str,
    public_url: str = "",
    capacity_tier: str = "tier0",
    skip_http: bool = False,
) -> dict[str, Any]:
    """Google Cloud 프로젝트의 실제 라이브 자원 및 HTTP 응답 스냅샷을 수집한다."""
    services = _run_gcloud_json(["run", "services", "list", f"--project={project_id}", f"--region={region}"])
    sql_instances = _run_gcloud_json(["sql", "instances", "list", f"--project={project_id}"])
    gke_clusters = _run_gcloud_json(["container", "clusters", "list", f"--project={project_id}"], allow_api_disabled=True)
    external_ips = _run_gcloud_json(
        ["compute", "addresses", "list", f"--project={project_id}", "--filter=addressType=EXTERNAL"],
        allow_api_disabled=True,
    )
    forwarding_rules = _run_gcloud_json(
        ["compute", "forwarding-rules", "list", f"--project={project_id}"],
        allow_api_disabled=True,
    )
    vpc_connectors = _run_gcloud_json(
        ["compute", "networks", "vpc-access", "connectors", "list", f"--project={project_id}", f"--region={region}"],
        allow_api_disabled=True,
    )
    scheduler_jobs = _run_gcloud_json(
        ["scheduler", "jobs", "list", f"--project={project_id}", f"--location={region}"],
        allow_api_disabled=True,
    )

    probes: list[dict[str, Any]] = []
    if not skip_http:
        by_name = {(s.get("metadata") or {}).get("name"): (s.get("status") or {}).get("url", "") for s in services}
        ingress_by_name = {
            (s.get("metadata") or {}).get("name"): str(((s.get("metadata") or {}).get("annotations") or {}).get("run.googleapis.com/ingress") or "all")
            for s in services
        }
        web_run_url = str(by_name.get("settlebook-web") or "").rstrip("/")
        web_ingress = ingress_by_name.get("settlebook-web", "all")
        resolved_web = str(public_url.strip() or web_run_url or web_url).rstrip("/")
        api_url = str(by_name.get("settlebook-api") or "").rstrip("/")
        sim_url = str(by_name.get("external-simulator") or "").rstrip("/")
        if resolved_web:
            probes.append(_probe_http("web_root", f"{resolved_web}/", (200,)))
            probes.append(_probe_http("web_health", f"{resolved_web}/health", (200,)))
            probes.append(_probe_http("web_proxy_jwks", f"{resolved_web}/.well-known/jwks.json", (200,)))
        if web_run_url and web_ingress == "internal-and-cloud-load-balancing":
            probes.append(_probe_http("web_origin_blocked_directly", f"{web_run_url}/health", (404, 403)))
        if api_url:
            probes.append(_probe_http("internal_api_blocked_externally", f"{api_url}/.well-known/jwks.json", (404, 403)))
        if sim_url:
            probes.append(_probe_http("internal_sim_blocked_externally", f"{sim_url}/sim/chaos", (404, 403)))

    return {
        "checked_at_utc": datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "project_id": project_id,
        "region": region,
        "capacity_tier": capacity_tier,
        "cloud_run_services": services,
        "cloud_sql_instances": sql_instances,
        "gke_clusters": gke_clusters,
        "external_ips": external_ips,
        "forwarding_rules": forwarding_rules,
        "vpc_connectors": vpc_connectors,
        "scheduler_jobs": scheduler_jobs,
        "http_probes": probes,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Settlebook 실시간 Google Cloud 서버리스 배포 상태 및 고아 과금 자원 점검 도구"
    )
    parser.add_argument("--project", default=DEFAULT_PROJECT_ID, help="Google Cloud 프로젝트 ID")
    parser.add_argument("--region", default=DEFAULT_REGION, help="Google Cloud 리전")
    parser.add_argument("--web-url", default=DEFAULT_WEB_URL, help="Cloud Run 웹 공개 기본 주소(폴백)")
    parser.add_argument(
        "--public-url",
        default="",
        help="외부 HTTPS 로드밸런서/Cloud CDN 공개 기본 주소(지정 시 Cloud Run status.url보다 우선 프로브)",
    )
    parser.add_argument(
        "--capacity-tier",
        default="tier0",
        choices=("tier0", "tier1", "tier2"),
        help="평가 대상 용량 계층 (tier0 기본: $10 가드레일 엄격 점검, tier1/tier2: HA·CDN·상시 풀 허용)",
    )
    parser.add_argument("--skip-http", action="store_true", help="라이브 HTTPS 프로브 건너뛰기")
    parser.add_argument("--json", action="store_true", help="JSON 형식으로 출력")
    args = parser.parse_args(argv)

    try:
        snapshot = collect_live_snapshot(
            project_id=args.project,
            region=args.region,
            web_url=args.web_url,
            public_url=args.public_url,
            capacity_tier=args.capacity_tier,
            skip_http=args.skip_http,
        )
    except RuntimeError as exc:
        print(f"[DEPLOY STATUS ERROR] {exc}", file=sys.stderr)
        return 2

    report = evaluate_deploy_status(snapshot)
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(render_markdown(report), end="")
    return 0 if report["overall_status"] != "FAIL" else 1


if __name__ == "__main__":
    raise SystemExit(main())
