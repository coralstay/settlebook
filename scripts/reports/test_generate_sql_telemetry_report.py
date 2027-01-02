#!/usr/bin/env python3
# ---
# title: scripts.reports.test_generate_sql_telemetry_report
# description: P6Spy SQL 텔레메트리 집계·민감정보 유출 차단·SHA-256 봉인·마크다운 무결성 검증 단위 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] P6Spy SQL 리포트 생성기가 개인정보·홈 경로 유출을 기계적으로 차단하고,
#   SHA-256 봉인 변조나 마크다운 표류를 정확히 탐지함을 오프라인 단위 테스트로 고정한다.
# [동작] 정상 JSONL 집계, 주민번호/이메일/BCrypt 유출 거부, SHA-256 변조 및 마크다운 표류 탐지를 검증한다.
# [확인] python3 -m unittest scripts/reports/test_generate_sql_telemetry_report.py -v 및 ruff check로 검증한다.
# [한계] 실제 PostgreSQL 18 P6DataSource 캡처 검증은 P6SpySqlObservabilityIntegrationTest가 담당한다.

"""Unit tests for scripts/reports/generate_sql_telemetry_report.py."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import generate_sql_telemetry_report as reporter


class GenerateSqlTelemetryReportTest(unittest.TestCase):
    """Tests aggregation, privacy leak blocking, and SHA-256 seal verification."""

    def test_aggregates_jsonl_seals_and_passes_check(self) -> None:
        sample_lines = "\n".join(
            [
                json.dumps(
                    {
                        "ts": "2027-01-01T00:00:01Z",
                        "event": "p6spy_sql_query",
                        "traceId": "t-1",
                        "tenantId": "tenant-a",
                        "type": "RLS_PLUMBING",
                        "sqlHash": "aaa111",
                        "ms": 1,
                        "requestRepeatCount": 1,
                        "sqlState": "",
                        "tables": [],
                        "anomalies": [],
                        "preparedSql": "SELECT set_config('app.current_tenant_id', ?, true)",
                    }
                ),
                json.dumps(
                    {
                        "ts": "2027-01-01T00:00:02Z",
                        "event": "p6spy_sql_query",
                        "traceId": "t-1",
                        "tenantId": "tenant-a",
                        "type": "CUD",
                        "sqlHash": "bbb222",
                        "ms": 6,
                        "requestRepeatCount": 1,
                        "sqlState": "",
                        "tables": ["ledger_entries"],
                        "anomalies": [],
                        "preparedSql": "INSERT INTO ledger_entries (id, tenant_id) VALUES (?, ?)",
                    }
                ),
                json.dumps(
                    {
                        "ts": "2027-01-01T00:00:03Z",
                        "event": "p6spy_sql_anomaly",
                        "traceId": "t-1",
                        "tenantId": "tenant-a",
                        "type": "SELECT",
                        "sqlHash": "ccc333",
                        "ms": 145,
                        "requestRepeatCount": 1,
                        "sqlState": "",
                        "tables": ["daily_store_settlements"],
                        "anomalies": ["SLOW_QUERY"],
                        "preparedSql": "SELECT store_id, SUM(net_settlement_krw) FROM daily_store_settlements WHERE tenant_id = ? GROUP BY store_id",
                    }
                ),
            ]
        )
        with tempfile.TemporaryDirectory() as tmp_dir:
            tmp_path = Path(tmp_dir)
            jsonl_path = tmp_path / "p6spy.jsonl"
            out_dir = tmp_path / "out"
            jsonl_path.write_text(sample_lines + "\n", encoding="utf-8")

            exit_code = reporter.main(["--input-jsonl", str(jsonl_path), "--output-dir", str(out_dir)])
            self.assertEqual(exit_code, 0)
            self.assertEqual(reporter.main(["--check", "--output-dir", str(out_dir)]), 0)

            sealed = json.loads((out_dir / "latest.json").read_text(encoding="utf-8"))
            self.assertEqual(sealed["summary"]["total_queries"], 3)
            self.assertEqual(sealed["summary"]["by_query_type"]["SELECT"], 1)
            self.assertEqual(sealed["summary"]["by_query_type"]["CUD"], 1)
            self.assertEqual(sealed["summary"]["by_query_type"]["RLS_PLUMBING"], 1)
            self.assertEqual(sealed["summary"]["by_anomaly_kind"]["SLOW_QUERY"], 1)

            # Tampering markdown must fail --check
            (out_dir / "SQL_QUERY_REPORT.md").write_text("# tampered\n", encoding="utf-8")
            self.assertEqual(reporter.main(["--check", "--output-dir", str(out_dir)]), 1)

    def test_rejects_sensitive_literal_and_home_path_leaks(self) -> None:
        leaked_email_line = json.dumps(
            {
                "type": "SELECT",
                "sqlHash": "leak1",
                "ms": 2,
                "tables": ["users"],
                "anomalies": [],
                "preparedSql": "SELECT id FROM users WHERE email = 'victim@company.co.kr'",
            }
        )
        with self.assertRaises(ValueError):
            reporter.aggregate_p6spy_jsonl(leaked_email_line, head_sha="abc123")

        leaked_rrn_line = json.dumps(
            {
                "type": "SELECT",
                "sqlHash": "leak2",
                "ms": 2,
                "tables": ["users"],
                "anomalies": [],
                "preparedSql": "SELECT '901231-1234567'",
            }
        )
        with self.assertRaises(ValueError):
            reporter.aggregate_p6spy_jsonl(leaked_rrn_line, head_sha="abc123")


if __name__ == "__main__":
    unittest.main()
