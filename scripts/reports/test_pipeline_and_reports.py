#!/usr/bin/env python3
# ---
# title: scripts/reports/test_pipeline_and_reports
# description: 'Settlebook CI/CD 워크플로 계약·오프라인 $10 비용 가드레일·기계 생성 리포트 파서 및 SHA-256 무결성 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2027-01-02'
# ---
# [왜] Settlebook의 Terraform 오프라인 비용 가드레일, 기계 리포트 파서·변조 차단기, GitHub Actions CI/CD·보안·주간 리포트
#   워크플로가 편집 과정에서 퇴행하지 않도록 외부 라이브러리 없이 표준 라이브러리 단위 테스트로 상시 검증한다.
# [동작] unittest 기반으로 비용 가드레일 위반 7종, JUnit/JaCoCo/PIT/Vitest/Trivy 파싱과 SHA-256 변조 차단,
#   워크플로 5종 및 dependabot.yml의 고정 러너·타임아웃·액션 버전·보안/공급망/월요일 스케줄 불변 조건을 단언한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 GitHub Actions ci.yml infra-and-security 잡으로 검증한다.
# [한계] 실제 GitHub Actions 원격 실행과 컨테이너 CVE 스캔은 actionlint 및 원격 워크플로 실행으로 병행 검증한다.
"""Settlebook CI/CD 파이프라인 계약·오프라인 비용 가드레일·기계 리포트 단위 테스트."""
from __future__ import annotations

import ast
import json
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPTS_DIR = Path(__file__).resolve().parent
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"
TERRAFORM_DIR = REPO_ROOT / "infra" / "terraform"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import generate_verification_reports as report_mod  # noqa: E402


class CostGuardrailsUnitTest(unittest.TestCase):
    def test_real_terraform_passes_cost_guardrails(self) -> None:
        proc = subprocess.run(
            [sys.executable, str(TERRAFORM_DIR / "check_cost_guardrails.py")],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("[COST GATE PASS]", proc.stdout)

    def test_mutated_terraform_fails_all_cost_guardrail_rules(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_tf = Path(tmp)
            for src in TERRAFORM_DIR.glob("*.tf"):
                shutil.copy2(src, tmp_tf / src.name)
            shutil.copy2(TERRAFORM_DIR / "check_cost_guardrails.py", tmp_tf / "check_cost_guardrails.py")

            vars_p = tmp_tf / "variables.tf"
            vars_p.write_text(
                vars_p.read_text(encoding="utf-8")
                .replace('default     = "serverless"', 'default     = "gke"')
                .replace('default     = "tier0"', 'default     = "tier1"')
                .replace("default     = 2\n", "default     = 5\n", 1)
                .replace('default     = "db-f1-micro"', 'default     = "db-custom-2-4096"')
                .replace("default     = 10", "default     = 50"),
                encoding="utf-8",
            )
            valkey_p = tmp_tf / "valkey.tf"
            mutated_valkey = re.sub(
                r"api_min_instances\s*=\s*0", "api_min_instances = 1", valkey_p.read_text(encoding="utf-8"), count=1
            )
            mutated_valkey = re.sub(r"cpu_idle\s*=\s*true", "cpu_idle = false", mutated_valkey, count=1)
            mutated_valkey = re.sub(
                r'db_availability_type\s*=\s*"ZONAL"', 'db_availability_type = "REGIONAL"', mutated_valkey, count=1
            )
            mutated_valkey = re.sub(r"db_disk_size_gb\s*=\s*20", "db_disk_size_gb = 100", mutated_valkey, count=1)
            valkey_p.write_text(mutated_valkey, encoding="utf-8")
            run_p = tmp_tf / "cloudrun.tf"
            run_p.write_text(
                run_p.read_text(encoding="utf-8")
                .replace("min_instance_count = 0", "min_instance_count = 1", 1)
                .replace("cpu_idle          = true", "cpu_idle          = false", 1)
                + '\nresource "google_vpc_access_connector" "bad" {}\n',
                encoding="utf-8",
            )
            sql_p = tmp_tf / "cloudsql.tf"
            mutated_sql = sql_p.read_text(encoding="utf-8").replace(
                "count                = local.enable_sql_read_pool ? 1 : 0",
                "count                = 1",
            )
            sql_p.write_text(
                mutated_sql
                + '\nresource "google_container_node_pool" "bad" {}\n# guest_accelerator\n',
                encoding="utf-8",
            )
            iam_p = tmp_tf / "iam_wif.tf"
            iam_p.write_text(
                iam_p.read_text(encoding="utf-8").replace('credit_types_treatment = "INCLUDE_ALL_CREDITS"', ""),
                encoding="utf-8",
            )

            proc = subprocess.run(
                [sys.executable, str(tmp_tf / "check_cost_guardrails.py")],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 1)
            for token in (
                "deploy_mode",
                "capacity_tier",
                "cloud_run_max_instances",
                "min_instance_count",
                "cpu_idle",
                "google_vpc_access_connector",
                "db_tier",
                "ZONAL",
                "disk_size",
                "postgres_read_pool",
                "node_pool",
                "guest_accelerator",
                "INCLUDE_ALL_CREDITS",
                "monthly_budget_amount",
            ):
                self.assertIn(token, proc.stderr)


class VerificationReportsUnitTest(unittest.TestCase):
    def test_parsers_extract_exact_native_metrics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tdir = Path(tmp)
            j1 = tdir / "TEST-com.settlebook.api.ArchitectureBoundaryTest.xml"
            j1.write_text('<testsuite name="com.settlebook.api.ArchitectureBoundaryTest" tests="16" failures="0" errors="0" skipped="0" time="1.5"/>', encoding="utf-8")
            totals, suites = report_mod.parse_junit_dir([j1])
            self.assertEqual(totals["passed"], 16)
            self.assertEqual(totals["archunit_passed"], 16)
            self.assertEqual(len(suites), 1)

            jacoco = tdir / "jacoco.xml"
            jacoco.write_text(
                '<report name="api"><counter type="LINE" missed="10" covered="90"/><counter type="BRANCH" missed="5" covered="15"/></report>',
                encoding="utf-8",
            )
            jm = report_mod.parse_jacoco_xml(jacoco)
            self.assertEqual(jm["line_percent"], 90.0)
            self.assertEqual(jm["branch_percent"], 75.0)

            pit = tdir / "mutations.xml"
            pit.write_text(
                '<mutations><mutation detected="true" status="KILLED"/><mutation detected="false" status="SURVIVED"/><mutation detected="false" status="NO_COVERAGE"/></mutations>',
                encoding="utf-8",
            )
            pm = report_mod.parse_pitest_xml(pit)
            self.assertEqual(pm["generated_mutations"], 3)
            self.assertEqual(pm["killed_mutations"], 1)
            self.assertEqual(pm["survived_mutations"], 1)
            self.assertEqual(pm["no_coverage_mutations"], 1)

            vt = tdir / "vitest.json"
            vt.write_text(json.dumps({"numTotalTests": 9, "numPassedTests": 9, "numFailedTests": 0, "numTotalTestSuites": 6}), encoding="utf-8")
            self.assertEqual(report_mod.parse_vitest_json(vt), {"tests": 9, "passed": 9, "failed": 0, "suites": 6})

            trivy = tdir / "trivy.json"
            trivy.write_text(json.dumps({"Results": [{"MisconfSummary": {"Successes": 30}, "Misconfigurations": [{"Severity": "HIGH"}]}]}), encoding="utf-8")
            self.assertEqual(report_mod.parse_trivy_config_json(trivy)["high"], 1)

    def test_committed_reports_pass_and_tampering_is_detected(self) -> None:
        self.assertEqual(report_mod.verify_existing(REPO_ROOT / "docs" / "reports"), 0)

        with tempfile.TemporaryDirectory() as tmp:
            fake_root = Path(tmp)
            out_dir = fake_root / "docs" / "reports"
            raw_dir = out_dir / "raw"
            raw_dir.mkdir(parents=True)
            raw_file = raw_dir / "gitleaks.json"
            raw_file.write_text("[]\n", encoding="utf-8")

            summary = {
                "schema_version": 1,
                "git_commit_sha": "abc1234",
                "generated_at_utc": "2026-12-14T00:00:00Z",
                "overall_status": "PASS",
                "passed_tools": 1,
                "total_tools": 1,
                "tools": [
                    {
                        "id": "gitleaks",
                        "title": "gitleaks",
                        "version": "8.30.1",
                        "command": "gitleaks detect",
                        "status": "PASS",
                        "exit_code": 0,
                        "elapsed_s": 0.1,
                        "raw_file": "docs/reports/raw/gitleaks.json",
                        "sha256": report_mod.sha256_file(raw_file),
                        "metrics": {"findings": 0},
                    }
                ],
                "junit_suites": [],
            }
            (out_dir / "summary.json").write_text(json.dumps(summary), encoding="utf-8")
            md_path = out_dir / "VERIFICATION_REPORT.md"
            md_path.write_text(report_mod.render_markdown(summary), encoding="utf-8")

            orig_root = report_mod.REPO_ROOT
            try:
                report_mod.REPO_ROOT = fake_root
                self.assertEqual(report_mod.verify_existing(out_dir), 0)

                # _merge_preserved_tools는 유효 해시만 보존하고 불일치 항목은 제외해야 한다.
                merged = report_mod._merge_preserved_tools(out_dir, [{"id": "actionlint", "raw_file": "docs/reports/raw/actionlint.json", "sha256": "x"}])
                self.assertEqual([t["id"] for t in merged], ["actionlint", "gitleaks"])

                # 마크다운 수동 변조 차단
                md_path.write_text(md_path.read_text(encoding="utf-8") + "\nmanual edit\n", encoding="utf-8")
                self.assertEqual(report_mod.verify_existing(out_dir), 1)

                # 원시 파일 변조 차단
                md_path.write_text(report_mod.render_markdown(summary), encoding="utf-8")
                raw_file.write_text('[{"Secret":"leak"}]\n', encoding="utf-8")
                self.assertEqual(report_mod.verify_existing(out_dir), 1)
            finally:
                report_mod.REPO_ROOT = orig_root


class CiCdPipelineContractTest(unittest.TestCase):
    EXPECTED_WORKFLOWS = {
        "ci.yml",
        "codeql.yml",
        "security.yml",
        "cd-image-release.yml",
        "deploy-cloudrun.yml",
        "rollout-control.yml",
        "canary-watchdog.yml",
        "drift-check.yml",
        "terraform-ref-rollback.yml",
        "synthetic-traffic.yml",
        "cost.yml",
        "sonar.yml",
        "weekly-report.yml",
        "weekly-ops-report.yml",
        "weekly-adversarial-llm-chaos.yml",
        "weekly-email-digest.yml",
        "weekly-copilot-review.yml",
        "weekly-tech-stack-link-check.yml",
    }

    _IMMUTABLE_SHA_RE = re.compile(r"^[0-9a-f]{40}$")

    def test_workflows_enforce_ubuntu_2404_timeouts_concurrency_permissions_and_pinned_actions(self) -> None:
        actual = {p.name for p in WORKFLOWS_DIR.glob("*.yml")}
        self.assertTrue(self.EXPECTED_WORKFLOWS.issubset(actual), f"Missing workflows: {self.EXPECTED_WORKFLOWS - actual}")

        seen_refs: dict[str, set[str]] = {}
        for name in sorted(self.EXPECTED_WORKFLOWS):
            text = (WORKFLOWS_DIR / name).read_text(encoding="utf-8")
            self.assertNotIn("ubuntu-latest", text, f"{name} must pin ubuntu-24.04 instead of ubuntu-latest")
            self.assertNotIn("gradle-home-cache-cleanup:", text, f"{name} must use cache-cleanup instead of deprecated gradle-home-cache-cleanup")
            self.assertIn("runs-on: ubuntu-24.04", text, f"{name} missing ubuntu-24.04")
            self.assertIn("permissions:", text, f"{name} missing top-level permissions")
            self.assertIn("concurrency:", text, f"{name} missing concurrency control")
            self.assertIn("timeout-minutes:", text, f"{name} missing timeout-minutes")

            for used in re.findall(r"uses:\s*([^\s#]+)", text):
                if used.startswith("./"):
                    continue
                self.assertIn("@", used, f"{name}: action missing version ref ({used})")
                action_name, ref = used.rsplit("@", 1)
                self.assertRegex(ref, self._IMMUTABLE_SHA_RE, f"{name}: every external action must pin immutable 40-char commit SHA ({used})")
                seen_refs.setdefault(action_name, set()).add(ref)

        for action_name, refs in sorted(seen_refs.items()):
            self.assertEqual(len(refs), 1, f"Inconsistent action versions across workflows ({action_name}): {sorted(refs)}")

    def test_security_release_cost_weekly_and_dependabot_contracts(self) -> None:
        ci_text = (WORKFLOWS_DIR / "ci.yml").read_text(encoding="utf-8")
        for token in (
            "workflow_call:",
            "fetch-depth: 0",
            "check_cost_guardrails.py",
            "actionlint",
            "sql_migration_guard.py",
            "generate_verification_reports.py --check",
            "generate_ops_report.py --check",
            "weekly_copilot_review.py --check",
            "scripts/docs/build_site.py --check --strict --json",
            "--ci-summary",
            "frontend-vitest-report",
            "unittest discover",
            "npm run typecheck",
            "vitest run --coverage",
            "npx playwright install --with-deps chromium",
            "npx playwright test",
            "frontend-playwright-report",
        ):
            self.assertIn(token, ci_text, f"ci.yml missing {token}")

        sec_text = (WORKFLOWS_DIR / "security.yml").read_text(encoding="utf-8")
        for token in ("schedule:", "npm audit --audit-level=moderate", "scan-type: config", "settlebook-api:security-scan", "external-simulator:security-scan", "settlebook-web:security-scan", "upload-sarif@", "format: cyclonedx"):
            self.assertIn(token, sec_text, f"security.yml missing {token}")

        codeql_text = (WORKFLOWS_DIR / "codeql.yml").read_text(encoding="utf-8")
        for token in (
            "java-kotlin",
            "javascript-typescript",
            "python",
            "actions",
            "github/codeql-action/init@",
            "github/codeql-action/analyze@",
            "codeql-config.yml",
            ":settlebook-api:compileJava :external-simulator:compileJava",
        ):
            self.assertIn(token, codeql_text, f"codeql.yml missing {token}")

        rel_text = (WORKFLOWS_DIR / "cd-image-release.yml").read_text(encoding="utf-8")
        self.assertNotIn("\n  push:\n", rel_text, "cd-image-release.yml must be manual workflow_dispatch only (no auto push deploy)")
        for token in (
            "uses: ./.github/workflows/ci.yml",
            "needs: ci",
            "if: github.ref == 'refs/heads/main'",
            "environment: production",
            "type: choice",
            "values-${DEPLOY_ENV}.yaml",
            'exit-code: "1"',
            "format: cyclonedx",
            "actions/attest-build-provenance@",
            "actions/create-github-app-token@",
            "PR_APP_CLIENT_ID",
            "PR_APP_PRIVATE_KEY",
            "scripts/ci/create_verified_pr_commit.py",
            "gh pr create",
            "WEEKLY_PR_BOT_TOKEN",
        ):
            self.assertIn(token, rel_text, f"cd-image-release.yml missing {token}")

        cloudrun_text = (WORKFLOWS_DIR / "deploy-cloudrun.yml").read_text(encoding="utf-8")
        self.assertNotIn("\n  push:\n", cloudrun_text, "deploy-cloudrun.yml must be manual workflow_dispatch only")
        for token in (
            "uses: ./.github/workflows/ci.yml",
            "needs: ci",
            "if: github.ref == 'refs/heads/main'",
            "type: choice",
            "- dev",
            "- prod",
            "canary_steps:",
            'exit-code: "1"',
            "format: cyclonedx",
            "actions/attest-build-provenance@",
            "API_IMAGE_DIGEST=",
            "coralstay/cli-canary-rollout-cloudrun-deployer",
            "deploy/rollout.json",
            "environment: ${{ inputs.deploy_env == 'prod' && 'production' || 'development' }}",
            "if: (failure() || cancelled())",
            "promote_internal_tier()",
            "--no-traffic --tag=canary",
            "latestCreatedRevisionName",
            "latestReadyRevisionName",
            "gcloud run revisions describe",
            "--remove-tags=canary",
            "prev-stable=",
            "--update-tags=",
            "start --tier web",
            "PROMOTED_INTERNAL_TIERS",
            "--abort-canary-only",
            "--strict-prev-stable",
            "SETTLEBOOK_CORS_ALLOWED_ORIGIN_PATTERNS",
            "API_DETERMINISTIC_URL",
            "extract_stable_image()",
            "restore_prod_templates()",
            "trap 'restore_prod_templates || true' EXIT",
            "hotfix_immediate_promote",
            "deploy_strategy:",
            "blue-green",
            "stage_green_tier()",
            "--no-traffic --tag=green",
            "probe_green_web()",
            "STAGED_GREEN_TIERS",
            "--remove-tags=green",
        ):
            self.assertIn(token, cloudrun_text, f"deploy-cloudrun.yml missing {token}")

        # 배포 전략 단일 명세 문서(카나리·A/B·블루-그린), README 연결 및 1차 검증 링크 존재 확인
        strategy_doc = REPO_ROOT / "docs" / "specs" / "DEPLOYMENT_STRATEGY.md"
        self.assertTrue(strategy_doc.is_file(), "docs/specs/DEPLOYMENT_STRATEGY.md missing")
        readme_text = (REPO_ROOT / "README.md").read_text(encoding="utf-8")
        self.assertIn("docs/specs/DEPLOYMENT_STRATEGY.md", readme_text, "README.md must link to docs/specs/DEPLOYMENT_STRATEGY.md")
        strategy_text = strategy_doc.read_text(encoding="utf-8")
        for token in ("deploy_strategy=blue-green", "cutover-green", "abort-green"):
            self.assertIn(token, strategy_text, f"DEPLOYMENT_STRATEGY.md missing Blue-Green token: {token}")
        for required_link in (
            "https://docs.cloud.google.com/run/docs/rollouts-rollbacks-traffic-migration",
            "https://docs.cloud.google.com/run/docs/configuring/session-affinity",
            "https://docs.flagger.app/usage/deployment-strategies#a-b-testing",
            "https://argo-rollouts.readthedocs.io/en/stable/features/experiment/",
            "https://sre.google/workbook/canarying-releases/",
            "https://github.com/spinnaker/kayenta",
            "https://martinfowler.com/bliki/CanaryRelease.html",
            "https://experimentguide.com/",
        ):
            self.assertIn(required_link, strategy_text, f"DEPLOYMENT_STRATEGY.md missing verified primary source: {required_link}")

        rollout_ctrl_text = (WORKFLOWS_DIR / "rollout-control.yml").read_text(encoding="utf-8")
        self.assertNotIn("\n  push:\n", rollout_ctrl_text, "rollout-control.yml must be manual workflow_dispatch only")
        for token in (
            "coralstay/cli-canary-rollout-cloudrun-deployer",
            "b73134a3b33b05c851a753819d54fab9f0aafac5",
            "set -euo pipefail",
            "deploy/rollout.json",
            "environment: production",
            "environment: production-rollback",
            "GCP_DRIFT_SERVICE_ACCOUNT",
            "GCP_DEPLOYER_SERVICE_ACCOUNT",
            "GCP_ROLLBACK_SERVICE_ACCOUNT",
            "advance",
            "promote",
            "cutover-green",
            "rollback",
            "abort-green",
            "all-sequential",
            "cutover_green_tier()",
            "abort_green_tier()",
            "--strict-prev-stable",
            "rollout-settlebook",
        ):
            self.assertIn(token, rollout_ctrl_text, f"rollout-control.yml missing {token}")

        # 운영 장애 대응 아키텍처·런북과 실제 서버리스 3계층 워크플로·엔드포인트 1:1 계약 검증
        ir_doc = REPO_ROOT / "docs" / "runbooks" / "incident-response.md"
        self.assertTrue(ir_doc.is_file(), "docs/runbooks/incident-response.md missing")
        ir_text = ir_doc.read_text(encoding="utf-8")
        for token in (
            "SEV-1",
            "SEV-2",
            "SEV-3",
            "Recovery Time Objective",
            "Recovery Point Objective",
            "rollout-control.yml",
            "action=abort-green",
            "action=rollback",
            "drift-check.yml",
            "scripts/ops/check_deploy_status.py",
            "POST /api/v1/vouchers/replay-failed",
            "POST /api/v1/reconciliations/verify-external",
            "settlebook-ci-deployer",
            "settlebook-ci-rollback",
            "settlebook-ci-drift-ro",
            "Blameless Post-Mortem",
            "postmortems/PROCEDURE.md",
            "web_health",
            "settlebook.webhooks.raw",
            "run_outage_resilience_drills.py",
            "유즈케이스 1: Valkey 캐시 사망",
            "유즈케이스 2: Database (PostgreSQL 18) 사망",
            "유즈케이스 3: Web Application Server (settlebook-api) 사망",
        ):
            self.assertIn(token, ir_text, f"incident-response.md missing serverless incident contract: {token}")

        # 표준 사후 회고 절차서 및 첫 공식 수행서(#94) 존재·핵심 원칙 계약 검증
        postmortem_procedure = REPO_ROOT / "docs" / "postmortems" / "PROCEDURE.md"
        postmortem_index = REPO_ROOT / "docs" / "postmortems" / "README.md"
        postmortem_issue_94 = REPO_ROOT / "docs" / "postmortems" / "2026-12-27-issue-94-terraform-drift-and-gfe-healthz-probe.md"
        for required_doc in (postmortem_procedure, postmortem_index, postmortem_issue_94):
            self.assertTrue(required_doc.is_file(), f"Missing post-mortem document: {required_doc}")
        procedure_text = postmortem_procedure.read_text(encoding="utf-8")
        for token in (
            "상단 요약문",
            "Stabilize First",
            "Evidence-First Root Cause",
            "Phase 0",
            "Phase 5",
            "Google Site Reliability Engineering",
            "Learning Review",
            "Action Item Completion Rate",
            "Repeat Incident Rate",
            "Time-to-Publish",
            "Trigger Compliance",
        ):
            self.assertIn(token, procedure_text, f"PROCEDURE.md missing required section: {token}")
        issue_94_text = postmortem_issue_94.read_text(encoding="utf-8")
        for token in ("상단 요약문", "51908614448", "52067183740", "/healthz", "/health", "Google Frontend"):
            self.assertIn(token, issue_94_text, f"Issue #94 post-mortem dossier missing required evidence: {token}")
        self.assertGreaterEqual(
            rollout_ctrl_text.count("set -euo pipefail"),
            3,
            "rollout-control.yml must enforce pipefail on status, advance/promote, and rollback jobs",
        )
        status_section, rest_ctrl = rollout_ctrl_text.split("\n  rollout-advance-promote:\n", 1)
        advance_section, rollback_section = rest_ctrl.split("\n  rollout-emergency-rollback:\n", 1)
        self.assertIn("GCP_DRIFT_SERVICE_ACCOUNT", status_section)
        self.assertNotIn("GCP_DEPLOYER_SERVICE_ACCOUNT", status_section)
        self.assertIn("GCP_DEPLOYER_SERVICE_ACCOUNT", advance_section)
        self.assertIn("GCP_ROLLBACK_SERVICE_ACCOUNT", rollback_section)
        self.assertNotIn("GCP_DEPLOYER_SERVICE_ACCOUNT", rollback_section)

        watchdog_text = (WORKFLOWS_DIR / "canary-watchdog.yml").read_text(encoding="utf-8")
        for token in (
            'cron: "*/30 * * * *"',
            "coralstay/cli-canary-rollout-cloudrun-deployer",
            "b73134a3b33b05c851a753819d54fab9f0aafac5",
            "rollout-settlebook",
            "set -euo pipefail",
            "deploy/rollout.json",
            "observe",
            "GCP_ROLLBACK_SERVICE_ACCOUNT",
        ):
            self.assertIn(token, watchdog_text, f"canary-watchdog.yml missing {token}")
        self.assertNotIn(
            "GCP_DEPLOYER_SERVICE_ACCOUNT",
            watchdog_text,
            "canary-watchdog.yml must use least-privilege GCP_ROLLBACK_SERVICE_ACCOUNT instead of deployer",
        )

        # S06: Flyway 롤백 후 미래 버전 허용 설정 확인
        app_yaml = (REPO_ROOT / "backend" / "settlebook-api" / "src" / "main" / "resources" / "application.yaml").read_text(encoding="utf-8")
        self.assertIn('ignore-migration-patterns: "*:future"', app_yaml, "application.yaml must enable Flyway *:future rollback tolerance (S06)")

        # S12 + 드리프트 방지: Cloud Run 3종 Terraform ignore_changes(트래픽·이미지·scaling + gcloud 메타) 및 모니터링/드리프트 읽기 권한 확인
        cloudrun_tf = (REPO_ROOT / "infra" / "terraform" / "cloudrun.tf").read_text(encoding="utf-8")
        ignore_blocks = re.findall(r"ignore_changes\s*=\s*\[(.*?)\n\s*\]", cloudrun_tf, re.DOTALL)
        self.assertEqual(
            len(ignore_blocks),
            3,
            "All 3 Cloud Run services in cloudrun.tf must define ignore_changes (S12)",
        )
        for block in ignore_blocks:
            for attr in (
                "template[0].containers[0].image",
                "scaling",
                "traffic",
                "client",
                "client_version",
                "template[0].revision",
            ):
                self.assertIn(attr, block, f"cloudrun.tf ignore_changes missing {attr}")
        self.assertIn("SETTLEBOOK_CORS_ALLOWED_ORIGIN_PATTERNS", cloudrun_tf)
        self.assertIn("session_affinity = true", cloudrun_tf)
        iam_tf = (REPO_ROOT / "infra" / "terraform" / "iam_wif.tf").read_text(encoding="utf-8")
        for token in (
            "roles/monitoring.viewer",
            "roles/iam.workloadIdentityPoolViewer",
            "roles/artifactregistry.reader",
            "roles/run.viewer",
            "roles/serviceusage.serviceUsageConsumer",
            "settlebook-ci-deployer",
            "settlebook-ci-rollback",
            "settlebook-ci-drift-ro",
            "settlebookCloudRunTrafficOperator",
            "ci_rollback_artifact_reader",
            "attribute.job_workflow_ref",
            "attribute.repo_env",
            "has(assertion.environment)",
            ":production-rollback",
        ):
            self.assertIn(token, iam_tf, f"iam_wif.tf missing {token}")
        self.assertNotIn(
            "/subject/repo:${var.github_repository}:environment:",
            iam_tf,
            "iam_wif.tf must use attribute.repo_env instead of raw subject/repo:... to support GitHub use_immutable_subject",
        )
        self.assertNotIn(
            "/attribute.repository/${var.github_repository}",
            iam_tf,
            "iam_wif.tf must not grant repository-wide WIF impersonation on ci_deployer",
        )
        drift_text = (WORKFLOWS_DIR / "drift-check.yml").read_text(encoding="utf-8")
        for token in ("-detailed-exitcode", "-lock=false", "scripts/ops/check_deploy_status.py", "GCP_DRIFT_SERVICE_ACCOUNT"):
            self.assertIn(token, drift_text, f"drift-check.yml missing {token}")
        self.assertNotIn("GCP_DEPLOYER_SERVICE_ACCOUNT", drift_text, "drift-check.yml must use read-only GCP_DRIFT_SERVICE_ACCOUNT")
        self.assertNotIn("terraform apply", drift_text, "drift-check.yml must remain strictly read-only (notify-only)")

        rollback_wf_text = (WORKFLOWS_DIR / "terraform-ref-rollback.yml").read_text(encoding="utf-8")
        self.assertNotIn("\n  push:\n", rollback_wf_text, "terraform-ref-rollback.yml must be manual workflow_dispatch only")
        self.assertNotIn("\n  schedule:\n", rollback_wf_text, "terraform-ref-rollback.yml must not run on schedule")
        for token in (
            "workflow_dispatch:",
            "target_ref:",
            "allow_non_protected_destroy:",
            "scripts/infra/check_terraform_plan_safety.py",
            "--validate-ref",
            "GCP_DRIFT_SERVICE_ACCOUNT",
            "-detailed-exitcode",
            "-lock=false",
            "show -json",
            "terraform-ref-rollback-settlebook",
        ):
            self.assertIn(token, rollback_wf_text, f"terraform-ref-rollback.yml missing {token}")
        self.assertNotIn(
            "GCP_DEPLOYER_SERVICE_ACCOUNT",
            rollback_wf_text,
            "terraform-ref-rollback.yml must use read-only GCP_DRIFT_SERVICE_ACCOUNT (never escalate CI IAM)",
        )
        self.assertNotIn(
            "terraform apply",
            rollback_wf_text,
            "terraform-ref-rollback.yml must remain strictly read-only plan & safety gate",
        )
        self.assertIn('"terraform-ref-rollback.yml"', iam_tf, "iam_wif.tf must bind terraform-ref-rollback.yml to ci_drift_readonly")
        self.assertIn("terraform-ref-rollback.yml", ir_text, "incident-response.md must document terraform-ref-rollback.yml")
        self.assertIn("infra-prod-", ir_text, "incident-response.md must document infra-prod-* baseline tag convention")
        makefile_text = (REPO_ROOT / "Makefile").read_text(encoding="utf-8")
        for make_target in ("infra-tag:", "infra-rollback-plan:", "infra-rollback-apply:"):
            self.assertIn(make_target, makefile_text, f"Makefile missing {make_target}")

        # S07/S13/S14: deploy/rollout.json 계층 순서·읽기 전용 프로브·불변 다이제스트 확인
        rollout_manifest = json.loads((REPO_ROOT / "deploy" / "rollout.json").read_text(encoding="utf-8"))
        self.assertTrue(rollout_manifest["require_immutable_digest"])
        self.assertEqual(rollout_manifest["default_steps"], [1, 5, 25, 50])
        self.assertEqual([t["name"] for t in rollout_manifest["tiers"]], ["simulator", "api", "web"])
        for tier in rollout_manifest["tiers"]:
            for probe in tier["probes"]:
                self.assertIn(probe["method"], {"GET", "HEAD"}, f"Non-readonly probe forbidden (S13): {probe}")
                self.assertNotEqual(
                    probe["path"],
                    "/healthz",
                    "Cloud Run external rollout probes must not use GFE-reserved /healthz (use /health)",
                )

        # Issue #94 재발 방지: Cloud Run 외부 배포·롤아웃 워크플로가 GFE 예약 /healthz를 호출하지 않도록 고정
        deploy_workflow_text = (WORKFLOWS_DIR / "deploy-cloudrun.yml").read_text(encoding="utf-8")
        for workflow_name, workflow_body in (
            ("deploy-cloudrun.yml", deploy_workflow_text),
            ("rollout-control.yml", rollout_ctrl_text),
        ):
            self.assertNotIn(
                '"/healthz"',
                workflow_body,
                f"{workflow_name} must not probe Cloud Run GFE-reserved /healthz externally",
            )
            self.assertNotIn(
                "/healthz\"",
                workflow_body,
                f"{workflow_name} must not probe Cloud Run GFE-reserved /healthz externally",
            )
            self.assertIn("/health", workflow_body, f"{workflow_name} must probe non-reserved /health endpoint")

        cost_text = (WORKFLOWS_DIR / "cost.yml").read_text(encoding="utf-8")
        pr_block = cost_text.split("pull_request:", 1)[1].split("push:", 1)[0]
        self.assertNotIn("paths:", pr_block, "cost.yml pull_request must not use paths filter so main branch protection can enforce it")
        for token in (
            "infra/terraform/check_cost_guardrails.py",
            "INFRACOST_CLI_AUTHENTICATION_TOKEN",
            "INFRACOST_API_KEY",
            "sha256sum -c -",
            "$GITHUB_STEP_SUMMARY",
            "<!-- settlebook-infracost-gate -->",
        ):
            self.assertIn(token, cost_text, f"cost.yml missing {token}")

        sonar_text = (WORKFLOWS_DIR / "sonar.yml").read_text(encoding="utf-8")
        for token in ("sonarqube:community", "jacocoTestReport", "sonar-scanner-cli:11", "sonar.qualitygate.wait=true"):
            self.assertIn(token, sonar_text, f"sonar.yml missing {token}")
        self.assertTrue((REPO_ROOT / "sonar-project.properties").is_file(), "sonar-project.properties missing")

        tf_versions = (REPO_ROOT / "infra" / "terraform" / "versions.tf").read_text(encoding="utf-8")
        self.assertIn('backend "gcs" {}', tf_versions, "infra/terraform/versions.tf must declare remote GCS backend")

        weekly_text = (WORKFLOWS_DIR / "weekly-report.yml").read_text(encoding="utf-8")
        self.assertIn("\npermissions:\n  contents: read\n", weekly_text, "weekly-report.yml top-level permissions must be contents: read")
        for token in (
            'cron: "0 0 * * 1"',
            "dry_run",
            "fetch-depth: 0",
            "sha256sum -c -",
            "--preserve-missing",
            "--check",
            "weekly-verification-reports",
            "actions/create-github-app-token@",
            "PR_APP_CLIENT_ID",
            "PR_APP_PRIVATE_KEY",
            "scripts/ci/create_verified_pr_commit.py",
            "coralstay/cli-docsync-doc-integrity/actions/sync@",
            "coralstay/cli-docsync-doc-integrity/actions/check@",
            '--allowed-prefix "docs/docsync/"',
            '--allowed-prefix "docs/badges/"',
            '--allowed-prefix "docs/GUIDE.md"',
            '--allowed-prefix "docs/data.json"',
            '--allowed-prefix "docs/data.js"',
            '--allowed-prefix "docs/index.html"',
            '--allowed-prefix "README.md"',
            "scripts/docs/build_site.py --check --strict --json",
            "WEEKLY_PR_BOT_TOKEN",
            "gh pr edit",
        ):
            self.assertIn(token, weekly_text, f"weekly-report.yml missing {token}")

        ops_text = (WORKFLOWS_DIR / "weekly-ops-report.yml").read_text(encoding="utf-8")
        for token in (
            'cron: "15 0 * * 1"',
            "dry_run",
            "fetch-depth: 0",
            "scripts/reports/generate_ops_report.py",
            "--preserve-missing",
            "--check",
            "weekly-ops-reports",
            "actions/create-github-app-token@",
            "PR_APP_CLIENT_ID",
            "PR_APP_PRIVATE_KEY",
            "scripts/ci/create_verified_pr_commit.py",
            "coralstay/cli-docsync-doc-integrity/actions/sync@",
            "coralstay/cli-docsync-doc-integrity/actions/check@",
            '--allowed-prefix "docs/docsync/"',
            '--allowed-prefix "docs/badges/"',
            '--allowed-prefix "docs/GUIDE.md"',
            '--allowed-prefix "docs/data.json"',
            '--allowed-prefix "docs/data.js"',
            '--allowed-prefix "docs/index.html"',
            '--allowed-prefix "README.md"',
            "scripts/docs/build_site.py --check --strict --json",
            "WEEKLY_PR_BOT_TOKEN",
            "GCP_DRIFT_SERVICE_ACCOUNT",
        ):
            self.assertIn(token, ops_text, f"weekly-ops-report.yml missing {token}")
        self.assertNotIn(
            "GCP_DEPLOYER_SERVICE_ACCOUNT",
            ops_text,
            "weekly-ops-report.yml must use read-only GCP_DRIFT_SERVICE_ACCOUNT",
        )

        digest_text = (WORKFLOWS_DIR / "weekly-email-digest.yml").read_text(encoding="utf-8")
        for token in (
            'cron: "45 0 * * 1"',
            "scripts/verification/run_chaos_suite.py",
            "scripts/reports/build_weekly_digest_report.py",
            "scripts/reports/send_weekly_report_email.py",
            "settlebook 주간 운영 리포트 및 이슈",
            "settlebook-weekly-digest",
            "--skip-if-unconfigured",
            "SMTP_HOST",
            "REPORT_MAIL_TO",
        ):
            self.assertIn(token, digest_text, f"weekly-email-digest.yml missing {token}")

        review_text = (WORKFLOWS_DIR / "weekly-copilot-review.yml").read_text(encoding="utf-8")
        self.assertNotIn("schedule:", review_text, "weekly-copilot-review.yml must be manual workflow_dispatch only (ADR-0001 T2)")
        for token in (
            "workflow_dispatch:",
            "dry_run",
            "COPILOT_GITHUB_TOKEN",
            "@github/copilot@1.0.125",
            "actions/download-artifact@",
            "actions/create-github-app-token@",
            "PR_APP_CLIENT_ID",
            "PR_APP_PRIVATE_KEY",
            "\n  review:\n",
            "\n  open-pr:\n",
            "needs: review",
            "scripts/ci/weekly_copilot_review.py",
            "scripts/ci/create_verified_pr_commit.py",
            "--check",
            ":(exclude)docs/reviews/**",
            "weekly-copilot-reviews",
            "WEEKLY_PR_BOT_TOKEN",
        ):
            self.assertIn(token, review_text, f"weekly-copilot-review.yml missing {token}")
        review_section, open_pr_section = review_text.split("\n  open-pr:\n", 1)
        self.assertNotIn("PR_APP_PRIVATE_KEY", review_section, "review job must not reference PR_APP_PRIVATE_KEY")
        self.assertNotIn("COPILOT_GITHUB_TOKEN", open_pr_section, "open-pr job must not reference COPILOT_GITHUB_TOKEN")

        dep_text = (REPO_ROOT / ".github" / "dependabot.yml").read_text(encoding="utf-8")
        for eco in ('"gradle"', '"npm"', '"docker"', '"terraform"', '"github-actions"', '"monday"', '"Asia/Seoul"'):
            self.assertIn(eco, dep_text, f"dependabot.yml missing {eco}")

        actrc_text = (REPO_ROOT / ".actrc").read_text(encoding="utf-8")
        self.assertIn("ubuntu-24.04=", actrc_text, ".actrc must map ubuntu-24.04 runner image")

    def test_all_workflow_referenced_python_scripts_exist(self) -> None:
        pattern = re.compile(r"\b((?:scripts|infra/terraform)/[A-Za-z0-9_./-]+\.py)\b")
        referenced: set[str] = set()
        for wf_file in WORKFLOWS_DIR.glob("*.yml"):
            referenced.update(pattern.findall(wf_file.read_text(encoding="utf-8")))
        self.assertTrue(referenced)
        for rel in sorted(referenced):
            self.assertTrue((REPO_ROOT / rel).is_file(), f"Workflow references missing script: {rel}")

    def test_all_workflow_inline_python_snippets_parse(self) -> None:
        inline_pattern = re.compile(r"python3\s+-c\s+('[^']*'|\"[^\"]*\")")
        checked = 0
        for wf_file in sorted(WORKFLOWS_DIR.glob("*.yml")):
            for lineno, line in enumerate(wf_file.read_text(encoding="utf-8").splitlines(), 1):
                if "python3 -c" not in line:
                    continue
                match = inline_pattern.search(line)
                self.assertIsNotNone(match, f"{wf_file.name}:{lineno} unparseable python3 -c invocation")
                raw = match.group(1)
                code = raw[1:-1] if raw.startswith("'") else raw[1:-1].replace('\\"', '"')
                try:
                    ast.parse(code)
                except SyntaxError as exc:
                    self.fail(f"{wf_file.name}:{lineno} invalid inline Python syntax: {exc}")
                checked += 1
        self.assertGreaterEqual(checked, 20)

        rollout_text = (WORKFLOWS_DIR / "rollout-control.yml").read_text(encoding="utf-8")
        status_snippets = [
            inline_pattern.search(line).group(1)[1:-1]
            for line in rollout_text.splitlines()
            if "prev-stable" in line and "python3 -c" in line
        ]
        self.assertEqual(len(status_snippets), 1)
        sample_payload = json.dumps(
            {
                "status": {
                    "traffic": [
                        {"tag": "stable", "revisionName": "settlebook-web-00016-gov", "percent": 100},
                        {"tag": "prev-stable", "revisionName": "settlebook-web-00002-gfm", "percent": 0},
                        {
                            "tag": "green",
                            "revisionName": "settlebook-web-00023-abc",
                            "percent": 0,
                            "url": "https://green---settlebook-web.a.run.app",
                        },
                    ]
                }
            }
        )
        proc = subprocess.run(
            [sys.executable, "-c", status_snippets[0], "settlebook-web"],
            input=sample_payload,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(
            proc.stdout.strip(),
            "- `settlebook-web`: stable=`settlebook-web-00016-gov` | prev-stable=`settlebook-web-00002-gfm` "
            "| green=`settlebook-web-00023-abc` (https://green---settlebook-web.a.run.app)",
        )

    def test_backend_dockerfiles_enforce_java25_aot_cache_and_gc_alignment(self) -> None:
        for rel in ("backend/settlebook-api/Dockerfile", "backend/external-simulator/Dockerfile"):
            text = (REPO_ROOT / rel).read_text(encoding="utf-8")
            for token in (
                "FROM eclipse-temurin:25-jre-alpine AS builder",
                "FROM eclipse-temurin:25-jre-alpine AS runtime",
                "-Djarmode=tools",
                "extract --destination /app",
                "-XX:+UseCompactObjectHeaders",
                "-XX:+UseG1GC",
                "-XX:AOTCacheOutput=/app/app.aot",
                "-Dspring.context.exit=onRefresh",
                "-XX:AOTCache=/app/app.aot",
                "USER appuser",
                "HEALTHCHECK",
            ):
                self.assertIn(token, text, f"{rel} missing {token}")

        serverless_cfg = (
            REPO_ROOT / "backend" / "settlebook-api" / "src" / "main" / "resources" / "application-serverless.yaml"
        ).read_text(encoding="utf-8")
        self.assertIn("core:\n        enabled: false", serverless_cfg)
        self.assertIn("pubsub:\n        enabled: false", serverless_cfg)

    def test_cloud_monitoring_alerts_dashboard_and_drift_logging_viewer_contract(self) -> None:
        monitoring_tf = (TERRAFORM_DIR / "monitoring.tf").read_text(encoding="utf-8")
        for token in (
            'resource "google_monitoring_notification_channel" "email"',
            'resource "google_monitoring_notification_channel" "webhook"',
            'resource "google_logging_metric" "erp_circuit_breaker_events"',
            'resource "google_logging_metric" "api_severe_errors"',
            'resource "google_monitoring_alert_policy" "cloudsql_high_cpu"',
            'resource "google_monitoring_alert_policy" "cloudsql_disk_and_connections"',
            'resource "google_monitoring_alert_policy" "cloudrun_5xx_spike"',
            'resource "google_monitoring_alert_policy" "cloudrun_high_latency"',
            'resource "google_monitoring_alert_policy" "erp_circuit_breaker_open"',
            'resource "google_monitoring_alert_policy" "api_severe_errors"',
            'resource "google_monitoring_dashboard" "settlebook_ops"',
            "notification_channels = local.alert_notification_channels",
            "docs/runbooks/incident-response.md",
        ):
            self.assertIn(token, monitoring_tf, f"monitoring.tf missing {token}")

        iam_tf = (TERRAFORM_DIR / "iam_wif.tf").read_text(encoding="utf-8")
        self.assertIn('"roles/logging.viewer"', iam_tf)
        self.assertIn("monitoring_notification_channels = local.alert_notification_channels", iam_tf)

        drift_wf = (WORKFLOWS_DIR / "drift-check.yml").read_text(encoding="utf-8")
        self.assertIn("GCP_ALERT_EMAIL", drift_wf)
        self.assertIn("GCP_ALERT_WEBHOOK_URL", drift_wf)
        self.assertIn("scripts/ops/report_workflow_incident.py", drift_wf)
        drift_main, drift_notify = drift_wf.split("\n  notify-incident:\n", 1)
        self.assertNotIn("issues: write", drift_main, "GCP OIDC drift job must not hold issues: write")
        self.assertIn("issues: write", drift_notify)
        self.assertNotIn("id-token: write", drift_notify, "notify-incident job must not hold id-token: write")

        watchdog_wf = (WORKFLOWS_DIR / "canary-watchdog.yml").read_text(encoding="utf-8")
        self.assertIn("scripts/ops/report_workflow_incident.py", watchdog_wf)
        for token in (
            "OBSERVE_RC=${PIPESTATUS[0]}",
            "detail=${DETAIL}",
            '--status "failed"',
            '--status "recovered"',
        ):
            self.assertIn(token, watchdog_wf, f"canary-watchdog.yml missing Issue #55 fix token: {token}")
        wd_main, wd_notify = watchdog_wf.split("\n  notify-incident:\n", 1)
        self.assertNotIn("issues: write", wd_main, "GCP OIDC watchdog job must not hold issues: write")
        self.assertIn("issues: write", wd_notify)
        self.assertNotIn("id-token: write", wd_notify, "watchdog notify-incident job must not hold id-token: write")

        synth_wf = (WORKFLOWS_DIR / "synthetic-traffic.yml").read_text(encoding="utf-8")
        self.assertIn(
            'default: "200"',
            synth_wf,
            "synthetic-traffic.yml canary-fill default read_requests must be 200 to dilute cold-start p95 tail (Issue #61)",
        )
        self.assertIn(
            "prewarm_baseline:",
            synth_wf,
            "synthetic-traffic.yml must expose prewarm_baseline toggle for symmetric stable--- pre-warming (Issue #61)",
        )
        self.assertIn(
            "--skip-baseline-prewarm",
            synth_wf,
            "synthetic-traffic.yml must wire --skip-baseline-prewarm when prewarm_baseline is false",
        )

    def test_synthetic_traffic_workflow_cli_and_k6_cloudrun_contracts(self) -> None:
        wf_text = (WORKFLOWS_DIR / "synthetic-traffic.yml").read_text(encoding="utf-8")
        for token in (
            'cron: "15 1,7,13,19 * * *"',
            'cron: "30 18 * * 6"',
            "retention-maintenance",
            "synthetic-traffic-settlebook",
            "scripts/ops/run_synthetic_traffic.py",
            "scripts/ops/report_workflow_incident.py",
            "synthetic-traffic-prod",
            "confirm_chaos_drill",
            'K6_VERSION="v2.4.0"',
            "k6-${K6_VERSION}-linux-amd64.tar.gz",
            "sha256sum -c -",
            "loadtest/k6/cloudrun-mixed-traffic-profile.js",
            "loadtest/k6/zero-downtime-smoke.js",
            "loadtest/k6/ledger-keyset-query-load.js",
            "loadtest/k6/webhook-ingestion-load.js",
            "settlebook-web-",
        ):
            self.assertIn(token, wf_text, f"synthetic-traffic.yml missing {token}")

        run_section, notify_section = wf_text.split("\n  notify-incident:\n", 1)
        self.assertNotIn("issues: write", run_section, "run-traffic job must not hold issues: write")
        self.assertNotIn("id-token: write", run_section, "run-traffic job does not need GCP OIDC id-token: write")
        self.assertIn("issues: write", notify_section)
        self.assertNotIn("id-token: write", notify_section, "notify-incident job must not hold id-token: write")

        for k6_name in (
            "zero-downtime-smoke.js",
            "ledger-keyset-query-load.js",
            "webhook-ingestion-load.js",
            "cloudrun-mixed-traffic-profile.js",
        ):
            k6_path = REPO_ROOT / "loadtest" / "k6" / k6_name
            self.assertTrue(k6_path.is_file(), f"Missing k6 script: {k6_name}")
            k6_text = k6_path.read_text(encoding="utf-8")
            self.assertIn("setupTimeout", k6_text, f"{k6_name} missing Cloud Run cold-start setupTimeout")
            self.assertIn("phase:measured", k6_text, f"{k6_name} missing phase:measured post-warmup threshold tag")

        for doc_rel in (
            "docs/specs/DEPLOYMENT_STRATEGY.md",
            "docs/reference/SRE_OPERATIONS_STANDARD.md",
            "docs/runbooks/incident-response.md",
            "docs/runbooks/cicd-and-code-review.md",
        ):
            doc_text = (REPO_ROOT / doc_rel).read_text(encoding="utf-8")
            self.assertIn("synthetic-traffic.yml", doc_text, f"{doc_rel} must document synthetic-traffic.yml")

    def test_sre_operations_standard_and_hardening_controls_contract(self) -> None:
        sre_doc = REPO_ROOT / "docs" / "reference" / "SRE_OPERATIONS_STANDARD.md"
        self.assertTrue(sre_doc.is_file(), "docs/reference/SRE_OPERATIONS_STANDARD.md missing")
        sre_text = sre_doc.read_text(encoding="utf-8")
        for token in (
            "99.5%",
            "14.4x",
            "CANARY_ONLY",
            "FREEZE",
            "POST /api/v1/admin/maintenance/retention",
            "SIM_MUTATION_REQUIRE_AUTH",
            "OTEL_TRACING_PROBABILITY",
            "db_deletion_protection",
            "scripts/infra/run_cloudsql_restore_drill.py",
            "ApiRateLimitFilter",
            "Evernote",
            "The Home Depot",
            "Pokémon GO",
            "https://sre.google/books/",
            "https://sre.google/workbook/alerting-on-slos/",
            "https://sre.google/workbook/slo-engineering-case-studies/",
            "https://cloud.google.com/architecture/framework/reliability",
            "https://cloud.google.com/sql/docs/postgres/backup-recovery/pitr",
            "https://dora.dev/guides/dora-metrics-four-keys/",
            "Building Secure and Reliable Systems",
        ):
            self.assertIn(token, sre_text, f"SRE_OPERATIONS_STANDARD.md missing required token: {token}")

        self.assertIn("docs/reference/SRE_OPERATIONS_STANDARD.md", (REPO_ROOT / "README.md").read_text(encoding="utf-8"))
        self.assertIn("SRE_OPERATIONS_STANDARD.md", (REPO_ROOT / "docs" / "README.md").read_text(encoding="utf-8"))

        cloudrun_tf = (TERRAFORM_DIR / "cloudrun.tf").read_text(encoding="utf-8")
        self.assertIn("OTEL_TRACING_PROBABILITY", cloudrun_tf)
        self.assertIn("var.otel_tracing_probability", cloudrun_tf)
        self.assertIn("SIM_MUTATION_REQUIRE_AUTH", cloudrun_tf)
        self.assertIn("var.sim_mutation_require_auth", cloudrun_tf)

        cloudsql_tf = (TERRAFORM_DIR / "cloudsql.tf").read_text(encoding="utf-8")
        self.assertIn("deletion_protection = var.db_deletion_protection", cloudsql_tf)

        for required_file in (
            "backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java",
            "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java",
            "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/config/RateLimitProperties.java",
            "scripts/infra/run_cloudsql_restore_drill.py",
            "scripts/infra/test_run_cloudsql_restore_drill.py",
        ):
            self.assertTrue((REPO_ROOT / required_file).is_file(), f"Missing SRE hardening file: {required_file}")


if __name__ == "__main__":
    unittest.main()
