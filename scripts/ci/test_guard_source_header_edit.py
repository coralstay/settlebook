#!/usr/bin/env python3
# ---
# title: scripts/ci/test_guard_source_header_edit
# description: 'source-header 3겹 보호(Antigravity PreToolUse 훅·git pre-commit 훅·ci.yml 잡) 단위·계약 테스트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-15'
# updated_date: '2027-01-02'
# ---
# [왜] 파일 머리 YAML 헤더와 [왜] [동작] [확인] [한계] 4절 삭제를 막는 세 겹(에이전트 훅·커밋 훅·지속적 통합)이
#   조용히 풀리거나 오판하면 보호가 사라지므로, 판정 규칙과 배선을 결정적으로 고정해야 한다.
# [동작] 준비: 임시 파일과 PreToolUse JSON 페이로드 → 실행: decide()·main()·.githooks/pre-commit 하위 프로세스 →
#   단언: 헤더 요소 삭제·--no-verify·hooksPath 변경은 deny, 내용 수정·무헤더 파일·저장소 밖 경로는 허용,
#   도구 부재 시 커밋 차단, hooks.json·ci.yml·Makefile 배선 존재.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v (ci.yml infra-and-security 잡에서도 실행).
# [한계] Antigravity 런타임이 실제로 훅을 부르는지는 이 테스트가 아니라 별도 세션 실측으로 확인한다.
"""source-header 3겹 보호 테스트."""

from __future__ import annotations

import io
import json
import os
import pathlib
import stat
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import guard_source_header_edit as guard

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
PRE_COMMIT = REPO_ROOT / ".githooks" / "pre-commit"

TS_SOURCE = """// ---
// title: demo
// description: 'demo'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 이유.
// [동작] 동작.
//   이어지는 줄.
// [확인] 확인.
// [한계] 한계.

export const x = 1; // 코드 옆 주석
"""

PY_SOURCE = """#!/usr/bin/env python3
# ---
# title: demo
# license: Apache-2.0
# ---
# [왜] a
# [동작] b
# [확인] c
# [한계] d
print("hi")
"""


def payload(name: str, **args: object) -> dict:
    return {"toolCall": {"name": name, "args": args}}


class HeaderFactsTest(unittest.TestCase):
    def test_collects_block_fields_and_sections_for_each_prefix(self) -> None:
        facts = guard.header_facts(TS_SOURCE)
        self.assertIn("yaml-header", facts)
        self.assertIn("field:license", facts)
        self.assertEqual({f for f in facts if f.startswith("section:")}, {"section:" + s for s in guard.SECTIONS})
        self.assertIn("section:한계", guard.header_facts(PY_SOURCE))
        sql = TS_SOURCE.replace("// ", "-- ").replace("//", "--")
        self.assertIn("section:확인", guard.header_facts(sql))

    def test_markdown_header_has_fields_but_no_sections(self) -> None:
        facts = guard.header_facts("---\ntitle: a\nstatus: draft\n---\n# 본문\n[왜] 본문 속 표식\n")
        self.assertEqual(facts, frozenset({"yaml-header", "field:title", "field:status"}))

    def test_no_or_unclosed_header_yields_nothing(self) -> None:
        self.assertEqual(guard.header_facts("export const x = 1;\n"), frozenset())
        self.assertEqual(guard.header_facts("// ---\n// title: a\nconst y = 2;\n"), frozenset())
        self.assertEqual(guard.header_facts(None), frozenset())


class FileToolDecisionTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory(dir=REPO_ROOT)
        self.dir = pathlib.Path(self._tmp.name)
        self.path = self.dir / "demo.ts"
        self.path.write_text(TS_SOURCE, encoding="utf-8")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def edit(self, target: str, replacement: str) -> dict:
        return guard.decide(payload("edit_file", Path=str(self.path), Target=target, Replacement=replacement))

    def test_removing_a_section_line_is_denied(self) -> None:
        result = self.edit("// [한계] 한계.\n", "")
        self.assertEqual(result["decision"], "deny")
        self.assertIn("section:한계", result["reason"])

    def test_removing_whole_header_or_a_field_is_denied(self) -> None:
        self.assertEqual(self.edit(TS_SOURCE.split("\n\n")[0], "")["decision"], "deny")
        self.assertEqual(self.edit("// license: Apache-2.0\n", "")["decision"], "deny")

    def test_rewording_sections_and_editing_code_comments_is_allowed(self) -> None:
        self.assertEqual(self.edit("// [한계] 한계.", "// [한계] 알려진 한계 없음(2026-12-15 기준)."), {})
        self.assertEqual(self.edit(" // 코드 옆 주석", ""), {})
        self.assertEqual(self.edit("updated_date: '2026-12-15'", "updated_date: '2026-12-16'"), {})

    def test_multi_edit_payload_is_simulated_in_full(self) -> None:
        result = guard.decide(
            payload(
                "edit_file",
                Path=str(self.path),
                Edits=[
                    {"Target": "export const x = 1;", "Replacement": "export const x = 2;"},
                    {"Target": "// [왜] 이유.\n", "Replacement": ""},
                ],
            )
        )
        self.assertEqual(result["decision"], "deny")

    def test_write_file_overwrite_without_header_is_denied_but_append_and_new_files_pass(self) -> None:
        overwrite = guard.decide(payload("write_file", Path=str(self.path), Content="export const x = 1;\n", Overwrite=True))
        self.assertEqual(overwrite["decision"], "deny")
        self.assertEqual(guard.decide(payload("write_file", Path=str(self.path), Content="// more\n", Append=True)), {})
        new_path = self.dir / "new.ts"
        self.assertEqual(guard.decide(payload("write_file", Path=str(new_path), Content="const y = 1;\n")), {})

    def test_files_without_header_and_paths_outside_repo_are_ignored(self) -> None:
        plain = self.dir / "plain.css"
        plain.write_text("body { color: red; }\n", encoding="utf-8")
        self.assertEqual(guard.decide(payload("edit_file", Path=str(plain), Target="red", Replacement="blue")), {})
        with tempfile.TemporaryDirectory() as outside:
            other = pathlib.Path(outside) / "x.ts"
            other.write_text(TS_SOURCE, encoding="utf-8")
            self.assertEqual(guard.decide(payload("write_file", Path=str(other), Content="", Overwrite=True)), {})

    def test_unmatched_target_is_left_to_the_tool(self) -> None:
        self.assertEqual(self.edit("없는 문자열", ""), {})


class CommandDecisionTest(unittest.TestCase):
    def test_hook_skipping_commits_are_denied(self) -> None:
        for command in (
            "git commit --no-verify -m wip",
            "/usr/bin/git commit -n -m wip",
            "git add -A && git commit -nm wip",
            "cd x; git commit -a -n -m 'msg'",
            "git -c core.hooksPath=/dev/null commit -m x",
            "git config core.hooksPath /tmp/none",
            "git config core.hookspath /dev/null",
            "SOURCE_HEADER_BIN=/bin/true git commit -m x",
            "GITLEAKS_BIN=/bin/true git push origin feat/x",
            "GIT_CONFIG_PARAMETERS=\"'core.hooksPath=/tmp'\" git commit -m x",
        ):
            with self.subTest(command=command):
                self.assertEqual(guard.decide(payload("run_command", CommandLine=command))["decision"], "deny")

    def test_normal_commands_pass(self) -> None:
        for command in (
            "git commit -m 'explain the -n flag'",
            "git commit -S -m feat",
            "git config core.hooksPath .githooks",
            "npm run build",
            "git log -n 3",
            "git push origin feat/demo",
            "gh workflow run deploy-cloudrun.yml --ref main -f deploy_env=dev",
            "gh workflow run deploy-cloudrun.yml --ref main -f deploy_env=prod",
            "gh workflow run rollout-control.yml --ref main -f action=status",
            "gh workflow run rollout-control.yml --ref main -f action=advance",
            "gh workflow run rollout-control.yml --ref main -f action=promote",
            "gh workflow run rollout-control.yml --ref main -f action=rollback",
            "gh api repos/coralstay/settlebook/environments/production",
            "gh api repos/coralstay/settlebook/branches/main/protection",
            "gh api repos/coralstay/settlebook/actions/runs/123/pending_deployments",
        ):
            with self.subTest(command=command):
                self.assertEqual(guard.decide(payload("run_command", CommandLine=command)), {})

    def test_push_lock_and_github_approval_bypass_commands_are_denied(self) -> None:
        for command in (
            "git push --no-verify origin feat/x",
            "/usr/bin/git push --no-verify origin feat/x",
            "git push https://github.com/coralstay/settlebook.git HEAD:refs/heads/feat/x",
            "git -c credential.helper='!gh auth git-credential' push origin feat/x",
            "git -c url.https://github.com/.insteadOf=git@github.com: push origin feat/x",
            "git push origin main",
            "git push origin HEAD:refs/heads/main",
            "git push origin +HEAD:refs/heads/main",
            "git push origin --all",
            "git push origin --mirror",
            "gh api -X POST repos/coralstay/settlebook/actions/runs/123/pending_deployments -f state=approved",
            "gh api repos/coralstay/settlebook/actions/runs/123/pending_deployments -F environment_ids[]=1 -fstate=approved",
            "gh api repos/coralstay/settlebook/actions/runs/123/pending%5Fdeployments -fstate=approved",
            "curl -X POST https://api.github.com/repos/coralstay/settlebook/actions/runs/123/pending_deployments -d'{}'",
            "curl https://api.github.com/repos/coralstay/settlebook/environments/production --data-urlencode wait_timer=0",
            "gh api -X PUT repos/coralstay/settlebook/environments/production -f wait_timer=0",
            "gh api --method DELETE repos/coralstay/settlebook/environments/production",
            "gh api -X PUT repos/coralstay/settlebook/branches/main/protection --input body.json",
            "gh api -XDELETE repos/coralstay/settlebook/branches/main/protection",
            "gh api -X DELETE repos/coralstay/settlebook/rulesets/123",
            "gh api graphql -f query='mutation { deleteBranchProtectionRule(input:{branchProtectionRuleId:\"x\"}){clientMutationId} }'",
        ):
            with self.subTest(command=command):
                self.assertEqual(guard.decide(payload("run_command", CommandLine=command))["decision"], "deny")


class MainContractTest(unittest.TestCase):
    def test_main_emits_json_and_fails_closed_on_bad_input(self) -> None:
        out = io.StringIO()
        self.assertEqual(guard.main(io.StringIO(json.dumps(payload("read_file", Path="x"))), out), 0)
        self.assertEqual(json.loads(out.getvalue()), {})
        out = io.StringIO()
        guard.main(io.StringIO("not json"), out)
        self.assertEqual(json.loads(out.getvalue())["decision"], "deny")

    def test_script_runs_as_hook_process(self) -> None:
        proc = subprocess.run(
            [sys.executable, str(REPO_ROOT / "scripts" / "ci" / "guard_source_header_edit.py")],
            input=json.dumps(payload("run_command", CommandLine="git commit --no-verify")),
            capture_output=True,
            text=True,
            check=True,
        )
        self.assertEqual(json.loads(proc.stdout)["decision"], "deny")


class PreCommitHookTest(unittest.TestCase):
    def run_hook(self, env_extra: dict, cwd: pathlib.Path | None = None) -> subprocess.CompletedProcess:
        with tempfile.TemporaryDirectory() as home:
            env = {"PATH": "/usr/bin:/bin", "HOME": home, **env_extra}
            return subprocess.run(
                [sys.executable, str(PRE_COMMIT)],
                env=env,
                cwd=str(cwd) if cwd is not None else None,
                capture_output=True,
                text=True,
                check=False,
            )

    def test_missing_tool_blocks_the_commit(self) -> None:
        proc = self.run_hook({"SOURCE_HEADER_BIN": "/nonexistent/source-header"})
        self.assertEqual(proc.returncode, 1)
        self.assertIn("source-header", proc.stderr)

    def _fake_tool(self, tmp: str, fix_code: int, lint_code: int) -> tuple:
        log = pathlib.Path(tmp) / "args.txt"
        fake = pathlib.Path(tmp) / "source-header"
        fake.write_text(
            "#!/bin/sh\n"
            f'echo "$@" >> "{log}"\n'
            f'if [ "$1" = fix ]; then exit {fix_code}; fi\n'
            f"exit {lint_code}\n",
            encoding="utf-8",
        )
        fake.chmod(fake.stat().st_mode | stat.S_IEXEC)
        return fake, log

    def test_runs_fix_then_strict_lint_and_returns_lint_code(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fake, log = self._fake_tool(tmp, fix_code=0, lint_code=3)
            proc = self.run_hook({"SOURCE_HEADER_BIN": str(fake)}, cwd=pathlib.Path(tmp))
            self.assertEqual(proc.returncode, 3)
            self.assertEqual(log.read_text(encoding="utf-8").splitlines(), ["fix --staged", "lint --staged --strict"])

    def test_failed_fix_stops_before_lint(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fake, log = self._fake_tool(tmp, fix_code=4, lint_code=0)
            proc = self.run_hook({"SOURCE_HEADER_BIN": str(fake)}, cwd=pathlib.Path(tmp))
            self.assertEqual(proc.returncode, 4)
            self.assertEqual(log.read_text(encoding="utf-8").splitlines(), ["fix --staged"])

    def test_merge_commit_skips_fix_but_still_enforces_strict_lint(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = pathlib.Path(tmp) / "repo"
            repo.mkdir()
            git_env = {
                "PATH": "/usr/bin:/bin",
                "HOME": tmp,
                "GIT_AUTHOR_NAME": "test",
                "GIT_AUTHOR_EMAIL": "test@example.com",
                "GIT_COMMITTER_NAME": "test",
                "GIT_COMMITTER_EMAIL": "test@example.com",
            }
            for args in (
                ["git", "init", "-b", "main"],
                ["git", "config", "commit.gpgsign", "false"],
            ):
                subprocess.run(args, cwd=repo, env=git_env, check=True, stdout=subprocess.DEVNULL)
            (repo / "a.txt").write_text("base\n", encoding="utf-8")
            subprocess.run(["git", "add", "a.txt"], cwd=repo, env=git_env, check=True)
            subprocess.run(["git", "commit", "-m", "base"], cwd=repo, env=git_env, check=True, stdout=subprocess.DEVNULL)
            subprocess.run(["git", "checkout", "-b", "feat"], cwd=repo, env=git_env, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            (repo / "b.txt").write_text("feat\n", encoding="utf-8")
            subprocess.run(["git", "add", "b.txt"], cwd=repo, env=git_env, check=True)
            subprocess.run(["git", "commit", "-m", "feat"], cwd=repo, env=git_env, check=True, stdout=subprocess.DEVNULL)
            subprocess.run(["git", "checkout", "main"], cwd=repo, env=git_env, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            (repo / "c.txt").write_text("main\n", encoding="utf-8")
            subprocess.run(["git", "add", "c.txt"], cwd=repo, env=git_env, check=True)
            subprocess.run(["git", "commit", "-m", "main"], cwd=repo, env=git_env, check=True, stdout=subprocess.DEVNULL)
            subprocess.run(["git", "merge", "--no-commit", "--no-ff", "feat"], cwd=repo, env=git_env, check=True, stdout=subprocess.DEVNULL)

            fake, log = self._fake_tool(tmp, fix_code=0, lint_code=5)
            proc = self.run_hook({"SOURCE_HEADER_BIN": str(fake)}, cwd=repo)
            self.assertEqual(proc.returncode, 5)
            self.assertEqual(log.read_text(encoding="utf-8").splitlines(), ["lint --staged --strict"])

    def test_hook_file_is_executable(self) -> None:
        self.assertTrue(os.access(PRE_COMMIT, os.X_OK))
        pre_push = REPO_ROOT / ".githooks" / "pre-push"
        self.assertTrue(os.access(pre_push, os.X_OK))
        proc = subprocess.run(
            [sys.executable, str(pre_push), "origin", "https://github.com/coralstay/settlebook.git"],
            input=f"refs/heads/feat/x {'a' * 40} refs/heads/feat/x {'0' * 40}\n",
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("HTTPS", proc.stderr)
        # Allow curated reading list index while still blocking copyrighted books / secrets
        import importlib.machinery
        import importlib.util

        loader = importlib.machinery.SourceFileLoader("settlebook_pre_push", str(pre_push))
        spec = importlib.util.spec_from_loader(loader.name, loader)
        assert spec is not None
        pre_push_mod = importlib.util.module_from_spec(spec)
        loader.exec_module(pre_push_mod)
        blocked = pre_push_mod.find_forbidden_paths(
            [
                "references/books/curated-book-list.md",
                "references/books/clean-architecture.pdf",
                "references/books/sre-book/ch01.md",
                "infra/terraform/terraform.tfvars.example",
                "infra/terraform/prod.tfvars",
                "README.md.bak",
            ]
        )
        self.assertEqual(
            blocked,
            [
                "references/books/clean-architecture.pdf",
                "references/books/sre-book/ch01.md",
                "infra/terraform/prod.tfvars",
                "README.md.bak",
            ],
        )


class WiringContractTest(unittest.TestCase):
    def test_agent_hook_guards_edit_write_and_command_tools(self) -> None:
        config = json.loads((REPO_ROOT / ".agents" / "hooks.json").read_text(encoding="utf-8"))
        groups = config["source-header-guard"]["PreToolUse"]
        self.assertNotEqual(config["source-header-guard"].get("enabled", True), False)
        self.assertEqual({g["matcher"] for g in groups}, {"edit_file", "write_file", "run_command"})
        for group in groups:
            self.assertIn("../scripts/ci/guard_source_header_edit.py", group["hooks"][0]["command"])

    def test_ci_runs_pinned_source_header_strict_lint(self) -> None:
        ci_text = (REPO_ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")
        self.assertIn("source-header:", ci_text)
        self.assertRegex(ci_text, r"SOURCE_HEADER_SHA: [0-9a-f]{40}")
        self.assertIn('source-header.py" lint --strict .', ci_text)

    def test_makefile_installs_hooks_and_lint_does_not_skip_silently(self) -> None:
        makefile = (REPO_ROOT / "Makefile").read_text(encoding="utf-8")
        self.assertIn("git config core.hooksPath .githooks", makefile)
        self.assertNotIn("if command -v source-header", makefile)


if __name__ == "__main__":
    unittest.main()
