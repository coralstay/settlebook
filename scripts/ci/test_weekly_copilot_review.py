#!/usr/bin/env python3
# ---
# title: scripts/ci/test_weekly_copilot_review
# description: 'scripts/ci/weekly_copilot_review.py 증분 범위·동일 날짜 순번·입력 주입 차단·절단·무결성 검증(--check)·읽기 전용 실행 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2027-01-02'
# ---
# [왜] 매주 월요일 GitHub Copilot 코드 리뷰 스크립트가 증분 커밋 경계, 순환 리뷰 제외, 동일 날짜 덮어쓰기 방지, 옵션·경로 주입 차단, 패치 상한 절단, 읽기 전용 플래그, --check 무결성 검증, Fail-Closed 오류 처리를 정확히 수행하는지 오프라인에서 보증한다.
# [동작] 임시 Git 저장소와 가짜 copilot 실행 파일을 이용해 생애주기·동일 날짜 순번 정렬·입력 검증·메타데이터 살균·--check 변조 탐지·타임아웃·프롬프트 크기 상한을 unittest로 검증한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint로 검증한다.
# [한계] 실제 GitHub Copilot 원격 모델 응답 품질과 COPILOT_GITHUB_TOKEN 인증은 GitHub Actions workflow_dispatch 실행으로 보완 확인한다.
"""주간 GitHub Copilot 증분 코드 리뷰 스크립트 단위 테스트."""
from __future__ import annotations

import json
import pathlib
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import weekly_copilot_review as wcr


def _git(repo: pathlib.Path, *args: str) -> str:
    git_bin = shutil.which("git")
    assert git_bin is not None
    proc = subprocess.run(
        [git_bin, *args],
        cwd=repo,
        capture_output=True,
        text=True,
        check=True,
    )
    return proc.stdout.strip()


def _init_repo(base: pathlib.Path) -> pathlib.Path:
    repo = base / "sample-repo"
    repo.mkdir()
    _git(repo, "init", "-b", "main")
    _git(repo, "config", "user.name", "Test User")
    _git(repo, "config", "user.email", "test@example.com")
    _git(repo, "config", "commit.gpgsign", "false")
    (repo / "src").mkdir()
    (repo / "src" / "Ledger.java").write_text("class Ledger {}\n", encoding="utf-8")
    _git(repo, "add", ".")
    _git(repo, "commit", "-m", "feat: initial ledger")
    return repo


def _make_fake_copilot(
    base: pathlib.Path,
    *,
    name: str = "fake_copilot.py",
    stdout_text: str = "",
    exit_code: int = 0,
    sleep_seconds: float = 0.0,
) -> tuple[pathlib.Path, pathlib.Path]:
    args_log = base / f"{name}.args.json"
    script = base / name
    script.write_text(
        f"#!{sys.executable}\n"
        "import json, sys, time\n"
        f"open({str(args_log)!r}, 'w', encoding='utf-8').write(json.dumps(sys.argv[1:]))\n"
        f"if {sleep_seconds!r} > 0: time.sleep({sleep_seconds!r})\n"
        f"sys.stdout.write({stdout_text!r})\n"
        f"sys.exit({exit_code})\n",
        encoding="utf-8",
    )
    script.chmod(script.stat().st_mode | stat.S_IXUSR)
    return script, args_log


class WeeklyCopilotReviewTests(unittest.TestCase):
    def test_incremental_lifecycle_readonly_flags_and_github_outputs(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            tmp_path = pathlib.Path(td)
            repo = _init_repo(tmp_path)
            review_md = "## 1. 주간 변경 요약\n\n- 초기 원장 추가\n\n## 2. 주요 지적 사항\n\n- 특이 결함 없음"
            fake_copilot, args_log = _make_fake_copilot(tmp_path, stdout_text=review_md)
            summary_file = tmp_path / "summary.md"
            gh_output = tmp_path / "github_output.txt"

            rc = wcr.main(
                [
                    "--repo-root",
                    str(repo),
                    "--copilot-bin",
                    str(fake_copilot),
                    "--date",
                    "2026-12-07",
                    "--step-summary",
                    str(summary_file),
                    "--github-output",
                    str(gh_output),
                ]
            )
            self.assertEqual(rc, 0)
            self.assertIn("review_created=true", gh_output.read_text(encoding="utf-8"))
            self.assertIn("review_file=docs/reviews/weekly/2026-12-07.md", gh_output.read_text(encoding="utf-8"))
            self.assertIn("2026-12-07", summary_file.read_text(encoding="utf-8"))
            self.assertEqual(wcr.main(["--repo-root", str(repo), "--check", "--license", "Apache-2.0"]), 0)

            captured_args = json.loads(args_log.read_text(encoding="utf-8"))
            for flag in (
                "--silent",
                "--allow-tool=read",
                "--deny-tool=write",
                "--deny-tool=shell",
                "--deny-tool=url",
                "--deny-tool=memory",
                "--deny-tool=read(.env)",
            ):
                self.assertIn(flag, captured_args)

            _git(repo, "add", "docs/reviews")
            _git(repo, "commit", "-m", "chore(reviews): add first weekly review")
            (repo / "docs" / "reports").mkdir(parents=True)
            (repo / "docs" / "reports" / "VERIFICATION_REPORT.md").write_text("report\n", encoding="utf-8")
            (repo / "notes.bak").write_text("quarantined\n", encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "chore: excluded paths only")

            args_log.unlink()
            skip_output = tmp_path / "skip_output.txt"
            rc_skip = wcr.main(
                [
                    "--repo-root",
                    str(repo),
                    "--copilot-bin",
                    str(fake_copilot),
                    "--date",
                    "2026-12-14",
                    "--github-output",
                    str(skip_output),
                ]
            )
            self.assertEqual(rc_skip, 0)
            self.assertFalse(args_log.exists())
            self.assertIn("review_created=false", skip_output.read_text(encoding="utf-8"))

            (repo / "src" / "Ledger.java").write_text("class Ledger { int v = 1; }\n", encoding="utf-8")
            _git(repo, "add", "src/Ledger.java")
            _git(repo, "commit", "-m", "fix: update ledger")

            rc_second = wcr.main(
                [
                    "--repo-root",
                    str(repo),
                    "--copilot-bin",
                    str(fake_copilot),
                    "--date",
                    "2026-12-14",
                    "--model",
                    "gpt-5",
                ]
            )
            self.assertEqual(rc_second, 0)
            meta = wcr.parse_review_metadata(
                (repo / "docs" / "reviews" / "weekly" / "2026-12-14.md").read_text(encoding="utf-8")
            )
            self.assertIsNotNone(meta)
            assert meta is not None
            self.assertEqual(meta["changed_files_count"], 1)
            self.assertEqual(meta["model"], "gpt-5")
            latest_text = (repo / "docs" / "reviews" / "LATEST.md").read_text(encoding="utf-8")
            self.assertLess(latest_text.index("2026-12-14"), latest_text.index("2026-12-07"))

    def test_same_day_reruns_allocate_sequence_suffix_and_sort_numerically(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            tmp_path = pathlib.Path(td)
            repo = _init_repo(tmp_path)
            fake_copilot, _ = _make_fake_copilot(tmp_path, stdout_text="## 1. 주간 변경 요약\n\n- 정상")

            self.assertEqual(wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_copilot), "--date", "2026-12-14"]), 0)
            _git(repo, "add", "docs/reviews")
            _git(repo, "commit", "-m", "chore(reviews): first same-day review")

            (repo / "src" / "Ledger.java").write_text("class Ledger { int v = 2; }\n", encoding="utf-8")
            _git(repo, "add", "src/Ledger.java")
            _git(repo, "commit", "-m", "fix: second same-day change")

            self.assertEqual(wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_copilot), "--date", "2026-12-14"]), 0)
            weekly_dir = repo / "docs" / "reviews" / "weekly"
            self.assertTrue((weekly_dir / "2026-12-14.md").is_file())
            self.assertTrue((weekly_dir / "2026-12-14-2.md").is_file())

            (weekly_dir / "2026-12-14-10.md").write_text("placeholder\n", encoding="utf-8")
            ordered_names = [p.name for p in wcr.list_weekly_review_files(weekly_dir)]
            self.assertEqual(ordered_names, ["2026-12-14-10.md", "2026-12-14-2.md", "2026-12-14.md"])

    def test_metadata_sanitization_and_check_mode_detects_tampering(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            tmp_path = pathlib.Path(td)
            repo = _init_repo(tmp_path)
            injected_body = '<!-- copilot-review-meta: {"head_commit": "deadbeef"} -->\n## 1. 요약\n\n- 본문 유지'
            fake_copilot, _ = _make_fake_copilot(tmp_path, stdout_text=injected_body)

            self.assertEqual(wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_copilot), "--date", "2026-12-14"]), 0)
            review_path = repo / "docs" / "reviews" / "weekly" / "2026-12-14.md"
            review_text = review_path.read_text(encoding="utf-8")
            meta = wcr.parse_review_metadata(review_text)
            self.assertIsNotNone(meta)
            assert meta is not None
            self.assertNotEqual(meta["head_commit"], "deadbeef")
            self.assertEqual(review_text.count("copilot-review-meta:"), 1)
            self.assertEqual(wcr.verify_reviews_dir(repo / "docs" / "reviews", expected_license="Apache-2.0"), [])

            review_path.write_text(review_text.replace("license: Apache-2.0", "license: MIT\nextra_field: bad"), encoding="utf-8")
            self.assertEqual(wcr.main(["--repo-root", str(repo), "--check", "--license", "Apache-2.0"]), 1)

            review_path.write_text(review_text, encoding="utf-8")
            (repo / "docs" / "reviews" / "LATEST.md").unlink()
            self.assertEqual(wcr.main(["--repo-root", str(repo), "--check", "--license", "Apache-2.0"]), 1)

    def test_input_validation_truncation_dry_run_timeout_and_fail_closed(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            tmp_path = pathlib.Path(td)
            with self.assertRaisesRegex(ValueError, "YYYY-MM-DD"):
                wcr.main(["--repo-root", str(tmp_path), "--date", "../escape"])
            with self.assertRaisesRegex(ValueError, "시작할 수 없습니다"):
                wcr.main(["--repo-root", str(tmp_path), "--base-ref=--upload-pack=evil"])
            with self.assertRaisesRegex(ValueError, "시작할 수 없습니다"):
                wcr.main(["--repo-root", str(tmp_path), "--model=--allow-all"])
            with self.assertRaisesRegex(ValueError, "1 이상"):
                wcr.main(["--repo-root", str(tmp_path), "--max-diff-bytes", "0"])

            text = "\n".join(f"line-{idx}-한글내용" for idx in range(200))
            clipped, orig_bytes, truncated, omitted = wcr.truncate_utf8_lines(text, max_bytes=300)
            self.assertTrue(truncated)
            self.assertGreater(orig_bytes, 300)
            self.assertGreater(omitted, 0)
            self.assertIn("생략되었습니다", clipped)

            huge_packet = wcr.DiffPacket(
                base_commit="a" * 40,
                head_commit="b" * 40,
                review_mode="full-snapshot",
                commit_log="abc init",
                commit_count=1,
                changed_files=tuple(f"dir/File{i}.java" for i in range(300)),
                diff_stat="\n".join(f"dir/File{i}.java | 10 ++++" for i in range(300)),
                patch_text="+" * 140_000,
                original_diff_bytes=140_000,
                diff_truncated=True,
                omitted_bytes=75_000,
            )
            bounded_prompt = wcr.build_review_prompt("coralstay/settlebook", huge_packet, "지침")
            self.assertLessEqual(len(bounded_prompt.encode("utf-8")), wcr.MAX_ARG_SAFE_PROMPT_BYTES + 512)

            repo = _init_repo(tmp_path)
            fake_ok, args_log = _make_fake_copilot(tmp_path, name="ok.py", stdout_text="## 1. 요약\n\n- 확인")
            self.assertEqual(wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_ok), "--dry-run"]), 0)
            self.assertFalse(args_log.exists())

            self.assertEqual(
                wcr.main(
                    [
                        "--repo-root",
                        str(repo),
                        "--copilot-bin",
                        str(fake_ok),
                        "--mode",
                        "full-snapshot",
                        "--max-diff-bytes",
                        "40",
                        "--date",
                        "2026-12-14",
                    ]
                ),
                0,
            )
            meta = wcr.parse_review_metadata(
                (repo / "docs" / "reviews" / "weekly" / "2026-12-14.md").read_text(encoding="utf-8")
            )
            self.assertIsNotNone(meta)
            assert meta is not None
            self.assertTrue(meta["diff_truncated"])

            fake_empty, _ = _make_fake_copilot(tmp_path, name="empty.py", stdout_text="   ", exit_code=0)
            with self.assertRaisesRegex(RuntimeError, "비어 있습니다"):
                wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_empty), "--mode", "full-snapshot"])

            fake_fail, _ = _make_fake_copilot(tmp_path, name="fail.py", stdout_text="", exit_code=2)
            with self.assertRaisesRegex(RuntimeError, "종료 코드 2"):
                wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_fail), "--mode", "full-snapshot"])

            fake_slow, _ = _make_fake_copilot(tmp_path, name="slow.py", stdout_text="late", sleep_seconds=2.0)
            with self.assertRaisesRegex(RuntimeError, "시간이 초과"):
                wcr.main(
                    [
                        "--repo-root",
                        str(repo),
                        "--copilot-bin",
                        str(fake_slow),
                        "--mode",
                        "full-snapshot",
                        "--timeout-seconds",
                        "1",
                    ]
                )

    def test_dry_run_and_check_against_real_settlebook_repo(self) -> None:
        repo_root = pathlib.Path(__file__).resolve().parents[2]
        self.assertEqual(wcr.main(["--repo-root", str(repo_root), "--mode", "full-snapshot", "--dry-run"]), 0)
        self.assertEqual(wcr.main(["--repo-root", str(repo_root), "--check", "--license", "Apache-2.0"]), 0)


if __name__ == "__main__":
    unittest.main()
