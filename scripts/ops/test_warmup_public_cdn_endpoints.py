#!/usr/bin/env python3
# ---
# title: scripts/ops/test_warmup_public_cdn_endpoints
# description: '배포 직후 1회 공개 CDN 사후 워밍 CLI(warmup_public_cdn_endpoints.py)의 루프백 실통신·헤더 엄격 검증·드라이런 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] 공개 CDN 사후 워밍 스크립트가 공개 경로만 1회 호출하고 CDN-Cache-Control(public + 양수 max-age) 미충족이나
#   잘못된 tenant_code·빈 tenant_code(비데모 운영)·best-effort 모드를 정확히 처리하는지 루프백 서버로 보증해야 한다.
# [동작] 로컬 HTTPServer로 정상 200+public max-age 응답, no-store/max-age=0 오염 응답, 빈 tenant_code, best-effort를 검증한다.
# [확인] python3 -m unittest scripts/ops/test_warmup_public_cdn_endpoints.py 및 make test-pricing으로 검증한다.
# [한계] 실제 Cloud CDN 엣지 POP 분산 적재 여부는 운영 배포 로그에서 확인한다.

from __future__ import annotations

import http.server
import json
import pathlib
import sys
import tempfile
import threading
import unittest

SCRIPTS_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import warmup_public_cdn_endpoints as warmup  # noqa: E402


class _MockPublicEdgeHandler(http.server.BaseHTTPRequestHandler):
    llms_cdn_header = "public, max-age=300, stale-while-revalidate=60"
    visited_paths: list[str] = []

    def do_GET(self) -> None:  # noqa: N802
        self.__class__.visited_paths.append(self.path)
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        if self.path == "/llms.txt":
            self.send_header("CDN-Cache-Control", self.__class__.llms_cdn_header)
        else:
            self.send_header("CDN-Cache-Control", "public, max-age=300, stale-while-revalidate=60")
        self.send_header("Cache-Tag", "public-seo")
        self.end_headers()
        self.wfile.write(b'{"ok":true}')

    def log_message(self, format: str, *args: object) -> None:  # noqa: A002
        return


class WarmupPublicCdnEndpointsTest(unittest.TestCase):
    def test_dry_run_supports_tenant_and_non_demo_mode_and_rejects_bad_inputs(self) -> None:
        summary = warmup.run_warmup("https://cdn.settlebook.example/", "CHICKEN_KING", 5.0, dry_run=True)
        self.assertEqual(summary["verdict"], "PASS")
        self.assertEqual(
            [item["url"] for item in summary["targets"]],
            [
                "https://cdn.settlebook.example/api/v1/public/tenants/CHICKEN_KING",
                "https://cdn.settlebook.example/.well-known/jwks.json",
                "https://cdn.settlebook.example/llms.txt",
            ],
        )
        non_demo = warmup.run_warmup("https://cdn.settlebook.example/", "", 5.0, dry_run=True)
        self.assertEqual(
            [item["url"] for item in non_demo["targets"]],
            [
                "https://cdn.settlebook.example/.well-known/jwks.json",
                "https://cdn.settlebook.example/llms.txt",
            ],
        )
        with self.assertRaises(ValueError):
            warmup.build_warmup_urls("ftp://invalid.example", "CHICKEN_KING")
        with self.assertRaises(ValueError):
            warmup.build_warmup_urls("https://cdn.settlebook.example", "../bad")
        with self.assertRaises(ValueError):
            warmup.build_warmup_urls("https://cdn.settlebook.example", "BAD#FRAG")
        self.assertEqual(warmup.main(["--base-url", "ftp://bad", "--best-effort"]), 0)
        self.assertEqual(warmup.main(["--base-url", "ftp://bad"]), 1)

    def test_execute_warms_public_endpoints_and_detects_non_cacheable_headers(self) -> None:
        _MockPublicEdgeHandler.visited_paths = []
        _MockPublicEdgeHandler.llms_cdn_header = "public, max-age=300, stale-while-revalidate=60"
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _MockPublicEdgeHandler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            base_url = f"http://127.0.0.1:{server.server_port}"
            with tempfile.TemporaryDirectory() as tmpdir:
                json_out = pathlib.Path(tmpdir) / "warmup.json"
                exit_code = warmup.main(["--base-url", base_url, "--json-out", str(json_out)])
                self.assertEqual(exit_code, 0)
                payload = json.loads(json_out.read_text(encoding="utf-8"))
                self.assertEqual(payload["verdict"], "PASS")
                self.assertEqual(payload["passed_count"], 3)
                self.assertEqual(
                    _MockPublicEdgeHandler.visited_paths,
                    [
                        "/api/v1/public/tenants/CHICKEN_KING",
                        "/.well-known/jwks.json",
                        "/llms.txt",
                    ],
                )

            for invalid_header in ("no-store", "private, max-age=300", "public, max-age=0"):
                _MockPublicEdgeHandler.llms_cdn_header = invalid_header
                self.assertEqual(warmup.main(["--base-url", base_url]), 1)
                self.assertEqual(warmup.main(["--base-url", base_url, "--best-effort"]), 0)
        finally:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    unittest.main()
