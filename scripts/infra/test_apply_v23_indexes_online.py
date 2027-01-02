#!/usr/bin/env python3
# ---
# title: scripts/infra/test_apply_v23_indexes_online.py
# description: 'V23 온라인 사전 인덱싱 도구(apply_v23_indexes_online.py)의 SQL 생성·식별자 검증·CLI 출력 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 상용 배포 전 실행하는 V23 온라인 인덱스 도구가 비분할 테이블 CONCURRENTLY와 분할 원장 ON ONLY/자식별 CONCURRENTLY/ATTACH PARTITION
#   순서를 정확히 유지하고 비정상 파티션 식별자를 차단하는지 회귀 검증해야 한다.
# [동작] build_online_sql_plan, validate_partition_name, build_child_index_name 및 --print-sql CLI 모드를 검증한다.
# [확인] python3 -m unittest scripts/infra/test_apply_v23_indexes_online.py -v로 검증한다.
# [한계] 실제 PostgreSQL 18 실행 계획 검증은 ExplainAnalyzeQueryPlanRegressionIntegrationTest가 수행한다.

"""Unit tests for scripts/infra/apply_v23_indexes_online.py."""

from __future__ import annotations

import io
import sys
import unittest
from contextlib import redirect_stdout
from pathlib import Path

TOPIC_SCRIPTS_DIR = Path(__file__).resolve().parent
if str(TOPIC_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(TOPIC_SCRIPTS_DIR))

import apply_v23_indexes_online


class TestApplyV23IndexesOnline(unittest.TestCase):
    def test_build_online_sql_plan_uses_concurrently_and_partition_attach(self) -> None:
        statements = apply_v23_indexes_online.build_online_sql_plan(
            ["ledger_entries_2026_12", "ledger_entries_default"]
        )
        self.assertEqual(len(statements), 8)
        for non_partitioned_stmt in statements[:3]:
            self.assertIn("CREATE INDEX CONCURRENTLY IF NOT EXISTS", non_partitioned_stmt)
        self.assertIn("ON ONLY ledger_entries", statements[3])
        self.assertIn("CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_le_2026_12_tenant_order_date", statements[4])
        self.assertIn(
            "ALTER INDEX public.idx_ledger_entries_tenant_order_date ATTACH PARTITION public.idx_le_2026_12_tenant_order_date;",
            statements[5],
        )
        self.assertIn("CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_le_default_tenant_order_date", statements[6])
        self.assertIn(
            "ALTER INDEX public.idx_ledger_entries_tenant_order_date ATTACH PARTITION public.idx_le_default_tenant_order_date;",
            statements[7],
        )

    def test_validate_partition_name_rejects_sql_injection_or_unknown_table(self) -> None:
        with self.assertRaises(ValueError):
            apply_v23_indexes_online.validate_partition_name("ledger_entries_2026_12; DROP TABLE users")
        with self.assertRaises(ValueError):
            apply_v23_indexes_online.validate_partition_name("normalized_orders")
        self.assertEqual(
            apply_v23_indexes_online.build_child_index_name("ledger_entries_2027_01"),
            "idx_le_2027_01_tenant_order_date",
        )
        self.assertLessEqual(
            len(apply_v23_indexes_online.build_child_index_name("ledger_entries_default")),
            63,
        )

    def test_print_sql_cli_outputs_statements_and_exits_zero(self) -> None:
        captured = io.StringIO()
        with redirect_stdout(captured):
            exit_code = apply_v23_indexes_online.main(
                ["--print-sql", "--partitions", "ledger_entries_2026_12"]
            )
        self.assertEqual(exit_code, 0)
        output_lines = [line for line in captured.getvalue().splitlines() if line.strip()]
        self.assertEqual(len(output_lines), 6)


if __name__ == "__main__":
    unittest.main()
