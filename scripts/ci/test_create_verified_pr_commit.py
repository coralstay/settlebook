#!/usr/bin/env python3
# ---
# title: scripts/ci/test_create_verified_pr_commit
# description: 'scripts/ci/create_verified_pr_commit.py 허용 경로 수집·경로 탈출 차단·원자적 GraphQL 서명 커밋·임시 참조 정리 단위 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-15'
# updated_date: '2027-01-02'
# ---
# [왜] 주간 자동 풀 리퀘스트와 GitOps 릴리스 풀 리퀘스트가 required_signatures(커밋 서명 강제)와
#   열린 풀 리퀘스트 자동 닫힘 위험 없이 허용 경로 파일만 원자적으로 커밋하는지 오프라인에서 보증한다.
# [동작] 임시 Git 저장소와 메모리 모의 GitHub 클라이언트를 이용해 파일 수집, 경로 탈출 차단,
#   신규/기존 브랜치 원자적 갱신, 오류 발생 시 임시 _staging 참조 삭제를 unittest로 검증한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint로 검증한다.
# [한계] 실제 GitHub 서버 측 GPG 서명(Verified 배지) 부여는 원격 GitHub App 실행으로 병행 검증한다.
"""GitHub GraphQL createCommitOnBranch 서명 커밋 생성기 단위 테스트."""
from __future__ import annotations

import base64
import io
import json
import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest
import unittest.mock as mock
from typing import Any

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import create_verified_pr_commit as vcommit

NEW_COMMIT_SHA = "1" * 40


def _git(repo: pathlib.Path, *args: str) -> str:
    git_bin = shutil.which("git")
    assert git_bin is not None
    proc = subprocess.run([git_bin, *args], cwd=repo, capture_output=True, text=True, check=True)
    return proc.stdout.strip()


def _init_repo(base: pathlib.Path) -> tuple[pathlib.Path, str]:
    repo = base / "repo"
    repo.mkdir()
    _git(repo, "init", "-b", "main")
    _git(repo, "config", "user.name", "Test")
    _git(repo, "config", "user.email", "test@example.com")
    _git(repo, "config", "commit.gpgsign", "false")
    (repo / "docs" / "reviews").mkdir(parents=True)
    (repo / "docs" / "reviews" / "LATEST.md").write_text("old\n", encoding="utf-8")
    (repo / "docs" / "reviews" / "obsolete.md").write_text("remove\n", encoding="utf-8")
    (repo / "src").mkdir()
    (repo / "src" / "App.java").write_text("class App {}\n", encoding="utf-8")
    _git(repo, "add", ".")
    _git(repo, "commit", "-m", "init")
    return repo, _git(repo, "rev-parse", "HEAD")


class _FakeGitHubClient:
    def __init__(self, *, existing_branch: bool = False, fail_graphql: bool = False) -> None:
        self.existing_branch = existing_branch
        self.fail_graphql = fail_graphql
        self.calls: list[tuple[str, str, dict[str, Any] | None]] = []

    def rest(self, method: str, path: str, payload: dict[str, Any] | None = None) -> tuple[int, dict[str, Any]]:
        self.calls.append((method, path, payload))
        if method == "GET" and path.endswith("/git/ref/heads/chore/weekly-copilot-review"):
            return (200, {"ref": "refs/heads/chore/weekly-copilot-review"}) if self.existing_branch else (404, {})
        if method == "POST":
            return 201, {"ref": (payload or {}).get("ref", "")}
        if method == "PATCH":
            return 200, {"object": {"sha": (payload or {}).get("sha", "")}}
        return 204, {}

    def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
        self.calls.append(("GRAPHQL", query.strip().splitlines()[0], variables))
        if self.fail_graphql:
            raise RuntimeError("GitHub GraphQL 오류: simulated failure")
        return {"createCommitOnBranch": {"commit": {"oid": NEW_COMMIT_SHA, "signature": {"isValid": True}}}}


class _FakeHttpResponse:
    def __init__(self, status: int, body: dict[str, Any]) -> None:
        self.status = status
        self._raw = io.BytesIO(json.dumps(body).encode("utf-8"))

    def read(self) -> bytes:
        return self._raw.read()

    def __enter__(self) -> _FakeHttpResponse:
        return self

    def __exit__(self, *_exc: object) -> None:
        return None


class CreateVerifiedPrCommitTest(unittest.TestCase):
    def test_collect_scoped_changes_dry_run_and_validation(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            tmp_path = pathlib.Path(td)
            repo, _ = _init_repo(tmp_path)
            gh_out = tmp_path / "empty_out.txt"
            self.assertEqual(
                vcommit.main(
                    [
                        "--repo-root",
                        str(repo),
                        "--repo",
                        "coralstay/settlebook",
                        "--branch",
                        "chore/weekly-copilot-review",
                        "--headline",
                        "chore: test",
                        "--allowed-prefix",
                        "docs/reviews/",
                        "--github-output",
                        str(gh_out),
                    ]
                ),
                0,
            )
            self.assertIn("commit_created=false", gh_out.read_text(encoding="utf-8"))

            (repo / "src" / "App.java").write_text("class App { int x = 1; }\n", encoding="utf-8")
            (repo / "docs" / "reviews" / "LATEST.md").write_text("updated\n", encoding="utf-8")
            (repo / "docs" / "reviews" / "weekly").mkdir(parents=True)
            (repo / "docs" / "reviews" / "weekly" / "2026-12-15.md").write_text("# review\n", encoding="utf-8")
            (repo / "docs" / "reviews" / "obsolete.md").unlink()

            changes = vcommit.collect_scoped_changes(repo, ("docs/reviews/",))
            self.assertEqual(changes.additions, ("docs/reviews/LATEST.md", "docs/reviews/weekly/2026-12-15.md"))
            self.assertEqual(changes.deletions, ("docs/reviews/obsolete.md",))

            self.assertEqual(
                vcommit.main(
                    [
                        "--repo-root",
                        str(repo),
                        "--repo",
                        "coralstay/settlebook",
                        "--branch",
                        "chore/weekly-copilot-review",
                        "--headline",
                        "chore: dry run",
                        "--allowed-prefix",
                        "docs/reviews/",
                        "--dry-run",
                    ]
                ),
                0,
            )
            with self.assertRaisesRegex(ValueError, "--repo"):
                vcommit.main(["--repo-root", str(repo), "--repo", "bad", "--branch", "chore/x", "--headline", "m", "--allowed-prefix", "docs/"])
            with self.assertRaisesRegex(ValueError, "경로 접두사"):
                vcommit.main(["--repo-root", str(repo), "--repo", "a/b", "--branch", "chore/x", "--headline", "m", "--allowed-prefix", "../etc"])
            with self.assertRaisesRegex(ValueError, "GitHub API URL"):
                vcommit.GitHubApiClient(token="tok", api_url="http://evil.example.com")

    def test_atomic_staging_verified_commit_and_cleanup(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            repo, base_sha = _init_repo(pathlib.Path(td))
            (repo / "docs" / "reviews" / "LATEST.md").write_text("new-index\n", encoding="utf-8")
            changes = vcommit.collect_scoped_changes(repo, ("docs/reviews/",))

            client_new = _FakeGitHubClient(existing_branch=False)
            res = vcommit.create_verified_commit_on_branch(
                client=client_new,  # type: ignore[arg-type]
                repo_root=repo,
                repo="coralstay/settlebook",
                branch="chore/weekly-copilot-review",
                base_sha=base_sha,
                headline="chore(reviews): verified test",
                changes=changes,
                staging_suffix="run123",
            )
            self.assertTrue(res.commit_created)
            self.assertEqual(res.commit_sha, NEW_COMMIT_SHA)
            self.assertTrue(res.commit_verified)
            gql_vars = (client_new.calls[1][2] or {})["input"]
            encoded = gql_vars["fileChanges"]["additions"][0]["contents"]
            self.assertEqual(base64.b64decode(encoded).decode("utf-8"), "new-index\n")

            client_existing = _FakeGitHubClient(existing_branch=True)
            res2 = vcommit.create_verified_commit_on_branch(
                client=client_existing,  # type: ignore[arg-type]
                repo_root=repo,
                repo="coralstay/settlebook",
                branch="chore/weekly-copilot-review",
                base_sha=base_sha,
                headline="chore(reviews): update existing pr",
                changes=changes,
                staging_suffix="run456",
            )
            self.assertTrue(res2.commit_verified)
            patch_calls = [c for c in client_existing.calls if c[0] == "PATCH"]
            self.assertEqual(len(patch_calls), 1)
            self.assertEqual(patch_calls[0][2], {"sha": NEW_COMMIT_SHA, "force": True})

            client_fail = _FakeGitHubClient(fail_graphql=True)
            with self.assertRaisesRegex(RuntimeError, "GraphQL 오류"):
                vcommit.create_verified_commit_on_branch(
                    client=client_fail,  # type: ignore[arg-type]
                    repo_root=repo,
                    repo="coralstay/settlebook",
                    branch="chore/weekly-copilot-review",
                    base_sha=base_sha,
                    headline="chore(reviews): fail",
                    changes=changes,
                    staging_suffix="run789",
                )
            delete_calls = [c for c in client_fail.calls if c[0] == "DELETE"]
            self.assertEqual(len(delete_calls), 1)
            self.assertIn("_staging/", delete_calls[0][1])

            api_client = vcommit.GitHubApiClient(token="ghs_fake_unit_token")
            with mock.patch("urllib.request.urlopen", return_value=_FakeHttpResponse(200, {"data": {"ok": True}})) as patched:
                data = api_client.graphql("query { viewer { login } }", {})
            self.assertEqual(data, {"ok": True})
            self.assertEqual(patched.call_args.args[0].get_header("Authorization"), "Bearer ghs_fake_unit_token")


if __name__ == "__main__":
    unittest.main()
