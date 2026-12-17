#!/usr/bin/env python3
# ---
# title: scripts/run_concurrency_reconciliation_experiment
# description: '동시성·락·3자 대사 실측 실험을 재현 실행하고 기준선(Before) 대비 개선(After) 수치를 표로 비교하는 CLI'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2026-12-17'
# ---
# [왜] 동시성 최적화와 2계층 외부 정본 3자 대사 수정 효과를 일회성 로그가 아니라 누구나 같은 명령으로
#   재현·비교할 수 있는 기계적 JSON 스냅샷과 표로 고정해야 한다.
# [동작] 입력: --output(재현 실행), --render(저장 JSON 표 출력), --compare BEFORE AFTER(전후 비교표 출력) →
#   처리: Gradle ConcurrencyAndReconciliationExperimentTest 실행 및 중첩 JSON 지표 평탄화 →
#   출력: JSON 결과 파일 저장 및 표준출력 Markdown 표 반환.
# [확인] python3 scripts/run_concurrency_reconciliation_experiment.py --output ... 및 --compare 실행으로 검증한다.
# [한계] 로컬 Docker(Testcontainers PostgreSQL 18)가 기동 중이어야 실행 모드(--output)가 동작한다.
"""Settlebook 동시성·3자 대사 실험 재현 실행 및 전후 비교 도구."""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_OUTPUT = REPO_ROOT / "backend" / "settlebook-api" / "build" / "reports" / "experiments" / "concurrency-reconciliation.json"
EXPERIMENT_TEST_CLASS = "com.settlebook.api.ConcurrencyAndReconciliationExperimentTest"


def flatten_metrics(data: dict[str, Any], prefix: str = "") -> list[tuple[str, Any]]:
    rows: list[tuple[str, Any]] = []
    for key in sorted(data.keys()):
        full_key = f"{prefix}.{key}" if prefix else key
        val = data[key]
        if isinstance(val, dict):
            rows.extend(flatten_metrics(val, full_key))
        else:
            rows.append((full_key, val))
    return rows


def render_single(data: dict[str, Any]) -> str:
    lines = ["| 실험 지표 | 측정값 |", "| :--- | :--- |"]
    for key, val in flatten_metrics(data):
        lines.append(f"| `{key}` | `{val}` |")
    return "\n".join(lines) + "\n"


def render_comparison(before: dict[str, Any], after: dict[str, Any]) -> str:
    b_map = dict(flatten_metrics(before))
    a_map = dict(flatten_metrics(after))
    all_keys = sorted(set(b_map.keys()) | set(a_map.keys()))
    lines = ["| 실험 지표 | 기준선 (Before) | 개선 후 (After) | 변화 |", "| :--- | ---: | ---: | :--- |"]
    for key in all_keys:
        bv = b_map.get(key, "-")
        av = a_map.get(key, "-")
        delta = "-"
        if isinstance(bv, (int, float)) and not isinstance(bv, bool) and isinstance(av, (int, float)) and not isinstance(av, bool):
            diff = av - bv
            delta = f"{diff:+g}" if diff != 0 else "0"
        elif bv != av:
            delta = f"{bv} -> {av}"
        else:
            delta = "유지"
        lines.append(f"| `{key}` | `{bv}` | `{av}` | `{delta}` |")
    return "\n".join(lines) + "\n"


def run_experiment(output_path: Path, rerun_tasks: bool) -> dict[str, Any]:
    resolved = output_path.resolve()
    resolved.parent.mkdir(parents=True, exist_ok=True)
    cmd = [
        "./gradlew",
        ":settlebook-api:test",
        "--tests",
        EXPERIMENT_TEST_CLASS,
        f"-Dsettlebook.experiment.output={resolved}",
        "--console=plain",
    ]
    if rerun_tasks:
        cmd.insert(2, "--rerun")
    env = dict(os.environ)
    env["SETTLEBOOK_EXPERIMENT_OUTPUT"] = str(resolved)
    proc = subprocess.run(cmd, cwd=REPO_ROOT / "backend", env=env, check=False)
    if proc.returncode != 0:
        raise RuntimeError(f"Experiment test failed with exit code {proc.returncode}")
    if not resolved.exists():
        raise FileNotFoundError(f"Expected experiment JSON not found: {resolved}")
    return json.loads(resolved.read_text(encoding="utf-8"))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT, help="실험 결과 JSON 저장 경로")
    parser.add_argument("--no-rerun", action="store_true", help="Gradle --rerun-tasks 생략")
    parser.add_argument("--render", type=Path, help="저장된 JSON 파일만 표로 출력")
    parser.add_argument("--compare", nargs=2, type=Path, metavar=("BEFORE", "AFTER"), help="두 JSON 스냅샷을 전후 비교표로 출력")
    args = parser.parse_args(argv)

    if args.compare:
        before = json.loads(args.compare[0].read_text(encoding="utf-8"))
        after = json.loads(args.compare[1].read_text(encoding="utf-8"))
        sys.stdout.write(render_comparison(before, after))
        return 0
    if args.render:
        data = json.loads(args.render.read_text(encoding="utf-8"))
        sys.stdout.write(render_single(data))
        return 0

    data = run_experiment(args.output, rerun_tasks=not args.no_rerun)
    sys.stdout.write(f"Saved metrics: {args.output.resolve()}\n\n")
    sys.stdout.write(render_single(data))
    return 0


if __name__ == "__main__":
    sys.exit(main())
