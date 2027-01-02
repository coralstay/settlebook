#!/usr/bin/env python3
# ---
# title: scripts.docs.test_code_doc_impact_guard
# description: 코드 단일 정본(SSOT) 기준 코드-문서 동반 갱신 및 깨진 경로 차단 게이트 단위·반증 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] code_doc_impact_guard.py가 깨진 코드 경로, 깨진 상대 마크다운 링크, 연동 문서 누락 PR을 정확히 차단하고
#   연동 문서가 동반 수정되었거나 유효한 Doc-Impact 면제 사유가 있을 때 통과하는지 검증한다.
# [동작] 임시 저장소 픽스처로 깨진 백틱 경로·상대 링크 차단, 코드 변경 시 문서 누락 차단, 문서 동반 갱신 통과,
#   Doc-Impact: none (<사유>) 면제 통과를 단언한다.
# [확인] python3 -m unittest scripts/docs/test_code_doc_impact_guard.py -v 및 ruff check로 검증한다.
# [한계] 실제 저장소 전수 참조 검사는 ci.yml infra-and-security 잡에서 --check-refs로 별도 실행한다.

"""Unit and falsification tests for scripts/docs/code_doc_impact_guard.py."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import code_doc_impact_guard as guard


def _seed_temp_repo(root: Path) -> None:
    (root / "docs" / "specs" / "use-cases").mkdir(parents=True, exist_ok=True)
    (root / "scripts").mkdir(parents=True, exist_ok=True)
    (root / "scripts" / "real_tool.py").write_text("#!/usr/bin/env python3\n", encoding="utf-8")
    (root / "docs" / "specs" / "use-cases" / "catalog.json").write_text(
        json.dumps(
            {
                "slices": [
                    {
                        "id": "B1",
                        "slug": "b1-delivery-ingestion",
                        "canonical_docs": ["docs/specs/ZERO_ONE_KRW_PROOF.md"],
                        "code_files": [
                            "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/Sample.java"
                        ],
                    }
                ]
            }
        ),
        encoding="utf-8",
    )


class CodeDocImpactGuardTest(unittest.TestCase):
    """Verify reference validation and PR co-change enforcement."""

    def test_detects_broken_backtick_path_and_broken_relative_link(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_temp_repo(root)
            (root / "docs" / "specs" / "SAMPLE.md").write_text(
                "# Sample\n"
                "Valid: `scripts/real_tool.py`\n"
                "Broken code: `scripts/nonexistent_helper.py`\n"
                "Broken link: [missing](./MISSING_DOC.md)\n",
                encoding="utf-8",
            )
            findings = guard.audit_living_doc_references(root)
            codes = {item.code for item in findings}
            self.assertEqual({"BROKEN_BACKTICK_CODE_PATH", "BROKEN_RELATIVE_LINK"}, codes)

    def test_blocks_code_change_without_doc_update_and_passes_when_doc_updated(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_temp_repo(root)
            changed_code = [
                "backend/settlebook-api/src/main/java/com/settlebook/api/caching/CacheService.java"
            ]
            blocked = guard.evaluate_pr_doc_impact(changed_code, root)
            self.assertEqual("FAIL", blocked["verdict"])
            self.assertEqual(1, len(blocked["missing_domains"]))
            self.assertEqual("caching-and-valkey", blocked["missing_domains"][0]["domain"])

            passed = guard.evaluate_pr_doc_impact(
                changed_code + ["docs/specs/CACHING_STRATEGY.md"],
                root,
            )
            self.assertEqual("PASS", passed["verdict"])
            self.assertEqual([], passed["missing_domains"])

    def test_honors_explicit_doc_impact_none_escape_hatch_with_reason(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_temp_repo(root)
            changed_code = ["frontend/src/proxy.ts"]

            too_short = guard.evaluate_pr_doc_impact(
                changed_code,
                root,
                pr_context_text="Doc-Impact: none (short)",
            )
            self.assertEqual("FAIL", too_short["verdict"])

            valid_escape = guard.evaluate_pr_doc_impact(
                changed_code,
                root,
                pr_context_text="Doc-Impact: none (internal helper extraction without behavior change)",
            )
            self.assertEqual("PASS", valid_escape["verdict"])
            self.assertIsNotNone(valid_escape["escape_hatch_reason"])

    def test_test_only_changes_do_not_require_doc_updates(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_temp_repo(root)
            result = guard.evaluate_pr_doc_impact(
                [
                    "backend/settlebook-api/src/test/java/com/settlebook/api/SampleTest.java",
                    "frontend/src/proxy.test.ts",
                    "scripts/ci/test_sample.py",
                ],
                root,
            )
            self.assertEqual("PASS", result["verdict"])
            self.assertEqual(0, result["impacted_domains_count"])


if __name__ == "__main__":
    unittest.main()
