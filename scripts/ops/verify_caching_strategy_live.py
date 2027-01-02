#!/usr/bin/env python3
# ---
# title: scripts/ops/verify_caching_strategy_live
# description: '실제 구동 중인 API(PostgreSQL 18·Valkey 8) 및 Web 서버를 대상으로 6계층 캐싱 설계↔구현 8개 실측 게이트를 검증하는 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-24'
# updated_date: '2027-01-02'
# ---
# [왜] 단위·모의 테스트만으로는 실제 HTTP 계층의 Cache-Control·CDN-Cache-Control·Cache-Tag·Cache-Status·
#   Server-Timing 헤더, 실스레드 스탬피드 단일 비행, Key-Only 무효화(0B), ms/2초 지연 예산을 완전 보장할 수 없다.
# [동작] 표준 라이브러리 urllib.request로 실제 API와 Web 서버에 로그인·규칙 L6/L4a 히트·JWKS 304·공개 포털 CDN 태그·
#   텔레메트리·3종 벤치마크·/labs/caching·/llms.txt·307 no-store 리다이렉트를 실측하고 JSON 결과를 출력한다.
# [확인] scripts/ops/test_verify_caching_strategy_live.py 및 로컬 실스택(PostgreSQL 18 + Valkey 8 + API + Web) 실행으로 검증한다.
# [한계] pg_sleep(2) 1,000ms 타임아웃과 Valkey 장애 폴백 파괴 검증은 CachingStrategyIntegrationTest(Testcontainers)가 담당한다.
"""실제 구동 중인 Settlebook API/Web 스택을 대상으로 전 계층 캐싱 전략 실측 검증을 수행한다."""

from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Any


@dataclass(frozen=True)
class HttpProbeResponse:
    status_code: int
    headers: dict[str, str]
    body_text: str
    latency_millis: float


class NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def send_http_request(
    url: str,
    method: str = "GET",
    headers: dict[str, str] | None = None,
    json_body: dict[str, Any] | None = None,
    timeout_seconds: float = 10.0,
    follow_redirects: bool = True,
) -> HttpProbeResponse:
    request_headers = dict(headers or {})
    body_bytes: bytes | None = None
    if json_body is not None:
        body_bytes = json.dumps(json_body).encode("utf-8")
        request_headers.setdefault("Content-Type", "application/json")
    request = urllib.request.Request(url, data=body_bytes, headers=request_headers, method=method)
    opener = urllib.request.build_opener() if follow_redirects else urllib.request.build_opener(NoRedirectHandler)
    started_at = time.perf_counter()
    try:
        with opener.open(request, timeout=timeout_seconds) as response:
            raw_body = response.read().decode("utf-8", errors="replace")
            elapsed_millis = round((time.perf_counter() - started_at) * 1000.0, 2)
            lowered_headers = {key.lower(): value for key, value in response.headers.items()}
            return HttpProbeResponse(response.status, lowered_headers, raw_body, elapsed_millis)
    except urllib.error.HTTPError as http_error:
        raw_body = http_error.read().decode("utf-8", errors="replace") if http_error.fp else ""
        elapsed_millis = round((time.perf_counter() - started_at) * 1000.0, 2)
        lowered_headers = {key.lower(): value for key, value in http_error.headers.items()}
        return HttpProbeResponse(http_error.code, lowered_headers, raw_body, elapsed_millis)


def evaluate_check(check_id: str, passed: bool, detail: str, metrics: dict[str, Any] | None = None) -> dict[str, Any]:
    return {
        "checkId": check_id,
        "passed": passed,
        "detail": detail,
        "metrics": metrics or {},
    }


def run_api_probes(
    api_base_url: str,
    email: str,
    password: str,
    tenant_code: str,
    require_valkey: bool,
    requester=send_http_request,
) -> list[dict[str, Any]]:
    base = api_base_url.rstrip("/")
    results: list[dict[str, Any]] = []

    login_response = requester(
        f"{base}/api/v1/auth/login",
        method="POST",
        json_body={"email": email, "password": password},
    )
    login_json = json.loads(login_response.body_text) if login_response.status_code == 200 else {}
    access_token = str(login_json.get("accessToken", ""))
    auth_headers = {"Authorization": f"Bearer {access_token}"}

    ledgers_response = requester(f"{base}/api/v1/reports/ledgers", headers=auth_headers)
    daily_response = requester(f"{base}/api/v1/reports/daily-settlements", headers=auth_headers)
    l1_ok = (
        login_response.status_code == 200
        and "no-store" in login_response.headers.get("cache-control", "")
        and ledgers_response.status_code == 200
        and "no-store" in ledgers_response.headers.get("cache-control", "")
        and "private" in ledgers_response.headers.get("cache-control", "")
        and ledgers_response.headers.get("cdn-cache-control") == "no-store"
        and "open-financial-no-cache" in ledgers_response.headers.get("cache-status", "")
        and daily_response.status_code == 200
        and "open-financial-no-cache" in daily_response.headers.get("cache-status", "")
        and max(ledgers_response.latency_millis, daily_response.latency_millis) <= 2000.0
    )
    results.append(evaluate_check(
        "L1_FINANCIAL_NO_STORE",
        l1_ok,
        "Financial auth/ledgers/daily-settlements enforce no-store, private, CDN-Cache-Control: no-store, open-financial bypass",
        {
            "ledgersLatencyMillis": ledgers_response.latency_millis,
            "dailySettlementsLatencyMillis": daily_response.latency_millis,
            "ledgersCacheStatus": ledgers_response.headers.get("cache-status", ""),
        },
    ))

    rules_first = requester(f"{base}/api/v1/rules", headers=auth_headers)
    rules_second = requester(f"{base}/api/v1/rules", headers=auth_headers)
    rules_etag = rules_second.headers.get("etag", "")
    rules_304 = requester(
        f"{base}/api/v1/rules",
        headers={**auth_headers, "If-None-Match": rules_etag},
    )
    expected_cache_status_token = "settlebook-l4b; hit" if require_valkey else "settlebook-l4a; hit"
    expected_server_timing_token = "l4b-valkey" if require_valkey else "l4a-cache"
    l2_ok = (
        rules_first.status_code == 200
        and rules_second.status_code == 200
        and "no-store" in rules_second.headers.get("cache-control", "")
        and rules_second.headers.get("cdn-cache-control") == "no-store"
        and expected_cache_status_token in rules_second.headers.get("cache-status", "")
        and expected_server_timing_token in rules_second.headers.get("server-timing", "")
        and rules_304.status_code == 304
        and rules_second.latency_millis <= 2000.0
    )
    results.append(evaluate_check(
        "L2_RULES_L4A_HIT_AND_NO_STORE",
        l2_ok,
        "Rules endpoint hits active single-tier cache (L4b Valkey or L4a Caffeine) while keeping strict no-store, private + CDN no-store + ETag 304",
        {
            "firstCallMillis": rules_first.latency_millis,
            "cacheHitMillis": rules_second.latency_millis,
            "secondCacheStatus": rules_second.headers.get("cache-status", ""),
            "secondServerTiming": rules_second.headers.get("server-timing", ""),
            "etag304Status": rules_304.status_code,
        },
    ))

    jwks_first = requester(f"{base}/.well-known/jwks.json")
    jwks_etag = jwks_first.headers.get("etag", "")
    jwks_304 = requester(f"{base}/.well-known/jwks.json", headers={"If-None-Match": jwks_etag})
    portal_response = requester(f"{base}/api/v1/public/tenants/{tenant_code}")
    l3_ok = (
        jwks_first.status_code == 200
        and "max-age=300" in jwks_first.headers.get("cdn-cache-control", "")
        and jwks_first.headers.get("cache-tag") == "public-jwks"
        and jwks_304.status_code == 304
        and portal_response.status_code == 200
        and "stale-while-revalidate=60" in portal_response.headers.get("cache-control", "")
        and "max-age=300" in portal_response.headers.get("cdn-cache-control", "")
        and "tenant-portal-" in portal_response.headers.get("cache-tag", "")
    )
    results.append(evaluate_check(
        "L3_PUBLIC_CDN_HEADERS_AND_JWKS_304",
        l3_ok,
        "Public JWKS and tenant portal emit CDN-Cache-Control, Cache-Tag, SWR, and ETag 304",
        {
            "jwksLatencyMillis": jwks_first.latency_millis,
            "jwks304Status": jwks_304.status_code,
            "portalCacheTag": portal_response.headers.get("cache-tag", ""),
            "portalLatencyMillis": portal_response.latency_millis,
        },
    ))

    telemetry_response = requester(f"{base}/api/v1/labs/caching/telemetry", headers=auth_headers)
    telemetry_json = json.loads(telemetry_response.body_text) if telemetry_response.status_code == 200 else {}
    buffer_stats = telemetry_json.get("databaseBufferStats", {})
    control_plane = telemetry_json.get("controlPlane", {})
    expected_cache_mode = "SINGLE_TIER_CENTRAL_VALKEY" if require_valkey else "SINGLE_TIER_LOCAL_CAFFEINE"
    local_entries_total = sum(int(ns.get("estimatedSize", 0)) for ns in telemetry_json.get("namespaces", []))
    l4_ok = (
        telemetry_response.status_code == 200
        and telemetry_json.get("readStatementTimeoutMillis") == 1000
        and telemetry_json.get("worstCaseWarmCeilingMillis") == 2000
        and len(telemetry_json.get("namespaces", [])) == 4
        and control_plane.get("cacheMode") == expected_cache_mode
        and control_plane.get("followerWaitTimeoutMillis") == 1200
        and control_plane.get("localHeapMaxWeightBytes") == 33554432
        and control_plane.get("maxSingleEntryBytes") == 524288
        and (
            not require_valkey
            or (
                telemetry_json.get("l4bEnabled") is True
                and telemetry_json.get("l4bHealthy") is True
                and local_entries_total == 0
                and control_plane.get("localHeapWeightBytes") == 0
            )
        )
    )
    results.append(evaluate_check(
        "L4_TELEMETRY_AND_PG_BUFFER",
        l4_ok,
        "Caching telemetry reports single-tier mode, 3-metric control plane, 1000ms read timeout, 1200ms follower cap, and PG buffer ratio",
        {
            "cacheMode": control_plane.get("cacheMode", ""),
            "l4bProvider": telemetry_json.get("l4bProvider", ""),
            "l4bEnabled": telemetry_json.get("l4bEnabled", False),
            "l4bHealthy": telemetry_json.get("l4bHealthy", False),
            "localEntriesTotal": local_entries_total,
            "cacheFallthroughRatioPercent": control_plane.get("cacheFallthroughRatioPercent", 0.0),
            "dbSaturationPercent": control_plane.get("dbSaturationPercent", 0.0),
            "shedRatePercent": control_plane.get("shedRatePercent", 0.0),
            "bufferHitRatioPercent": buffer_stats.get("bufferHitRatioPercent", 0.0),
            "telemetryLatencyMillis": telemetry_response.latency_millis,
        },
    ))

    stampede_response = requester(
        f"{base}/api/v1/labs/caching/benchmark",
        method="POST",
        headers=auth_headers,
        json_body={"scenario": "STAMPEDE_SINGLE_FLIGHT", "concurrency": 20},
    )
    stampede_json = json.loads(stampede_response.body_text) if stampede_response.status_code == 200 else {}
    stampede_expected_hits_key = "l4bHitCount" if require_valkey else "l4aHitCount"
    stampede_bypassed_hits_key = "l4aHitCount" if require_valkey else "l4bHitCount"
    l5_ok = (
        stampede_response.status_code == 200
        and stampede_json.get("databaseLoaderCalls") == 1
        and stampede_json.get(stampede_expected_hits_key) == 19
        and stampede_json.get(stampede_bypassed_hits_key, 0) == 0
        and stampede_json.get("invalidationPayloadBytes") == 0
        and stampede_json.get("withinTwoSecondCeiling") is True
    )
    results.append(evaluate_check(
        "L5_STAMPEDE_20_TO_1",
        l5_ok,
        "20 concurrent cache misses coalesce into exactly 1 DB load in single-tier mode with worst latency <= 2,000 ms",
        {
            "databaseLoaderCalls": stampede_json.get("databaseLoaderCalls"),
            "l4aHitCount": stampede_json.get("l4aHitCount"),
            "l4bHitCount": stampede_json.get("l4bHitCount"),
            "bestLatencyMillis": stampede_json.get("bestLatencyMillis"),
            "p95LatencyMillis": stampede_json.get("p95LatencyMillis"),
            "worstLatencyMillis": stampede_json.get("worstLatencyMillis"),
        },
    ))

    pull_response = requester(
        f"{base}/api/v1/labs/caching/benchmark",
        method="POST",
        headers=auth_headers,
        json_body={"scenario": "KEY_ONLY_PULL_CYCLE"},
    )
    pull_json = json.loads(pull_response.body_text) if pull_response.status_code == 200 else {}
    l6_ok = (
        pull_response.status_code == 200
        and pull_json.get("databaseLoaderCalls") == 2
        and pull_json.get(stampede_expected_hits_key) == 2
        and pull_json.get(stampede_bypassed_hits_key, 0) == 0
        and pull_json.get("invalidationPayloadBytes") == 0
        and pull_json.get("withinTwoSecondCeiling") is True
    )
    results.append(evaluate_check(
        "L6_KEY_ONLY_PULL_0B",
        l6_ok,
        "Key-Only invalidation (0 payload bytes) evicts active single-tier entry and triggers 1 lazy pull on next read",
        {
            "databaseLoaderCalls": pull_json.get("databaseLoaderCalls"),
            "l4aHitCount": pull_json.get("l4aHitCount"),
            "l4bHitCount": pull_json.get("l4bHitCount"),
            "invalidationPayloadBytes": pull_json.get("invalidationPayloadBytes"),
            "bestLatencyMillis": pull_json.get("bestLatencyMillis"),
            "worstLatencyMillis": pull_json.get("worstLatencyMillis"),
        },
    ))

    bypass_response = requester(
        f"{base}/api/v1/labs/caching/benchmark",
        method="POST",
        headers=auth_headers,
        json_body={"scenario": "OPEN_FINANCIAL_BYPASS", "concurrency": 5},
    )
    bypass_json = json.loads(bypass_response.body_text) if bypass_response.status_code == 200 else {}
    l7_ok = (
        bypass_response.status_code == 200
        and bypass_json.get("bypassOpenFinancialCount") == 5
        and bypass_json.get("l4aHitCount") == 0
        and bypass_json.get("l4bHitCount", 0) == 0
        and bypass_json.get("withinTwoSecondCeiling") is True
    )
    results.append(evaluate_check(
        "L7_OPEN_FINANCIAL_BYPASS",
        l7_ok,
        "All 5 open financial daily-settlement reads bypass L4 completely and execute live on L6 DB",
        {
            "bypassOpenFinancialCount": bypass_json.get("bypassOpenFinancialCount"),
            "bestLatencyMillis": bypass_json.get("bestLatencyMillis"),
            "worstLatencyMillis": bypass_json.get("worstLatencyMillis"),
        },
    ))

    return results


def run_web_probes(web_base_url: str, requester=send_http_request) -> list[dict[str, Any]]:
    base = web_base_url.rstrip("/")
    caching_page = requester(f"{base}/labs/caching")
    llms_txt = requester(f"{base}/llms.txt")
    llms_full = requester(f"{base}/llms-full.txt")
    legacy_concurrency = requester(f"{base}/concurrency-lab", follow_redirects=False)
    legacy_simulator = requester(f"{base}/simulator", follow_redirects=False)
    health_response = requester(f"{base}/health")

    l8_ok = (
        caching_page.status_code == 200
        and "nonce-" in caching_page.headers.get("content-security-policy", "")
        and llms_txt.status_code == 200
        and "max-age=300" in llms_txt.headers.get("cdn-cache-control", "")
        and "public-seo" in llms_txt.headers.get("cache-tag", "")
        and llms_full.status_code == 200
        and "public-geo" in llms_full.headers.get("cache-tag", "")
        and legacy_concurrency.status_code == 307
        and "no-store" in legacy_concurrency.headers.get("cache-control", "")
        and legacy_concurrency.headers.get("location") == "/labs/concurrency"
        and legacy_simulator.status_code == 307
        and "no-store" in legacy_simulator.headers.get("cache-control", "")
        and legacy_simulator.headers.get("location") == "/labs/simulator"
        and health_response.status_code == 200
        and health_response.headers.get("cache-control") == "no-store"
    )
    return [
        evaluate_check(
            "L8_WEB_CDN_SEO_AND_307_NO_STORE",
            l8_ok,
            "Next.js standalone serves /labs/caching (200+CSP nonce), /llms*.txt (CDN Cache-Tag), /health (no-store), legacy 307 no-store",
            {
                "cachingPageMillis": caching_page.latency_millis,
                "llmsTxtMillis": llms_txt.latency_millis,
                "legacyConcurrencyStatus": legacy_concurrency.status_code,
                "legacySimulatorStatus": legacy_simulator.status_code,
            },
        )
    ]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-url", default="http://127.0.0.1:8080")
    parser.add_argument("--web-url", default="")
    parser.add_argument("--email", default="admin@settlebook.dev")
    parser.add_argument("--password", default="Settlebook!2026")
    parser.add_argument("--tenant-code", default="CHICKEN_KING")
    parser.add_argument("--require-valkey", action="store_true")
    parser.add_argument("--json-out", type=Path, default=None)
    args = parser.parse_args(argv)

    checks = run_api_probes(
        api_base_url=args.api_url,
        email=args.email,
        password=args.password,
        tenant_code=args.tenant_code,
        require_valkey=args.require_valkey,
    )
    if args.web_url:
        checks.extend(run_web_probes(args.web_url))

    all_passed = all(item["passed"] for item in checks)
    report = {
        "apiUrl": args.api_url,
        "webUrl": args.web_url or None,
        "allPassed": all_passed,
        "passedCount": sum(1 for item in checks if item["passed"]),
        "totalChecks": len(checks),
        "checks": checks,
    }
    rendered = json.dumps(report, indent=2, ensure_ascii=False)
    if args.json_out is not None:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(rendered + "\n", encoding="utf-8")
    sys.stdout.write(rendered + "\n")
    return 0 if all_passed else 1


if __name__ == "__main__":
    sys.exit(main())
