#!/usr/bin/env python3
# ---
# title: scripts/test_weekly_copilot_review
# description: 'scripts/weekly_copilot_review.py 증분 범위 계산·제외 경로·절단·읽기 전용 실행·파일 기록 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2026-12-14'
# ---
# [왜] 매주 월요일 GitHub Copilot 코드 리뷰 스크립트가 증분 커밋 경계, 순환 리뷰 제외, 패치 상한 절단, 읽기 전용 플래그, Fail-Closed 오류 처리, 마크다운 메타데이터 기록을 정확히 수행하는지 오프라인에서 보증한다.
# [동작] 임시 Git 저장소와 가짜 copilot 실행 파일을 만들어 최초 실행·변경 0건 건너뛰기·제외 경로 무시·후속 증분 실행·절단·full-snapshot·dry-run·실패 닫힘 시나리오를 unittest로 검증한다.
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
import weekly_copilot_review as wcr  # noqa: E402


def _git(repo: pathlib.Path, *args: str) -> str:
    git_bin = shutil.which("git")
    assert git_bin is not None
    proc = subprocess.run(  # noqa: S603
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


def _make_fake_copilot(base: pathlib.Path, *, stdout_text: str = "", exit_code: int = 0) -> tuple[pathlib.Path, pathlib.Path]:
    args_log = base / "copilot_args.json"
    script = base / "fake_copilot.py"
    script.write_text(
        f"#!{sys.executable}\n"
        "import json, sys\n"
        f"open({str(args_log)!r}, 'w', encoding='utf-8').write(json.dumps(sys.argv[1:]))\n"
        f"sys.stdout.write({stdout_text!r})\n"
        f"sys.exit({exit_code})\n",
        encoding="utf-8",
    )
    script.chmod(script.stat().st_mode | stat.S_IXUSR)
    return script, args_log


class WeeklyCopilotReviewTests(unittest.TestCase):
    def test_initial_and_incremental_review_lifecycle(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            tmp_path = pathlib.Path(td)
            repo = _init_repo(tmp_path)
            review_md = "## 1. 주간 변경 요약\n\n- 초기 원장 추가\n\n## 2. 주요 지적 사항 (심각도순: High / Medium / Low)\n\n- 특이 결함 없음"
            fake_copilot, args_log = _make_fake_copilot(tmp_path, stdout_text=review_md)
            summary_file = tmp_path / "summary.md"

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
                ]
            )
            self.assertEqual(rc, 0)

            first_review = repo / "docs" / "reviews" / "weekly" / "2026-12-07.md"
            latest_file = repo / "docs" / "reviews" / "LATEST.md"
            self.assertTrue(first_review.is_file())
            self.assertTrue(latest_file.is_file())
            self.assertIn("license: Apache-2.0", first_review.read_text(encoding="utf-8"))
            self.assertIn("weekly/2026-12-07.md", latest_file.read_text(encoding="utf-8"))
            self.assertIn("2026-12-07", summary_file.read_text(encoding="utf-8"))

            captured_args = json.loads(args_log.read_text(encoding="utf-8"))
            self.assertIn("--silent", captured_args)
            self.assertIn("--allow-tool=read", captured_args)
            self.assertIn("--deny-tool=write", captured_args)
            self.assertIn("--deny-tool=shell", captured_args)
            self.assertIn("--deny-tool=url", captured_args)
            self.assertIn("--deny-tool=memory", captured_args)

            _git(repo, "add", "docs/reviews")
            _git(repo, "commit", "-m", "chore(reviews): add first weekly review")
            (repo / "docs" / "reports").mkdir(parents=True)
            (repo / "docs" / "reports" / "VERIFICATION_REPORT.md").write_text("report\n", encoding="utf-8")
            (repo / "notes.bak").write_text("quarantined\n", encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "chore: excluded paths only")

            args_log.unlink()
            rc_skip = wcr.main(
                [
                    "--repo-root",
                    str(repo),
                    "--copilot-bin",
                    str(fake_copilot),
                    "--date",
                    "2026-12-14",
                ]
            )
            self.assertEqual(rc_skip, 0)
            self.assertFalse(args_log.exists())
            self.assertFalse((repo / "docs" / "reviews" / "weekly" / "2026-12-14.md").exists())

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
            second_review = repo / "docs" / "reviews" / "weekly" / "2026-12-14.md"
            meta = wcr.parse_review_metadata(second_review.read_text(encoding="utf-8"))
            self.assertIsNotNone(meta)
            assert meta is not None
            self.assertEqual(meta["changed_files_count"], 1)
            self.assertEqual(meta["model"], "gpt-5")
            latest_text = latest_file.read_text(encoding="utf-8")
            self.assertLess(latest_text.index("2026-12-14"), latest_text.index("2026-12-07"))

    def test_truncation_dry_run_full_snapshot_and_fail_closed(self) -> None:
        text = "\n".join(f"line-{idx}-한글내용" for idx in range(200))
        clipped, orig_bytes, truncated, omitted = wcr.truncate_utf8_lines(text, max_bytes=300)
        self.assertTrue(truncated)
        self.assertGreater(orig_bytes, 300)
        self.assertGreater(omitted, 0)
        self.assertIn("생략되었습니다", clipped)

        with tempfile.TemporaryDirectory() as td:
            tmp_path = pathlib.Path(td)
            repo = _init_repo(tmp_path)
            fake_ok, args_log = _make_fake_copilot(tmp_path, stdout_text="## 1. 주간 변경 요약\n\n- 확인")

            self.assertEqual(wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_ok), "--dry-run"]), 0)
            self.assertFalse(args_log.exists())
            self.assertFalse((repo / "docs" / "reviews").exists())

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
            self.assertEqual(meta["review_mode"], "full-snapshot")
            self.assertTrue(meta["diff_truncated"])

            fake_empty, _ = _make_fake_copilot(tmp_path, stdout_text="   ", exit_code=0)
            with self.assertRaisesRegex(RuntimeError, "비어 있습니다"):
                wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_empty), "--mode", "full-snapshot"])

            fake_fail, _ = _make_fake_copilot(tmp_path, stdout_text="", exit_code=2)
            with self.assertRaisesRegex(RuntimeError, "종료 코드 2"):
                wcr.main(["--repo-root", str(repo), "--copilot-bin", str(fake_fail), "--mode", "full-snapshot"])

    def test_dry_run_against_real_settlebook_repo(self) -> None:
        repo_root = pathlib.Path(__file__).resolve().parents[1]
        rc = wcr.main(["--repo-root", str(repo_root), "--mode", "full-snapshot", "--dry-run"])
        self.assertEqual(rc, 0)


if __name__ == "__main__":
    unittest.main()
