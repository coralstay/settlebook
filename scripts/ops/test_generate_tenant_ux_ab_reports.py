#!/usr/bin/env python3
# ---
# title: scripts/ops/test_generate_tenant_ux_ab_reports
# description: '테넌트 ID별 UX·A/B 리포트 일괄 생성기(scripts/ops/generate_tenant_ux_ab_reports.py)의 다중 테넌트 격리 디렉토리·스냅샷·인덱스·수식 방어 단위 테스트'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-22'
# updated_date: '2027-01-02'
# ---
# [왜] 테넌트 ID별로 생성되는 리포트가 디렉토리 격리·경로 탈출 차단·일자별 스냅샷·가드레일 판정·
#   최상위 index.json 병합 계약을 정확히 지키는지 오프라인 테스트로 검증해야 한다.
# [동작] 2개 테넌트의 모의 TenantUxReportBundleView JSON으로 오프라인 CLI를 실행해
#   <out-dir>/<tenant-id>/{manifest.json, latest/*, snapshots/<date>/*}와 index.json 생성 및 경로 탈출 거부를 단언한다.
# [확인] python3 -m unittest scripts/ops/test_generate_tenant_ux_ab_reports.py
# [한계] 실제 HTTP 왕복은 백엔드 UxAnalyticsIntegrationTest가 검증한다.
"""scripts/ops/generate_tenant_ux_ab_reports.py 단위 테스트."""
from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import generate_tenant_ux_ab_reports as report_generator  # noqa: E402


def build_sample_bundle(
    tenant_id: str,
    tenant_code: str,
    experiment_key: str,
    absolute_lift_percent: float,
    p_value: float,
    is_significant: bool,
) -> dict:
    return {
        "tenantId": tenant_id,
        "tenantCode": tenant_code,
        "tenantName": f"{tenant_code} 브랜드",
        "windowDays": 14,
        "generatedAt": "2026-12-22T06:40:00Z",
        "experiments": [
            {
                "experiment": {
                    "id": "00000000-0000-4000-8000-000000000099",
                    "tenantId": tenant_id,
                    "experimentKey": experiment_key,
                    "name": f"{tenant_code} 커스텀 A/B 실험",
                    "hypothesis": "전환 CTA 상단 배치 시 전환율 상승",
                    "targetRoute": "/orders",
                    "primaryConversionTrackId": "order-refund-cta",
                    "controlVariant": "control",
                    "treatmentVariant": "treatment",
                    "rolloutPercentage": 50,
                    "status": "RUNNING",
                    "source": "TENANT_CUSTOM",
                    "expiresAt": "2027-03-31",
                    "createdBy": "admin@settlebook.dev",
                    "updatedBy": "admin@settlebook.dev",
                    "createdAt": "2026-12-22T00:00:00Z",
                    "updatedAt": "2026-12-22T00:00:00Z",
                    "version": 0,
                },
                "control": {
                    "experimentKey": experiment_key,
                    "rolloutPercentage": 50,
                    "status": "RUNNING",
                    "source": "TENANT_DB_OVERRIDE",
                    "reason": "test",
                    "updatedBy": "admin@settlebook.dev",
                    "updatedAt": "2026-12-22T00:00:00Z",
                    "version": 0,
                },
                "report": {
                    "experimentKey": experiment_key,
                    "windowDays": 14,
                    "totalEvents": 240,
                    "totalSessions": 100,
                    "generatedAt": "2026-12-22T06:40:00Z",
                    "variants": [
                        {
                            "variant": "control",
                            "uniqueSessions": 50,
                            "pageViews": 60,
                            "uiClicks": 40,
                            "ctaConversions": 10,
                            "convertedSessions": 10,
                            "conversionRatePct": 20.0,
                            "scrollDepth75RatePct": 60.0,
                            "rageClicks": 0,
                            "rageClickRatePct": 0.0,
                            "p95LcpMs": 1050,
                            "p95InpMs": 70,
                        },
                        {
                            "variant": "treatment",
                            "uniqueSessions": 50,
                            "pageViews": 62,
                            "uiClicks": 48,
                            "ctaConversions": 18,
                            "convertedSessions": 18,
                            "conversionRatePct": 36.0,
                            "scrollDepth75RatePct": 72.0,
                            "rageClicks": 0,
                            "rageClickRatePct": 0.0,
                            "p95LcpMs": 1100,
                            "p95InpMs": 68,
                        },
                    ],
                    "comparison": {
                        "controlVariant": "control",
                        "treatmentVariant": "treatment",
                        "controlRatePct": 20.0,
                        "treatmentRatePct": 36.0,
                        "absoluteLiftPct": absolute_lift_percent,
                        "relativeLiftPct": 80.0,
                        "zScore": 2.41,
                        "pValue": p_value,
                        "statisticallySignificant": is_significant,
                        "minSessionsPerVariant": 30,
                        "verdict": "TREATMENT_WINS" if is_significant and absolute_lift_percent > 0 else "CONTROL_WINS",
                    },
                    "topElements": [],
                    "routeBreakdown": [],
                },
            }
        ],
    }


class GenerateTenantUxAbReportsTest(unittest.TestCase):
    def test_generates_isolated_tenant_directories_snapshots_and_root_index(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir_name:
            workspace_root = Path(temp_dir_name)
            bundle_file = workspace_root / "bundles.json"
            output_dir = workspace_root / "reports" / "tenants"
            chicken_king_tenant_id = "11111111-1111-4111-8111-111111111111"
            pizza_queen_tenant_id = "22222222-2222-4222-8222-222222222222"
            bundle_file.write_text(
                json.dumps([
                    build_sample_bundle(chicken_king_tenant_id, "CHICKEN_KING", "refund_cta_test", 16.0, 0.015, True),
                    build_sample_bundle(pizza_queen_tenant_id, "PIZZA_QUEEN", "ledger_filter_bar", -8.0, 0.012, True),
                ]),
                encoding="utf-8",
            )
            exit_code = report_generator.main([
                "--input-bundle", str(bundle_file),
                "--out-dir", str(output_dir),
                "--snapshot-date", "2026-12-22",
            ])
            self.assertEqual(exit_code, 0)

            self.assertTrue((output_dir / chicken_king_tenant_id / "latest" / "ab-report.json").is_file())
            self.assertTrue((output_dir / chicken_king_tenant_id / "latest" / "ab-report.md").is_file())
            self.assertTrue((output_dir / chicken_king_tenant_id / "latest" / "refund_cta_test.csv").is_file())
            self.assertTrue(
                (output_dir / chicken_king_tenant_id / "snapshots" / "2026-12-22" / "guardrail-verdict.json").is_file()
            )
            self.assertTrue((output_dir / pizza_queen_tenant_id / "latest" / "ledger_filter_bar.csv").is_file())

            root_index = json.loads((output_dir / "index.json").read_text(encoding="utf-8"))
            self.assertEqual(root_index["tenantCount"], 2)
            verdict_by_tenant = {entry["tenantId"]: entry["overallVerdict"] for entry in root_index["tenants"]}
            self.assertEqual(verdict_by_tenant[chicken_king_tenant_id], "PROMOTE_CANDIDATE")
            self.assertEqual(verdict_by_tenant[pizza_queen_tenant_id], "REGRESSION_DETECTED")

            markdown_report = (output_dir / chicken_king_tenant_id / "latest" / "ab-report.md").read_text(encoding="utf-8")
            self.assertIn("refund_cta_test", markdown_report)
            self.assertIn("PROMOTE_CANDIDATE", markdown_report)

    def test_rejects_path_traversal_tenant_id(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir_name:
            with self.assertRaises(ValueError):
                report_generator.write_tenant_report_bundle(
                    Path(temp_dir_name),
                    build_sample_bundle("../escape", "EVIL", "exp_ok", 1.0, 0.5, False),
                    {},
                    "2026-12-22",
                )


if __name__ == "__main__":
    unittest.main()
