#!/usr/bin/env python3
# ---
# title: scripts/ci/guard_source_header_edit
# description: 'Antigravity PreToolUse 훅: 소스 헤더 YAML 필드와 [왜] [동작] [확인] [한계] 4절을 지우는 도구 호출을 실행 전에 거부'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-15'
# updated_date: '2027-01-02'
# ---
# [왜] pstack의 no-comments·deslop 같은 주석 정리 단계가 source-header decision-1이 요구하는 파일 머리 헤더와
#   4절을 지울 수 있는데, 이를 에이전트 판단에 맡기지 않고 도구 실행 전에 확정적으로 막아야 한다.
# [동작] 입력: stdin PreToolUse JSON(toolCall.name·args) → 처리: edit_file·write_file이면 저장소 안 대상 파일의
#   수정 전·후 내용을 계산해 헤더 사실(YAML 블록·필드 이름·4절 표식) 집합을 비교하고, run_command면
#   `git commit --no-verify`·`-n`, core.hooksPath 변경, 비-SSH/main 직접 푸시, GitHub production 승인·환경·브랜치 보호
#   변조 API 호출을 탐지한다(단, GitHub Environment production 리뷰어 게이트로 진입하는 workflow_dispatch 기동은 허용) →
#   출력: 사라진 사실이 있거나 금지 명령이면 {"decision": "deny", "reason": ...}, 아니면 {}. 판정 중 예외가 나면 거부한다(fail-closed).
# [확인] scripts/ci/test_guard_source_header_edit.py, 하위 에이전트 세션에서 PreToolUse 훅이 edit_file·write_file·
#   run_command 이름과 인자를 그대로 넘기는 것을 실측(2026-12-15).
# [한계] run_command로 파일을 직접 고치는 경우(sed -i, 스크립트 쓰기)는 판정하지 않는다. 이 경우는
#   .githooks/pre-commit과 ci.yml source-header 잡이 막는다. 4절 내용 변경·이동은 허용하고 삭제만 막는다.
"""소스 헤더와 4절 삭제를 막는 Antigravity PreToolUse 훅."""

from __future__ import annotations

import json
import re
import shlex
import sys
import urllib.parse
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
SECTIONS = ("왜", "동작", "확인", "한계")
COMMENT_PREFIXES = ("//", "#", "--", ";")
FIELD_RE = re.compile(r"^([A-Za-z_][A-Za-z0-9_]*)\s*:")
SECTION_RE = re.compile(r"^\[(" + "|".join(SECTIONS) + r")\]")
SHELL_SPLIT_RE = re.compile(r"&&|\|\||[;|&\n]")
ARG_TAKING_SHORT_FLAGS = set("mFcCtu")
MAIN_PUSH_REFS = frozenset({"main", "refs/heads/main"})


def _strip_prefix(line: str, prefix: str) -> str | None:
    stripped = line.strip()
    if not prefix:
        return stripped
    if stripped.startswith(prefix):
        return stripped[len(prefix):].strip()
    return None


def _detect_prefix(line: str) -> str | None:
    stripped = line.strip()
    if stripped == "---":
        return ""
    for prefix in COMMENT_PREFIXES:
        if stripped.startswith(prefix) and stripped[len(prefix):].strip() == "---":
            return prefix
    return None


def header_facts(text: str | None) -> frozenset[str]:
    """파일 머리 헤더에서 지우면 안 되는 사실(블록·필드 이름·4절 표식)을 모은다."""
    if not text:
        return frozenset()
    lines = text.splitlines()
    start = 1 if lines and lines[0].startswith("#!") else 0
    if start >= len(lines):
        return frozenset()
    prefix = _detect_prefix(lines[start])
    if prefix is None:
        return frozenset()

    facts = set()
    end = None
    for idx in range(start + 1, len(lines)):
        body = _strip_prefix(lines[idx], prefix)
        if body is None:
            break
        if body == "---":
            end = idx
            break
        match = FIELD_RE.match(body)
        if match:
            facts.add("field:" + match.group(1))
    if end is None:
        return frozenset()
    facts.add("yaml-header")

    if prefix:
        for idx in range(end + 1, len(lines)):
            body = _strip_prefix(lines[idx], prefix)
            if body is None:
                break
            match = SECTION_RE.match(body)
            if match:
                facts.add("section:" + match.group(1))
    return frozenset(facts)


def _read(path: Path) -> str | None:
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except FileNotFoundError:
        return None


def _apply_edit(before: str, args: dict) -> str | None:
    edits = args.get("Edits")
    if not edits:
        edits = [{"Target": args.get("Target"), "Replacement": args.get("Replacement", "")}]
    after = before
    for edit in edits:
        target = edit.get("Target")
        if not target or target not in after:
            return None
        after = after.replace(target, edit.get("Replacement") or "")
    return after


def _inside_repo(path: Path) -> bool:
    try:
        path.resolve().relative_to(REPO_ROOT)
    except ValueError:
        return False
    return True


def check_file_tool(name: str, args: dict) -> str | None:
    raw_path = args.get("Path")
    if not raw_path:
        return None
    path = Path(raw_path)
    if not _inside_repo(path):
        return None
    before = _read(path)
    if before is None:
        return None
    if name == "edit_file":
        after = _apply_edit(before, args)
        if after is None:
            return None
    elif args.get("Append"):
        after = before + (args.get("Content") or "")
    else:
        after = args.get("Content") or ""
    lost = sorted(header_facts(before) - header_facts(after))
    if not lost:
        return None
    return (
        f"{raw_path}: source-header 헤더 요소를 지우는 수정은 금지입니다 (사라지는 요소: {', '.join(lost)}). "
        "YAML 헤더 필드와 [왜] [동작] [확인] [한계] 4절은 내용만 고치고 줄은 남기세요 (source-header decision-1)."
    )


def _bin_index(tokens: list, binary_name: str) -> int | None:
    for idx, tok in enumerate(tokens):
        if Path(tok).name == binary_name:
            return idx
    return None


def _skips_hooks(tokens: list) -> bool:
    git_idx = _bin_index(tokens, "git")
    if git_idx is None:
        return False
    after_git = tokens[git_idx + 1:]
    if "commit" not in after_git:
        return False
    for token in after_git[after_git.index("commit") + 1:]:
        if token == "--no-verify":
            return True
        if token.startswith("-") and not token.startswith("--"):
            for flag in token[1:]:
                if flag == "n":
                    return True
                if flag in ARG_TAKING_SHORT_FLAGS:
                    break
    return False


def _targets_main_branch(push_args: list) -> bool:
    for tok in push_args:
        if tok in ("--all", "--mirror"):
            return True
        if tok.startswith("-"):
            continue
        refspec = tok.lstrip("+")
        dst = refspec.split(":", 1)[1] if ":" in refspec else refspec
        if dst in MAIN_PUSH_REFS:
            return True
    return False


def _check_git_push_tokens(tokens: list) -> str | None:
    git_idx = _bin_index(tokens, "git")
    if git_idx is None:
        return None
    after_git = tokens[git_idx + 1:]
    if "push" not in after_git:
        return None
    push_idx = after_git.index("push")
    pre_push_args = after_git[:push_idx]
    push_args = after_git[push_idx + 1:]
    if "--no-verify" in push_args:
        return "git push --no-verify 는 금지입니다. .githooks/pre-push 공개·비밀 검증을 통과시켜 푸시하세요."
    if (
        any("credential.helper" in tok.lower() or "insteadof" in tok.lower() for tok in pre_push_args)
        or any(tok.startswith(("https://", "http://")) for tok in push_args)
    ):
        return (
            "HTTPS 우회 푸시는 금지입니다. enclave-ssh-queue 클릭 승인을 거치는 SSH(origin, git@github.com:...)로만 푸시하세요."
        )
    if _targets_main_branch(push_args):
        return "main 브랜치 직접 푸시는 금지입니다. 단기 브랜치(feat/*)로 푸시 후 풀 리퀘스트를 사용하세요."
    return None


MUTATING_API_FLAGS = frozenset(
    {
        "-f",
        "-F",
        "--field",
        "--raw-field",
        "--input",
        "-d",
        "--data",
        "--data-raw",
        "--data-binary",
        "--data-urlencode",
        "--json",
        "-T",
        "--upload-file",
    }
)
MUTATING_HTTP_METHODS = frozenset({"POST", "PUT", "PATCH", "DELETE"})


def _is_mutating_api_call(tokens: list) -> bool:
    for idx, tok in enumerate(tokens):
        if tok in MUTATING_API_FLAGS or tok.startswith(
            (
                "--field=",
                "--raw-field=",
                "--input=",
                "--data=",
                "--data-raw=",
                "--data-binary=",
                "--data-urlencode=",
                "--json=",
                "--upload-file=",
            )
        ):
            return True
        if len(tok) > 2 and tok[0] == "-" and tok[1] in ("f", "F", "d", "T"):
            return True
        if tok in ("-X", "--method", "--request") and idx + 1 < len(tokens):
            if tokens[idx + 1].upper() in MUTATING_HTTP_METHODS:
                return True
        if tok.startswith(("--method=", "--request=")):
            method = tok.split("=", 1)[1].upper()
            if method in MUTATING_HTTP_METHODS:
                return True
        if tok.startswith("-X") and len(tok) > 2 and tok[2:].upper() in MUTATING_HTTP_METHODS:
            return True
    return False


def _check_github_approval_bypass_tokens(tokens: list) -> str | None:
    """GitHub Environment(production) 승인 API 자체 호출 및 환경·브랜치 보호 변조를 차단한다."""
    joined = urllib.parse.unquote(" ".join(tokens))
    mutating = _is_mutating_api_call(tokens)
    if "pending_deployments" in joined and (
        mutating or re.search(r"\b(?:approve|approved|reject|rejected)\b", joined, re.IGNORECASE)
    ):
        return (
            "GitHub Environment(production) 대기 배포 승인·거부 API(pending_deployments) 호출은 사람 승인 경계입니다. "
            "에이전트가 대신 승인할 수 없으며 GitHub UI에서 사람이 직접 승인해야 합니다."
        )
    if re.search(r"environments/production\b", joined, re.IGNORECASE) and mutating:
        return (
            "GitHub Environment(production) 보호 규칙 변조 API 호출은 금지입니다. "
            "필수 리뷰어 설정 변경은 저장소 관리자가 GitHub 설정에서 직접 수행하세요."
        )
    if re.search(r"branches/main/protection\b", joined, re.IGNORECASE) and mutating:
        return (
            "main 브랜치 보호 규칙 변조 API 호출은 금지입니다. "
            "브랜치 보호 설정 변경은 저장소 관리자가 직접 수행하세요."
        )
    if re.search(r"(?:^|/)rulesets(?:/|\b)", joined, re.IGNORECASE) and mutating:
        return (
            "GitHub 저장소 규칙셋(rulesets) 변조 API 호출은 금지입니다. "
            "규칙셋 변경은 저장소 관리자가 GitHub 설정에서 직접 수행하세요."
        )
    if (
        re.search(r"\bgraphql\b", joined, re.IGNORECASE)
        and mutating
        and re.search(r"(?:mutation|protection|ruleset|environment|deployment)", joined, re.IGNORECASE)
    ):
        return "GitHub GraphQL을 통한 보호 규칙·승인 경계 변조 호출은 금지입니다."
    return None


def check_command(command: str) -> str | None:
    if re.search(
        r"\b(?:SOURCE_HEADER_BIN|GITLEAKS_BIN|GIT_CONFIG_COUNT|GIT_CONFIG_KEY_\d+|GIT_CONFIG_PARAMETERS)\s*=",
        command,
    ):
        return "훅 바이너리·Git 설정 환경 변수 덮어쓰기는 금지입니다 (pre-commit·pre-push 훅 보호)."
    for segment in SHELL_SPLIT_RE.split(command):
        if "hookspath" in segment.lower() and not re.search(
            r"^\s*(?:\S*/)?git\s+config(?:\s+--local)?\s+core\.hooksPath\s+\.githooks\s*$",
            segment,
            re.IGNORECASE,
        ):
            return "core.hooksPath 를 .githooks 밖으로 바꾸는 명령은 금지입니다 (pre-commit·pre-push 훅 보호)."
        try:
            tokens = shlex.split(segment)
        except ValueError:
            tokens = segment.split()
        if _skips_hooks(tokens):
            return "git commit --no-verify / -n 은 금지입니다. source-header pre-commit 훅을 통과시켜 커밋하세요."
        push_err = _check_git_push_tokens(tokens)
        if push_err:
            return push_err
        approval_err = _check_github_approval_bypass_tokens(tokens)
        if approval_err:
            return approval_err
    return None


def decide(payload: dict) -> dict:
    call = payload.get("toolCall") or {}
    name = call.get("name")
    args = call.get("args") or {}
    if name in ("edit_file", "write_file"):
        reason = check_file_tool(name, args)
    elif name == "run_command":
        reason = check_command(args.get("CommandLine") or "")
    else:
        reason = None
    if reason:
        return {"decision": "deny", "reason": reason}
    return {}


def main(stdin: Any = None, stdout: Any = None) -> int:
    stdin = stdin or sys.stdin
    stdout = stdout or sys.stdout
    try:
        result = decide(json.loads(stdin.read() or "{}"))
    except Exception as exc:  # noqa: BLE001
        result = {"decision": "deny", "reason": f"guard_source_header_edit 판정 오류로 거부합니다: {exc!r}"}  # ---- 1
    stdout.write(json.dumps(result, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())


# ======== 노트 ========
# 1 판정 오류는 거부
#   설명: Antigravity 저장소 훅은 비정상 종료·잘못된 출력이면 허용(fail open)하므로, 판정 중 예외는
#     종료 코드 0과 명시적 deny로 돌려준다.
#   관련: agy-customizations docs/hooks.md Error Handling
#   개념: 실패 시 닫힘(fail-closed)
