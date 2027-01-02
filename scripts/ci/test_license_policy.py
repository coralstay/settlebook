#!/usr/bin/env python3
# ---
# title: scripts/ci/test_license_policy
# description: 'SPDX 표현식 파서·Maven POM 정규화·CycloneDX SBOM 앱/OS 계층 분리·금지 라이선스 차단·워크플로 계약 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2027-01-02'
# ---
# [왜] 오픈소스 라이선스 게이트(scripts/ci/check_license_policy.py)가 이중 라이선스(OR/AND), Classpath 예외,
#   강한 카피레프트(AGPL·GPL·SSPL·BUSL), 미기재(UNKNOWN) 차단, 컨테이너 OS 베이스 레이어 분리를 오탐·미탐 없이 판정하는지 상시 검증한다.
# [동작] unittest로 SPDX 표현식 평가 14종, Maven POM 자유 형식 정규화, CycloneDX SBOM + 매니페스트 purl 보완,
#   루트 LICENSE 일치 검증, 실제 저장소 LICENSE + frontend/package-lock.json CLI 실행 및 워크플로 4종 게이트 계약을 단언한다.
# [확인] python3 -m unittest discover -s scripts -p "test_license_policy.py" -v 및 ci.yml infra-and-security 잡으로 검증한다.
# [한계] 실제 컨테이너 이미지에서 Trivy가 생성하는 CycloneDX SBOM은 security.yml·deploy-cloudrun.yml 원격 실행에서 검증한다.
"""오픈소스 라이선스 컴플라이언스 게이트 단위 테스트."""
from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPTS_DIR = Path(__file__).resolve().parent
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import check_license_policy as lic_mod  # noqa: E402


class LicensePolicyUnitTest(unittest.TestCase):
    def setUp(self) -> None:
        self.policy = json.loads((REPO_ROOT / "license-policy.json").read_text(encoding="utf-8"))

    def test_spdx_expression_evaluation_or_and_with_precedence(self) -> None:
        cases = [
            ("MIT", "app", "ALLOW"),
            ("Apache-2.0", "app", "ALLOW"),
            ("BSD-3-Clause", "app", "ALLOW"),
            ("MIT AND ISC AND BSD-3-Clause", "app", "ALLOW"),
            # Dual-license OR: permissive option wins
            ("Apache-2.0 OR GPL-3.0-only", "app", "ALLOW"),
            ("(MIT OR AGPL-3.0-only)", "app", "ALLOW"),
            # Conjunction AND: strictest requirement wins
            ("Apache-2.0 AND GPL-3.0-only", "app", "DENY"),
            ("Apache-2.0 AND LGPL-3.0-or-later", "app", "NOTICE"),
            ("((MIT OR GPL-3.0-only) AND MPL-2.0)", "app", "NOTICE"),
            # Classpath exception permitted, bare GPL denied
            ("GPL-2.0-only WITH Classpath-exception-2.0", "app", "ALLOW"),
            ("GPL-2.0-only", "app", "DENY"),
            ("GPL-3.0-or-later", "app", "DENY"),
            ("AGPL-3.0-only", "app", "DENY"),
            ("SSPL-1.0", "app", "DENY"),
            ("BUSL-1.1", "app", "DENY"),
            ("CC-BY-NC-4.0", "app", "DENY"),
            ("UNKNOWN", "app", "UNKNOWN"),
            ("Custom-Proprietary-XYZ", "app", "UNKNOWN"),
            # Container OS base layer: standard Linux GPL allowed, AGPL/SSPL still denied
            ("GPL-3.0-only", "os", "ALLOW"),
            ("AGPL-3.0-only", "os", "DENY"),
            ("SSPL-1.0", "os", "DENY"),
        ]
        for expr, layer, expected in cases:
            with self.subTest(expr=expr, layer=layer):
                decision, _ = lic_mod.evaluate_expression(expr, self.policy, layer)
                self.assertEqual(decision, expected)

    def test_maven_pom_name_and_url_normalization(self) -> None:
        self.assertEqual(lic_mod.normalize_single_license("The Apache Software License, Version 2.0"), "Apache-2.0")
        self.assertEqual(lic_mod.normalize_single_license("EDL 1.0"), "BSD-3-Clause")
        self.assertEqual(lic_mod.normalize_single_license("Go License"), "BSD-3-Clause")
        self.assertEqual(lic_mod.normalize_single_license("Bouncy Castle Licence"), "Bouncy-Castle-Licence")
        self.assertEqual(lic_mod.normalize_single_license("GPL2 w/ CPE"), "GPL-2.0-with-classpath-exception")
        self.assertEqual(
            lic_mod.normalize_single_license("CDDL + GPLv2 with classpath exception"),
            "(CDDL-1.1 OR GPL-2.0-with-classpath-exception)",
        )
        self.assertEqual(
            lic_mod.normalize_single_license("Custom Name", "https://www.apache.org/licenses/LICENSE-2.0.txt"),
            "Apache-2.0",
        )

    def test_sbom_layer_separation_and_manifest_purl_fallback(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            manifest = tmp_dir / "runtime-licenses.json"
            manifest.write_text(
                json.dumps(
                    {
                        "project": "settlebook-api",
                        "components": [
                            {
                                "name": "org.springframework:spring-core",
                                "version": "7.0.0",
                                "purl": "pkg:maven/org.springframework/spring-core@7.0.0",
                                "licenses": [{"name": "Apache License, Version 2.0", "url": ""}],
                            },
                            {
                                "name": "com.google.code.gson:gson",
                                "version": "2.14.0",
                                "purl": "pkg:maven/com.google.code.gson/gson@2.14.0",
                                "licenses": [{"name": "Apache-2.0", "url": ""}],
                            },
                            {
                                "name": "org.hibernate.orm:hibernate-core",
                                "version": "7.4.15.Final",
                                "purl": "pkg:maven/org.hibernate.orm/hibernate-core@7.4.15.Final",
                                "licenses": [{"name": "Apache License, Version 2.0", "url": ""}],
                            },
                        ],
                    }
                ),
                encoding="utf-8",
            )
            sbom_pass = tmp_dir / "pass.cdx.json"
            sbom_pass.write_text(
                json.dumps(
                    {
                        "components": [
                            # OS base layer GPL package -> allowed on OS layer
                            {
                                "type": "library",
                                "name": "busybox",
                                "version": "1.37.0",
                                "purl": "pkg:apk/alpine/busybox@1.37.0",
                                "licenses": [{"license": {"id": "GPL-2.0-only"}}],
                            },
                            # Spring JAR missing license in offline container SBOM -> resolved from exact purl
                            {
                                "type": "library",
                                "group": "org.springframework",
                                "name": "spring-core",
                                "version": "7.0.0",
                                "purl": "pkg:maven/org.springframework/spring-core@7.0.0",
                            },
                            # Shaded older gson version -> resolved via unanimous (group, artifact) manifest match
                            {
                                "type": "library",
                                "group": "com.google.code.gson",
                                "name": "gson",
                                "version": "2.13.1",
                                "purl": "pkg:maven/com.google.code.gson/gson@2.13.1",
                            },
                            # Legacy Hibernate MANIFEST group alias -> resolved via (artifact, version) match
                            {
                                "type": "library",
                                "group": "org.hibernate",
                                "name": "hibernate-core",
                                "version": "7.4.15.Final",
                                "purl": "pkg:maven/org.hibernate/hibernate-core@7.4.15.Final",
                            },
                            # Shaded jcip-annotations -> resolved via audited verifiedMetadataBackfills
                            {
                                "type": "library",
                                "group": "com.github.stephenc.jcip",
                                "name": "jcip-annotations",
                                "version": "1.0-1",
                                "purl": "pkg:maven/com.github.stephenc.jcip/jcip-annotations@1.0-1",
                            },
                            # Shaded jctools inside netty-common -> resolved via audited verifiedMetadataBackfills
                            {
                                "type": "library",
                                "group": "org.jctools",
                                "name": "jctools-core",
                                "version": "4.0.7",
                                "purl": "pkg:maven/org.jctools/jctools-core@4.0.7",
                            },
                            {
                                "type": "library",
                                "group": "org.jctools",
                                "name": "jctools-core-jdk11",
                                "version": "4.0.7",
                                "purl": "pkg:maven/org.jctools/jctools-core-jdk11@4.0.7",
                            },
                            # Own project JAR -> resolved to projectLicense (Apache-2.0)
                            {
                                "type": "application",
                                "group": "com.settlebook",
                                "name": "settlebook-api",
                                "version": "0.0.1-SNAPSHOT",
                                "purl": "pkg:maven/com.settlebook/settlebook-api@0.0.1-SNAPSHOT",
                            },
                        ]
                    }
                ),
                encoding="utf-8",
            )
            summary_file = tmp_dir / "summary.md"
            report_file = tmp_dir / "report.json"
            proc = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPTS_DIR / "check_license_policy.py"),
                    "--root-license",
                    str(REPO_ROOT / "LICENSE"),
                    "--license-manifest",
                    str(manifest),
                    "--sbom",
                    str(sbom_pass),
                    "--json-out",
                    str(report_file),
                    "--step-summary",
                    str(summary_file),
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertIn("[LICENSE GATE PASS]", proc.stdout)
            report = json.loads(report_file.read_text(encoding="utf-8"))
            self.assertEqual(report["verdict"], "PASS")
            self.assertEqual(report["counts"]["deny"], 0)
            self.assertEqual(report["counts"]["unknown"], 0)
            self.assertIn("오픈소스 라이선스 준수 게이트", summary_file.read_text(encoding="utf-8"))

            # Inject forbidden AGPL app dependency + untracked unknown JAR -> MUST fail closed
            sbom_fail = tmp_dir / "fail.cdx.json"
            sbom_fail.write_text(
                json.dumps(
                    {
                        "components": [
                            {
                                "type": "library",
                                "group": "com.evil",
                                "name": "copyleft-lib",
                                "version": "1.0.0",
                                "purl": "pkg:maven/com.evil/copyleft-lib@1.0.0",
                                "licenses": [{"license": {"id": "AGPL-3.0-only"}}],
                            },
                            {
                                "type": "library",
                                "group": "com.mystery",
                                "name": "untracked-jar",
                                "version": "0.1.0",
                                "purl": "pkg:maven/com.mystery/untracked-jar@0.1.0",
                            },
                        ]
                    }
                ),
                encoding="utf-8",
            )
            proc_fail = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPTS_DIR / "check_license_policy.py"),
                    "--sbom",
                    str(sbom_fail),
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc_fail.returncode, 1)
            self.assertIn("AGPL-3.0-only", proc_fail.stderr)
            self.assertIn("untracked-jar", proc_fail.stderr)

    def test_root_license_check_fails_when_missing_or_mismatched(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            missing = Path(tmp) / "MISSING_LICENSE"
            ok_missing, _ = lic_mod.verify_root_license(missing, "Apache-2.0")
            self.assertFalse(ok_missing)

            wrong = Path(tmp) / "LICENSE"
            wrong.write_text("GNU GENERAL PUBLIC LICENSE Version 3", encoding="utf-8")
            ok_wrong, _ = lic_mod.verify_root_license(wrong, "Apache-2.0")
            self.assertFalse(ok_wrong)

    def test_real_repo_root_license_and_npm_lockfile_pass(self) -> None:
        proc = subprocess.run(
            [
                sys.executable,
                str(SCRIPTS_DIR / "check_license_policy.py"),
                "--root-license",
                str(REPO_ROOT / "LICENSE"),
                "--npm-lockfile",
                str(REPO_ROOT / "frontend" / "package-lock.json"),
            ],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("[LICENSE GATE PASS]", proc.stdout)
        self.assertIn("deny=0, unknown=0", proc.stdout)

    def test_workflows_enforce_license_compliance_gate(self) -> None:
        for wf_name in ("ci.yml", "security.yml", "deploy-cloudrun.yml", "cd-image-release.yml"):
            text = (WORKFLOWS_DIR / wf_name).read_text(encoding="utf-8")
            self.assertIn("scripts/ci/check_license_policy.py", text, f"{wf_name} missing license compliance gate")
            self.assertIn("exportRuntimeLicenses", text, f"{wf_name} missing Gradle runtime license export")


if __name__ == "__main__":
    unittest.main()
