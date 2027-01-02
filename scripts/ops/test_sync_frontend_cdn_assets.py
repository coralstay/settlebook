#!/usr/bin/env python3
# ---
# title: scripts/ops/test_sync_frontend_cdn_assets.py
# description: 'Next.js 정적 CDN 버킷 동기화 CLI(sync_frontend_cdn_assets.py) 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] Cloud Storage 버킷 이름 검증, 경로 탈출 차단, SHA-256 매니페스트 생성 및 불변 캐시 헤더 명령 조립이
#   오프라인 환경에서도 회귀 없이 유지되는지 검증한다.
# [동작] 임시 .next/static 디렉터리를 생성해 dry-run 매니페스트 출력, 버킷/접두사 오류 차단,
#   execute 모드 subprocess 호출 인자를 unittest로 검증한다.
# [확인] python3 -m unittest scripts/ops/test_sync_frontend_cdn_assets.py 및 make test-pricing으로 검증한다.
# [한계] 실제 GCP Cloud Storage 업로드는 모의(mock)로 대체한다.

"""Unit tests for sync_frontend_cdn_assets.py."""

from __future__ import annotations

import json
import pathlib
import sys
import tempfile
import unittest
from unittest import mock

TOPIC_SCRIPTS_DIR = pathlib.Path(__file__).resolve().parent
if str(TOPIC_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(TOPIC_SCRIPTS_DIR))

import sync_frontend_cdn_assets as cdn_sync


class SyncFrontendCdnAssetsTest(unittest.TestCase):
    def test_validates_bucket_and_builds_destination_uri(self) -> None:
        self.assertEqual(
            cdn_sync.build_destination_uri("gs://settlebook-static-cdn/", ""),
            "gs://settlebook-static-cdn/_next/static",
        )
        self.assertEqual(
            cdn_sync.build_destination_uri("settlebook-static-cdn", "/web/prod/"),
            "gs://settlebook-static-cdn/web/prod/_next/static",
        )
        with self.assertRaises(ValueError):
            cdn_sync.normalize_gcs_bucket_name("INVALID_UPPERCASE")
        with self.assertRaises(ValueError):
            cdn_sync.normalize_object_prefix("../escape")

    def test_dry_run_writes_sha256_manifest_and_uses_immutable_cache_control(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = pathlib.Path(temp_dir)
            static_dir = root / ".next" / "static"
            chunk_file = static_dir / "chunks" / "login-abc123.js"
            chunk_file.parent.mkdir(parents=True, exist_ok=True)
            chunk_file.write_text("console.log('login');", encoding="utf-8")
            manifest_path = root / "manifest.json"

            exit_code = cdn_sync.main(
                [
                    "--static-dir",
                    str(static_dir),
                    "--bucket",
                    "settlebook-static-cdn",
                    "--manifest-out",
                    str(manifest_path),
                ]
            )
            self.assertEqual(exit_code, 0)
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.assertEqual(manifest["mode"], "dry-run")
            self.assertEqual(manifest["file_count"], 1)
            self.assertEqual(manifest["cache_control"], cdn_sync.IMMUTABLE_CACHE_CONTROL)
            self.assertEqual(manifest["assets"][0]["path"], "_next/static/chunks/login-abc123.js")
            self.assertIn("--cache-control=public,max-age=31536000,immutable", manifest["command"])

    def test_execute_invokes_gcloud_storage_rsync(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = pathlib.Path(temp_dir)
            static_dir = root / ".next" / "static"
            css_file = static_dir / "css" / "app.css"
            css_file.parent.mkdir(parents=True, exist_ok=True)
            css_file.write_text("body { margin: 0; }", encoding="utf-8")

            with mock.patch("sync_frontend_cdn_assets.subprocess.run") as run_mock:
                run_mock.return_value.returncode = 0
                exit_code = cdn_sync.main(
                    [
                        "--static-dir",
                        str(static_dir),
                        "--bucket",
                        "settlebook-static-cdn",
                        "--execute",
                    ]
                )
            self.assertEqual(exit_code, 0)
            invoked_args = run_mock.call_args.args[0]
            self.assertEqual(invoked_args[:3], ["gcloud", "storage", "rsync"])
            self.assertEqual(invoked_args[-1], "gs://settlebook-static-cdn/_next/static")


if __name__ == "__main__":
    unittest.main()
