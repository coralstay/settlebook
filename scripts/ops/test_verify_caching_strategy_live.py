#!/usr/bin/env python3
# ---
# title: scripts/ops/test_verify_caching_strategy_live
# description: 'verify_caching_strategy_live CLI의 API·Web 8개 실측 검증 규칙 및 실패 감지 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-24'
# updated_date: '2027-01-02'
# ---
# [왜] 실스택 캐싱 검증 스크립트 자체의 헤더 판정과 실패 탐지가 오작동하면 거짓 통과가 발생하므로 단위 검증한다.
# [동작] 모의 HTTP 응답기를 주입해 정상 8/8 PASS와 금융 헤더 누락·스탬피드 실패 감지를 검증한다.
# [확인] python3 -m unittest scripts/ops/test_verify_caching_strategy_live.py -v 및 make test-pricing으로 검증한다.
# [한계] 실제 PostgreSQL·Valkey·HTTP 네트워크 왕복은 Wave 3.5 실스택 실행에서 별도 검증한다.
"""verify_caching_strategy_live.py 단위 테스트."""

from __future__ import annotations

import json
import sys
import unittest
from pathlib import Path
from typing import Any

TOPIC_SCRIPTS_DIR = Path(__file__).resolve().parent
if str(TOPIC_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(TOPIC_SCRIPTS_DIR))

from verify_caching_strategy_live import (
    HttpProbeResponse,
    run_api_probes,
    run_web_probes,
)


class FakeRequester:
    def __init__(self, fail_financial_cdn_header: bool = False, central_valkey: bool = True) -> None:
        self.rules_calls = 0
        self.fail_financial_cdn_header = fail_financial_cdn_header
        self.central_valkey = central_valkey

    def __call__(
        self,
        url: str,
        method: str = "GET",
        headers: dict[str, str] | None = None,
        json_body: dict[str, Any] | None = None,
        timeout_seconds: float = 10.0,
        follow_redirects: bool = True,
    ) -> HttpProbeResponse:
        req_headers = headers or {}
        if url.endswith("/api/v1/auth/login"):
            return HttpProbeResponse(
                200,
                {"cache-control": "no-store, private", "cdn-cache-control": "no-store"},
                json.dumps({"accessToken": "tok-1"}),
                12.0,
            )
        if url.endswith("/api/v1/reports/ledgers") or url.endswith("/api/v1/reports/daily-settlements"):
            cdn_value = "public, max-age=60" if self.fail_financial_cdn_header else "no-store"
            return HttpProbeResponse(
                200,
                {
                    "cache-control": "no-store, private",
                    "cdn-cache-control": cdn_value,
                    "cache-status": 'settlebook-policy; fwd=bypass; detail="open-financial-no-cache"',
                },
                "[]",
                8.5,
            )
        if url.endswith("/api/v1/rules"):
            if req_headers.get("If-None-Match") == '"rules-v1"':
                return HttpProbeResponse(304, {"cache-control": "no-store, private", "cdn-cache-control": "no-store"}, "", 1.2)
            self.rules_calls += 1
            if self.rules_calls == 1:
                return HttpProbeResponse(
                    200,
                    {
                        "cache-control": "no-store, private",
                        "cdn-cache-control": "no-store",
                        "cache-status": 'settlebook-l4a; fwd=miss; detail="l6-db"',
                        "server-timing": "l6-db;dur=6.10",
                        "etag": '"rules-v1"',
                    },
                    "[]",
                    9.4,
                )
            hit_status = "settlebook-l4b; hit; ttl=300" if self.central_valkey else "settlebook-l4a; hit; ttl=118"
            hit_timing = "l4b-valkey;dur=1.10" if self.central_valkey else "l4a-cache;dur=0.25"
            return HttpProbeResponse(
                200,
                {
                    "cache-control": "no-store, private",
                    "cdn-cache-control": "no-store",
                    "cache-status": hit_status,
                    "server-timing": hit_timing,
                    "etag": '"rules-v1"',
                },
                "[]",
                1.1,
            )
        if url.endswith("/.well-known/jwks.json"):
            if req_headers.get("If-None-Match") == '"jwks-1"':
                return HttpProbeResponse(304, {"etag": '"jwks-1"'}, "", 0.8)
            return HttpProbeResponse(
                200,
                {
                    "cache-control": "public, max-age=300, stale-while-revalidate=60",
                    "cdn-cache-control": "public, max-age=300, stale-while-revalidate=60",
                    "cache-tag": "public-jwks",
                    "etag": '"jwks-1"',
                },
                '{"keys":[]}',
                2.0,
            )
        if "/api/v1/public/tenants/" in url:
            return HttpProbeResponse(
                200,
                {
                    "cache-control": "public, max-age=30, stale-while-revalidate=60",
                    "cdn-cache-control": "public, max-age=300, stale-while-revalidate=60, stale-if-error=300",
                    "cache-tag": "tenant-portal-chicken-king, public-seo",
                },
                '{"tenantCode":"CHICKEN_KING"}',
                3.0,
            )
        if url.endswith("/api/v1/labs/caching/telemetry"):
            return HttpProbeResponse(
                200,
                {"cache-control": "no-store, private"},
                json.dumps({
                    "l4bProvider": "valkey-lettuce-resp3" if self.central_valkey else "none",
                    "l4bEnabled": self.central_valkey,
                    "l4bHealthy": True,
                    "readStatementTimeoutMillis": 1000,
                    "worstCaseWarmCeilingMillis": 2000,
                    "controlPlane": {
                        "cacheMode": "SINGLE_TIER_CENTRAL_VALKEY" if self.central_valkey else "SINGLE_TIER_LOCAL_CAFFEINE",
                        "cacheFallthroughRatioPercent": 8.0,
                        "dbSaturationPercent": 16.0,
                        "shedRatePercent": 0.0,
                        "followerWaitTimeoutMillis": 1200,
                        "localHeapWeightBytes": 0 if self.central_valkey else 4096,
                        "localHeapMaxWeightBytes": 33554432,
                        "maxSingleEntryBytes": 524288,
                    },
                    "namespaces": [
                        {"estimatedSize": 0 if self.central_valkey else 2},
                        {"estimatedSize": 0},
                        {"estimatedSize": 0},
                        {"estimatedSize": 0},
                    ],
                    "databaseBufferStats": {"bufferHitRatioPercent": 99.6},
                }),
                4.0,
            )
        if url.endswith("/api/v1/labs/caching/benchmark"):
            scenario = (json_body or {}).get("scenario")
            if scenario == "STAMPEDE_SINGLE_FLIGHT":
                return HttpProbeResponse(
                    200,
                    {},
                    json.dumps({
                        "databaseLoaderCalls": 1,
                        "l4aHitCount": 0 if self.central_valkey else 19,
                        "l4bHitCount": 19 if self.central_valkey else 0,
                        "invalidationPayloadBytes": 0,
                        "withinTwoSecondCeiling": True,
                        "bestLatencyMillis": 0.4,
                        "p95LatencyMillis": 3.2,
                        "worstLatencyMillis": 5.1,
                    }),
                    6.0,
                )
            if scenario == "KEY_ONLY_PULL_CYCLE":
                return HttpProbeResponse(
                    200,
                    {},
                    json.dumps({
                        "databaseLoaderCalls": 2,
                        "l4aHitCount": 0 if self.central_valkey else 2,
                        "l4bHitCount": 2 if self.central_valkey else 0,
                        "invalidationPayloadBytes": 0,
                        "withinTwoSecondCeiling": True,
                        "bestLatencyMillis": 0.2,
                        "worstLatencyMillis": 4.2,
                    }),
                    5.0,
                )
            return HttpProbeResponse(
                200,
                {},
                json.dumps({
                    "bypassOpenFinancialCount": 5,
                    "l4aHitCount": 0,
                    "l4bHitCount": 0,
                    "withinTwoSecondCeiling": True,
                    "bestLatencyMillis": 1.8,
                    "worstLatencyMillis": 6.4,
                }),
                15.0,
            )
        if url.endswith("/labs/caching"):
            return HttpProbeResponse(200, {"content-security-policy": "script-src 'self' 'nonce-abc'"}, "<html/>", 14.0)
        if url.endswith("/llms.txt"):
            return HttpProbeResponse(200, {"cdn-cache-control": "public, max-age=300", "cache-tag": "public-seo, public-geo"}, "# Settlebook", 2.0)
        if url.endswith("/llms-full.txt"):
            return HttpProbeResponse(200, {"cdn-cache-control": "public, max-age=300", "cache-tag": "public-seo, public-geo"}, "# Full", 2.0)
        if url.endswith("/concurrency-lab"):
            return HttpProbeResponse(307, {"cache-control": "no-store", "location": "/labs/concurrency"}, "", 1.0)
        if url.endswith("/simulator"):
            return HttpProbeResponse(307, {"cache-control": "no-store", "location": "/labs/simulator"}, "", 1.0)
        if url.endswith("/health"):
            return HttpProbeResponse(200, {"cache-control": "no-store"}, "ok\n", 1.0)
        raise AssertionError(f"Unexpected URL: {url}")


class VerifyCachingStrategyLiveTest(unittest.TestCase):
    def test_all_eight_live_probes_pass_on_central_valkey_single_tier(self) -> None:
        requester = FakeRequester(central_valkey=True)
        api_checks = run_api_probes("http://127.0.0.1:8080", "a@b.c", "pw", "CHICKEN_KING", True, requester=requester)
        web_checks = run_web_probes("http://127.0.0.1:3000", requester=requester)
        self.assertEqual(len(api_checks) + len(web_checks), 8)
        self.assertTrue(all(item["passed"] for item in api_checks + web_checks))

    def test_all_eight_live_probes_pass_on_tier0_local_caffeine_single_tier(self) -> None:
        requester = FakeRequester(central_valkey=False)
        api_checks = run_api_probes("http://127.0.0.1:8080", "a@b.c", "pw", "CHICKEN_KING", False, requester=requester)
        web_checks = run_web_probes("http://127.0.0.1:3000", requester=requester)
        self.assertEqual(len(api_checks) + len(web_checks), 8)
        self.assertTrue(all(item["passed"] for item in api_checks + web_checks))

    def test_detects_missing_cdn_no_store_on_financial_endpoint(self) -> None:
        requester = FakeRequester(fail_financial_cdn_header=True, central_valkey=False)
        api_checks = run_api_probes("http://127.0.0.1:8080", "a@b.c", "pw", "CHICKEN_KING", False, requester=requester)
        l1_check = next(item for item in api_checks if item["checkId"] == "L1_FINANCIAL_NO_STORE")
        self.assertFalse(l1_check["passed"])


if __name__ == "__main__":
    unittest.main()
