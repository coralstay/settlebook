#!/usr/bin/env python3
# ---
# title: scripts/ops/warmup_public_cdn_endpoints
# description: '배포·무효화 직후 1회만 공개 CDN 캐시 가능 경로를 예열하고 public + 양수 max-age 헤더를 검증하는 사후 워밍 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] 2안(이벤트 기반 무효화 + 배포 직후 1회 사후 워밍)에 따라 배포 또는 공개 태그 무효화 직후
#   첫 방문자의 콜드 CDN 미스 지연을 제거하되, 주기적 Cron 폴링 없이 1회성 검증으로 비용·오리진 부하를 억제해야 한다.
# [동작] 공개 비민감 경로(선택 /api/v1/public/tenants/{code}, /.well-known/jwks.json, /llms.txt)에
#   표준 라이브러리 urllib.request로 1회 GET을 수행해 HTTP 200과 CDN-Cache-Control(public + 양수 max-age)을 검증한다.
# [확인] python3 -m unittest scripts/ops/test_warmup_public_cdn_endpoints.py 및 make test-pricing으로 검증한다.
# [한계] 실행 위치와 가장 가까운 단일 엣지 POP 및 오리진만 1회 예열하며 금융·인증 경로는 절대 호출하지 않는다.

"""One-shot post-deploy warmup CLI for public CDN-cacheable Settlebook endpoints."""

from __future__ import annotations

import argparse
import json
import pathlib
import re
import time
import urllib.error
import urllib.request
from typing import Any

TENANT_CODE_PATTERN = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
POSITIVE_MAX_AGE_PATTERN = re.compile(r"(?:^|,\s*)(?:s-)?max-age=([1-9]\d*)(?:\s*,|$)", re.IGNORECASE)


def build_warmup_urls(base_url: str, tenant_code: str) -> list[tuple[str, str]]:
    normalized_base = base_url.strip().rstrip("/")
    if not normalized_base.startswith(("https://", "http://")):
        raise ValueError(f"base_url must start with http:// or https://: {base_url!r}")
    normalized_tenant = tenant_code.strip()
    targets: list[tuple[str, str]] = []
    if normalized_tenant:
        if not TENANT_CODE_PATTERN.match(normalized_tenant):
            raise ValueError(f"Invalid tenant_code (expected [A-Za-z0-9_-]{{1,64}}): {tenant_code!r}")
        targets.append(("public_tenant_portal", f"{normalized_base}/api/v1/public/tenants/{normalized_tenant}"))
    targets.append(("public_jwks", f"{normalized_base}/.well-known/jwks.json"))
    targets.append(("public_llms_txt", f"{normalized_base}/llms.txt"))
    return targets


def is_cacheable_cdn_header(cdn_header: str) -> bool:
    lowered = cdn_header.strip().lower()
    if not lowered:
        return False
    tokens = {token.strip() for token in lowered.split(",")}
    if any(forbidden in lowered for forbidden in ("no-store", "private", "no-cache")):
        return False
    return "public" in tokens and bool(POSITIVE_MAX_AGE_PATTERN.search(lowered))


def probe_single_endpoint(name: str, url: str, timeout_seconds: float) -> dict[str, Any]:
    request = urllib.request.Request(
        url,
        method="GET",
        headers={"User-Agent": "settlebook-post-deploy-cdn-warmup/1.0"},
    )
    started_at = time.perf_counter()
    try:
        with urllib.request.urlopen(request, timeout=timeout_seconds) as response:
            status_code = response.status
            response.read(65_536)
            cdn_header = response.headers.get("CDN-Cache-Control", "")
            cache_tag = response.headers.get("Cache-Tag", "")
            cache_control = response.headers.get("Cache-Control", "")
    except urllib.error.HTTPError as http_error:
        elapsed_ms = round((time.perf_counter() - started_at) * 1000.0, 2)
        return {
            "name": name,
            "url": url,
            "status": http_error.code,
            "latency_ms": elapsed_ms,
            "cdn_cache_control": "",
            "cache_tag": "",
            "passed": False,
            "error": f"HTTP {http_error.code}",
        }
    except Exception as network_error:
        elapsed_ms = round((time.perf_counter() - started_at) * 1000.0, 2)
        return {
            "name": name,
            "url": url,
            "status": 0,
            "latency_ms": elapsed_ms,
            "cdn_cache_control": "",
            "cache_tag": "",
            "passed": False,
            "error": str(network_error),
        }

    elapsed_ms = round((time.perf_counter() - started_at) * 1000.0, 2)
    passed = status_code == 200 and is_cacheable_cdn_header(cdn_header)
    return {
        "name": name,
        "url": url,
        "status": status_code,
        "latency_ms": elapsed_ms,
        "cdn_cache_control": cdn_header,
        "cache_control": cache_control,
        "cache_tag": cache_tag,
        "passed": passed,
        "error": "" if passed else f"Unexpected status={status_code} or CDN-Cache-Control={cdn_header!r}",
    }


def run_warmup(
    base_url: str,
    tenant_code: str,
    timeout_seconds: float,
    dry_run: bool,
) -> dict[str, Any]:
    targets = build_warmup_urls(base_url, tenant_code)
    if dry_run:
        return {
            "mode": "dry-run",
            "base_url": base_url.rstrip("/"),
            "targets": [{"name": name, "url": url} for name, url in targets],
            "passed_count": len(targets),
            "total_count": len(targets),
            "verdict": "PASS",
        }
    results = [probe_single_endpoint(name, url, timeout_seconds) for name, url in targets]
    passed_count = sum(1 for item in results if item["passed"])
    return {
        "mode": "execute",
        "base_url": base_url.rstrip("/"),
        "results": results,
        "passed_count": passed_count,
        "total_count": len(results),
        "verdict": "PASS" if passed_count == len(results) else "FAIL",
    }


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Run a 1-shot post-deploy warmup against Settlebook's public CDN-cacheable routes."
    )
    parser.add_argument("--base-url", required=True, help="Public HTTPS base URL of settlebook-web or Cloud CDN.")
    parser.add_argument(
        "--tenant-code",
        default="CHICKEN_KING",
        help="Optional public tenant code to warm (empty skips tenant portal warmup).",
    )
    parser.add_argument("--timeout-seconds", type=float, default=15.0, help="Per-request timeout in seconds.")
    parser.add_argument("--dry-run", action="store_true", help="Print warmup targets without sending HTTP requests.")
    parser.add_argument("--best-effort", action="store_true", help="Exit 0 even if warmup validation or probes fail.")
    parser.add_argument("--json-out", type=pathlib.Path, default=None, help="Optional JSON summary output path.")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        summary = run_warmup(args.base_url, args.tenant_code, args.timeout_seconds, args.dry_run)
    except ValueError as validation_error:
        print(f"[cdn-warmup] verdict=FAIL error={validation_error}")
        return 0 if args.best_effort else 1
    if args.json_out is not None:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(
        f"[cdn-warmup] mode={summary['mode']} verdict={summary['verdict']} "
        f"passed={summary['passed_count']}/{summary['total_count']} base={summary['base_url']}"
    )
    if summary["verdict"] != "PASS" and not args.best_effort:
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
