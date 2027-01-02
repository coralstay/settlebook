#!/usr/bin/env python3
# ---
# title: scripts.docs.test_use_case_catalog
# description: Settlebook 단일 정본 유즈케이스 카탈로그 역방향 커버리지 검사 및 Living Markdown 생성기 단위·반증 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 역방향 커버리지 검증기가 실제 저장소에서 통과할 뿐 아니라 API·테이블·워크플로·라우트 누락,
#   존재하지 않는 코드 링크, 개인 홈 경로 유출, 생성 문서 표류를 확실히 차단하는지 기계적으로 보증해야 한다.
# [동작] 실제 저장소 카탈로그 감사 통과를 검증하고, 임시 변조 시나리오 6종에서 대응 에러 코드가 정확히 검출되는지 확인한다.
# [확인] python3 -m unittest scripts/docs/test_use_case_catalog.py -v 및 ruff check scripts/docs/sync_use_cases.py scripts/docs/test_use_case_catalog.py.
# [한계] 생성 문서의 시각적 렌더링 품질은 브라우저 점검 및 build_site.py 게이트가 보완한다.

"""Unit and falsification tests for scripts/docs/sync_use_cases.py."""

from __future__ import annotations

import copy
import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent.parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import sync_use_cases


class UseCaseCatalogSyncTest(unittest.TestCase):
    """Verify reverse coverage, leak prevention, and deterministic slice rendering."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.catalog = json.loads(
            (REPO_ROOT / sync_use_cases.CATALOG_RELATIVE_PATH).read_text(encoding="utf-8")
        )
        cls.inventory = sync_use_cases.collect_repository_inventory(REPO_ROOT)

    def test_live_repository_catalog_has_zero_findings(self) -> None:
        findings = sync_use_cases.audit_catalog(self.catalog, self.inventory, REPO_ROOT)
        self.assertEqual([], findings)
        self.assertEqual(76, len(self.inventory.openapi_paths))
        self.assertEqual(27, len(self.inventory.flyway_tables))
        self.assertEqual(19, len(self.inventory.workflow_files))
        self.assertEqual(14, len(self.inventory.frontend_routes))

    def test_unmapped_openapi_path_is_blocked(self) -> None:
        expanded_inventory = sync_use_cases.RepositoryInventory(
            openapi_paths=self.inventory.openapi_paths | frozenset({"/api/v1/unmapped-endpoint"}),
            flyway_tables=self.inventory.flyway_tables,
            workflow_files=self.inventory.workflow_files,
            frontend_routes=self.inventory.frontend_routes,
        )
        findings = sync_use_cases.audit_catalog(self.catalog, expanded_inventory, REPO_ROOT)
        finding_codes = {finding.code for finding in findings}
        self.assertIn("UNMAPPED_OPENAPI_PATH", finding_codes)

    def test_unmapped_table_workflow_and_route_are_blocked(self) -> None:
        expanded_inventory = sync_use_cases.RepositoryInventory(
            openapi_paths=self.inventory.openapi_paths,
            flyway_tables=self.inventory.flyway_tables | frozenset({"phantom_unmapped_table"}),
            workflow_files=self.inventory.workflow_files | frozenset({"phantom-workflow.yml"}),
            frontend_routes=self.inventory.frontend_routes | frozenset({"/phantom-route"}),
        )
        findings = sync_use_cases.audit_catalog(self.catalog, expanded_inventory, REPO_ROOT)
        finding_codes = {finding.code for finding in findings}
        self.assertTrue(
            {"UNMAPPED_DB_TABLE", "UNMAPPED_WORKFLOW", "UNMAPPED_FRONTEND_ROUTE"}.issubset(finding_codes)
        )

    def test_missing_code_file_and_home_path_leak_are_blocked(self) -> None:
        mutated_catalog = copy.deepcopy(self.catalog)
        mutated_catalog["slices"][0]["code_files"].append("backend/nonexistent/MissingFile.java")
        mutated_catalog["slices"][0]["limits"] = "leaked /Users/alice/secret path"
        findings = sync_use_cases.audit_catalog(mutated_catalog, self.inventory, REPO_ROOT)
        finding_codes = {finding.code for finding in findings}
        self.assertIn("MISSING_CODE_FILE", finding_codes)
        self.assertIn("HOME_PATH_LEAK", finding_codes)

    def test_stale_and_orphan_generated_markdown_are_detected(self) -> None:
        expected_files = sync_use_cases.build_expected_slice_files(self.catalog, self.inventory)
        with tempfile.TemporaryDirectory() as temporary_dir:
            temp_root = Path(temporary_dir)
            sync_use_cases.write_generated_files(expected_files, temp_root)
            self.assertEqual([], sync_use_cases.audit_generated_files(expected_files, temp_root))

            readme_path = temp_root / sync_use_cases.SLICES_OUTPUT_DIR / "README.md"
            readme_path.write_text("# drifted\n", encoding="utf-8")
            orphan_path = temp_root / sync_use_cases.SLICES_OUTPUT_DIR / "orphan.md"
            orphan_path.write_text("# orphan\n", encoding="utf-8")

            drift_findings = sync_use_cases.audit_generated_files(expected_files, temp_root)
            finding_codes = {finding.code for finding in drift_findings}
            self.assertIn("STALE_GENERATED_SLICE_DOC", finding_codes)
            self.assertIn("ORPHAN_GENERATED_SLICE_DOC", finding_codes)


if __name__ == "__main__":
    unittest.main()
