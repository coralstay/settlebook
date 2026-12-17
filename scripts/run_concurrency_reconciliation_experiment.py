#!/usr/bin/env python3
# ---
# title: scripts/run_concurrency_reconciliation_experiment
# description: '동시성·락·3자 대사 실측 실험을 시나리오별로 재현 실행하고 기준선 대비 개선 리포트·백엔드 리소스를 동기화하는 CLI'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2026-12-17'
# ---
# [왜] 동시성 최적화와 2계층 외부 원천 3자 대사 수정 효과를 일회성 로그가 아니라 누구나 같은 명령으로
#   재현·비교하고, 마크다운 리포트와 백엔드 웹 콘솔 API가 동일한 실측 JSON 정본을 공유하도록 강제해야 한다.
# [동작] 입력: --scenario(ALL|C1..R4), --output(재현 실행), --render(표 출력), --compare BEFORE AFTER(전후 비교),
#   --generate-report(리포트·리소스 동기화), --check-report(정본 일치 검증) →
#   처리: Gradle ConcurrencyAndReconciliationExperimentTest 실행 및 중첩 JSON 지표 평탄화·렌더링 →
#   출력: JSON 결과 파일 저장, 표준출력 Markdown 표, docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md.
# [확인] python3 -m unittest scripts/test_run_concurrency_reconciliation_experiment.py 및 make experiment/experiment-report-check로 검증한다.
# [한계] 실행 모드(--output)는 로컬 Docker(Testcontainers PostgreSQL 18)가 기동 중이어야 동작한다.
"""Settlebook 동시성·3자 대사 실험 재현 실행, 전후 비교 및 리포트 정본 동기화 도구."""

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
DOCS_EXP_DIR = REPO_ROOT / "docs" / "reports" / "experiments"
DOCS_BASELINE_PATH = DOCS_EXP_DIR / "baseline.json"
DOCS_AFTER_PATH = DOCS_EXP_DIR / "after.json"
DOCS_REPORT_PATH = REPO_ROOT / "docs" / "reports" / "CONCURRENCY_AND_RECONCILIATION_REPORT.md"
BACKEND_EXP_DIR = REPO_ROOT / "backend" / "settlebook-api" / "src" / "main" / "resources" / "experiments"
EXPERIMENT_TEST_CLASS = "com.settlebook.api.ConcurrencyAndReconciliationExperimentTest"

SCENARIO_TEST_METHODS: dict[str, str | None] = {
    "ALL": None,
    "C1": "expC1_measureWebhookDuplicateStormAndFreshOrderContention",
    "C2": "expC2_measureSingleVoucherConcurrentDispatchAmplification",
    "C3": "expC3_measureReconciliationDuringActiveInFlightTraffic",
    "R1": "expR1_measureSilentWebhookDropDetection",
    "R2": "expR2_measureExternalErpManualDeleteAndOrphanDetection",
    "R3": "expR3_measureOffsettingSumZeroKeyDivergenceDetection",
    "R4": "expR4_measureCommitThenTimeoutReadBeforeRetry",
}


def canonical_json(data: dict[str, Any]) -> str:
    return json.dumps(data, indent=2, sort_keys=True, ensure_ascii=False) + "\n"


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
        if isinstance(bv, (int, float)) and not isinstance(bv, bool) and isinstance(av, (int, float)) and not isinstance(av, bool):
            diff = av - bv
            delta = f"{diff:+g}" if diff != 0 else "0"
        elif bv != av:
            delta = f"{bv} -> {av}"
        else:
            delta = "유지"
        lines.append(f"| `{key}` | `{bv}` | `{av}` | `{delta}` |")
    return "\n".join(lines) + "\n"


def render_report_markdown(before: dict[str, Any], after: dict[str, Any]) -> str:
    comparison_table = render_comparison(before, after).strip()
    lines = [
        "---",
        "title: Settlebook 동시성 및 3자 대사 실측 리포트",
        "description: '동시성 호출 증폭·진행 중 오탐 경보·3자 대사 4대 사각지대의 기준선(Before) 대비 개선 후(After) 실측 비교 및 구조적 한계 보고서'",
        "authors: [coralstay]",
        "license: Apache-2.0",
        "status: draft",
        "created_date: '2026-12-17'",
        "updated_date: '2026-12-17'",
        "---",
        "",
        "# Settlebook 동시성 · 3자 대사 실측 리포트",
        "",
        "> 이 문서는 `docs/reports/experiments/baseline.json`과 `docs/reports/experiments/after.json`의 실측 JSON 스냅샷만 기계적으로 파싱해 `scripts/run_concurrency_reconciliation_experiment.py --generate-report`로 생성합니다. 웹 콘솔(`/experiments`) 역시 동일한 정본 JSON을 읽어 표시하며 실시간 재실행을 제공합니다.",
        "",
        "## 1. 재현 가능한 실행 명령어",
        "",
        "```bash",
        "# 전체 7개 실험(C1~C3, R1~R4) 재현 실행 및 표 출력",
        "make experiment",
        "",
        "# 단일 시나리오만 선택 실행 (C1, C2, C3, R1, R2, R3, R4)",
        "make experiment SCENARIO=C2",
        "make experiment SCENARIO=R4",
        "",
        "# 커밋된 기준선(Before) 대비 개선 후(After) 비교표 출력",
        "make experiment-compare BEFORE=docs/reports/experiments/baseline.json AFTER=docs/reports/experiments/after.json",
        "",
        "# 마크다운 리포트와 백엔드 웹 콘솔 정본 JSON 동기화 검증",
        "make experiment-report-check",
        "```",
        "",
        "## 2. 기준선(Before) 대비 개선 후(After) 전체 지표 비교",
        "",
        comparison_table,
        "",
        "## 3. 시나리오별 설계 의도 및 검증 요약",
        "",
        "| 시나리오 | 문제 상황 | 적용 장치 | 판정 기준 |",
        "| :--- | :--- | :--- | :--- |",
        "| `C1` 웹훅 중복 폭주 + 누진 수수료 경합 | 중복 재전송 12스레드 + 신규 주문 4스레드 동시 유입 시 행 잠금 경합 | 중복 이벤트 선제거 후 누진 요율만 `FOR NO KEY UPDATE` 획득, 정액제는 무잠금 경로 | 오류 `0`건, 주문 `5`건, 로열티 `3,000`/`4,400 KRW` 정확 |",
        "| `C2` 단일 전표 8스레드 동시 전송 증폭 | 같은 전표 1건에 8스레드가 동시 전송하면 외부 호출 8배 증폭 및 회로 차단기 오개방 | `VoucherDispatchService` 단일 비행 병합(`Single-Flight`) | 정상·503 모두 외부 `POST` `8 -> 1`회, 회로 차단기 `OPEN -> CLOSED` |",
        "| `C3` 활성 트래픽 중 실시간 3자 대사 | 비동기 전송 진행 중(`PENDING`) 전표로 인한 거짓 불일치 경보 | `REPEATABLE READ` + 자문 락 + 5분 유예 구간(`PIPELINE_IN_FLIGHT`, `alertable=false`) | 찢어진 읽기 `0`건, 거짓 불일치 경보 `3 -> 0`건 |",
        "| `R1` 배달 플랫폼 웹훅 침묵 유실 | 플랫폼 정산서 5건 중 1건 미도달 시 1계층 내부 대사는 `MATCHED (0 KRW)` 오판 | 2계층 외부 원천 대사(`POST /api/v1/reconciliations/verify-external`) 키 차집합 | `missingInSettlebookOrders`에 누락 주문 1건 정확 탐지 |",
        "| `R2` 외부 회계 수동 삭제 + 시점 복구 고아 전표 | 내부 `SENT` 레코드와 실제 외부 회계 원장 불일치 | 외부 `GET /erp/v1/vouchers` 원천 대조 + `ISO-8601` 날짜 파라미터 고정 | `missingInExternalErpVouchers` 1건·`orphanInExternalErpVouchers` 1건 동시 탐지 |",
        "| `R3` 합계 0원 상쇄 불일치(`+22,000/-22,000`) | 금액 합계만 대조하면 누락 1건과 초과 1건이 상쇄되어 `0 KRW` 은폐 | 주문 키 단위 양방향 차집합 비교 | `missingOrdersCount=1`, `extraOrdersCount=1` 동시 탐지 |",
        "| `R4` 외부 커밋 후 504 시간 초과 재시도 | 외부 저장 성공 뒤 응답 시간 초과 시 블라인드 재전송으로 중복 `POST` 발생 | 재시도 전 선조회(`Read-Before-Retry`, `GET ?idempotencyKey=...`) | `GET` 선조회 `0 -> 1`회, 누적 `POST` `2 -> 1`회로 회수 |",
        "",
        "## 4. 해결되지 않는 구조적 한계와 트레이드오프",
        "",
        "동시성 문제에는 일관성·처리량·지연 시간·단순성을 동시에 만족하는 은탄환이 없으며, 아래 네 가지 경계는 의도적으로 인지·격리해야 합니다.",
        "",
        "1. **단일 자바 가상 머신 프로세스 메모리 경계**: `Single-Flight (단일 비행 병합)`은 동일 인스턴스 내부 스레드만 합칩니다. 수평 확장된 다중 인스턴스 간 동시 실행은 데이터베이스 행 수준 잠금과 외부 전사적 자원 관리 시스템의 멱등성 키에 의존합니다.",
        "2. **순차 의존 계산의 본질적 직렬화 비용**: 누진 로열티(`TIERED_PROGRESSIVE`)는 직전 누적 매출액에 의존하므로 동일 테넌트·동일 월 신규 주문이 몰릴 때 직렬화 대기 자체를 없앨 수 없습니다.",
        "3. **네트워크 분할과 두 장군 문제 (`Two Generals' Problem`)**: `Read-Before-Retry (재시도 전 선조회)`는 커밋 후 시간 초과 중복 전송을 크게 줄이지만, 선조회(`GET`)와 실제 전송(`POST`) 사이의 네트워크 분할 경합을 이론적으로 `0`으로 만들지는 못합니다.",
        "4. **독립 시스템 간 2단계 커밋 불가**: 배달 플랫폼·Settlebook·외부 회계 시스템은 독립 저장소이므로 실시간 원자적 일관성 대신 불변 복식부기 원장 + 멱등성 키 + 2계층 외부 원천 사후 차집합 대사 및 보정으로 복구 시간을 최소화합니다.",
        "5. **소표본 지연 노이즈와 인프로세스 관찰자 효과 (방법론적 경계)**: `C1`(신규 4건)·`C3`(스냅샷 8건)의 `p50`/`p95` 밀리초 수치는 워밍업 없는 소표본 참고치이므로 성능 벤치마크 근거로 단정하지 않고 결정론적 불변식(호출 횟수·차단기 상태·찢어진 읽기·거짓 경보·외부 탐지)을 1급 판정 기준으로 삼습니다. 통계적 꼬리 지연 검증은 외부 독립 부하 생성기(워밍업·다회 반복·신뢰구간·Prometheus 수집)로 별도 분리합니다.",
        "",
    ]
    return "\n".join(lines)


def build_gradle_command(output_path: Path, scenario: str, rerun_tasks: bool) -> list[str]:
    resolved = output_path.resolve()
    normalized = scenario.upper()
    if normalized not in SCENARIO_TEST_METHODS:
        allowed = ", ".join(SCENARIO_TEST_METHODS.keys())
        raise ValueError(f"Unsupported scenario '{scenario}'. Allowed: {allowed}")
    method = SCENARIO_TEST_METHODS[normalized]
    target_filter = f"{EXPERIMENT_TEST_CLASS}.{method}" if method else EXPERIMENT_TEST_CLASS
    cmd = [
        "./gradlew",
        ":settlebook-api:test",
        "--tests",
        target_filter,
        f"-Dsettlebook.experiment.output={resolved}",
        "--console=plain",
    ]
    if rerun_tasks:
        cmd.insert(2, "--rerun")
    return cmd


def run_experiment(output_path: Path, scenario: str, rerun_tasks: bool) -> dict[str, Any]:
    resolved = output_path.resolve()
    resolved.parent.mkdir(parents=True, exist_ok=True)
    cmd = build_gradle_command(resolved, scenario, rerun_tasks)
    env = dict(os.environ)
    env["SETTLEBOOK_EXPERIMENT_OUTPUT"] = str(resolved)
    proc = subprocess.run(cmd, cwd=REPO_ROOT / "backend", env=env, check=False)
    if proc.returncode != 0:
        raise RuntimeError(f"Experiment test failed with exit code {proc.returncode}")
    if not resolved.exists():
        raise FileNotFoundError(f"Expected experiment JSON not found: {resolved}")
    return json.loads(resolved.read_text(encoding="utf-8"))


def sync_report_artifacts(
    baseline_path: Path = DOCS_BASELINE_PATH,
    after_path: Path = DOCS_AFTER_PATH,
    report_path: Path = DOCS_REPORT_PATH,
    backend_dir: Path = BACKEND_EXP_DIR,
) -> None:
    before = json.loads(baseline_path.read_text(encoding="utf-8"))
    after = json.loads(after_path.read_text(encoding="utf-8"))
    before_text = canonical_json(before)
    after_text = canonical_json(after)
    report_text = render_report_markdown(before, after)

    baseline_path.parent.mkdir(parents=True, exist_ok=True)
    backend_dir.mkdir(parents=True, exist_ok=True)
    report_path.parent.mkdir(parents=True, exist_ok=True)

    baseline_path.write_text(before_text, encoding="utf-8")
    after_path.write_text(after_text, encoding="utf-8")
    (backend_dir / "baseline.json").write_text(before_text, encoding="utf-8")
    (backend_dir / "after.json").write_text(after_text, encoding="utf-8")
    report_path.write_text(report_text, encoding="utf-8")


def check_report_artifacts(
    baseline_path: Path = DOCS_BASELINE_PATH,
    after_path: Path = DOCS_AFTER_PATH,
    report_path: Path = DOCS_REPORT_PATH,
    backend_dir: Path = BACKEND_EXP_DIR,
) -> list[str]:
    errors: list[str] = []
    for p in (baseline_path, after_path, report_path, backend_dir / "baseline.json", backend_dir / "after.json"):
        if not p.is_file():
            errors.append(f"누락된 정본 파일: {p}")
    if errors:
        return errors
    before = json.loads(baseline_path.read_text(encoding="utf-8"))
    after = json.loads(after_path.read_text(encoding="utf-8"))
    if baseline_path.read_text(encoding="utf-8") != canonical_json(before):
        errors.append(f"정규화 불일치: {baseline_path}")
    if after_path.read_text(encoding="utf-8") != canonical_json(after):
        errors.append(f"정규화 불일치: {after_path}")
    if (backend_dir / "baseline.json").read_text(encoding="utf-8") != canonical_json(before):
        errors.append(f"백엔드 baseline.json 불일치: {backend_dir / 'baseline.json'}")
    if (backend_dir / "after.json").read_text(encoding="utf-8") != canonical_json(after):
        errors.append(f"백엔드 after.json 불일치: {backend_dir / 'after.json'}")
    if report_path.read_text(encoding="utf-8") != render_report_markdown(before, after):
        errors.append(f"마크다운 리포트 불일치: {report_path}")
    return errors


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--scenario", default="ALL", help="실행 시나리오 (ALL, C1, C2, C3, R1, R2, R3, R4)")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT, help="실험 결과 JSON 저장 경로")
    parser.add_argument("--no-rerun", action="store_true", help="Gradle --rerun 생략")
    parser.add_argument("--render", type=Path, help="저장된 JSON 파일만 표로 출력")
    parser.add_argument("--compare", nargs=2, type=Path, metavar=("BEFORE", "AFTER"), help="두 JSON 스냅샷을 전후 비교표로 출력")
    parser.add_argument("--generate-report", action="store_true", help="baseline/after JSON으로 마크다운 리포트와 백엔드 리소스를 동기화")
    parser.add_argument("--check-report", action="store_true", help="리포트·백엔드 리소스 정본 동기화 무결성 검증")
    args = parser.parse_args(argv)

    if args.generate_report:
        sync_report_artifacts()
        sys.stdout.write(f"[experiment-report] 동기화 완료: {DOCS_REPORT_PATH}\n")
        return 0
    if args.check_report:
        errors = check_report_artifacts()
        if errors:
            for err in errors:
                sys.stderr.write(f"[experiment-report-check] FAIL: {err}\n")
            return 1
        sys.stdout.write("[experiment-report-check] PASS: baseline/after JSON·백엔드 리소스·마크다운 리포트 1:1 일치\n")
        return 0
    if args.compare:
        before = json.loads(args.compare[0].read_text(encoding="utf-8"))
        after = json.loads(args.compare[1].read_text(encoding="utf-8"))
        sys.stdout.write(render_comparison(before, after))
        return 0
    if args.render:
        data = json.loads(args.render.read_text(encoding="utf-8"))
        sys.stdout.write(render_single(data))
        return 0

    data = run_experiment(args.output, scenario=args.scenario, rerun_tasks=not args.no_rerun)
    sys.stdout.write(f"Saved metrics ({args.scenario.upper()}): {args.output.resolve()}\n\n")
    sys.stdout.write(render_single(data))
    return 0


if __name__ == "__main__":
    sys.exit(main())
