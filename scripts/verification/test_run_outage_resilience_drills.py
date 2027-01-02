#!/usr/bin/env python3
# ---
# title: scripts.verification.test_run_outage_resilience_drills
# description: '3대 장애 훈련 CLI(scripts/verification/run_outage_resilience_drills.py) 순수 코어(HMAC 서명·3사 페이로드·판정 로직) 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-28'
# updated_date: '2027-01-02'
# ---
# [왜] 3대 장애 훈련 스크립트의 HMAC-SHA256 서명, 3사 웹훅 페이로드 생성, PASS/FAIL 판정 순수 코어가
#   오프라인 CI 환경에서도 Docker 없이 회귀 검증되도록 단위 테스트를 고정한다.
# [동작] compute_webhook_hmac_signature, build_delivery_webhook_payload(3사), evaluate_drill_results 및 --dry-run CLI를 단언한다.
# [확인] python3 -m unittest scripts/verification/test_run_outage_resilience_drills.py -v
# [한계] 실제 Docker 컨테이너 종료 및 드레인 통합 검증은 run_outage_resilience_drills.py 실실행과 OutageResilienceAndPubSubRawBufferIntegrationTest가 수행한다.

"""Unit tests for the pure functional core of scripts/verification/run_outage_resilience_drills.py."""

from __future__ import annotations

import datetime as dt
import json
import subprocess
import sys
import unittest
from pathlib import Path

REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from run_outage_resilience_drills import (
    build_delivery_webhook_payload,
    compute_webhook_hmac_signature,
    evaluate_drill_results,
)


class OutageResilienceDrillsUnitTest(unittest.TestCase):
    """Verify HMAC signing, 3-platform webhook payload builders, and verdict evaluation."""

    def test_hmac_signature_matches_canonical_v1_format(self) -> None:
        signature = compute_webhook_hmac_signature("secret-key", 1_798_420_000, b'{"eventId":"evt-1"}')
        self.assertTrue(signature.startswith("v1="))
        self.assertEqual(len(signature), 67)
        self.assertEqual(
            signature,
            compute_webhook_hmac_signature("secret-key", 1_798_420_000, b'{"eventId":"evt-1"}'),
        )
        self.assertNotEqual(
            signature,
            compute_webhook_hmac_signature("other-key", 1_798_420_000, b'{"eventId":"evt-1"}'),
        )

    def test_payload_builders_cover_all_three_platforms_and_reject_unknown(self) -> None:
        now_utc = dt.datetime(2026, 12, 28, 4, 0, 0, tzinfo=dt.timezone.utc)
        baemin = json.loads(
            build_delivery_webhook_payload("BAEMIN_SIM", "e1", "o1", "ST-1", now_utc, 20_000).decode("utf-8")
        )
        self.assertEqual(baemin["eventId"], "e1")
        self.assertEqual(baemin["amounts"]["foodAmount"], 20_000)

        coupang = json.loads(
            build_delivery_webhook_payload("COUPANG_EATS_SIM", "e2", "o2", "ST-1", now_utc, 25_000).decode("utf-8")
        )
        self.assertEqual(coupang["event_id"], "e2")
        self.assertEqual(coupang["gross_krw"], 25_000)

        yogiyo = json.loads(
            build_delivery_webhook_payload("YOGIYO_SIM", "e3", "o3", "ST-1", now_utc, 18_000).decode("utf-8")
        )
        self.assertEqual(yogiyo["meta"]["eventId"], "e3")
        self.assertEqual(yogiyo["order"]["grossKrw"], 18_000)

        with self.assertRaises(ValueError):
            build_delivery_webhook_payload("UNKNOWN", "e4", "o4", "ST-1", now_utc, 10_000)

    def test_evaluate_drill_results_and_dry_run_cli(self) -> None:
        pass_verdict = evaluate_drill_results({
            "valkey_outage": {"passed": True},
            "database_outage": {"passed": True},
            "was_outage": {"passed": True},
        })
        self.assertEqual(pass_verdict["verdict"], "PASS")
        self.assertEqual(pass_verdict["failed_checks"], [])

        fail_verdict = evaluate_drill_results({
            "valkey_outage": {"passed": True},
            "database_outage": {"passed": False},
            "was_outage": {"passed": True},
        })
        self.assertEqual(fail_verdict["verdict"], "FAIL")
        self.assertEqual(fail_verdict["failed_checks"], ["database_outage: failed or missing"])

        process = subprocess.run(
            [sys.executable, "-B", str(SCRIPTS_DIR / "run_outage_resilience_drills.py"), "--dry-run"],
            cwd=str(REPOSITORY_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(process.returncode, 0, process.stderr)
        dry_run_payload = json.loads(process.stdout)
        self.assertEqual(dry_run_payload["drills"], ["valkey_outage", "database_outage", "was_outage"])


if __name__ == "__main__":
    unittest.main()
