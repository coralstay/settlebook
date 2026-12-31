#!/usr/bin/env python3
# ---
# title: scripts.verify_tla_protocol
# description: Settlebook Pub/Sub 원시 버퍼·트랜잭션 아웃박스·Read-Before-Retry·회계 마감 TLA+ 모델 검사 실행기
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-01'
# ---
# [왜] DB·WAS·ERP 장애, 504 커밋 후 타임아웃, 서킷 브레이커 유예, 중복 웹훅, 회계 기간 마감이 임의 순서로
#   교차할 때 무유실·이중 전표 부재·불변 원장·상태 단조성이 전 상태 공간에서 성립함을 TLC 모델 검사기로 검증한다.
# [동작] 입력: formal/tla/PubSubOutboxVoucherProtocol.tla 및 .cfg ->
#   처리: 임시 작업 디렉터리에서 TLC 모델 검사기를 결정론적 옵션(-deadlock 생략 시 교착 포함 검사)으로 실행하고
#   상태 수·고유 상태 수·오류 여부를 파싱 ->
#   출력: 텍스트 요약 또는 JSON 증빙 리포트 및 종료 코드(0=위반 0건, 1=위반 발견, 2=TLC/Java 미설치).
# [확인] python3 scripts/verify_tla_protocol.py --check --json 및 scripts/test_tla_protocol.py.
# [한계] 유한 경계 모델 검사(Orders=2, MaxRetries=2)이므로 경계 내 전수 탐색이며 무한 상태 정리 증명은 아니다.

"""TLC model checker runner and structured report parser for Settlebook TLA+ protocol specs."""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any

DEFAULT_TLA_SPEC = Path("formal/tla/PubSubOutboxVoucherProtocol.tla")
DEFAULT_TLA_CFG = Path("formal/tla/PubSubOutboxVoucherProtocol.cfg")
ORDER_LIFECYCLE_TLA_SPEC = Path("formal/tla/OrderRefundReconciliationPeriodProtocol.tla")
ORDER_LIFECYCLE_TLA_CFG = Path("formal/tla/OrderRefundReconciliationPeriodProtocol.cfg")
ALL_TLA_SPECS: tuple[tuple[Path, Path], ...] = (
    (DEFAULT_TLA_SPEC, DEFAULT_TLA_CFG),
    (ORDER_LIFECYCLE_TLA_SPEC, ORDER_LIFECYCLE_TLA_CFG),
)

_STATES_GENERATED_RE = re.compile(r"(\d+)\s+states generated,\s+(\d+)\s+distinct states found")
_VIOLATION_RE = re.compile(r"Error:\s+(.*)")


@dataclass(frozen=True)
class TlcExecutionResult:
    """Structured result parsed from a single TLC model checking run."""

    status: str
    spec_path: str
    cfg_path: str
    states_generated: int
    distinct_states: int
    exit_code: int
    error_summary: str | None
    raw_tail: str

    def to_dict(self) -> dict[str, Any]:
        return {
            "status": self.status,
            "spec_path": self.spec_path,
            "cfg_path": self.cfg_path,
            "states_generated": self.states_generated,
            "distinct_states": self.distinct_states,
            "exit_code": self.exit_code,
            "error_summary": self.error_summary,
        }


def resolve_tlc_command() -> list[str] | None:
    """Locate TLC command via TLA2TOOLS_JAR env var, ~/.local/share/tlaplus/tla2tools.jar, or tlc on PATH."""
    jar_candidates: list[Path] = []
    env_jar = os.environ.get("TLA2TOOLS_JAR", "").strip()
    if env_jar:
        jar_candidates.append(Path(env_jar))
    jar_candidates.append(Path.home() / ".local/share/tlaplus/tla2tools.jar")

    java_search_path = os.environ.get("PATH", "")
    asdf_shims = Path.home() / ".asdf/shims"
    if asdf_shims.is_dir():
        java_search_path = f"{asdf_shims}{os.pathsep}{java_search_path}"
    java_binary = shutil.which("java", path=java_search_path)

    for candidate_jar in jar_candidates:
        if candidate_jar.is_file() and java_binary:
            return [java_binary, "-XX:+UseParallelGC", "-cp", str(candidate_jar), "tlc2.TLC"]

    tlc_search_path = f"{Path.home() / '.local/bin'}{os.pathsep}{os.environ.get('PATH', '')}"
    tlc_binary = shutil.which("tlc", path=tlc_search_path)
    if tlc_binary:
        return [tlc_binary]

    return None


def parse_tlc_output(
    combined_output: str,
    exit_code: int,
    spec_path: Path,
    cfg_path: Path,
) -> TlcExecutionResult:
    """Parse TLC standard output into structured metrics and violation diagnostics."""
    states_match = _STATES_GENERATED_RE.search(combined_output)
    states_generated = int(states_match.group(1)) if states_match else 0
    distinct_states = int(states_match.group(2)) if states_match else 0

    violation_matches = _VIOLATION_RE.findall(combined_output)
    error_summary = "; ".join(match.strip() for match in violation_matches) if violation_matches else None
    passed = exit_code == 0 and "Model checking completed. No error has been found." in combined_output

    tail_lines = [line for line in combined_output.splitlines() if line.strip()][-12:]
    return TlcExecutionResult(
        status="PASS" if passed else "FAIL",
        spec_path=spec_path.name,
        cfg_path=cfg_path.name,
        states_generated=states_generated,
        distinct_states=distinct_states,
        exit_code=exit_code,
        error_summary=None if passed else (error_summary or f"TLC exited with code {exit_code}"),
        raw_tail="\n".join(tail_lines),
    )


def run_tlc_model_check(
    spec_path: Path,
    cfg_path: Path,
    workers: str = "auto",
) -> TlcExecutionResult:
    """Execute TLC model checking in an isolated temporary metastate directory."""
    tlc_command = resolve_tlc_command()
    if tlc_command is None:
        raise FileNotFoundError(
            "TLC model checker not found. Set TLA2TOOLS_JAR or install ~/.local/share/tlaplus/tla2tools.jar."
        )

    with tempfile.TemporaryDirectory(prefix="settlebook-tlc-") as meta_dir:
        command = [
            *tlc_command,
            "-workers",
            workers,
            "-cleanup",
            "-metadir",
            meta_dir,
            "-config",
            str(cfg_path),
            str(spec_path),
        ]
        completed = subprocess.run(
            command,
            cwd=str(spec_path.parent),
            capture_output=True,
            text=True,
            timeout=180,
            check=False,
        )
        combined = f"{completed.stdout}\n{completed.stderr}"
        return parse_tlc_output(combined, completed.returncode, spec_path, cfg_path)


def parse_arguments(argv: Sequence[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Run TLC exhaustive model checking on Settlebook TLA+ protocol specifications."
    )
    parser.add_argument("--check", action="store_true", help="Run TLC and fail if any invariant/property fails")
    parser.add_argument("--json", action="store_true", dest="emit_json", help="Emit structured JSON summary")
    parser.add_argument("--workers", default="auto", help="TLC worker threads (default: auto)")
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parent.parent)
    return parser.parse_args(argv)


def run_all_tla_specs(
    repo_root: Path,
    workers: str = "auto",
) -> list[TlcExecutionResult]:
    """Run TLC model checking across every registered Settlebook TLA+ protocol spec."""
    return [
        run_tlc_model_check(repo_root / spec_rel, repo_root / cfg_rel, workers=workers)
        for spec_rel, cfg_rel in ALL_TLA_SPECS
    ]


def main(argv: Sequence[str] | None = None) -> int:
    arguments = parse_arguments(sys.argv[1:] if argv is None else argv)
    repo_root = arguments.repo_root.resolve()

    try:
        results = run_all_tla_specs(repo_root, workers=arguments.workers)
    except FileNotFoundError as missing_error:
        print(f"[tla-formal] ERROR: {missing_error}", file=sys.stderr)
        return 2

    all_passed = all(item.status == "PASS" for item in results)
    total_states = sum(item.states_generated for item in results)
    total_distinct = sum(item.distinct_states for item in results)
    payload = {
        "status": "PASS" if all_passed else "FAIL",
        "specs_passed": sum(1 for item in results if item.status == "PASS"),
        "specs_total": len(results),
        "total_states_generated": total_states,
        "total_distinct_states": total_distinct,
        "specs": [item.to_dict() for item in results],
    }

    if arguments.emit_json:
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        print(
            f"[tla-formal] {payload['status']} "
            f"(specs={payload['specs_passed']}/{payload['specs_total']}, "
            f"states={total_states}, distinct={total_distinct})"
        )
        for item in results:
            print(
                f"  - {item.spec_path}: {item.status} "
                f"(states={item.states_generated}, distinct={item.distinct_states}, exit={item.exit_code})"
            )
            if item.error_summary:
                print(f"    error: {item.error_summary}")

    return 0 if all_passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
