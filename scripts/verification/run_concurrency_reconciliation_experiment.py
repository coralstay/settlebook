#!/usr/bin/env python3
# ---
# title: scripts/verification/run_concurrency_reconciliation_experiment
# description: '동시성 제어·3자 대사 실측 실험을 시나리오별로 재현 실행하고 기준선 대비 개선 리포트·백엔드 리소스를 동기화하는 CLI'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2027-01-02'
# ---
# [왜] 동시성 최적화와 2계층 외부 원천 3자 대사 수정 효과를 일회성 로그가 아니라 누구나 같은 명령으로
#   재현·비교하고, 마크다운 리포트와 백엔드 웹 콘솔 API가 동일한 실측 JSON 정본을 공유하도록 강제해야 한다.
# [동작] 입력: --scenario(ALL|C1..R4), --output(재현 실행), --render(표 출력), --compare BEFORE AFTER(전후 비교),
#   --generate-report(리포트·리소스 동기화), --check-report(정본 일치 검증) →
#   처리: Gradle ConcurrencyAndReconciliationExperimentTest 실행 및 중첩 JSON 지표 평탄화·렌더링 →
#   출력: JSON 결과 파일 저장, 표준출력 Markdown 표, docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md.
# [확인] python3 -m unittest scripts/verification/test_run_concurrency_reconciliation_experiment.py 및 make experiment/experiment-report-check로 검증한다.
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

REPO_ROOT = Path(__file__).resolve().parents[2]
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


def _nested(data: dict[str, Any], *keys: str, default: Any = "-") -> Any:
    cur: Any = data
    for key in keys:
        if not isinstance(cur, dict) or key not in cur:
            return default
        cur = cur[key]
    return cur


def render_four_axis_tradeoff_table(before: dict[str, Any], after: dict[str, Any]) -> str:
    b_c1_p95 = _nested(before, "expC1_webhookContention", "tieredProgressive", "freshP95Ms")
    a_c1_p95 = _nested(after, "expC1_webhookContention", "tieredProgressive", "freshP95Ms")
    a_c1_p50 = _nested(after, "expC1_webhookContention", "tieredProgressive", "freshP50Ms")
    a_c1_wall = _nested(after, "expC1_webhookContention", "tieredProgressive", "wallMs")
    a_c1_err = _nested(after, "expC1_webhookContention", "tieredProgressive", "errors")
    a_c1_roy = _nested(after, "expC1_webhookContention", "tieredProgressive", "royaltyFeeKrw")

    a_c1_flat_err = _nested(after, "expC1_webhookContention", "flatRate", "errors")
    a_c1_flat_roy = _nested(after, "expC1_webhookContention", "flatRate", "royaltyFeeKrw")
    b_c1_flat_dup50 = _nested(before, "expC1_webhookContention", "flatRate", "dupP50Ms")
    a_c1_flat_dup50 = _nested(after, "expC1_webhookContention", "flatRate", "dupP50Ms")
    b_c1_flat_dup95 = _nested(before, "expC1_webhookContention", "flatRate", "dupP95Ms")
    a_c1_flat_dup95 = _nested(after, "expC1_webhookContention", "flatRate", "dupP95Ms")
    b_c1_flat_fresh50 = _nested(before, "expC1_webhookContention", "flatRate", "freshP50Ms")
    a_c1_flat_fresh50 = _nested(after, "expC1_webhookContention", "flatRate", "freshP50Ms")
    b_c1_flat_fresh95 = _nested(before, "expC1_webhookContention", "flatRate", "freshP95Ms")
    a_c1_flat_fresh95 = _nested(after, "expC1_webhookContention", "flatRate", "freshP95Ms")
    b_c1_flat_wall = _nested(before, "expC1_webhookContention", "flatRate", "wallMs")
    a_c1_flat_wall = _nested(after, "expC1_webhookContention", "flatRate", "wallMs")
    a_c1_warmup = _nested(after, "expC1_webhookContention", "flatRate", "warmupRounds", default=0)
    a_c1_rounds = _nested(after, "expC1_webhookContention", "flatRate", "measuredRounds", default=1)

    flat_pairs = (
        ("dupP50", b_c1_flat_dup50, a_c1_flat_dup50),
        ("dupP95", b_c1_flat_dup95, a_c1_flat_dup95),
        ("freshP50", b_c1_flat_fresh50, a_c1_flat_fresh50),
        ("freshP95", b_c1_flat_fresh95, a_c1_flat_fresh95),
        ("wall", b_c1_flat_wall, a_c1_flat_wall),
    )
    numeric_pairs = [
        (lbl, bv, av)
        for lbl, bv, av in flat_pairs
        if isinstance(bv, (int, float)) and not isinstance(bv, bool) and isinstance(av, (int, float)) and not isinstance(av, bool)
    ]
    regressed_count = sum(1 for _lbl, bv, av in numeric_pairs if av > bv)
    improved_count = sum(1 for _lbl, bv, av in numeric_pairs if av < bv)
    flat_detail = (
        f"`dupP50` `{b_c1_flat_dup50} -> {a_c1_flat_dup50}`, "
        f"`dupP95` `{b_c1_flat_dup95} -> {a_c1_flat_dup95}`, "
        f"`freshP50` `{b_c1_flat_fresh50} -> {a_c1_flat_fresh50}`, "
        f"`freshP95` `{b_c1_flat_fresh95} -> {a_c1_flat_fresh95}`, "
        f"`wall` `{b_c1_flat_wall} -> {a_c1_flat_wall}ms`"
    )

    if numeric_pairs and regressed_count == len(numeric_pairs):
        c1_throughput = "중복 선차단 + 정액제 무잠금 분기 (단, 소표본 실측에서 정액제 5개 시간 지표 전원 악화 — 지연 개선 미입증)"
        c1_latency = f"누진 신규 `p95` `{b_c1_p95} -> {a_c1_p95}ms`; **정액제 5개 지표 전원 악화** ({flat_detail}, 소표본 참고)"
        c1_simplicity = "규칙 분기 추가 · 누진제 동일 매장 직렬화 잔존 · 정액제 무잠금 지연 개선 미입증"
    elif isinstance(a_c1_warmup, int) and a_c1_warmup > 0 and isinstance(a_c1_rounds, int) and a_c1_rounds > 1:
        c1_throughput = (
            f"중복 선차단 + 정액제 무잠금·월매출 조회 생략 "
            f"(동일 워밍업 `W={a_c1_warmup}·R={a_c1_rounds}` 대조에서 정액제 완료 `{a_c1_flat_wall}ms` vs 누진제 `{a_c1_wall}ms`)"
        )
        c1_latency = (
            f"동일 워밍업 대조 정액 vs 누진: `freshP50` `{a_c1_flat_fresh50}` vs `{a_c1_p50}ms`, "
            f"`freshP95` `{a_c1_flat_fresh95}` vs `{a_c1_p95}ms`, `wall` `{a_c1_flat_wall}` vs `{a_c1_wall}ms`; "
            f"구 콜드 기준선(`N=1`) 대비 정액 5지표 {improved_count}/5 단축 ({flat_detail})"
        )
        c1_simplicity = "규칙 분기 추가 · 누진제 동일 매장 직렬화 잔존 · 구 기준선은 콜드 `N=1` 조건이므로 동등 조건 대조는 동일 워밍업 정액 vs 누진 기준"
    else:
        c1_throughput = "중복 선차단 + 정액제 무잠금·월매출 조회 생략"
        c1_latency = f"누진 신규 `p95` `{b_c1_p95} -> {a_c1_p95}ms`; 정액 5지표 중 {improved_count}/5 단축 ({flat_detail})"
        c1_simplicity = "규칙 분기 추가 · 누진제 동일 매장 직렬화 잔존"

    b_c2_post = _nested(before, "expC2_singleVoucherAmplification", "erpPostCallsOnSuccess")
    a_c2_post = _nested(after, "expC2_singleVoucherAmplification", "erpPostCallsOnSuccess")
    b_c2_cb = _nested(before, "expC2_singleVoucherAmplification", "circuitBreakerStateAfterSingleVoucher")
    a_c2_cb = _nested(after, "expC2_singleVoucherAmplification", "circuitBreakerStateAfterSingleVoucher")

    a_c3_torn = _nested(after, "expC3_liveReconciliationInFlight", "tornReads")
    b_c3_fp = _nested(before, "expC3_liveReconciliationInFlight", "falsePositiveMismatchedOnFreshPending")
    a_c3_fp = _nested(after, "expC3_liveReconciliationInFlight", "falsePositiveMismatchedOnFreshPending")

    b_r4_post = _nested(before, "expR1_to_R4_reconciliationFaults", "R4_commitThenTimeoutRetry", "totalErpPostCalls")
    a_r4_post = _nested(after, "expR1_to_R4_reconciliationFaults", "R4_commitThenTimeoutRetry", "totalErpPostCalls")
    a_r4_get = _nested(after, "expR1_to_R4_reconciliationFaults", "R4_commitThenTimeoutRetry", "totalErpGetProbes")

    r_keys = (
        "R1_silentWebhookDrop_1of5Missing",
        "R2_erpManualDeleteAndOrphan",
        "R3_offsettingSumZeroKeyDivergence",
    )
    b_r_det = sum(
        1 for k in r_keys if _nested(before, "expR1_to_R4_reconciliationFaults", k, "detectedByTier2External", default=False) is True
    )
    a_r_det = sum(
        1 for k in r_keys if _nested(after, "expR1_to_R4_reconciliationFaults", k, "detectedByTier2External", default=False) is True
    )

    lines = [
        "| 락 · 격리 지점 (시나리오) | 1. 일관성 (`Consistency`) | 2. 처리량 (`Throughput`) | 3. 지연 시간 (`Latency`) | 4. 단순성 (`Simplicity` · 대가) |",
        "| :--- | :--- | :--- | :--- | :--- |",
        (
            f"| 매장 정산 쓰기 락 (`C1`) | 오류 누진 `{a_c1_err}`·정액 `{a_c1_flat_err}`건 · 로열티 누진 `{a_c1_roy}` / 정액 `{a_c1_flat_roy} KRW` (쓰기 스큐 `0`) "
            f"| {c1_throughput} "
            f"| {c1_latency} "
            f"| {c1_simplicity} |"
        ),
        f"| 전표 외부 전송 락 (`C2 · R4`) | 504 재시도 중복 `POST` `{b_r4_post} -> {a_r4_post}`회 (`GET` `{a_r4_get}`회) | 8스레드 `POST` `{b_c2_post} -> {a_c2_post}`회 · 차단기 `{b_c2_cb} -> {a_c2_cb}` | 외부 `HTTP` 중 DB 커넥션 미점유 · 재시도 시 `GET` 1회 추가 | 단일 JVM 메모리 한정 (다중 파드 시 DB 락·외부 멱등 키 위임) |",
        f"| 3자 대사 읽기 격리 (`C3`) | 찢어진 읽기 `{a_c3_torn}`건 · 단일 시점 스냅샷 보장 | 쓰기 비차단 · 중복 대사 즉시 `409` 거절 | 진행 중 거짓 경보 `{b_c3_fp} -> {a_c3_fp}`건 억제 | 스냅샷 고정 시점(`set_config`) 및 5분 유예 운영 관리 |",
        f"| 2계층 외부 원천 대사 (`R1~R3`) | 유실·삭제/고아·상쇄 `{b_r_det}/3 -> {a_r_det}/3` 탐지 | 주문 수집 트랜잭션과 분리 실행 | 트랜잭션 밖 외부 `GET` 조회 왕복 추가 | 2단계 커밋 대신 사후 키 차집합 대사로 복잡도 상한 고정 |",
    ]
    return "\n".join(lines) + "\n"


def render_report_markdown(before: dict[str, Any], after: dict[str, Any]) -> str:
    four_axis_table = render_four_axis_tradeoff_table(before, after).strip()
    comparison_table = render_comparison(before, after).strip()
    lines = [
        "---",
        "title: Settlebook 동시성 및 3자 대사 실측 리포트",
        "description: '트레이드오프 4축(일관성·처리량·지연 시간·단순성) 기준 동시성 제어·3자 대사 기준선(Before) 대비 개선 후(After) 실측 비교 보고서'",
        "authors: [coralstay]",
        "license: Apache-2.0",
        "status: draft",
        "created_date: '2026-12-17'",
        "updated_date: '2027-01-02'",
        "---",
        "",
        "# Settlebook 동시성 · 3자 대사 실측 리포트 (트레이드오프 4축 기준)",
        "",
        "> 이 문서는 `docs/reports/experiments/baseline.json`과 `docs/reports/experiments/after.json`의 실측 JSON 스냅샷만 기계적으로 파싱해 `scripts/verification/run_concurrency_reconciliation_experiment.py --generate-report`로 생성합니다. 웹 콘솔(`/reconciliation` 실험 탭) 역시 동일한 정본 JSON을 읽어 트레이드오프 4축 기준으로 표시합니다.",
        "",
        "## 1. 트레이드오프 4축 요약표 (일관성 · 처리량 · 지연 시간 · 단순성)",
        "",
        four_axis_table,
        "",
        "## 2. 재현 가능한 실행 명령어",
        "",
        "```bash",
        "# 전체 실험(C1~C3, R1~R4) 재현 실행 및 표 출력",
        "make experiment",
        "",
        "# 단일 시나리오만 선택 실행 (C1, C2, C3, R1, R2, R3, R4)",
        "make experiment SCENARIO=C2",
        "make experiment SCENARIO=R4",
        "",
        "# 커밋된 기준선(Before) 대비 개선 후(After) 4축 및 원시 지표 비교표 출력",
        "make experiment-compare BEFORE=docs/reports/experiments/baseline.json AFTER=docs/reports/experiments/after.json",
        "",
        "# 마크다운 리포트와 백엔드 웹 콘솔 정본 JSON 동기화 검증",
        "make experiment-report-check",
        "```",
        "",
        "## 3. 기준선(Before) 대비 개선 후(After) 세부 실측 지표",
        "",
        comparison_table,
        "",
        "## 4. 해결되지 않는 구조적 한계와 트레이드오프",
        "",
        "동시성 문제에는 일관성·처리량·지연 시간·단순성을 동시에 만족하는 은탄환이 없으며, 아래 다섯 가지 경계는 의도적으로 인지·격리해야 합니다.",
        "",
        "1. **단일 자바 가상 머신 프로세스 메모리 경계**: `Single-Flight (단일 비행 병합)`은 동일 인스턴스 내부 스레드만 합칩니다. 수평 확장된 다중 인스턴스 간 동시 실행은 데이터베이스 행 수준 잠금과 외부 전사적 자원 관리 시스템의 멱등성 키에 의존합니다.",
        "2. **순차 의존 계산의 본질적 직렬화 비용**: 누진 로열티(`TIERED_PROGRESSIVE`)는 직전 누적 매출액에 의존하므로 동일 테넌트·동일 월 신규 주문이 몰릴 때 직렬화 대기 자체를 없앨 수 없습니다.",
        "3. **네트워크 분할과 두 장군 문제 (`Two Generals' Problem`)**: `Read-Before-Retry (재시도 전 선조회)`는 커밋 후 시간 초과 중복 전송을 크게 줄이지만, 선조회(`GET`)와 실제 전송(`POST`) 사이의 네트워크 분할 경합을 이론적으로 `0`으로 만들지는 못합니다.",
        "4. **독립 시스템 간 2단계 커밋 불가**: 배달 플랫폼·Settlebook·외부 회계 시스템은 독립 저장소이므로 실시간 원자적 일관성 대신 불변 복식부기 원장 + 멱등성 키 + 2계층 외부 원천 사후 차집합 대사 및 보정으로 복구 시간을 최소화합니다.",
        "5. **인프로세스 관찰자 효과 및 기준선 조건 차이 (방법론적 경계)**: 현행 `after.json`의 `C1`은 JVM·HikariCP·PostgreSQL 콜드 스타트와 실행 순서 편향을 제거하기 위해 워밍업 `2`회 후 정액제·누진제를 교차 순서로 `5`회 반복(신규 `20`건·중복 `60`건 표본)했고, 정액제 경로에서 불필요한 월 누적 매출 `SUM` 조회를 제거했습니다. 반면 과거 커밋된 `baseline.json`은 워밍업 없는 콜드 `N=1` 조건으로 기록되었으므로, 정액제 무잠금 경로의 공정한 지연 대조는 동일 워밍업 실행 내부의 `flatRate` 대 `tieredProgressive` 비교를 기준으로 삼습니다. 결정론적 불변식(오류 `0`건·로열티 합계·호출 횟수·차단기 상태·찢어진 읽기·거짓 경보·외부 탐지)을 1급 판정 기준으로 유지하며, 운영 네트워크 꼬리 지연 검증은 외부 독립 부하 생성기(k6·Prometheus)로 분리합니다.",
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
        sys.stdout.write("### 트레이드오프 4축 요약표\n\n")
        sys.stdout.write(render_four_axis_tradeoff_table(before, after))
        sys.stdout.write("\n### 세부 지표 비교\n\n")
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
