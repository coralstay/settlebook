#!/usr/bin/env python3
# ---
# title: scripts/ops/test_run_synthetic_traffic
# description: '합성 트래픽·장애 훈련 CLI(scripts/ops/run_synthetic_traffic.py)의 SSRF 차단·HMAC-SHA256 서명·하트비트·카나리 충전·카오스 강제 원복 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-20'
# updated_date: '2027-01-02'
# ---
# [왜] 외부 네트워크 없이도 합성 트래픽 실행기의 호스트 화이트리스트(SSRF 차단), 웹훅 서명 계산, 콜드 스타트 재시도,
#   하트비트·카나리 모수 게이트, 그리고 chaos-drill 중 예외·실패 발생 시 finally 블록의 DELETE /sim/chaos 강제 원복을 검증해야 한다.
# [동작] 메모리 내 StubHttpTransport를 주입해 validate_target_url, sign_webhook, run_heartbeat, run_canary_fill,
#   run_chaos_drill(정상 개방·복구 및 중간 실패 시 강제 원복), --dry-run CLI 종료 코드를 단위 테스트한다.
# [확인] python3 -m unittest scripts/ops/test_run_synthetic_traffic.py -v 및 GitHub Actions ci.yml로 검증한다.
# [한계] 실제 Cloud Run 콜드 스타트 및 Cloud Monitoring 로그 지표 반영은 원격 synthetic-traffic.yml 실행으로 별도 검증한다.
"""scripts/ops/run_synthetic_traffic.py 오프라인 단위 테스트."""
from __future__ import annotations

import datetime as dt
import json
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any, Dict, List, Optional, Set, Tuple

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import run_synthetic_traffic as st  # noqa: E402


class FakeSettlebookBackend:
    """In-memory stub simulating settlebook-web proxy -> settlebook-api + external-simulator."""

    def __init__(self, *, cold_failures_before_ready: int = 0, fail_on_chaos_order: int = 0) -> None:
        self.cold_failures_remaining = cold_failures_before_ready
        self.fail_on_chaos_order = fail_on_chaos_order
        self.calls: List[Tuple[str, str]] = []
        self.full_calls: List[Tuple[str, str]] = []
        self.seen_events: Set[str] = set()
        self.chaos_mode = "NONE"
        self.chaos_remaining = -1
        self.chaos_latency_ms = 0
        self.cb_state = "CLOSED"
        self.cb_failed_calls = 0
        self.cb_not_permitted = 0
        self.cb_polls_after_reset = 0
        self.failed_vouchers: List[str] = []
        self.sent_vouchers: List[str] = []
        self.business_date = "2026-12-20"
        self.chaos_order_counter = 0

    def request(
        self,
        method: str,
        url: str,
        *,
        headers: Optional[Dict[str, str]] = None,
        body: Optional[bytes] = None,
        timeout: float = 25.0,
    ) -> st.HttpResponse:
        path = url.split(".run.app", 1)[-1]
        self.calls.append((method, path))
        self.full_calls.append((method, url))

        if self.cold_failures_remaining > 0 and path == "/":
            self.cold_failures_remaining -= 1
            return st.HttpResponse(status=503, body="cold starting", latency_ms=120.0, error="HTTP 503")

        if method == "GET" and path in ("/", "/v3/api-docs"):
            return st.HttpResponse(status=200, body="{}", latency_ms=25.0)

        if path == "/sim/chaos":
            if method in ("PUT", "DELETE"):
                auth = (headers or {}).get("Authorization", "")
                if auth != "Bearer stub-jwt-token":
                    return st.HttpResponse(status=401, body="unauthorized", latency_ms=5.0, error="HTTP 401")
            if method == "GET":
                return self._ok_json(
                    {
                        "erpFailureMode": self.chaos_mode,
                        "remainingFailures": self.chaos_remaining,
                        "latencyMs": self.chaos_latency_ms,
                    }
                )
            if method == "PUT":
                req = json.loads((body or b"{}").decode("utf-8"))
                self.chaos_mode = req.get("erpFailureMode", "NONE")
                self.chaos_remaining = int(req.get("failNextCount", -1))
                self.chaos_latency_ms = int(req.get("latencyMs", 0))
                return self._ok_json(
                    {
                        "erpFailureMode": self.chaos_mode,
                        "remainingFailures": self.chaos_remaining,
                        "latencyMs": self.chaos_latency_ms,
                    }
                )
            if method == "DELETE":
                self.chaos_mode = "NONE"
                self.chaos_remaining = -1
                self.chaos_latency_ms = 0
                self.cb_polls_after_reset = 0
                return self._ok_json({"erpFailureMode": "NONE", "remainingFailures": -1, "latencyMs": 0})

        if method == "POST" and path == "/api/v1/auth/login":
            return self._ok_json({"accessToken": "stub-jwt-token"})

        if method == "POST" and path.startswith("/webhooks/"):
            payload = json.loads((body or b"{}").decode("utf-8"))
            event_id = str(payload.get("eventId") or payload.get("event_id"))
            event_type = str(payload.get("eventType") or payload.get("action") or "ORDER_COMPLETED")
            if event_id.startswith("chaos-"):
                self.chaos_order_counter += 1
                if self.fail_on_chaos_order and self.chaos_order_counter == self.fail_on_chaos_order:
                    return st.HttpResponse(status=500, body="injected error", latency_ms=40.0, error="HTTP 500")
            if event_id in self.seen_events:
                return st.HttpResponse(
                    status=202,
                    body=json.dumps(
                        {
                            "status": "DUPLICATE_IGNORED",
                            "businessDate": self.business_date,
                            "ledgerEntryId": None,
                            "voucherId": None,
                        }
                    ),
                    latency_ms=18.0,
                )
            self.seen_events.add(event_id)
            voucher_id = f"vch-{len(self.seen_events)}"
            self._simulate_inline_erp_dispatch(voucher_id)
            status_val = "REVERSED" if event_type in ("ORDER_CANCELLED", "CANCELLED") else "PROCESSED"
            return st.HttpResponse(
                status=202,
                body=json.dumps(
                    {
                        "status": status_val,
                        "businessDate": self.business_date,
                        "ledgerEntryId": f"led-{len(self.seen_events)}",
                        "voucherId": voucher_id,
                    }
                ),
                latency_ms=32.0,
            )

        if method == "POST" and path == "/sim/delivery/dispatch":
            auth = (headers or {}).get("Authorization", "")
            if auth != "Bearer stub-jwt-token":
                return st.HttpResponse(status=401, body="unauthorized", latency_ms=5.0, error="HTTP 401")
            req = json.loads((body or b"{}").decode("utf-8"))
            dup = int(req.get("duplicateCount", 1))
            resps = []
            for idx in range(dup):
                if idx == 0:
                    self.sent_vouchers.append(f"vch-sim-{req['eventId']}")
                    resps.append(
                        json.dumps(
                            {
                                "status": "PROCESSED",
                                "businessDate": self.business_date,
                                "ledgerEntryId": "led-sim",
                                "voucherId": f"vch-sim-{req['eventId']}",
                            }
                        )
                    )
                else:
                    resps.append(
                        json.dumps(
                            {
                                "status": "DUPLICATE_IGNORED",
                                "businessDate": self.business_date,
                                "ledgerEntryId": None,
                                "voucherId": None,
                            }
                        )
                    )
            return self._ok_json(
                {
                    "platformCode": req["platformCode"],
                    "dispatchedCount": dup,
                    "statusCodes": [202] * dup,
                    "responses": resps,
                }
            )

        if method == "GET" and path == "/api/v1/reports/stores":
            return self._ok_json([{"code": "CK-GANGNAM"}, {"code": "CK-HONGDAE"}])

        if method == "GET" and path.startswith("/api/v1/reports/ledgers"):
            has_next = "cursorDate=" not in path
            return self._ok_json(
                {
                    "items": [{"id": "led-1"}, {"id": "led-2"}],
                    "hasNext": has_next,
                    "nextCursorDate": self.business_date if has_next else None,
                    "nextCursorId": "00000000-0000-0000-0000-000000000001" if has_next else None,
                }
            )

        if method == "GET" and path.startswith("/api/v1/reports/daily-settlements"):
            return self._ok_json([{"storeCode": "CK-GANGNAM", "grossSalesKrw": 28000}])

        if method == "GET" and path == "/api/v1/vouchers/circuit-breaker":
            if self.chaos_mode == "NONE" and self.cb_state == "OPEN":
                self.cb_polls_after_reset += 1
                if self.cb_polls_after_reset >= 2:
                    self.cb_state = "HALF_OPEN"
            return self._ok_json(
                {
                    "name": "accounting-erp",
                    "state": self.cb_state,
                    "failureRate": 100.0 if self.cb_state == "OPEN" else 0.0,
                    "failedCalls": self.cb_failed_calls,
                    "successfulCalls": len(self.sent_vouchers),
                    "notPermittedCalls": self.cb_not_permitted,
                }
            )

        if method == "GET" and path.startswith("/api/v1/vouchers?"):
            if "status=FAILED" in path:
                return self._ok_json([{"id": vid, "status": "FAILED"} for vid in self.failed_vouchers])
            return self._ok_json([])

        if method == "POST" and path == "/api/v1/vouchers/replay-failed":
            replayed = [{"voucherId": vid, "status": "SENT"} for vid in self.failed_vouchers]
            self.sent_vouchers.extend(self.failed_vouchers)
            self.failed_vouchers.clear()
            self.cb_state = "CLOSED"
            return self._ok_json(replayed)

        if method == "POST" and path == "/api/v1/admin/maintenance/retention":
            return self._ok_json(
                {
                    "purgedExpiredRefreshTokens": 4,
                    "purgedPublishedOutboxEvents": 12,
                    "missingUpcomingPartitions": [],
                    "stepErrors": [],
                    "executedAt": "2026-12-20T03:00:00Z",
                }
            )

        if method == "POST" and path == "/api/v1/reconciliations/run":
            if self.failed_vouchers:
                return self._ok_json(
                    {
                        "status": "MISMATCHED",
                        "discrepancyKrw": len(self.failed_vouchers) * 26000,
                        "platformTotalKrw": 100000,
                        "ledgerTotalKrw": 100000,
                        "erpVoucherTotalKrw": 0,
                    }
                )
            return self._ok_json(
                {
                    "status": "MATCHED",
                    "discrepancyKrw": 0,
                    "platformTotalKrw": 100000,
                    "ledgerTotalKrw": 100000,
                    "erpVoucherTotalKrw": 100000,
                }
            )

        return st.HttpResponse(status=404, body="not found", latency_ms=10.0, error="HTTP 404")

    def _simulate_inline_erp_dispatch(self, voucher_id: str) -> None:
        if self.cb_state == "OPEN":
            self.cb_not_permitted += 1
            self.failed_vouchers.append(voucher_id)
            return
        if self.chaos_mode != "NONE":
            self.cb_failed_calls += 1
            self.failed_vouchers.append(voucher_id)
            if self.cb_failed_calls >= 4:
                self.cb_state = "OPEN"
            return
        self.sent_vouchers.append(voucher_id)

    @staticmethod
    def _ok_json(payload: Any) -> st.HttpResponse:
        return st.HttpResponse(status=200, body=json.dumps(payload), latency_ms=22.0)


class SyntheticTrafficUnitTest(unittest.TestCase):
    def test_validate_target_url_enforces_cloudrun_ssrf_whitelist(self) -> None:
        self.assertEqual(
            st.validate_target_url("https://settlebook-web-nwdgfa6bwq-du.a.run.app/"),
            "https://settlebook-web-nwdgfa6bwq-du.a.run.app",
        )
        self.assertEqual(
            st.validate_target_url("https://green---settlebook-web-nwdgfa6bwq-du.a.run.app"),
            "https://green---settlebook-web-nwdgfa6bwq-du.a.run.app",
        )
        self.assertEqual(
            st.validate_target_url("https://canary---settlebook-web-521402389757.asia-northeast3.run.app"),
            "https://canary---settlebook-web-521402389757.asia-northeast3.run.app",
        )
        for bad in (
            "http://settlebook-web-nwdgfa6bwq-du.a.run.app",
            "https://evil.example.com",
            "https://settlebook-api-nwdgfa6bwq-du.a.run.app",
            "https://settlebook-web-nwdgfa6bwq-du.a.run.app/api",
            "http://169.254.169.254",
            "http://localhost:8080",
        ):
            with self.assertRaises(ValueError, msg=f"Expected rejection for {bad}"):
                st.validate_target_url(bad)

        self.assertEqual(st.validate_target_url("http://localhost:8080", allow_local=True), "http://localhost:8080")

    def test_sign_webhook_matches_hmac_sha256_contract(self) -> None:
        body = b'{"eventId":"e1"}'
        sig = st.sign_webhook("dev-baemin-hmac-secret", 1700000000, body)
        self.assertTrue(sig.startswith("v1="))
        self.assertEqual(len(sig), 67)
        self.assertEqual(sig, st.sign_webhook("dev-baemin-hmac-secret", 1700000000, body))

    def test_heartbeat_passes_with_coldstart_retry_and_keyset_pagination(self) -> None:
        stub = FakeSettlebookBackend(cold_failures_before_ready=2)
        cfg = st.TrafficConfig(mode="heartbeat", target_url=st.DEFAULT_TARGET_URL, warmup_retry_sleep=0.0)
        fixed_now = lambda: dt.datetime(2026, 12, 20, 3, 0, 0, tzinfo=dt.timezone.utc)
        report = st.run_heartbeat(stub, cfg, run_id="hbtest01", now_fn=fixed_now, sleep_fn=lambda _: None)

        self.assertEqual(report["status"], "PASS", report["failures"])
        self.assertEqual(report["reconciliation"]["status"], "MATCHED")
        self.assertEqual(report["reconciliation"]["discrepancyKrw"], 0)
        step_names = [s["name"] for s in report["steps"]]
        for required in (
            "baemin_order_completed",
            "baemin_duplicate_idempotency",
            "simulator_coupang_dispatch",
            "baemin_cancel_reversal",
            "report_ledgers_page2_keyset",
            "reconciliation_3way_matched",
        ):
            self.assertIn(required, step_names)

        md = st.render_markdown_summary(report)
        self.assertIn("PASS", md)
        self.assertIn("MATCHED", md)

    def test_canary_fill_meets_rollout_sample_threshold_and_enforces_caps(self) -> None:
        stub = FakeSettlebookBackend()
        cfg = st.TrafficConfig(
            mode="canary-fill",
            target_url=st.DEFAULT_TARGET_URL,
            read_requests=20,
            write_orders=4,
            warmup_retry_sleep=0.0,
        )
        report = st.run_canary_fill(stub, cfg, run_id="cantest01", sleep_fn=lambda _: None)
        self.assertEqual(report["status"], "PASS", report["failures"])
        self.assertTrue(report["canary_gate"]["passed"])
        self.assertEqual(report["canary_gate"]["total_requests"], 25)
        self.assertEqual(report["canary_gate"]["failed_requests"], 0)

        bad_cfg = st.TrafficConfig(mode="canary-fill", target_url=st.DEFAULT_TARGET_URL, read_requests=999)
        with self.assertRaises(ValueError):
            st.run_canary_fill(stub, bad_cfg, run_id="badcap")

    def test_resolve_canary_baseline_url_derives_stable_and_enforces_ssrf_whitelist(self) -> None:
        canary_url = "https://canary---settlebook-web-nwdgfa6bwq-du.a.run.app"
        stable_url = "https://stable---settlebook-web-nwdgfa6bwq-du.a.run.app"
        self.assertEqual(st.derive_stable_baseline_url(canary_url), stable_url)
        self.assertIsNone(st.derive_stable_baseline_url(stable_url))
        self.assertIsNone(st.derive_stable_baseline_url(st.DEFAULT_TARGET_URL))
        self.assertIsNone(st.derive_stable_baseline_url("https://green---settlebook-web-nwdgfa6bwq-du.a.run.app"))

        self.assertEqual(st.resolve_canary_baseline_url(canary_url), stable_url)
        self.assertIsNone(st.resolve_canary_baseline_url(canary_url, skip_baseline_prewarm=True))
        self.assertIsNone(st.resolve_canary_baseline_url(stable_url, baseline_url=stable_url))

        with self.assertRaises(ValueError):
            st.resolve_canary_baseline_url(canary_url, baseline_url="https://evil.example.com")

    def test_canary_fill_prewarms_stable_baseline_strictly_before_canary_requests(self) -> None:
        stub = FakeSettlebookBackend()
        canary_url = "https://canary---settlebook-web-nwdgfa6bwq-du.a.run.app"
        stable_url = "https://stable---settlebook-web-nwdgfa6bwq-du.a.run.app"
        cfg = st.TrafficConfig(
            mode="canary-fill",
            target_url=canary_url,
            read_requests=20,
            write_orders=4,
            warmup_retry_sleep=0.0,
        )
        self.assertEqual(st.TrafficConfig(mode="canary-fill", target_url=canary_url).read_requests, 200)
        report = st.run_canary_fill(stub, cfg, run_id="symtest01", sleep_fn=lambda _: None)

        self.assertEqual(report["status"], "PASS", report["failures"])
        self.assertIn("baseline_prewarm", report)
        bp = report["baseline_prewarm"]
        self.assertEqual(bp["baseline_url"], stable_url)
        self.assertEqual(bp["status"], "PASS")
        self.assertEqual(bp["total_requests"], 20)
        self.assertEqual(bp["failed_requests"], 0)
        self.assertIn("대조군 선예열", st.render_markdown_summary(report))

        stable_indices = [idx for idx, (_, url) in enumerate(stub.full_calls) if url.startswith(stable_url)]
        canary_indices = [idx for idx, (_, url) in enumerate(stub.full_calls) if url.startswith(canary_url)]
        self.assertTrue(stable_indices, "expected stable--- baseline pre-warm calls")
        self.assertTrue(canary_indices, "expected canary--- fill calls")
        self.assertLess(
            max(stable_indices),
            min(canary_indices),
            "all stable--- pre-warm calls must complete before the first canary--- call",
        )
        # Baseline pre-warm must remain read-only (no webhook writes against stable---)
        stable_methods_paths = [(m, u) for m, u in stub.full_calls if u.startswith(stable_url)]
        self.assertFalse(any("/webhooks/" in u for _, u in stable_methods_paths))

    def test_cli_dry_run_canary_fill_includes_baseline_prewarm_and_200_default(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out_json = Path(tmp) / "canary-plan.json"
            rc = st.main(
                [
                    "--mode",
                    "canary-fill",
                    "--target-url",
                    "https://canary---settlebook-web-nwdgfa6bwq-du.a.run.app",
                    "--dry-run",
                    "--json-out",
                    str(out_json),
                ]
            )
            self.assertEqual(rc, 0)
            plan = json.loads(out_json.read_text(encoding="utf-8"))
            self.assertEqual(plan["bounds"]["read_requests"], 200)
            self.assertEqual(plan["baseline_url"], "https://stable---settlebook-web-nwdgfa6bwq-du.a.run.app")
            self.assertTrue(plan["planned_steps"][0].startswith("baseline_prewarm("))

            out_skip = Path(tmp) / "canary-skip.json"
            rc_skip = st.main(
                [
                    "--mode",
                    "canary-fill",
                    "--target-url",
                    "https://canary---settlebook-web-nwdgfa6bwq-du.a.run.app",
                    "--skip-baseline-prewarm",
                    "--dry-run",
                    "--json-out",
                    str(out_skip),
                ]
            )
            self.assertEqual(rc_skip, 0)
            skip_plan = json.loads(out_skip.read_text(encoding="utf-8"))
            self.assertNotIn("baseline_url", skip_plan)
            self.assertTrue(skip_plan["planned_steps"][0].startswith("warmup("))

    def test_chaos_drill_opens_circuit_breaker_and_recovers_cleanly(self) -> None:
        stub = FakeSettlebookBackend()
        cfg = st.TrafficConfig(
            mode="chaos-drill",
            target_url=st.DEFAULT_TARGET_URL,
            allow_chaos=True,
            warmup_retry_sleep=0.0,
            cb_poll_interval=0.0,
            cb_recovery_timeout=5.0,
        )
        report = st.run_chaos_drill(stub, cfg, run_id="chaostest01", sleep_fn=lambda _: None)
        self.assertEqual(report["status"], "PASS", report["failures"])
        cd = report["chaos_drill"]
        self.assertTrue(cd["circuit_breaker_opened"])
        self.assertGreaterEqual(cd["failed_vouchers_during_chaos"], 4)
        self.assertEqual(cd["outage_reconciliation_status"], "MISMATCHED")
        self.assertTrue(cd["chaos_reset_verified"])
        self.assertEqual(cd["final_circuit_breaker"]["state"], "CLOSED")
        self.assertEqual(report["reconciliation"]["status"], "MATCHED")
        self.assertEqual(stub.chaos_mode, "NONE")
        self.assertEqual(stub.failed_vouchers, [])

    def test_chaos_drill_always_resets_simulator_even_when_mid_drill_fails(self) -> None:
        stub = FakeSettlebookBackend(fail_on_chaos_order=2)
        cfg = st.TrafficConfig(
            mode="chaos-drill",
            target_url=st.DEFAULT_TARGET_URL,
            allow_chaos=True,
            warmup_retry_sleep=0.0,
            cb_poll_interval=0.0,
            cb_recovery_timeout=5.0,
        )
        report = st.run_chaos_drill(stub, cfg, run_id="chaosfail01", sleep_fn=lambda _: None)
        self.assertEqual(report["status"], "FAIL")
        self.assertEqual(stub.chaos_mode, "NONE")
        self.assertIn(("DELETE", "/sim/chaos"), stub.calls)
        self.assertTrue(report["chaos_drill"]["chaos_reset_verified"])

    def test_chaos_drill_rejected_without_explicit_confirmation(self) -> None:
        self.assertEqual(st.main(["--mode", "chaos-drill"]), 2)

    def test_retention_maintenance_triggers_admin_purge_and_renders_summary(self) -> None:
        stub = FakeSettlebookBackend()
        cfg = st.TrafficConfig(mode="retention-maintenance", target_url=st.DEFAULT_TARGET_URL, warmup_retry_sleep=0.0)
        report = st.run_retention_maintenance(stub, cfg, run_id="rettest01", sleep_fn=lambda _: None)
        self.assertEqual(report["status"], "PASS", report["failures"])
        self.assertEqual(report["retention"]["purgedExpiredRefreshTokens"], 4)
        self.assertEqual(report["retention"]["purgedPublishedOutboxEvents"], 12)
        self.assertIn("만료 토큰 삭제 `4`건", st.render_markdown_summary(report))

    def test_cli_dry_run_writes_valid_json_without_network(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out_json = Path(tmp) / "plan.json"
            rc = st.main(["--mode", "heartbeat", "--dry-run", "--json-out", str(out_json)])
            self.assertEqual(rc, 0)
            plan = json.loads(out_json.read_text(encoding="utf-8"))
            self.assertEqual(plan["status"], "DRY_RUN")
            self.assertEqual(plan["mode"], "heartbeat")
            self.assertGreaterEqual(len(plan["planned_steps"]), 5)


if __name__ == "__main__":
    unittest.main()
