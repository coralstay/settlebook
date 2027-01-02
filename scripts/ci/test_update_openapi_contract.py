#!/usr/bin/env python3
# ---
# title: scripts/ci/test_update_openapi_contract
# description: 'scripts/ci/update_openapi_contract.py의 직렬화 형식·servers 제거·--check 종료 코드 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-15'
# updated_date: '2027-01-02'
# ---
# [왜] 계약 파일 형식이 바뀌면 의미 없는 대량 차이가 생기고, --check가 틀리면 계약 갱신 누락을 놓친다.
# [동작] 준비: 임시 실서버 출력·계약 파일 → 실행: render_contract·main → 단언: 키 정렬·2칸 들여쓰기·끝 줄바꿈, servers 제거,
#   현재 커밋된 계약을 다시 써도 바이트 동일, --check 일치 0·불일치 1·입력 없음 2.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v (ci.yml infra-and-security 잡에서도 실행).
# [한계] 실서버 출력 생성(Spring 기동)은 백엔드 OpenApiContractSnapshotTest가 담당한다.

from __future__ import annotations

import json
import pathlib
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import update_openapi_contract as uoc


class RenderContractTest(unittest.TestCase):
    def test_sorts_keys_indents_two_spaces_drops_servers_and_ends_with_newline(self) -> None:
        rendered = uoc.render_contract({"servers": [{"url": "http://localhost"}], "paths": {}, "openapi": "3.1.0"})
        self.assertEqual(rendered, '{\n  "openapi": "3.1.0",\n  "paths": {}\n}\n')

    def test_committed_contract_is_already_in_canonical_form(self) -> None:
        current = uoc.CONTRACT_PATH.read_text(encoding="utf-8")
        self.assertEqual(uoc.render_contract(json.loads(current)), current)


class MainTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.dir = pathlib.Path(self._tmp.name)
        self.live = self.dir / "live.json"
        self.contract = self.dir / "contract.json"
        self.live.write_text(json.dumps({"openapi": "3.1.0", "servers": [], "paths": {"/a": {}}}), encoding="utf-8")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def run_main(self, *extra: str) -> int:
        return uoc.main(["--live", str(self.live), "--contract", str(self.contract), *extra])

    def test_check_reports_drift_then_update_makes_it_pass(self) -> None:
        self.contract.write_text("{}\n", encoding="utf-8")
        self.assertEqual(self.run_main("--check"), 1)
        self.assertEqual(self.run_main(), 0)
        self.assertEqual(self.run_main("--check"), 0)
        self.assertNotIn("servers", json.loads(self.contract.read_text(encoding="utf-8")))

    def test_missing_live_output_is_a_usage_error(self) -> None:
        self.live.unlink()
        self.assertEqual(self.run_main(), 2)


if __name__ == "__main__":
    unittest.main()
