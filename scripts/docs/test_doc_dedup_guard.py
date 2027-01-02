#!/usr/bin/env python3
# ---
# title: scripts.docs.test_doc_dedup_guard
# description: 문서 중복 블록 및 폐기된 구 경로·구 수치 차단 게이트 단위·반증 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] doc_dedup_guard.py가 구 루트 경로, 폐기 수치(--audit-level=high, 16대 파괴 반증), 다중 파일 복사-붙여넣기 중복을
#   정확히 검출하고, 단일 정본 + 링크 구조에서는 0건으로 통과하는지 검증한다.
# [동작] 임시 문서 디렉터리 3종(정상 단일 정본, 폐기 용어 주입, 6줄 복사-붙여넣기 중복 주입)에 대해 판정 코드를 단언한다.
# [확인] python3 -m unittest scripts/docs/test_doc_dedup_guard.py -v 및 ruff check로 검증한다.
# [한계] 실제 저장소 전체 스캔은 ci.yml infra-and-security 잡에서 --check로 실행한다.

"""Unit and falsification tests for scripts/docs/doc_dedup_guard.py."""

from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import doc_dedup_guard as dedup


class DocDedupGuardTest(unittest.TestCase):
    """Verify retired-term blocking and duplicate-block detection."""

    def test_clean_single_home_docs_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "docs" / "specs").mkdir(parents=True)
            (root / "docs" / "reference").mkdir(parents=True)
            (root / "docs" / "specs" / "A.md").write_text(
                "# Spec A\nCanonical cache rules live here.\n",
                encoding="utf-8",
            )
            (root / "docs" / "reference" / "B.md").write_text(
                "# Ref B\nSee [Spec A](../specs/A.md) for canonical cache rules.\n",
                encoding="utf-8",
            )
            report = dedup.run_audit(root)
            self.assertEqual("PASS", report["verdict"])
            self.assertEqual(0, report["summary"]["total_findings"])

    def test_blocks_retired_paths_and_superseded_counts(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "docs" / "runbooks").mkdir(parents=True)
            (root / "docs" / "runbooks" / "sample.md").write_text(
                "Old path: docs/CACHING_STRATEGY.md\n"
                "Old test: scripts/test_outage_resilience_drills.py\n"
                "Old anatomy: 16대 파괴 반증 · 22문항 점검\n"
                "Old audit: npm audit --audit-level=high\n"
                "Old formal: formal/tla/PubSubOutboxVoucherProtocol.tla\n",
                encoding="utf-8",
            )
            report = dedup.run_audit(root)
            self.assertEqual("FAIL", report["verdict"])
            codes = {item["code"] for item in report["findings"]}
            self.assertEqual(
                {
                    "RETIRED_ROOT_DOC_PATH",
                    "BROKEN_OUTAGE_TEST_NAME",
                    "RETIRED_ANATOMY_COUNT",
                    "RETIRED_NPM_AUDIT_LEVEL_HIGH",
                    "RETIRED_TLA_REFERENCE",
                },
                codes,
            )

    def test_blocks_copied_multi_line_block_across_two_living_docs(self) -> None:
        shared_block = (
            "| Tier 0 | Cloud Run min=0, Cloud SQL db-f1-micro, Local Caffeine cache only |\n"
            "| Tier 1 | Cloud Run min=1, Cloud SQL HA regional, Memorystore Valkey single-node |\n"
            "| Tier 2 | Cloud Run min=2, Cloud SQL read pool, Memorystore Valkey cluster mode |\n"
            "| Guardrail 1 | Monthly gross list price stays under twenty USD on default tier0 |\n"
            "| Guardrail 2 | Net cash burden stays at zero USD with free tier and credit rules |\n"
            "| Guardrail 3 | Read operations fail fast within one second before exhausting HikariCP |"
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "docs" / "specs").mkdir(parents=True)
            (root / "docs" / "reference").mkdir(parents=True)
            (root / "docs" / "specs" / "SPEC.md").write_text(f"# Spec\n{shared_block}\n", encoding="utf-8")
            (root / "docs" / "reference" / "REF.md").write_text(f"# Ref\n{shared_block}\n", encoding="utf-8")
            report = dedup.run_audit(root)
            self.assertEqual("FAIL", report["verdict"])
            self.assertEqual(1, report["summary"]["duplicate_block_findings"])
            self.assertEqual("DUPLICATE_DOC_BLOCK", report["findings"][0]["code"])


if __name__ == "__main__":
    unittest.main()
