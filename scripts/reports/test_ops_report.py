#!/usr/bin/env python3
# ---
# title: scripts/reports/test_ops_report
# description: 'scripts/reports/generate_ops_report.py 라이브 프로브·TLS 만료 임계치·실시간 단가·공급망·SHA-256 무결성 검증 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2027-01-02'
# ---
# [왜] 서비스 운영 기계 리포트 생성기가 TLS 만료 경보, 엔드포인트 실패 판정, 월 실부담 상한 초과, 공급망 취약점 차단, 원시 파일 및 마크다운 수동 변조 감지를 오프라인에서 정확히 수행하는지 보증한다.
# [동작] 모의 프로브·단가·공급망·활동 페이로드로 평가 함수와 verify_existing() 변조 차단 및 --preserve-missing 보존 동작을 unittest로 검증한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint로 검증한다.
# [한계] 실제 Google Kubernetes Engine 라이브 엔드포인트 응답 및 서울 리전 실시간 단가 조회는 로컬 실측 실행과 weekly-ops-report.yml에서 병행 확인한다.
"""Settlebook 주간 서비스 운영 기계 리포트 단위 테스트."""
from __future__ import annotations

import json
import pathlib
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import generate_ops_report as ops_mod


class OpsReportUnitTests(unittest.TestCase):
    def test_evaluators_classify_pass_warn_and_fail(self) -> None:
        ok_probe = {
            "tls": {"tls_version": "TLSv1.3", "days_remaining": 45},
            "endpoints": [
                {"name": "web_root", "ok": True, "latency_ms": 110.0, "security_headers": {"strict-transport-security": "max-age=31536000"}},
                {"name": "openapi", "ok": True, "latency_ms": 88.0, "security_headers": {}},
            ],
        }
        status, metrics = ops_mod.evaluate_live_probe(ok_probe)
        self.assertEqual(status, "PASS")
        self.assertEqual(metrics["endpoints_passed"], 2)
        self.assertEqual(metrics["max_latency_ms"], 110.0)

        warn_probe = {**ok_probe, "tls": {"tls_version": "TLSv1.3", "days_remaining": 10}}
        self.assertEqual(ops_mod.evaluate_live_probe(warn_probe)[0], "WARN")

        fail_probe = {**ok_probe, "tls": {"tls_version": "TLSv1.3", "days_remaining": 0}}
        self.assertEqual(ops_mod.evaluate_live_probe(fail_probe)[0], "FAIL")

        ok_pricing = {
            "region": "asia-northeast3",
            "sku_rates": {"gke_cpu": {}},
            "baseline_monthly_gross_usd": 182.0,
            "baseline_monthly_net_usd": 7.6,
            "credits_usd": {"net_cash_cap": 10.0},
        }
        self.assertEqual(ops_mod.evaluate_live_pricing(ok_pricing)[0], "PASS")
        over_pricing = {**ok_pricing, "baseline_monthly_net_usd": 14.2}
        self.assertEqual(ops_mod.evaluate_live_pricing(over_pricing)[0], "FAIL")

        ok_sc = {
            "backend_declared_dependencies": 40,
            "frontend_locked_packages": 150,
            "dependabot_ecosystems": ["gradle", "npm", "docker", "terraform", "github-actions"],
            "frontend_npm_audit": {"audit_executed": True, "vulnerabilities": {"critical": 0, "high": 0}},
        }
        self.assertEqual(ops_mod.evaluate_supply_chain(ok_sc)[0], "PASS")
        bad_sc = {**ok_sc, "frontend_npm_audit": {"audit_executed": True, "vulnerabilities": {"critical": 1, "high": 0}}}
        self.assertEqual(ops_mod.evaluate_supply_chain(bad_sc)[0], "FAIL")

        act = {
            "commits_last_7d": 4,
            "commits_last_30d": 15,
            "weekly_review_files_count": 1,
            "remote": {"remote_collected": True, "recent_runs_total": 10, "recent_runs_success": 10, "open_weekly_prs": []},
        }
        self.assertEqual(ops_mod.evaluate_ops_activity(act)[0], "PASS")
        act_warn = {**act, "remote": {**act["remote"], "open_weekly_prs": [{"number": 3}]}}
        self.assertEqual(ops_mod.evaluate_ops_activity(act_warn)[0], "WARN")

        # SRE SLO & Error Budget evaluator (99.5% SLO, 0.5% error budget)
        slo_ok = {
            "slo_target_pct": 99.5,
            "error_budget_ratio": 0.005,
            "window_30d": {"total": 200, "success": 200, "failed": 0},
            "window_7d": {"total": 28, "success": 28, "failed": 0},
        }
        s_ok, m_ok = ops_mod.evaluate_sre_slo(slo_ok)
        self.assertEqual(s_ok, "PASS")
        self.assertEqual(m_ok["deployment_policy"], "NORMAL")
        self.assertEqual(m_ok["error_budget_remaining_pct"], 100.0)

        slo_warn = {
            "slo_target_pct": 99.5,
            "error_budget_ratio": 0.005,
            "window_30d": {"total": 300, "success": 299, "failed": 1},
            "window_7d": {"total": 28, "success": 27, "failed": 1},
        }
        s_warn, m_warn = ops_mod.evaluate_sre_slo(slo_warn)
        self.assertEqual(s_warn, "WARN")
        self.assertEqual(m_warn["deployment_policy"], "CANARY_ONLY")

        slo_freeze = {
            "slo_target_pct": 99.5,
            "error_budget_ratio": 0.005,
            "window_30d": {"total": 100, "success": 99, "failed": 1},
            "window_7d": {"total": 20, "success": 19, "failed": 1},
        }
        s_frz, m_frz = ops_mod.evaluate_sre_slo(slo_freeze)
        self.assertEqual(s_frz, "FAIL")
        self.assertEqual(m_frz["deployment_policy"], "FREEZE")

        slo_empty = {
            "slo_target_pct": 99.5,
            "error_budget_ratio": 0.005,
            "window_30d": {"total": 0, "success": 0, "failed": 0},
            "window_7d": {"total": 0, "success": 0, "failed": 0},
        }
        s_empty, m_empty = ops_mod.evaluate_sre_slo(slo_empty)
        self.assertEqual(s_empty, "WARN")
        self.assertEqual(m_empty["deployment_policy"], "INSUFFICIENT_SAMPLES")

    def test_render_verify_tamper_detection_and_preserve(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = pathlib.Path(td)
            out_dir = root / "docs" / "ops-reports"
            raw_dir = out_dir / "raw"
            raw_dir.mkdir(parents=True)
            raw_probe = raw_dir / "live-probe.json"
            raw_probe.write_text(json.dumps({"ok": True}) + "\n", encoding="utf-8")

            summary = {
                "schema_version": 1,
                "repository": "coralstay/settlebook",
                "license": "Apache-2.0",
                "service_url": "https://example.sslip.io",
                "git_commit_sha": "b" * 40,
                "generated_at_utc": "2026-12-14T02:15:00Z",
                "overall_status": "PASS",
                "passed_checks": 1,
                "total_checks": 1,
                "checks": [
                    {
                        "id": "live_probe",
                        "title": "라이브 가용성 · TLS 만료 · 보안 헤더",
                        "status": "PASS",
                        "source": "live",
                        "raw_file": "docs/ops-reports/raw/live-probe.json",
                        "sha256": ops_mod.sha256_file(raw_probe),
                        "metrics": {
                            "endpoints_passed": 4,
                            "endpoints_total": 4,
                            "tls_version": "TLSv1.3",
                            "tls_days_remaining": 60,
                            "max_latency_ms": 130.0,
                            "hsts_present": True,
                        },
                    }
                ],
            }
            (out_dir / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            md_path = out_dir / "OPS_REPORT.md"
            md_path.write_text(ops_mod.render_ops_markdown(summary), encoding="utf-8")
            self.assertEqual(ops_mod.verify_existing(out_dir, repo_root=root), 0)

            def _boom() -> dict[str, object]:
                raise RuntimeError("offline")

            preserved = ops_mod._run_or_preserve(
                out_dir=out_dir,
                repo_root=root,
                check_id="live_probe",
                title="라이브 가용성 · TLS 만료 · 보안 헤더",
                filename="live-probe.json",
                collector=_boom,
                evaluator=lambda _: ("PASS", {}),
                preserve_missing=True,
            )
            self.assertEqual(preserved["source"], "preserved")

            md_path.write_text(md_path.read_text(encoding="utf-8") + "\nmanual\n", encoding="utf-8")
            self.assertEqual(ops_mod.verify_existing(out_dir, repo_root=root), 1)

            md_path.write_text(ops_mod.render_ops_markdown(summary), encoding="utf-8")
            raw_probe.write_text('{"ok": false}\n', encoding="utf-8")
            self.assertEqual(ops_mod.verify_existing(out_dir, repo_root=root), 1)

    def test_generator_metadata_and_markdown_provenance(self) -> None:
        local_meta = ops_mod.build_generator_metadata(environ={})
        self.assertEqual(local_meta["program"], "scripts/reports/generate_ops_report.py")
        self.assertEqual(local_meta["workflow"], ".github/workflows/weekly-ops-report.yml")
        self.assertEqual(len(local_meta["program_sha256"]), 64)
        self.assertEqual(local_meta["trigger"], "로컬 CLI 직접 실행")

        ci_meta = ops_mod.build_generator_metadata(
            environ={
                "GITHUB_ACTIONS": "true",
                "GITHUB_WORKFLOW": "Weekly Service Operations Report",
                "GITHUB_EVENT_NAME": "workflow_dispatch",
                "GITHUB_RUN_ID": "88888",
            }
        )
        self.assertIn("GitHub Actions", ci_meta["trigger"])
        self.assertIn("run_id=88888", ci_meta["trigger"])

        rendered = ops_mod.render_ops_markdown(
            {
                "schema_version": 1,
                "repository": "coralstay/settlebook",
                "license": "Apache-2.0",
                "service_url": "https://settlebook-web-nwdgfa6bwq-du.a.run.app",
                "git_commit_sha": "c" * 40,
                "generated_at_utc": "2026-12-17T09:45:00Z",
                "generator": ci_meta,
                "overall_status": "PASS",
                "passed_checks": 1,
                "total_checks": 1,
                "checks": [
                    {
                        "id": "live_pricing",
                        "title": "서울 리전 실시간 단가 · 월 실부담 원가",
                        "status": "PASS",
                        "source": "live",
                        "collector_program": ci_meta["collectors"]["live_pricing"],
                        "raw_file": "docs/ops-reports/raw/live-pricing.json",
                        "sha256": "d" * 64,
                        "metrics": {
                            "region": "asia-northeast3",
                            "sku_count": 11,
                            "baseline_monthly_gross_usd": 15.25,
                            "baseline_monthly_net_usd": 0.0,
                            "net_cash_cap_usd": 10.0,
                        },
                    }
                ],
            }
        )
        self.assertIn("**리포트 생성 프로그램**: [`scripts/reports/generate_ops_report.py`](../../scripts/reports/generate_ops_report.py)", rendered)
        self.assertIn(ci_meta["program_sha256"][:16], rendered)
        self.assertIn(".github/workflows/weekly-ops-report.yml", rendered)
        self.assertIn("| 수집 프로그램 |", rendered)
        self.assertIn("scripts/infra/live_pricing.py (Google Cloud Billing Catalog API)", rendered)
        self.assertIn("scripts/ops/check_deploy_status.py", rendered)


if __name__ == "__main__":
    unittest.main()
