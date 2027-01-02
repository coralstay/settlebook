#!/usr/bin/env python3
# ---
# title: scripts/ops/test_check_deploy_status
# description: 'scripts/ops/check_deploy_status.py의 서버리스 배포 정상·고아 과금 자원 차단·인그레스 격리·JSON/마크다운 출력 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2027-01-02'
# ---
# [왜] 외부 gcloud 네트워크 호출 없이도 고아 GKE 클러스터·고정 IP·로드밸런서·VPC 커넥터·min_instances>0·
#   내부 API 외부 노출·1분 스케줄러 탐지 로직이 회귀하지 않도록 오프라인 단위 테스트로 보장해야 한다.
# [동작] 모의 GCP JSON 스냅샷을 주입해 정상 서버리스 PASS, 고아 과금 자원별 FAIL 및 누수 금액 계산,
#   Cloud Run/Cloud SQL 정책 위반 FAIL, 1분 스케줄러 WARN, CLI JSON/마크다운 출력을 unittest로 검증한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 GitHub Actions ci.yml로 검증한다.
# [한계] 실제 Google Cloud 인증과 라이브 네트워크 응답은 scripts/ops/check_deploy_status.py 직접 실행으로 보완한다.
"""scripts/ops/check_deploy_status.py 단위 테스트."""
from __future__ import annotations

import copy
import io
import json
import pathlib
import sys
import unittest
from contextlib import redirect_stdout
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import check_deploy_status as cds  # noqa: E402


def _make_cloud_run_service(
    name: str,
    url: str,
    *,
    ingress: str,
    min_scale: int = 0,
    max_scale: int = 2,
    cpu_throttling: bool = True,
    ready: bool = True,
) -> dict:
    return {
        "metadata": {
            "name": name,
            "annotations": {"run.googleapis.com/ingress": ingress},
        },
        "spec": {
            "template": {
                "metadata": {
                    "annotations": {
                        "autoscaling.knative.dev/minScale": str(min_scale),
                        "autoscaling.knative.dev/maxScale": str(max_scale),
                        "run.googleapis.com/cpu-throttling": "true" if cpu_throttling else "false",
                    }
                }
            }
        },
        "status": {
            "url": url,
            "latestReadyRevisionName": f"{name}-00002-ok",
            "conditions": [{"type": "Ready", "status": "True" if ready else "False"}],
            "traffic": [{"percent": 100, "latestRevision": True}],
        },
    }


def _healthy_snapshot() -> dict:
    return {
        "checked_at_utc": "2026-12-17T09:30:00Z",
        "project_id": "settlebook-coralstay",
        "region": "asia-northeast3",
        "cloud_run_services": [
            _make_cloud_run_service("settlebook-web", "https://settlebook-web-demo.a.run.app", ingress="all"),
            _make_cloud_run_service("settlebook-api", "https://settlebook-api-demo.a.run.app", ingress="internal"),
            _make_cloud_run_service("external-simulator", "https://external-simulator-demo.a.run.app", ingress="internal"),
        ],
        "cloud_sql_instances": [
            {
                "name": "settlebook-pg-9623ed",
                "databaseVersion": "POSTGRES_18",
                "state": "RUNNABLE",
                "settings": {
                    "tier": "db-f1-micro",
                    "availabilityType": "ZONAL",
                    "ipConfiguration": {"ipv4Enabled": False},
                },
            }
        ],
        "gke_clusters": [],
        "external_ips": [],
        "forwarding_rules": [],
        "vpc_connectors": [],
        "scheduler_jobs": [
            {"name": "projects/p/locations/r/jobs/settlebook-outbox-relay", "schedule": "* * * * *", "state": "PAUSED"},
            {"name": "projects/p/locations/r/jobs/settlebook-retention-purge", "schedule": "15 3 * * *", "state": "ENABLED"},
        ],
        "http_probes": [
            {"name": "web_root", "status_code": 200, "expected_statuses": [200], "latency_ms": 120.0, "ok": True},
            {"name": "web_health", "status_code": 200, "expected_statuses": [200], "latency_ms": 45.0, "ok": True},
            {"name": "web_proxy_jwks", "status_code": 200, "expected_statuses": [200], "latency_ms": 210.0, "ok": True},
            {"name": "internal_api_blocked_externally", "status_code": 404, "expected_statuses": [404, 403], "latency_ms": 35.0, "ok": True},
        ],
    }


class CheckDeployStatusUnitTest(unittest.TestCase):
    def test_healthy_serverless_snapshot_passes_with_zero_leak(self) -> None:
        report = cds.evaluate_deploy_status(_healthy_snapshot())
        self.assertEqual(report["overall_status"], "PASS")
        self.assertEqual(report["estimated_orphan_leak_usd_per_month"], 0.0)
        self.assertEqual(report["failures"], [])
        self.assertEqual(report["warnings"], [])

    def test_orphan_cost_leaks_trigger_fail_and_sum_monthly_leak(self) -> None:
        snap = copy.deepcopy(_healthy_snapshot())
        snap["gke_clusters"] = [{"name": "settlebook-autopilot", "status": "RUNNING"}]
        snap["external_ips"] = [{"name": "settlebook-ingress-ip", "address": "8.232.76.212", "status": "IN_USE"}]
        snap["forwarding_rules"] = [{"name": "k8s2-fr-test"}]
        snap["vpc_connectors"] = [{"name": "expensive-connector"}]

        report = cds.evaluate_deploy_status(snap)
        self.assertEqual(report["overall_status"], "FAIL")
        self.assertAlmostEqual(report["estimated_orphan_leak_usd_per_month"], 122.91 + 10.95 + 18.0 + 15.0, places=2)
        self.assertEqual(len(report["failures"]), 4)

    def test_cloud_run_and_sql_policy_violations_fail_closed(self) -> None:
        snap = copy.deepcopy(_healthy_snapshot())
        snap["cloud_run_services"][1] = _make_cloud_run_service(
            "settlebook-api",
            "https://settlebook-api-demo.a.run.app",
            ingress="all",
            min_scale=1,
            cpu_throttling=False,
        )
        snap["cloud_sql_instances"][0]["settings"]["tier"] = "db-custom-2-4096"
        snap["cloud_sql_instances"][0]["settings"]["availabilityType"] = "REGIONAL"

        report = cds.evaluate_deploy_status(snap)
        self.assertEqual(report["overall_status"], "FAIL")
        joined = "\n".join(report["failures"])
        for needle in ("min_instances=1", "cpu_throttling=false", "인그레스 격리 불일치", "db-custom-2-4096", "REGIONAL"):
            self.assertIn(needle, joined)

    def test_minute_scheduler_triggers_warn_without_failing(self) -> None:
        snap = copy.deepcopy(_healthy_snapshot())
        snap["scheduler_jobs"][0]["state"] = "ENABLED"
        report = cds.evaluate_deploy_status(snap)
        self.assertEqual(report["overall_status"], "WARN")
        self.assertTrue(any("settlebook-outbox-relay" in w for w in report["warnings"]))

    def test_cli_json_and_markdown_output(self) -> None:
        with mock.patch.object(cds, "collect_live_snapshot", return_value=_healthy_snapshot()):
            buf_json = io.StringIO()
            with redirect_stdout(buf_json):
                rc = cds.main(["--json"])
            self.assertEqual(rc, 0)
            payload = json.loads(buf_json.getvalue())
            self.assertEqual(payload["overall_status"], "PASS")

            buf_md = io.StringIO()
            with redirect_stdout(buf_md):
                rc_md = cds.main([])
            self.assertEqual(rc_md, 0)
            rendered = buf_md.getvalue()
            self.assertIn("고아 과금 자원 점검", rendered)
            self.assertIn("`PASS`", rendered)

    def test_run_gcloud_json_passes_quiet_and_handles_disabled_api(self) -> None:
        fake_proc = mock.Mock(returncode=1, stdout="", stderr="ERROR: API [vpcaccess.googleapis.com] not enabled on project")
        with (
            mock.patch.object(cds.shutil, "which", return_value="/usr/bin/gcloud"),
            mock.patch.object(cds.subprocess, "run", return_value=fake_proc) as run_mock,
        ):
            result = cds._run_gcloud_json(["compute", "networks", "vpc-access", "connectors", "list"], allow_api_disabled=True)
        self.assertEqual(result, [])
        called_cmd = run_mock.call_args.args[0]
        self.assertIn("--quiet", called_cmd)
        self.assertEqual(run_mock.call_args.kwargs.get("stdin"), cds.subprocess.DEVNULL)

    def test_tier1_capacity_tier_permits_managed_ha_cdn_and_lb_ingress(self) -> None:
        snap = copy.deepcopy(_healthy_snapshot())
        snap["capacity_tier"] = "tier1"
        snap["cloud_run_services"][0] = _make_cloud_run_service(
            "settlebook-web",
            "https://settlebook-web-demo.a.run.app",
            ingress="internal-and-cloud-load-balancing",
            min_scale=2,
            max_scale=10,
            cpu_throttling=False,
        )
        snap["cloud_run_services"][1] = _make_cloud_run_service(
            "settlebook-api",
            "https://settlebook-api-demo.a.run.app",
            ingress="internal",
            min_scale=2,
            max_scale=10,
            cpu_throttling=False,
        )
        snap["cloud_sql_instances"][0]["settings"]["tier"] = "db-custom-2-8192"
        snap["cloud_sql_instances"][0]["settings"]["availabilityType"] = "REGIONAL"
        snap["external_ips"] = [{"name": "settlebook-frontend-cdn-ip", "address": "34.111.0.1", "status": "IN_USE"}]
        snap["forwarding_rules"] = [{"name": "settlebook-frontend-cdn-https-rule"}]

        report = cds.evaluate_deploy_status(snap)
        self.assertEqual(report["overall_status"], "PASS")
        self.assertEqual(report["estimated_orphan_leak_usd_per_month"], 0.0)

    def test_cloud_run_reserved_external_path_guard_and_live_probes_avoid_healthz(self) -> None:
        for reserved in ("/healthz", "https://settlebook-web.a.run.app/healthz", "/varz", "/rpcz", "/_ah/health", "/quitquitquit"):
            self.assertTrue(cds.is_cloud_run_reserved_external_path(reserved), f"Expected reserved: {reserved}")
        for allowed in ("/", "/health", "https://settlebook-web.a.run.app/health", "/.well-known/jwks.json", "/sim/chaos"):
            self.assertFalse(cds.is_cloud_run_reserved_external_path(allowed), f"Expected allowed: {allowed}")

        probed_calls: list[tuple[str, str, tuple[int, ...]]] = []

        def fake_gcloud(args: list[str], *, allow_api_disabled: bool = False) -> list[dict]:
            if args[:2] == ["run", "services"]:
                return [
                    _make_cloud_run_service(
                        "settlebook-web",
                        "https://settlebook-web-demo.a.run.app",
                        ingress="internal-and-cloud-load-balancing",
                    ),
                    _make_cloud_run_service("settlebook-api", "https://settlebook-api-demo.a.run.app", ingress="internal"),
                    _make_cloud_run_service("external-simulator", "https://external-simulator-demo.a.run.app", ingress="internal"),
                ]
            return []

        def fake_probe(name: str, url: str, expected_statuses: tuple[int, ...]) -> dict:
            probed_calls.append((name, url, expected_statuses))
            return {
                "name": name,
                "url": url,
                "status_code": expected_statuses[0],
                "expected_statuses": list(expected_statuses),
                "latency_ms": 10.0,
                "ok": True,
            }

        with (
            mock.patch.object(cds, "_run_gcloud_json", side_effect=fake_gcloud),
            mock.patch.object(cds, "_probe_http", side_effect=fake_probe),
        ):
            cds.collect_live_snapshot(
                project_id="settlebook-coralstay",
                region="asia-northeast3",
                web_url="https://settlebook-web-demo.a.run.app",
                public_url="https://cdn.settlebook.dev",
                capacity_tier="tier1",
            )

        probe_urls_by_name = {name: url for name, url, _ in probed_calls}
        self.assertEqual(probe_urls_by_name["web_health"], "https://cdn.settlebook.dev/health")
        self.assertEqual(probe_urls_by_name["web_proxy_jwks"], "https://cdn.settlebook.dev/.well-known/jwks.json")
        self.assertEqual(probe_urls_by_name["web_origin_blocked_directly"], "https://settlebook-web-demo.a.run.app/health")
        for probe_name, probe_url, _ in probed_calls:
            self.assertFalse(
                cds.is_cloud_run_reserved_external_path(probe_url),
                f"Live probe {probe_name} must not call Cloud Run GFE reserved path: {probe_url}",
            )


if __name__ == "__main__":
    unittest.main()
