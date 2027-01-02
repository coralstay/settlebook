#!/usr/bin/env python3
# ---
# title: scripts/docs/test_tech_stack_docs
# description: 'scripts/docs/generate_tech_stack_docs.py 정본 검증·GitHub 앵커 슬러그·경로 탈출 차단·릴리스 브랜치 금지·매니페스트 역방향 커버리지·코드 슬라이스 품질 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-19'
# updated_date: '2027-01-02'
# ---
# [왜] 기술 스택·공식 문서·오픈소스 원리 퍼머링크 생성기가 움직이는 릴리스 브랜치·경로 탈출·중복 세부 절·oss_repo 불일치·신규 의존성 누락·GitHub 앵커 깨짐·라이선스 헤더 지목을 오프라인에서 확정 차단하는지 보증한다.
# [동작] 임시 디렉터리에 정상/적대적 변조 catalog.json 및 매니페스트 픽스처를 만들어 validate_catalog(), _anchor_slug(), _validate_oss_slice_content(), _html_has_fragment() 및 실제 저장소 --check를 unittest로 검증한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint --strict . 로 검증한다.
# [한계] 외부 사이트 실제 HTTP 통신 검증은 오프라인 단위 테스트 범위 밖이며 --verify-links 명령으로 별도 확인한다.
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

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]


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
                "why": "ACID ledger durability and native Row-Level Security",
                "how": "WAL-logged tables with monthly partitioning and RLS",
                "limit": "Single-zone Tier 0 instance has bounded connections",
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
    def test_github_anchor_slug_preserves_double_hyphens(self) -> None:
        heading = "Spring Data JPA & Hibernate ORM (`Hibernate 7.x · Boot 4.2`)"
        self.assertEqual(
            tech_mod._anchor_slug(heading),
            "spring-data-jpa--hibernate-orm-hibernate-7x--boot-42",
        )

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

    def test_validation_rejects_moving_and_release_refs_and_short_spans(self) -> None:
        self.assertTrue(tech_mod._is_pinned_ref("REL_17_2"))
        self.assertTrue(tech_mod._is_pinned_ref("RELEASE.2025-10-15T17-29-55Z"))
        self.assertTrue(tech_mod._is_pinned_ref("v37.0"))
        self.assertTrue(tech_mod._is_pinned_ref("jdk-25+36"))
        self.assertTrue(tech_mod._is_pinned_ref("a" * 40))
        for bad_ref in ("main", "master", "latest", "release/v2", "release-2.x", "2.x", "v2", "branch-1"):
            self.assertFalse(tech_mod._is_pinned_ref(bad_ref), f"must reject {bad_ref}")

        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "app.py").write_text("print('ok')\n", encoding="utf-8")
            tech_dir = root / "docs" / "tech-stack"
            tech_dir.mkdir(parents=True)

            bad_moving = copy.deepcopy(_sample_catalog())
            bad_moving["technologies"][0]["oss_ref"] = "release-2.x"
            bad_moving["technologies"][0]["oss_traces"][0]["url"] = (
                "https://github.com/postgres/postgres/blob/release-2.x/src/backend/rewrite/rowsecurity.c#L1-L10"
            )
            errs = tech_mod.validate_catalog(bad_moving, root, tech_dir)
            self.assertTrue(any("oss_ref" in e for e in errs))
            self.assertTrue(any("움직이는 브랜치" in e for e in errs))

            bad_short = copy.deepcopy(_sample_catalog())
            bad_short["technologies"][0]["oss_traces"][0]["url"] = (
                "https://github.com/postgres/postgres/blob/REL_17_2/src/backend/rewrite/rowsecurity.c#L78-L78"
            )
            errs_short = tech_mod.validate_catalog(bad_short, root, tech_dir)
            self.assertTrue(any("줄 범위가 너무 짧음" in e for e in errs_short))

    def test_validation_rejects_path_traversal_dir_dup_topic_and_repo_mismatch(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "app.py").write_text("print('ok')\n", encoding="utf-8")
            (root / "subdir").mkdir()
            tech_dir = root / "docs" / "tech-stack"
            tech_dir.mkdir(parents=True)

            bad_trav = copy.deepcopy(_sample_catalog())
            bad_trav["technologies"][0]["used_in"][0]["path"] = "../../etc/hosts"
            self.assertTrue(any("탈출" in e for e in tech_mod.validate_catalog(bad_trav, root, tech_dir)))

            bad_dir = copy.deepcopy(_sample_catalog())
            bad_dir["technologies"][0]["used_in"][0]["path"] = "subdir"
            self.assertTrue(any("실제 파일" in e for e in tech_mod.validate_catalog(bad_dir, root, tech_dir)))

            bad_topic = copy.deepcopy(_sample_catalog())
            bad_topic["technologies"][0]["official_doc_topics"][0]["url"] = bad_topic["technologies"][0][
                "official_doc_root"
            ]
            self.assertTrue(any("루트 주소와 동일" in e for e in tech_mod.validate_catalog(bad_topic, root, tech_dir)))

            bad_repo = copy.deepcopy(_sample_catalog())
            bad_repo["technologies"][0]["oss_traces"][0]["url"] = (
                "https://github.com/other/repo/blob/v1.0.0/src/main.c#L10-L20"
            )
            self.assertTrue(any("선언된 oss_repo" in e for e in tech_mod.validate_catalog(bad_repo, root, tech_dir)))

            bad_ref = copy.deepcopy(_sample_catalog())
            bad_ref["technologies"][0]["oss_traces"][0]["url"] = (
                "https://github.com/postgres/postgres/blob/REL_16_1/src/backend/rewrite/rowsecurity.c#L78-L120"
            )
            self.assertTrue(any("oss_ref" in e and "불일치" in e for e in tech_mod.validate_catalog(bad_ref, root, tech_dir)))

    def test_manifest_reverse_coverage_catches_missing_and_stale_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "app.py").write_text("print('ok')\n", encoding="utf-8")
            (root / "build.gradle.kts").write_text(
                'dependencies {\n  implementation("org.postgresql:postgresql")\n  implementation("io.new:undoc:1.0")\n}\n',
                encoding="utf-8",
            )
            (root / "pyproject.toml").write_text(
                '[project]\ndependencies = ["uvicorn[standard]>=0.34.0", "fastapi>=0.115.0"]\n',
                encoding="utf-8",
            )
            (root / "package.json").write_text(
                json.dumps({"dependencies": {"react": "^19.0.0"}}),
                encoding="utf-8",
            )
            wf_dir = root / ".github" / "workflows"
            wf_dir.mkdir(parents=True)
            (wf_dir / "ci.yml").write_text("steps:\n  - uses: actions/checkout@v4\n", encoding="utf-8")
            tf_dir = root / "terraform"
            tf_dir.mkdir()
            (tf_dir / "main.tf").write_text('provider { source = "hashicorp/google" }\n', encoding="utf-8")
            tech_dir = root / "docs" / "tech-stack"
            tech_dir.mkdir(parents=True)

            cat = _sample_catalog()
            cat["manifest_coverage"] = {
                "gradle_files": ["build.gradle.kts"],
                "pyproject_files": ["pyproject.toml"],
                "package_json_files": ["package.json"],
                "workflow_dir": ".github/workflows",
                "terraform_dirs": ["terraform"],
                "ignore": {"actions": ["actions/checkout"]},
            }
            cat["technologies"][0]["tracks"] = {
                "gradle": ["org.postgresql:postgresql", "io.stale:removed"],
                "python": ["uvicorn", "fastapi"],
                "npm": ["react"],
                "terraform_providers": ["hashicorp/google"],
            }
            errs = tech_mod.validate_catalog(cat, root, tech_dir)
            self.assertTrue(any("io.new:undoc" in e and "누락" in e for e in errs))
            self.assertTrue(any("io.stale:removed" in e and "잔존" in e for e in errs))

            cat["technologies"][0]["tracks"]["gradle"] = ["org.postgresql:postgresql", "io.new:undoc"]
            self.assertEqual(tech_mod.validate_catalog(cat, root, tech_dir), [])

    def test_oss_slice_quality_and_html_fragment_checks(self) -> None:
        lines = [
            "/* Copyright 2026 Example */",
            " * Licensed under Apache 2.0",
            " */",
            "public class Demo {",
            "    void run() {}",
            "}",
        ]
        _, ok_lic, msg_lic = tech_mod._validate_oss_slice_content("https://example/a", lines, 1, 4)
        self.assertFalse(ok_lic)
        self.assertIn("라이선스 헤더", msg_lic)

        _, ok_good, _ = tech_mod._validate_oss_slice_content("https://example/a", lines, 4, 6)
        self.assertTrue(ok_good)

        javadoc_lines = ["/**", " * Skips locked rows.", " */", "SelectForStep skipLocked();"]
        _, ok_jdoc, _ = tech_mod._validate_oss_slice_content("https://example/b", javadoc_lines, 1, 4)
        self.assertTrue(ok_jdoc)

        html = '<h2 id="user-content-extensions">Ext</h2><dt id="psutil.Process.memory_info">mem</dt>'
        self.assertTrue(tech_mod._html_has_fragment(html, "extensions"))
        self.assertTrue(tech_mod._html_has_fragment(html, "psutil.Process.memory_info"))
        self.assertFalse(tech_mod._html_has_fragment(html, "nonexistent-anchor"))

    def test_pinned_ref_sources_catches_drift_and_sync_flag_repairs_it(self) -> None:
        old_sha = "a" * 40
        new_sha = "b" * 40
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "app.py").write_text("print('ok')\n", encoding="utf-8")
            wf_dir = root / ".github" / "workflows"
            wf_dir.mkdir(parents=True)
            (wf_dir / "ci.yml").write_text(
                f"repository: postgres/postgres\nref: {new_sha}\n",
                encoding="utf-8",
            )
            tech_dir = root / "docs" / "tech-stack"
            tech_dir.mkdir(parents=True)
            cat = _sample_catalog()
            tech = cat["technologies"][0]
            tech["version"] = f"pinned SHA {old_sha[:12]}"
            tech["oss_ref"] = old_sha
            tech["official_doc_topics"][0]["url"] = f"https://github.com/postgres/postgres/blob/{old_sha}/README.md"
            tech["oss_traces"][0]["url"] = f"https://github.com/postgres/postgres/blob/{old_sha}/src/a.c#L10-L20"
            tech["pinned_ref_sources"] = [
                {
                    "path": ".github/workflows/ci.yml",
                    "pattern": r"repository:\s*postgres/postgres\s*\n\s*ref:\s*([0-9a-f]{40})",
                }
            ]
            errs = tech_mod.validate_catalog(cat, root, tech_dir)
            self.assertTrue(any("oss_ref" in e and "불일치" in e for e in errs))
            self.assertTrue(any("단축 해시" in e for e in errs))
            self.assertTrue(any("official_doc_topics" in e and "불일치" in e for e in errs))
            self.assertTrue(any("oss_traces" in e and "불일치" in e for e in errs))

            catalog_path = tech_dir / "catalog.json"
            catalog_path.write_text(json.dumps(cat, ensure_ascii=False, indent=2), encoding="utf-8")
            rc = tech_mod.main(
                [
                    "--catalog",
                    str(catalog_path),
                    "--out-dir",
                    str(tech_dir),
                    "--repo-root",
                    str(root),
                    "--sync-pinned-refs",
                ]
            )
            self.assertEqual(rc, 0)
            synced = json.loads(catalog_path.read_text(encoding="utf-8"))
            self.assertEqual(synced["technologies"][0]["oss_ref"], new_sha)
            self.assertIn(new_sha[:12], synced["technologies"][0]["version"])
            self.assertIn(new_sha, synced["technologies"][0]["oss_traces"][0]["url"])
            self.assertEqual(tech_mod.validate_catalog(synced, root, tech_dir), [])

    def test_partition_link_failures_separates_rate_limit_warnings_from_hard_errors(self) -> None:
        mixed = [
            ("https://docs.vllm.ai/en/latest/", "HTTP 429"),
            ("https://example.org/broken", "HTTP 404"),
            ("https://example.org/doc#missing", "HTML 내 #missing 앵커 없음"),
        ]
        hard_strict, warned_strict = tech_mod._partition_link_failures(mixed, warn_on_rate_limit=False)
        self.assertEqual(len(hard_strict), 3)
        self.assertEqual(warned_strict, [])

        hard_warn, warned = tech_mod._partition_link_failures(mixed, warn_on_rate_limit=True)
        self.assertEqual(len(warned), 1)
        self.assertEqual(len(hard_warn), 2)

    def test_committed_repository_catalog_passes_check(self) -> None:
        catalog_path = REPO_ROOT / "docs" / "tech-stack" / "catalog.json"
        if not catalog_path.is_file():
            self.fail(f"정본 catalog.json이 누락되었습니다: {catalog_path}")
        rc = tech_mod.main(["--check"])
        self.assertEqual(rc, 0)


if __name__ == "__main__":
    unittest.main()
