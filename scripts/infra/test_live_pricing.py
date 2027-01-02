#!/usr/bin/env python3
# ---
# title: scripts/infra/test_live_pricing
# description: 'scripts/infra/live_pricing.py의 Billing Catalog API JSON 파싱·SKU 매칭·단위 원가 환산·Infracost 병합 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2027-01-02'
# ---
# [왜] 외부 Google Cloud Billing Catalog API 호출 없이도 SKU 필터 회귀(Spot·HA·Trial 오매칭),
#   누진 무료 티어 환산 오차, Pub/Sub 최소 과금(1 KiB) 및 크레딧 차감 경계식을 오프라인에서 결정적으로 검증해야 한다.
# [동작] 모의 Billing Catalog API JSON 페이로드와 모의 Infracost JSON을 주입해 SKU 매칭·조기 페이지 종료·
#   계단식 단가 계산·주문량별 단위 원가·실패 닫힘(fail-closed) 예외·CLI JSON 출력을 unittest로 검증한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 GitHub Actions cost.yml에서 자동 실행한다.
# [한계] 실제 Google Cloud Billing API 네트워크 인증 및 서울 리전 카탈로그 스키마 변경은
#   로컬 make pricing 실측 실행으로 보완 검증한다.

from __future__ import annotations

import io
import json
import pathlib
import sys
import unittest
from contextlib import redirect_stdout
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import live_pricing as lp  # noqa: E402


def _make_raw_sku(
    sku_id: str,
    description: str,
    regions: list[str],
    usage_unit: str,
    tiers: list[tuple[float, int, int]],
    usage_type: str = "OnDemand",
) -> dict:
    return {
        "skuId": sku_id,
        "description": description,
        "category": {"usageType": usage_type},
        "serviceRegions": regions,
        "pricingInfo": [
            {
                "effectiveTime": "2026-12-01T00:00:00Z",
                "pricingExpression": {
                    "usageUnitDescription": usage_unit,
                    "tieredRates": [
                        {
                            "startUsageAmount": start,
                            "unitPrice": {"currencyCode": "USD", "units": str(units), "nanos": nanos},
                        }
                        for start, units, nanos in tiers
                    ],
                },
            }
        ],
    }


def _seoul_mock_pages() -> dict[str, list[dict]]:
    """Returns realistic Seoul (asia-northeast3) mock SKU payloads including distractors."""
    return {
        "cloud_run": [
            _make_raw_sku(
                "085C-A237-027A",
                "Services CPU (request-based) in Seoul",
                ["asia-northeast3"],
                "vCPU second",
                [(0.0, 0, 0), (180000.0, 0, 33600)],
            ),
            _make_raw_sku(
                "600C-3782-6708",
                "Services Memory (request-based) in Seoul",
                ["asia-northeast3"],
                "gibibyte second",
                [(0.0, 0, 0), (360000.0, 0, 3500)],
            ),
            _make_raw_sku(
                "2DA5-55D3-E679",
                "Requests in Seoul",
                ["asia-northeast3"],
                "count",
                [(0.0, 0, 0), (2000000.0, 0, 400)],
            ),
        ],
        "gke": [
            # 오매칭 함정: Spot, ARM, 다른 리전
            _make_raw_sku(
                "SPOT-1",
                "Autopilot Spot Pod mCPU Requests (asia-northeast3)",
                ["asia-northeast3"],
                "hour",
                [(0.0, 0, 15000)],
                usage_type="Preemptible",
            ),
            _make_raw_sku(
                "ARM-1",
                "Autopilot ARM Pod mCPU Requests (asia-northeast3)",
                ["asia-northeast3"],
                "hour",
                [(0.0, 0, 40000)],
            ),
            _make_raw_sku(
                "US-1",
                "Autopilot Pod mCPU Requests (us-central1)",
                ["us-central1"],
                "hour",
                [(0.0, 0, 44500)],
            ),
            # 정상 대상 4종
            _make_raw_sku(
                "1B01-EA38-854B",
                "Autopilot Pod mCPU Requests (asia-northeast3)",
                ["asia-northeast3"],
                "hour",
                [(0.0, 0, 57100)],
            ),
            _make_raw_sku(
                "6E83-9A35-8F19",
                "Autopilot Pod Memory Requests (asia-northeast3)",
                ["asia-northeast3"],
                "gibibyte hour",
                [(0.0, 0, 6321500)],
            ),
            _make_raw_sku(
                "C199-53F3-853F",
                "Autopilot Pod Ephemeral Storage Requests (asia-northeast3)",
                ["asia-northeast3"],
                "gibibyte hour",
                [(0.0, 0, 70400)],
            ),
            _make_raw_sku(
                "F52D-A61F-C7D1",
                "Autopilot Kubernetes Clusters",
                ["global"],
                "hour",
                [(0.0, 0, 100000000)],
            ),
        ],
        "cloudsql": [
            # 오매칭 함정: Regional HA, FDC Trial, MySQL
            _make_raw_sku(
                "HA-1",
                "Cloud SQL for PostgreSQL: Regional - Micro instance in Seoul",
                ["asia-northeast3"],
                "hour",
                [(0.0, 0, 27400000)],
            ),
            _make_raw_sku(
                "TRIAL-1",
                "FDC Trial in Cloud SQL for PostgreSQL: Zonal - Micro instance in Seoul",
                ["asia-northeast3"],
                "hour",
                [(0.0, 0, 13700000)],
            ),
            _make_raw_sku(
                "MYSQL-1",
                "Cloud SQL for MySQL: Zonal - Standard storage in Seoul",
                ["asia-northeast3"],
                "gibibyte month",
                [(0.0, 0, 221000000)],
            ),
            # 정상 대상 3종
            _make_raw_sku(
                "9F95-D4F1-871D",
                "Cloud SQL for PostgreSQL: Zonal - Micro instance in Seoul",
                ["asia-northeast3"],
                "hour",
                [(0.0, 0, 13700000)],
            ),
            _make_raw_sku(
                "B160-DAEA-03EE",
                "Cloud SQL for PostgreSQL: Zonal - Standard storage in Seoul",
                ["asia-northeast3"],
                "gibibyte month",
                [(0.0, 0, 221000000)],
            ),
            _make_raw_sku(
                "8519-2869-D7C1",
                "Cloud SQL: Backups in Seoul",
                ["asia-northeast3"],
                "gibibyte month",
                [(0.0, 0, 104000000)],
            ),
        ],
        "pubsub": [
            _make_raw_sku(
                "027D-B6C7-CCA2",
                "Message Delivery Basic",
                ["global"],
                "tebibyte",
                [(0.0, 0, 0), (0.009765625, 40, 0)],
            ),
        ],
        "artifact_registry": [
            _make_raw_sku(
                "8502-299A-ABAF",
                "Artifact Registry Storage",
                ["global"],
                "gibibyte month",
                [(0.0, 0, 0), (0.5, 0, 100000000)],
            ),
        ],
        "secret_manager": [
            _make_raw_sku(
                "7756-ADEF-84F4",
                "Secret version replica storage",
                ["asia-northeast3"],
                "month",
                [(0.0, 0, 0), (6.0, 0, 60000000)],
            ),
            _make_raw_sku(
                "EBA7-264F-2D2C",
                "Secret access operations",
                ["asia-northeast3"],
                "count",
                [(0.0, 0, 0), (10000.0, 0, 3000)],
            ),
        ],
    }


def _build_mock_snapshot() -> lp.LiveCatalogSnapshot:
    rates: dict[str, lp.SkuRate] = {}
    for svc_key, raw_list in _seoul_mock_pages().items():
        rates.update(lp.match_service_skus(svc_key, "asia-northeast3", raw_list))
    return lp.LiveCatalogSnapshot(
        region="asia-northeast3",
        currency="USD",
        fetched_at_utc="2026-12-14T00:00:00Z",
        rates=rates,
    )


class LivePricingUnitTest(unittest.TestCase):
    def test_money_and_tiered_cost_calculation(self) -> None:
        self.assertAlmostEqual(lp.parse_money_usd({"units": "40", "nanos": 0}), 40.0)
        self.assertAlmostEqual(lp.parse_money_usd({"units": "0", "nanos": 57100}), 0.0000571)

        # Artifact Registry: 0~0.5 GiB 무료, 초과분 $0.10/GiB
        rate = lp.SkuRate(
            key="artifact_registry_gib_month",
            service_name="Artifact Registry",
            sku_id="8502-299A-ABAF",
            description="Artifact Registry Storage",
            region="global",
            usage_unit="gibibyte month",
            tiers=(lp.PriceTier(0.0, 0.0), lp.PriceTier(0.5, 0.10)),
        )
        self.assertEqual(rate.compute_tiered_cost(0.0), 0.0)
        self.assertEqual(rate.compute_tiered_cost(0.5), 0.0)
        self.assertAlmostEqual(rate.compute_tiered_cost(1.5), 0.10, places=6)
        self.assertEqual(rate.free_tier_limit, 0.5)
        self.assertAlmostEqual(rate.paid_unit_price_usd, 0.10)

    def test_sku_matching_filters_out_spot_ha_trial_and_wrong_region(self) -> None:
        snapshot = _build_mock_snapshot()
        self.assertEqual(len(snapshot.rates), 14)
        self.assertEqual(snapshot.rates["cloud_run_cpu_sec"].sku_id, "085C-A237-027A")
        self.assertEqual(snapshot.rates["cloud_run_mem_gib_sec"].sku_id, "600C-3782-6708")
        self.assertEqual(snapshot.rates["cloud_run_requests"].sku_id, "2DA5-55D3-E679")
        self.assertEqual(snapshot.rates["gke_autopilot_mcpu_hour"].sku_id, "1B01-EA38-854B")
        self.assertEqual(snapshot.rates["cloudsql_micro_hour"].sku_id, "9F95-D4F1-871D")
        self.assertEqual(snapshot.rates["cloudsql_ssd_gib_month"].sku_id, "B160-DAEA-03EE")
        self.assertEqual(snapshot.rates["cloudsql_backup_gib_month"].sku_id, "8519-2869-D7C1")
        self.assertEqual(snapshot.rates["pubsub_delivery_tib"].sku_id, "027D-B6C7-CCA2")

    def test_early_stop_pagination_avoids_unnecessary_pages(self) -> None:
        calls: list[str] = []

        def fake_fetcher(url: str, _headers: dict) -> dict:
            calls.append(url)
            if "pageToken=page2" in url:
                raise AssertionError("Should have stopped on page 1 once all SKUs matched")
            return {
                "skus": _seoul_mock_pages()["pubsub"],
                "nextPageToken": "page2",
            }

        matched = lp.fetch_service_skus_until_matched(
            service_key="pubsub",
            region="asia-northeast3",
            currency="USD",
            headers={},
            api_key="test-key",
            fetcher=fake_fetcher,
        )
        self.assertEqual(len(calls), 1)
        self.assertIn("pubsub_delivery_tib", matched)

    def test_missing_required_sku_fails_closed(self) -> None:
        incomplete = lp.LiveCatalogSnapshot(
            region="asia-northeast3",
            currency="USD",
            fetched_at_utc="2026-12-14T00:00:00Z",
            rates={},
        )
        with self.assertRaises(lp.PricingCatalogError):
            lp.compute_pricing_report(incomplete, lp.WorkloadProfile())

    def test_seoul_serverless_default_baseline_and_unit_cost_math(self) -> None:
        snapshot = _build_mock_snapshot()
        report = lp.compute_pricing_report(
            snapshot=snapshot,
            profile=lp.WorkloadProfile(monthly_orders=100_000),
            infracost_source="단위 테스트 서버리스",
        )
        # 서버리스 기본 정가: Cloud Run 유휴 0 + Cloud SQL micro(10.001) + SSD(4.42) + Backup(0.52) + AR(0.10) = $15.041
        self.assertAlmostEqual(report.baseline_monthly_gross_usd, 15.041, places=4)
        self.assertEqual(report.baseline_monthly_net_usd, 0.0)
        by_orders = {sc.monthly_orders: sc for sc in report.scenarios}
        # 10만 건 기준 Cloud Run 요청 30만 회(< 200만 무료), CPU 3,500s(< 18만 무료) -> 변동 컴퓨팅 $0
        self.assertEqual(by_orders[100_000].variable_extra_compute_usd, 0.0)
        self.assertGreater(by_orders[1].marginal_cost_per_order_usd, 0.0)
        self.assertLess(by_orders[1].marginal_cost_per_order_usd, 0.00001)

    def test_seoul_baseline_and_unit_cost_math(self) -> None:
        snapshot = _build_mock_snapshot()
        infracost_rows = lp.parse_infracost_resource_json(
            json.dumps(
                [
                    {"columns": {"resource": "google_container_cluster.autopilot"}, "cost": "73", "count": 1},
                    {"columns": {"resource": "google_sql_database_instance.postgres"}, "cost": "14.421", "count": 1},
                    {"columns": {"resource": "google_compute_global_address.ingress_ip"}, "cost": "10.95", "count": 1},
                    {"columns": {"resource": "google_compute_network.vpc"}, "cost": "0", "count": 1},
                ]
            )
        )
        report = lp.compute_pricing_report(
            snapshot=snapshot,
            profile=lp.WorkloadProfile(deploy_mode="gke", monthly_orders=100_000),
            infracost_resources=infracost_rows,
            infracost_source="단위 테스트 모의 데이터",
        )

        # 정밀 검산:
        # GKE cluster: 73.00
        # GKE pods (1.0 vCPU * 0.0571 * 730 = 41.683) + (1.75 * 0.0063215 * 730 = 8.07571625) + (3.0 * 0.0000704 * 730 = 0.154176) = 49.91289225
        # Cloud SQL micro: 10.001 + SSD 20*0.221(4.42) + Backup 5*0.104(0.52) = 14.941
        # Static IP: 10.95
        # Artifact Registry (1.5 - 0.5) * 0.10 = 0.10
        # Secret Manager: 5 versions <= 6 free (0.00), 2000 accesses <= 10000 free (0.00)
        expected_gross = 73.0 + 49.91289225 + 14.941 + 10.95 + 0.10
        self.assertAlmostEqual(report.baseline_monthly_gross_usd, expected_gross, places=4)
        # 크레딧 $174.40 ($74.40 + $100.00) 차감 후 실부담 $0.00
        self.assertEqual(report.baseline_monthly_net_usd, 0.0)

        # 시나리오 1, 10k, 100k, 1M 확인
        by_orders = {sc.monthly_orders: sc for sc in report.scenarios}
        self.assertIn(1, by_orders)
        self.assertIn(10_000, by_orders)
        self.assertIn(100_000, by_orders)
        self.assertIn(1_000_000, by_orders)

        # 10만 건 기준: Pub/Sub 100,000 * 8 KiB = 0.763 GiB (< 10 GiB 무료 티어) -> 변동 Pub/Sub $0.00
        self.assertEqual(by_orders[100_000].variable_pubsub_usd, 0.0)
        self.assertEqual(by_orders[100_000].net_monthly_usd, 0.0)

        # 주문 수가 늘수록 총배부 단위 원가는 단조 감소해야 함
        self.assertGreater(
            by_orders[10_000].fully_loaded_gross_per_order_usd,
            by_orders[100_000].fully_loaded_gross_per_order_usd,
        )
        self.assertGreater(
            by_orders[100_000].fully_loaded_gross_per_order_usd,
            by_orders[1_000_000].fully_loaded_gross_per_order_usd,
        )
        # 한계 변동 원가는 양수이며 1건당 $0.00001 미만 초저원가 구간
        self.assertGreater(by_orders[1].marginal_cost_per_order_usd, 0.0)
        self.assertLess(by_orders[1].marginal_cost_per_order_usd, 0.00001)

    def test_pubsub_minimum_1kib_floor_enforced(self) -> None:
        snapshot = _build_mock_snapshot()
        tiny_report = lp.compute_pricing_report(
            snapshot, lp.WorkloadProfile(deploy_mode="gke", monthly_orders=10_000, order_pubsub_payload_kib=0.1)
        )
        exact_1kib_report = lp.compute_pricing_report(
            snapshot, lp.WorkloadProfile(deploy_mode="gke", monthly_orders=10_000, order_pubsub_payload_kib=1.0)
        )
        self.assertAlmostEqual(
            tiny_report.scenarios[0].marginal_cost_per_order_usd,
            exact_1kib_report.scenarios[0].marginal_cost_per_order_usd,
            places=12,
        )

    def test_resolve_auth_prefers_gcp_access_token_env(self) -> None:
        with mock.patch.dict(lp.os.environ, {"GCP_ACCESS_TOKEN": "oidc-token-123"}, clear=True):
            headers, api_key = lp.resolve_auth_headers_and_key()
        self.assertEqual(headers, {"Authorization": "Bearer oidc-token-123"})
        self.assertEqual(api_key, "")

    def test_cli_json_and_markdown_rendering(self) -> None:
        snapshot = _build_mock_snapshot()
        with mock.patch.object(lp, "fetch_live_catalog", return_value=snapshot):
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = lp.main(["--region", "asia-northeast3", "--orders", "50000", "--no-infracost", "--json"])
            self.assertEqual(rc, 0)
            payload = json.loads(buf.getvalue())
            self.assertEqual(payload["deploy_mode"], "serverless")
            self.assertEqual(payload["region"], "asia-northeast3")
            self.assertEqual(payload["baseline_monthly_net_usd"], 0.0)
            self.assertAlmostEqual(payload["baseline_monthly_gross_usd"], 15.041, places=3)
            self.assertEqual(len(payload["sku_rates"]), 14)
            self.assertIn(50_000, [sc["monthly_orders"] for sc in payload["scenarios"]])

            md_buf = io.StringIO()
            with redirect_stdout(md_buf):
                rc_md = lp.main(["--region", "asia-northeast3", "--orders", "50000", "--no-infracost"])
            self.assertEqual(rc_md, 0)
            rendered = md_buf.getvalue()
            self.assertIn("Cloud Run v2 서버리스", rendered)
            self.assertIn("50,000건 *", rendered)

    def test_infracost_cache_ownership_rejects_foreign_repository(self) -> None:
        own_cache = {"project_details": [{"name": "settlebook-gcp-prod", "path": "infra/terraform", "monthly_cost": "98.67"}]}
        foreign_cache = {"project_details": [{"name": "gcp-document-backend", "path": "deploy/gcp", "monthly_cost": "0.78"}]}
        self.assertTrue(lp.is_matching_infracost_summary(own_cache))
        self.assertFalse(lp.is_matching_infracost_summary(foreign_cache))
        self.assertFalse(lp.is_matching_infracost_summary({}))


if __name__ == "__main__":
    unittest.main()
