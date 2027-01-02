#!/usr/bin/env python3
# ---
# title: scripts/infra/apply_v23_indexes_online.py
# description: 'V23 핫 쿼리 인덱스 4종을 쓰기 잠금 없이 온라인 사전 생성(비분할 CONCURRENTLY + 분할 원장 ON ONLY/자식별 CONCURRENTLY/ATTACH PARTITION)하는 운영 도구'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] Flyway 트랜잭션 마이그레이션에서 일반 CREATE INDEX를 실행하면 상용 쓰기 트래픽이 잠금 대기·풀 포화에 빠지고,
#   Flyway 기본 자문 락 트랜잭션(postgresql.transactional.lock=true) 안에서 CREATE INDEX CONCURRENTLY를 실행하면
#   Flyway 자체 락 세션 스냅샷 대기로 자기 교착이 발생하므로 배포 전 독립 오토커밋 세션에서 온라인 사전 인덱싱을 분리해야 한다.
# [동작] 입력: --dsn(PostgreSQL 접속 문자열) 또는 --print-sql(--partitions 지정 가능) ->
#   처리: (1) 비분할 테이블(normalized_orders 2종, accounting_vouchers 1종)에 CREATE INDEX CONCURRENTLY IF NOT EXISTS 실행,
#   (2) 분할 부모 ledger_entries에 CREATE INDEX IF NOT EXISTS ... ON ONLY 생성,
#   (3) pg_inherits로 실제 월별·기본 자식 파티션을 조회해 각 자식에 CREATE INDEX CONCURRENTLY IF NOT EXISTS 후 ALTER INDEX ATTACH PARTITION 수행 ->
#   출력: 실행된 온라인 SQL 단계 목록 및 종료 코드 0(오류 시 비영).
# [확인] python3 -m unittest scripts/infra/test_apply_v23_indexes_online.py -v 및 ExplainAnalyzeQueryPlanRegressionIntegrationTest로 검증한다.
# [한계] 실행 모드(--dsn)는 로컬 PATH에 psql 클라이언트가 필요하며, CONCURRENTLY 중단 시 남은 INVALID 인덱스는 재실행 전 수동 점검해야 한다.

"""Zero-downtime online pre-flight index builder for Flyway V23."""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from collections.abc import Sequence

PARTITION_NAME_PATTERN = re.compile(r"^ledger_entries_(?:[0-9]{4}_[0-9]{2}|default)$")
PARENT_PARTITIONED_INDEX = "idx_ledger_entries_tenant_order_date"

NON_PARTITIONED_INDEX_STATEMENTS: tuple[str, ...] = (
    (
        "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_normalized_orders_tenant_store_date "
        "ON normalized_orders (tenant_id, store_id, business_date);"
    ),
    (
        "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_normalized_orders_tenant_date_ordered_desc "
        "ON normalized_orders (tenant_id, business_date DESC, ordered_at DESC, id DESC);"
    ),
    (
        "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_accounting_vouchers_tenant_date_ledger "
        "ON accounting_vouchers (tenant_id, business_date, ledger_entry_id);"
    ),
)

PARENT_ON_ONLY_STATEMENT = (
    f"CREATE INDEX IF NOT EXISTS {PARENT_PARTITIONED_INDEX} "
    "ON ONLY ledger_entries (tenant_id, order_id, business_date) "
    "WHERE order_id IS NOT NULL;"
)

DISCOVER_PARTITIONS_SQL = (
    "SELECT child.relname "
    "FROM pg_inherits inh "
    "JOIN pg_class parent ON parent.oid = inh.inhparent "
    "JOIN pg_namespace parent_ns ON parent_ns.oid = parent.relnamespace "
    "JOIN pg_class child ON child.oid = inh.inhrelid "
    "WHERE parent_ns.nspname = 'public' AND parent.relname = 'ledger_entries' "
    "ORDER BY child.relname ASC;"
)


def validate_partition_name(partition_name: str) -> str:
    """Validate that a discovered child table name matches the strict ledger_entries partition pattern."""
    cleaned_name = partition_name.strip()
    if not PARTITION_NAME_PATTERN.match(cleaned_name):
        raise ValueError(f"Unsafe or unexpected ledger_entries partition name: {cleaned_name!r}")
    return cleaned_name


def build_child_index_name(partition_name: str) -> str:
    """Derive a deterministic PostgreSQL-safe (<=63 bytes) child index identifier."""
    validated_partition = validate_partition_name(partition_name)
    suffix = validated_partition.removeprefix("ledger_entries_")
    return f"idx_le_{suffix}_tenant_order_date"


def build_online_sql_plan(ledger_child_partitions: Sequence[str]) -> list[str]:
    """Build ordered autocommit SQL statements for zero-write-blocking V23 pre-flight indexing."""
    statements: list[str] = list(NON_PARTITIONED_INDEX_STATEMENTS)
    statements.append(PARENT_ON_ONLY_STATEMENT)
    for raw_partition in ledger_child_partitions:
        child_table = validate_partition_name(raw_partition)
        child_index = build_child_index_name(child_table)
        statements.append(
            f"CREATE INDEX CONCURRENTLY IF NOT EXISTS {child_index} "
            f"ON public.{child_table} (tenant_id, order_id, business_date) "
            "WHERE order_id IS NOT NULL;"
        )
        statements.append(
            f"ALTER INDEX public.{PARENT_PARTITIONED_INDEX} ATTACH PARTITION public.{child_index};"
        )
    return statements


def run_psql_query(dsn: str, sql_statement: str) -> str:
    """Execute one standalone autocommit SQL statement via psql."""
    completed = subprocess.run(
        ["psql", "--no-psqlrc", "-v", "ON_ERROR_STOP=1", "-At", dsn, "-c", sql_statement],
        check=True,
        capture_output=True,
        text=True,
    )
    return completed.stdout


def discover_ledger_partitions(dsn: str) -> list[str]:
    """Query pg_inherits for live child partitions of public.ledger_entries."""
    raw_output = run_psql_query(dsn, DISCOVER_PARTITIONS_SQL)
    return [validate_partition_name(line) for line in raw_output.splitlines() if line.strip()]


def parse_args(argv: Sequence[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Apply Flyway V23 hot-query indexes online without write-blocking locks."
    )
    mode_group = parser.add_mutually_exclusive_group(required=True)
    mode_group.add_argument(
        "--dsn",
        help="PostgreSQL connection string for live autocommit execution via psql.",
    )
    mode_group.add_argument(
        "--print-sql",
        action="store_true",
        help="Print the ordered online autocommit SQL plan without connecting to a database.",
    )
    parser.add_argument(
        "--partitions",
        nargs="*",
        default=("ledger_entries_2026_12", "ledger_entries_default"),
        help="Child partition names to include when using --print-sql.",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    if args.print_sql:
        statements = build_online_sql_plan(args.partitions)
        for statement in statements:
            print(statement)
        return 0

    partitions = discover_ledger_partitions(args.dsn)
    statements = build_online_sql_plan(partitions)
    for index, statement in enumerate(statements, start=1):
        print(f"[{index}/{len(statements)}] {statement}", flush=True)
        run_psql_query(args.dsn, statement)
    print(
        f"PASS: Applied {len(statements)} online V23 statements across {len(partitions)} ledger_entries partitions."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
