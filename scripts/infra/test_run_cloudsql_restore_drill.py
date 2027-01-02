#!/usr/bin/env python3
# ---
# title: scripts/infra/test_run_cloudsql_restore_drill
# description: 'Cloud SQL PITR 백업 준비 감사·임시 복제 검증·실패 시 finally 강제 삭제 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-20'
# updated_date: '2027-01-02'
# ---
# [왜] 실제 GCP 과금·네트워크 호출 없이도 Cloud SQL 백업 신선도·PITR 설정 판정과 임시 복제본 검증 및
#   중간 실패 시 finally 블록의 무조건 삭제 보장을 오프라인 단위 테스트로 검증해야 한다.
# [동작] 모의 gcloud runner를 주입해 읽기 전용 감사(정상·백업 누락/노후 실패), 전체 PITR 복제·검증·삭제,
#   복제 검증 실패 시 finally 강제 삭제, --dry-run CLI 종료 코드를 단언한다.
# [확인] python3 -m unittest scripts/infra/test_run_cloudsql_restore_drill.py -v 실행으로 검증한다.
# [한계] 실제 Cloud SQL 엔진 복원 소요 시간(RTO) 측정은 settlebook-coralstay 라이브 --execute-clone 실행으로 보완한다.
"""scripts/infra/run_cloudsql_restore_drill.py 오프라인 단위 테스트."""
from __future__ import annotations

import datetime as dt
import json
import sys
import unittest
from pathlib import Path
from typing import List, Sequence, Tuple

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import run_cloudsql_restore_drill as dr  # noqa: E402


def _healthy_instance(name: str = "settlebook-pg-9623ed", *, private_ip: str = "10.30.0.3") -> dict:
    return {
        "name": name,
        "state": "RUNNABLE",
        "databaseVersion": "POSTGRES_18",
        "ipAddresses": [{"type": "PRIVATE", "ipAddress": private_ip}],
        "settings": {
            "tier": "db-f1-micro",
            "deletionProtectionEnabled": False,
            "ipConfiguration": {
                "ipv4Enabled": False,
                "sslMode": "ENCRYPTED_ONLY",
            },
            "backupConfiguration": {
                "enabled": True,
                "pointInTimeRecoveryEnabled": True,
                "transactionLogRetentionDays": 7,
            },
        },
    }


class CloudSqlRestoreDrillUnitTest(unittest.TestCase):
    def test_evaluate_source_readiness_passes_and_catches_stale_or_unprotected_state(self) -> None:
        now = dt.datetime(2026, 12, 20, 3, 0, 0, tzinfo=dt.timezone.utc)
        backups = [{"status": "SUCCESSFUL", "endTime": "2026-12-19T18:05:00Z"}]
        res = dr.evaluate_source_readiness(_healthy_instance(), backups, now_utc=now)
        self.assertTrue(res["passed"], res["failures"])
        self.assertEqual(res["transaction_log_retention_days"], 7)

        stale_backups = [{"status": "SUCCESSFUL", "endTime": "2026-12-15T00:00:00Z"}]
        stale_res = dr.evaluate_source_readiness(_healthy_instance(), stale_backups, now_utc=now)
        self.assertFalse(stale_res["passed"])
        self.assertTrue(any("threshold" in f for f in stale_res["failures"]))

    def test_execute_clone_verifies_private_clone_and_deletes_unconditionally(self) -> None:
        calls: List[Tuple[str, ...]] = []

        def fake_runner(args: Sequence[str]) -> Tuple[int, str, str]:
            calls.append(tuple(args))
            if args[:3] == ["sql", "instances", "describe"]:
                inst = args[3]
                return 0, json.dumps(_healthy_instance(inst)), ""
            if args[:3] == ["sql", "backups", "list"]:
                return 0, json.dumps([{"status": "SUCCESSFUL", "endTime": "2026-12-19T18:05:00Z"}]), ""
            if args[:3] == ["sql", "instances", "clone"]:
                return 0, "op-clone-123\n", ""
            if args[:3] == ["sql", "operations", "wait"]:
                return 0, "", ""
            if args[:3] == ["sql", "instances", "delete"]:
                return 0, "op-del-456\n", ""
            return 1, "", "unexpected"

        fixed_now = lambda: dt.datetime(2026, 12, 20, 3, 10, 0, tzinfo=dt.timezone.utc)
        report = dr.run_restore_drill(
            project_id="settlebook-coralstay",
            source_instance="settlebook-pg-9623ed",
            execute_clone=True,
            runner=fake_runner,
            now_fn=fixed_now,
        )
        self.assertEqual(report["status"], "PASS", report["failures"])
        self.assertEqual(report["clone_drill"]["clone_operation"], "op-clone-123")
        self.assertTrue(report["clone_drill"]["clone_created"])
        self.assertTrue(report["clone_drill"]["clone_deleted"])
        self.assertTrue(report["clone_drill"]["clone_verification"]["passed"])
        self.assertTrue(any(c[:3] == ("sql", "operations", "wait") and "op-clone-123" in c for c in calls))
        self.assertTrue(any(c[:3] == ("sql", "instances", "delete") for c in calls))

    def test_execute_clone_deletes_clone_in_finally_even_when_verification_fails(self) -> None:
        deleted_names: List[str] = []

        def fake_runner(args: Sequence[str]) -> Tuple[int, str, str]:
            if args[:3] == ["sql", "instances", "describe"]:
                inst = args[3]
                if inst.startswith(dr.DRILL_CLONE_PREFIX):
                    bad_clone = _healthy_instance(inst)
                    bad_clone["settings"]["ipConfiguration"]["ipv4Enabled"] = True
                    return 0, json.dumps(bad_clone), ""
                return 0, json.dumps(_healthy_instance(inst)), ""
            if args[:3] == ["sql", "backups", "list"]:
                return 0, json.dumps([{"status": "SUCCESSFUL", "endTime": "2026-12-19T18:05:00Z"}]), ""
            if args[:3] == ["sql", "instances", "clone"]:
                return 0, "op-clone-bad\n", ""
            if args[:3] == ["sql", "operations", "wait"]:
                return 0, "", ""
            if args[:3] == ["sql", "instances", "delete"]:
                deleted_names.append(args[3])
                return 0, "op-del-bad\n", ""
            return 1, "", "unexpected"

        report = dr.run_restore_drill(
            project_id="settlebook-coralstay",
            source_instance="settlebook-pg-9623ed",
            execute_clone=True,
            runner=fake_runner,
            now_fn=lambda: dt.datetime(2026, 12, 20, 3, 15, 0, tzinfo=dt.timezone.utc),
        )
        self.assertEqual(report["status"], "FAIL")
        self.assertTrue(report["clone_drill"]["clone_deleted"])
        self.assertEqual(len(deleted_names), 1)

    def test_dry_run_and_invalid_instance_validation(self) -> None:
        self.assertEqual(dr.main(["--execute-clone", "--dry-run"]), 0)
        self.assertEqual(dr.main(["--instance", "BAD_NAME!!"]), 2)


if __name__ == "__main__":
    unittest.main()
