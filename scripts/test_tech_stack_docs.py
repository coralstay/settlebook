#!/usr/bin/env python3
# ---
# title: scripts/test_tech_stack_docs
# description: 'scripts/generate_tech_stack_docs.py 정본 검증·고정 퍼머링크 규격·로컬 경로 실존·마크다운 1:1 무결성 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-19'
# updated_date: '2026-12-19'
# ---
# [왜] 기술 스택·공식 문서·오픈소스 원리 퍼머링크 문서 생성기가 움직이는 브랜치 링크·줄 번호 누락·삭제된 코드 경로·수동 변조를 오프라인에서 확정 차단하는지 보증한다.
# [동작] 임시 디렉터리에 정상/오류 catalog.json 픽스처를 만들어 validate_catalog() 및 main(--check)의 통과·실패 분기를 unittest로 검증하고, 실제 저장소 정본의 --check 통과도 확인한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint --strict . 로 검증한다.
# [한계] 외부 사이트 HTTP 200 실측은 오프라인 단위 테스트 범위 밖이며 --verify-links 명령으로 별도 확인한다.
"""Settlebook 기술 스택 · 공식 문서 · 오픈소스 원리 추적 생성기 단위 테스트."""
from __future__ import annotations

import copy
import json
import pathlib
import sys
import tempfile
import unittest
from typing import Any

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import generate_tech_stack_docs as tech_mod

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent


def _sample_catalog() -> dict[str, Any]:
    return {
        "schema_version": 1,
        "repo": "sample-repo",
        "license": "Apache-2.0",
        "created_date": "2026-12-19",
        "updated_date": "2026-12-19",
        "overview_title": "Sample Tech Stack Hub",
        "overview_description": "Sample description",
        "related_docs": [],
        "domains": [
            {
                "id": "01-core",
                "filename": "01-core.md",
                "title": "01. Core",
                "summary": "Core summary",
            }
        ],
        "technologies": [
            {
                "id": "postgres",
                "domain": "01-core",
                "name": "PostgreSQL",
                "version": "18",
                "category": "Database",
                "role": "Primary ledger database",
                "official_doc_root": "https://www.postgresql.org/docs/18/",
                "oss_repo": "https://github.com/postgres/postgres",
                "oss_ref": "REL_17_2",
                "used_in": [{"path": "app.py", "note": "Uses PostgreSQL"}],
                "official_doc_topics": [
                    {
                        "topic": "Row-Level Security",
                        "url": "https://www.postgresql.org/docs/18/ddl-rowsecurity.html",
                        "principle": "Enforces tenant isolation in query rewriter",
                    }
                ],
                "oss_traces": [
                    {
                        "label": "rowsecurity.c",
                        "url": "https://github.com/postgres/postgres/blob/REL_17_2/src/backend/rewrite/rowsecurity.c#L78-L120",
                        "principle": "Attaches RLS quals to query tree",
                    }
                ],
            }
        ],
    }


class TechStackDocsUnitTests(unittest.TestCase):
    def test_generate_and_check_roundtrip_and_tamper_detection(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "app.py").write_text("print('ok')\n", encoding="utf-8")
            tech_dir = root / "docs" / "tech-stack"
            tech_dir.mkdir(parents=True)
            catalog_path = tech_dir / "catalog.json"
            catalog_path.write_text(json.dumps(_sample_catalog(), ensure_ascii=False, indent=2), encoding="utf-8")

            rc_gen = tech_mod.main(
                ["--catalog", str(catalog_path), "--out-dir", str(tech_dir), "--repo-root", str(root)]
            )
            self.assertEqual(rc_gen, 0)
            self.assertTrue((tech_dir / "README.md").is_file())
            self.assertTrue((tech_dir / "01-core.md").is_file())

            rc_chk = tech_mod.main(
                ["--catalog", str(catalog_path), "--out-dir", str(tech_dir), "--repo-root", str(root), "--check"]
            )
            self.assertEqual(rc_chk, 0)

            (tech_dir / "01-core.md").write_text("tampered\n", encoding="utf-8")
            rc_tamper = tech_mod.main(
                ["--catalog", str(catalog_path), "--out-dir", str(tech_dir), "--repo-root", str(root), "--check"]
            )
            self.assertEqual(rc_tamper, 1)

    def test_validation_rejects_moving_ref_missing_lines_and_missing_local_path(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "app.py").write_text("print('ok')\n", encoding="utf-8")
            tech_dir = root / "docs" / "tech-stack"
            tech_dir.mkdir(parents=True)

            bad_moving = copy.deepcopy(_sample_catalog())
            bad_moving["technologies"][0]["oss_ref"] = "main"
            bad_moving["technologies"][0]["oss_traces"][0]["url"] = (
                "https://github.com/postgres/postgres/blob/main/src/backend/rewrite/rowsecurity.c#L1-L10"
            )
            errs = tech_mod.validate_catalog(bad_moving, root, tech_dir)
            self.assertTrue(any("oss_ref" in e for e in errs))
            self.assertTrue(any("움직이는 브랜치" in e for e in errs))

            bad_lines = copy.deepcopy(_sample_catalog())
            bad_lines["technologies"][0]["oss_traces"][0]["url"] = (
                "https://github.com/postgres/postgres/blob/REL_17_2/src/backend/rewrite/rowsecurity.c"
            )
            errs_lines = tech_mod.validate_catalog(bad_lines, root, tech_dir)
            self.assertTrue(any("줄 번호" in e for e in errs_lines))

            bad_path = copy.deepcopy(_sample_catalog())
            bad_path["technologies"][0]["used_in"][0]["path"] = "does/not/exist.java"
            errs_path = tech_mod.validate_catalog(bad_path, root, tech_dir)
            self.assertTrue(any("존재하지 않는 used_in" in e for e in errs_path))

    def test_committed_repository_catalog_passes_check(self) -> None:
        catalog_path = REPO_ROOT / "docs" / "tech-stack" / "catalog.json"
        if not catalog_path.is_file():
            self.fail(f"정본 catalog.json이 누락되었습니다: {catalog_path}")
        rc = tech_mod.main(["--check"])
        self.assertEqual(rc, 0)


if __name__ == "__main__":
    unittest.main()
