#!/usr/bin/env python3
# ---
# title: scripts/ci/update_openapi_contract
# description: '백엔드 계약 테스트가 남긴 실서버 /v3/api-docs 출력으로 contracts/openapi/settlebook-v1.openapi.json을 같은 형식으로 갱신하는 CLI'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-15'
# updated_date: '2027-01-02'
# ---
# [왜] 계약 파일을 손으로 고치면 키 순서·들여쓰기·환경별 servers 값이 섞여 의미 없는 차이가 생기므로, 의도적인 API 변경을
#   반영할 때는 실서버 출력에서 기계적으로 다시 써야 한다.
# [동작] 입력: backend/settlebook-api/build/openapi/live-api-docs.json(OpenApiContractSnapshotTest가 기록) → 처리: 실행 환경에
#   따라 달라지는 servers를 빼고 키 정렬·2칸 들여쓰기·끝 줄바꿈으로 직렬화 → 출력: 계약 파일 덮어쓰기(--check면 다르면 1로 종료).
# [확인] scripts/ci/test_update_openapi_contract.py, 현재 계약 파일을 이 형식으로 다시 써도 바이트가 같은 것을 확인(2026-12-15).
# [한계] 실서버 출력 자체를 만들지는 않는다. 먼저 ./gradlew :settlebook-api:test --tests '*OpenApiContractSnapshotTest'를 돌려야 한다.
"""실서버 OpenAPI 출력으로 커밋된 계약 파일을 갱신한다."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
LIVE_PATH = REPO_ROOT / "backend" / "settlebook-api" / "build" / "openapi" / "live-api-docs.json"
CONTRACT_PATH = REPO_ROOT / "contracts" / "openapi" / "settlebook-v1.openapi.json"
ENVIRONMENT_KEYS = ("servers",)


def render_contract(live: dict) -> str:
    document = {key: value for key, value in live.items() if key not in ENVIRONMENT_KEYS}
    return json.dumps(document, indent=2, sort_keys=True, ensure_ascii=False) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--live", type=Path, default=LIVE_PATH)
    parser.add_argument("--contract", type=Path, default=CONTRACT_PATH)
    parser.add_argument("--check", action="store_true", help="파일을 쓰지 않고 다르면 1로 종료")
    args = parser.parse_args(argv)

    if not args.live.exists():
        sys.stderr.write(f"{args.live} 가 없습니다. 먼저 OpenApiContractSnapshotTest 를 실행하세요.\n")
        return 2
    rendered = render_contract(json.loads(args.live.read_text(encoding="utf-8")))
    current = args.contract.read_text(encoding="utf-8") if args.contract.exists() else ""
    if args.check:
        if rendered != current:
            sys.stderr.write(f"{args.contract} 가 실서버 출력과 다릅니다.\n")
            return 1
        return 0
    args.contract.write_text(rendered, encoding="utf-8")
    sys.stdout.write(f"{args.contract} {'갱신' if rendered != current else '변경 없음'}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
