#!/usr/bin/env python3
# ---
# title: scripts.ci.test_check_openapi_compat
# description: 전략 13 OpenAPI 3.1(JSON Schema 2020-12) 하위 호환성 자동 Diff 게이트 단위·반증 테스트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] check_openapi_compat.py가 JSON Schema 2020-12 ["string", "null"] 유니온 타입을 올바르게 해석하고,
#   안전한 가산 진화는 통과시키면서 파괴적 계약 변경 8종을 정확히 차단하는지 검증해야 한다.
# [동작] 실제 계약 자기 비교 통과, 가산 진화(신규 경로·선택 요청 필드·신규 응답 필드) 통과,
#   파괴적 변이(경로 삭제·필수 요청 필드 추가·응답 필드 삭제·응답 nullable 전환·enum 축소/확장) 차단,
#   allowlist 명시 면제 통과를 단언한다.
# [확인] python3 -m unittest scripts/ci/test_check_openapi_compat.py -v 및 ruff check로 검증한다.
# [한계] 실제 PR diff 검증은 ci.yml infra-and-security 잡에서 base-ref 비교로 수행한다.

"""Unit and falsification tests for scripts/ci/check_openapi_compat.py."""

from __future__ import annotations

import copy
import json
import sys
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent.parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import check_openapi_compat as compat


def _sample_spec() -> dict:
    return {
        "openapi": "3.1.0",
        "components": {
            "schemas": {
                "CreateOrderRequest": {
                    "type": "object",
                    "required": ["storeCode", "amountKrw"],
                    "properties": {
                        "storeCode": {"type": "string"},
                        "amountKrw": {"type": "integer"},
                        "platform": {"type": "string", "enum": ["BAEMIN_SIM", "COUPANG_EATS_SIM"]},
                        "note": {"type": ["string", "null"]},
                    },
                },
                "OrderResponse": {
                    "type": "object",
                    "required": ["orderId", "status"],
                    "properties": {
                        "orderId": {"type": "string"},
                        "status": {"type": "string", "enum": ["CREATED", "SETTLED"]},
                        "memo": {"type": ["string", "null"]},
                    },
                },
            }
        },
        "paths": {
            "/api/v1/orders": {
                "post": {
                    "parameters": [
                        {"name": "X-Tenant-Id", "in": "header", "required": False, "schema": {"type": "string"}}
                    ],
                    "requestBody": {
                        "required": True,
                        "content": {
                            "application/json": {"schema": {"$ref": "#/components/schemas/CreateOrderRequest"}}
                        },
                    },
                    "responses": {
                        "200": {
                            "content": {
                                "application/json": {"schema": {"$ref": "#/components/schemas/OrderResponse"}}
                            }
                        }
                    },
                }
            }
        },
    }


class OpenApiCompatGateTest(unittest.TestCase):
    """Verify additive evolution passes and breaking contract changes fail closed."""

    def test_live_repository_contract_self_comparison_passes(self) -> None:
        live_spec = json.loads(
            (REPO_ROOT / "contracts" / "openapi" / "settlebook-v1.openapi.json").read_text(encoding="utf-8")
        )
        report = compat.compare_openapi_specs(live_spec, live_spec)
        self.assertEqual("PASS", report["verdict"])
        self.assertEqual(0, report["summary"]["breaking_changes"])
        self.assertGreaterEqual(report["summary"]["head_paths"], 76)

    def test_safe_additive_evolution_passes(self) -> None:
        base = _sample_spec()
        head = copy.deepcopy(base)
        head["components"]["schemas"]["CreateOrderRequest"]["properties"]["optionalTag"] = {"type": "string"}
        head["components"]["schemas"]["CreateOrderRequest"]["properties"]["platform"]["enum"].append("YOGIYO_SIM")
        head["components"]["schemas"]["OrderResponse"]["properties"]["createdAt"] = {"type": "string"}
        head["components"]["schemas"]["OrderResponse"]["properties"]["memo"] = {"type": "string"}
        head["paths"]["/api/v1/orders/export"] = {"get": {"responses": {"200": {}}}}

        report = compat.compare_openapi_specs(base, head)
        self.assertEqual("PASS", report["verdict"])
        self.assertEqual([], report["breaking_changes"])

    def test_blocks_request_and_response_breaking_changes(self) -> None:
        base = _sample_spec()
        head = copy.deepcopy(base)
        # 1) New required request property
        head["components"]["schemas"]["CreateOrderRequest"]["required"].append("currency")
        head["components"]["schemas"]["CreateOrderRequest"]["properties"]["currency"] = {"type": "string"}
        # 2) Request nullable removed
        head["components"]["schemas"]["CreateOrderRequest"]["properties"]["note"] = {"type": "string"}
        # 3) Request enum narrowed
        head["components"]["schemas"]["CreateOrderRequest"]["properties"]["platform"]["enum"] = ["BAEMIN_SIM"]
        # 4) Response field removed
        del head["components"]["schemas"]["OrderResponse"]["properties"]["memo"]
        # 5) Response non-null field became nullable
        head["components"]["schemas"]["OrderResponse"]["properties"]["orderId"] = {"type": ["string", "null"]}
        # 6) Response enum widened
        head["components"]["schemas"]["OrderResponse"]["properties"]["status"]["enum"].append("CANCELLED")
        # 7) Optional header made required
        head["paths"]["/api/v1/orders"]["post"]["parameters"][0]["required"] = True

        report = compat.compare_openapi_specs(base, head)
        self.assertEqual("FAIL", report["verdict"])
        rules = {item["rule"] for item in report["breaking_changes"]}
        self.assertEqual(
            {
                "REQUEST_REQUIRED_FIELD_ADDED",
                "REQUEST_NULLABLE_REMOVED",
                "REQUEST_ENUM_NARROWED",
                "RESPONSE_FIELD_REMOVED",
                "RESPONSE_NULLABLE_ADDED",
                "RESPONSE_ENUM_WIDENED",
                "PARAMETER_MADE_REQUIRED",
            },
            rules,
        )

    def test_allowlist_permits_explicitly_reviewed_breaking_change(self) -> None:
        base = _sample_spec()
        head = copy.deepcopy(base)
        del head["paths"]["/api/v1/orders"]

        blocked = compat.compare_openapi_specs(base, head)
        self.assertEqual("FAIL", blocked["verdict"])

        allowed = compat.compare_openapi_specs(
            base,
            head,
            allowlist_entries=[
                {
                    "rule": "PATH_REMOVED",
                    "location": "/api/v1/orders",
                    "reason": "Retired in ADR-0099 after v2 cutover",
                }
            ],
        )
        self.assertEqual("PASS", allowed["verdict"])
        self.assertEqual(1, allowed["summary"]["allowlisted_changes"])


if __name__ == "__main__":
    unittest.main()
