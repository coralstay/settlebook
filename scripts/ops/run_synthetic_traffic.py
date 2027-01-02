#!/usr/bin/env python3
# ---
# title: scripts/ops/run_synthetic_traffic
# description: '실제 외부 트래픽이 없는 Cloud Run 서버리스 운영 환경에 안전한 합성 업무 패킷(정기 하트비트·카나리 모수 충전·회계 ERP 503 장애 훈련 및 자동 복구)을 주입·검증하는 표준 라이브러리 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-20'
# updated_date: '2027-01-02'
# ---
# [왜] 실제 고객·배달 플랫폼 패킷이 없는 서버리스(min_instance_count=0) 운영 환경에서는 Cloud Monitoring 경보·대시보드와
#   카나리 워치독(deploy/rollout.json 최소 표본 15/10건), 회계 전사적 자원 관리(ERP) 회로 차단기 및 3자 대사 복구 경로가
#   실전 검증되지 않는다. 월 $10 비용 가드레일과 db-f1-micro 20 GB 디스크 한계를 지키면서 실제 업무 패킷을 안전하게 주입해야 한다.
# [동작] 입력: --mode(heartbeat|canary-fill|chaos-drill|retention-maintenance), --target-url(settlebook-web Cloud Run 호스트 화이트리스트),
#   --read-requests(1..200, 기본 200), --write-orders(1..10), --baseline-url(선택 대조군 주소), --skip-baseline-prewarm, --allow-chaos, --dry-run →
#   처리: canary-fill에서 canary--- 대상 실행 시 stable--- 대조군을 먼저 읽기 전용으로 선예열·동등 표본 충전한 뒤 본 시나리오(콜드 스타트 워밍업,
#   배민·쿠팡이츠 HMAC-SHA256 서명 웹훅, 중복 멱등성, 취소 역분개, 시뮬레이터 3계층 경유 발송, 원장 키셋 조회, 3자 대사 MATCHED 검증,
#   chaos-drill 시 PUT /sim/chaos 503 주입→회로 차단기 OPEN 확인→finally DELETE /sim/chaos·일괄 재전송 복구)를 실행 →
#   출력: 대조군 선예열 및 단계별 지연(p50·p95)·오류율·복구 판정을 담은 JSON 및 마크다운 요약과 종료 코드(0=PASS, 1=FAIL).
# [확인] python3 -m unittest scripts/ops/test_run_synthetic_traffic.py -v, --dry-run 오프라인 검증,
#   및 GitHub Actions synthetic-traffic.yml 원격 라이브 실행으로 검증한다.
# [한계] 시연 프로필(SPRING_PROFILES_ACTIVE=serverless,demo)의 CHICKEN_KING 테넌트와 시뮬레이터(/sim/*)를 대상으로 하므로
#   향후 실고객 prod 프로필 전환 및 /sim 비활성화 시 별도 전용 스테이징 테넌트·인증 수단으로 교체해야 한다.
"""Settlebook Cloud Run 서버리스 합성 업무 트래픽 및 장애 훈련 실행기 (표준 라이브러리 전용)."""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import hmac
import json
import math
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Protocol, Sequence, Tuple

DEFAULT_TARGET_URL = "https://settlebook-web-nwdgfa6bwq-du.a.run.app"
DEFAULT_TENANT_CODE = "CHICKEN_KING"
DEFAULT_ADMIN_EMAIL = "admin@settlebook.dev"
DEFAULT_ADMIN_PASSWORD = "Settlebook!2026"
DEFAULT_BAEMIN_SECRET = "dev-baemin-hmac-secret"
DEFAULT_COUPANG_SECRET = "dev-coupang-hmac-secret"

# SSRF prevention: only official settlebook-web Cloud Run hosts (or canary/green revision tag URLs)
ALLOWED_CLOUDRUN_HOST_RE = re.compile(
    r"^(?:[a-z0-9-]+---)?settlebook-web-[a-z0-9-]+\.(?:a\.run\.app|asia-northeast3\.run\.app)$"
)
LOCAL_HOSTS = {"localhost", "127.0.0.1"}

DEFAULT_CANARY_READ_REQUESTS = 200
MAX_CANARY_READ_REQUESTS = 200
MAX_CANARY_WRITE_ORDERS = 10
MAX_CHAOS_ORDERS = 8
WARMUP_TIMEOUT_SECONDS = 60.0
REQUEST_TIMEOUT_SECONDS = 25.0
WARMUP_MAX_ATTEMPTS = 3
WARMUP_RETRY_SLEEP_SECONDS = 3.0

# Matches deploy/rollout.json steady-state thresholds
CANARY_MAX_ERROR_RATE = 0.02
CANARY_MAX_P95_MS = 4000.0


@dataclass(frozen=True)
class HttpResponse:
    status: int
    body: str
    latency_ms: float
    error: str = ""

    def json(self) -> Any:
        if not self.body.strip():
            return None
        return json.loads(self.body)


class HttpTransport(Protocol):
    def request(
        self,
        method: str,
        url: str,
        *,
        headers: Optional[Dict[str, str]] = None,
        body: Optional[bytes] = None,
        timeout: float = REQUEST_TIMEOUT_SECONDS,
    ) -> HttpResponse: ...


class UrllibHttpTransport:
    """Standard-library urllib HTTP/HTTPS transport measuring wall-clock latency."""

    def __init__(self, user_agent: str = "settlebook-synthetic-traffic/1.0") -> None:
        self._user_agent = user_agent

    def request(
        self,
        method: str,
        url: str,
        *,
        headers: Optional[Dict[str, str]] = None,
        body: Optional[bytes] = None,
        timeout: float = REQUEST_TIMEOUT_SECONDS,
    ) -> HttpResponse:
        req_headers = {"User-Agent": self._user_agent}
        if headers:
            req_headers.update(headers)
        req = urllib.request.Request(url, data=body, headers=req_headers, method=method.upper())
        start = time.perf_counter()
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
                latency_ms = round((time.perf_counter() - start) * 1000.0, 1)
                return HttpResponse(status=int(resp.status), body=raw, latency_ms=latency_ms)
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace") if exc.fp is not None else ""
            latency_ms = round((time.perf_counter() - start) * 1000.0, 1)
            return HttpResponse(status=int(exc.code), body=raw, latency_ms=latency_ms, error=f"HTTP {exc.code}")
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            latency_ms = round((time.perf_counter() - start) * 1000.0, 1)
            return HttpResponse(status=0, body="", latency_ms=latency_ms, error=str(exc))


# ---------------------------------------------------------------------------
# Functional Core: pure validation, payload signing, latency stats & reporting
# ---------------------------------------------------------------------------


def validate_target_url(raw_url: str, *, allow_local: bool = False) -> str:
    cleaned = raw_url.strip().rstrip("/")
    parsed = urllib.parse.urlparse(cleaned)
    host = (parsed.hostname or "").lower()
    if not host:
        raise ValueError(f"Invalid target URL (missing host): {raw_url!r}")
    if parsed.path not in ("", "/"):
        raise ValueError(f"Target URL must be an origin without path: {raw_url!r}")
    if allow_local and host in LOCAL_HOSTS and parsed.scheme in ("http", "https"):
        return cleaned
    if parsed.scheme != "https":
        raise ValueError(f"Target URL must use https:// (got {parsed.scheme!r})")
    if not ALLOWED_CLOUDRUN_HOST_RE.match(host):
        raise ValueError(
            f"Target host {host!r} is not an allowed settlebook-web Cloud Run host "
            "(SSRF guardrail)"
        )
    return cleaned


def derive_stable_baseline_url(target_url: str) -> Optional[str]:
    """Derive paired stable--- Cloud Run URL when targeting a canary--- revision tag."""
    parsed = urllib.parse.urlparse(target_url)
    host = (parsed.hostname or "").lower()
    if parsed.scheme != "https" or not host.startswith("canary---"):
        return None
    baseline_host = "stable---" + host[len("canary---") :]
    return validate_target_url(f"https://{baseline_host}")


def resolve_canary_baseline_url(
    target_url: str,
    *,
    baseline_url: str = "",
    skip_baseline_prewarm: bool = False,
    allow_local: bool = False,
) -> Optional[str]:
    """Resolve symmetric stable--- baseline URL to pre-warm before canary-fill execution."""
    if skip_baseline_prewarm:
        return None
    if baseline_url.strip():
        validated = validate_target_url(baseline_url, allow_local=allow_local)
        return None if validated == target_url else validated
    return derive_stable_baseline_url(target_url)


def sign_webhook(secret: str, timestamp: int, payload_bytes: bytes) -> str:
    mac = hmac.new(secret.encode("utf-8"), digestmod=hashlib.sha256)
    mac.update(f"{timestamp}.".encode("utf-8"))
    mac.update(payload_bytes)
    return f"v1={mac.hexdigest()}"


def build_baemin_payload(
    *,
    event_id: str,
    order_no: str,
    event_type: str,
    store_code: str,
    ordered_at_iso: str,
    food_amount: int = 28000,
    delivery_tip: int = 3000,
    baemin_coupon: int = 1000,
    brand_coupon: int = 500,
    store_coupon: int = 500,
    shared_promo_coupon: int = 0,
    vat_exempt_amount: int = 0,
) -> bytes:
    payload = {
        "eventId": event_id,
        "eventType": event_type,
        "storeCode": store_code,
        "orderNo": order_no,
        "orderedAt": ordered_at_iso,
        "amounts": {
            "foodAmount": food_amount,
            "deliveryTip": delivery_tip,
            "baeminCoupon": baemin_coupon,
            "brandCoupon": brand_coupon,
            "storeCoupon": store_coupon,
            "sharedPromoCoupon": shared_promo_coupon,
            "vatExemptAmount": vat_exempt_amount,
        },
    }
    return json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def build_coupang_payload(
    *,
    event_id: str,
    order_id: str,
    action: str,
    store_code: str,
    created_at_epoch_ms: int,
    gross_krw: int = 32000,
    rider_fee_krw: int = 3500,
    platform_coupon_krw: int = 1500,
    brand_coupon_krw: int = 500,
    store_coupon_krw: int = 500,
    promo_shared_krw: int = 0,
    tax_free_krw: int = 0,
) -> bytes:
    payload = {
        "event_id": event_id,
        "action": action,
        "merchant_store_id": store_code,
        "order_id": order_id,
        "created_at_epoch_ms": created_at_epoch_ms,
        "gross_krw": gross_krw,
        "rider_fee_krw": rider_fee_krw,
        "platform_coupon_krw": platform_coupon_krw,
        "brand_coupon_krw": brand_coupon_krw,
        "store_coupon_krw": store_coupon_krw,
        "promo_shared_krw": promo_shared_krw,
        "tax_free_krw": tax_free_krw,
    }
    return json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def build_simulator_dispatch_body(
    *,
    platform_code: str,
    tenant_code: str,
    webhook_secret: str,
    store_code: str,
    event_id: str,
    order_id: str,
    event_type: str,
    ordered_at_iso: str,
    gross_amount_krw: int = 32000,
    delivery_fee_krw: int = 3500,
    platform_coupon_krw: int = 1500,
    hq_coupon_krw: int = 500,
    store_coupon_krw: int = 500,
    shared_promo_coupon_krw: int = 0,
    vat_exempt_krw: int = 0,
    duplicate_count: int = 1,
) -> bytes:
    payload = {
        "platformCode": platform_code,
        "tenantCode": tenant_code,
        "webhookSecret": webhook_secret,
        "storeCode": store_code,
        "eventId": event_id,
        "orderId": order_id,
        "eventType": event_type,
        "orderedAt": ordered_at_iso,
        "grossAmountKrw": gross_amount_krw,
        "deliveryFeeKrw": delivery_fee_krw,
        "platformCouponKrw": platform_coupon_krw,
        "hqCouponKrw": hq_coupon_krw,
        "storeCouponKrw": store_coupon_krw,
        "sharedPromoCouponKrw": shared_promo_coupon_krw,
        "vatExemptKrw": vat_exempt_krw,
        "duplicateCount": duplicate_count,
    }
    return json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def percentile(values: Sequence[float], pct: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    idx = max(0, min(len(ordered) - 1, math.ceil((pct / 100.0) * len(ordered)) - 1))
    return round(float(ordered[idx]), 1)


def summarize_latencies(values: Sequence[float]) -> Dict[str, Any]:
    if not values:
        return {"count": 0, "min_ms": 0.0, "p50_ms": 0.0, "p95_ms": 0.0, "max_ms": 0.0, "avg_ms": 0.0}
    return {
        "count": len(values),
        "min_ms": round(float(min(values)), 1),
        "p50_ms": percentile(values, 50.0),
        "p95_ms": percentile(values, 95.0),
        "max_ms": round(float(max(values)), 1),
        "avg_ms": round(float(sum(values) / len(values)), 1),
    }


def evaluate_canary_fill_gate(
    *,
    total_requests: int,
    failed_requests: int,
    post_warmup_p95_ms: float,
    max_error_rate: float = CANARY_MAX_ERROR_RATE,
    max_p95_ms: float = CANARY_MAX_P95_MS,
) -> Dict[str, Any]:
    error_rate = (failed_requests / total_requests) if total_requests > 0 else 1.0
    reasons: List[str] = []
    if total_requests < 15:
        reasons.append(f"total_requests={total_requests} < 15 (deploy/rollout.json min_canary_requests)")
    if error_rate > max_error_rate:
        reasons.append(f"error_rate={error_rate:.4f} > {max_error_rate:.4f}")
    if post_warmup_p95_ms > max_p95_ms:
        reasons.append(f"post_warmup_p95_ms={post_warmup_p95_ms:.1f} > {max_p95_ms:.1f}")
    return {
        "passed": len(reasons) == 0,
        "total_requests": total_requests,
        "failed_requests": failed_requests,
        "error_rate": round(error_rate, 4),
        "post_warmup_p95_ms": round(post_warmup_p95_ms, 1),
        "reasons": reasons,
    }


def build_dry_run_plan(
    *,
    mode: str,
    target_url: str,
    read_requests: int,
    write_orders: int,
    allow_chaos: bool,
    baseline_url: Optional[str] = None,
) -> Dict[str, Any]:
    canary_steps: List[str] = []
    if baseline_url:
        canary_steps.append(
            f"baseline_prewarm({baseline_url}: warmup + {read_requests} read-only samples before canary)"
        )
    canary_steps.extend(
        [
            "warmup(GET /, GET /v3/api-docs, GET /sim/chaos, POST /api/v1/auth/login)",
            f"bounded_writes({write_orders} alternating BAEMIN_SIM/COUPANG_EATS_SIM webhooks)",
            f"read_sample_fill({read_requests} requests across /, /v3/api-docs, /sim/chaos, reports, circuit-breaker)",
            "reconcile(POST /api/v1/reconciliations/run -> MATCHED, discrepancyKrw=0)",
            "evaluate_canary_fill_gate(error_rate<=0.02, p95<=4000ms)",
        ]
    )
    planned_steps: Dict[str, List[str]] = {
        "heartbeat": [
            "warmup(GET /, GET /v3/api-docs, GET /sim/chaos, POST /api/v1/auth/login)",
            "baemin_order_completed(POST /webhooks/baemin_sim/events -> 202 PROCESSED)",
            "baemin_duplicate_idempotency(POST /webhooks/baemin_sim/events -> 202 DUPLICATE_IGNORED)",
            "simulator_coupang_dispatch(POST /sim/delivery/dispatch duplicateCount=2 -> [202, 202])",
            "baemin_cancel_reversal(ORDER_COMPLETED -> ORDER_CANCELLED -> 202 REVERSED)",
            "read_reports_and_vouchers(stores, ledgers keyset, daily-settlements, vouchers, circuit-breaker)",
            "reconcile(POST /api/v1/reconciliations/run -> MATCHED, discrepancyKrw=0)",
        ],
        "canary-fill": canary_steps,
        "chaos-drill": [
            "warmup_and_precheck(circuit-breaker CLOSED, chaos NONE)",
            "inject_erp_503(PUT /sim/chaos erpFailureMode=HTTP_503 failNextCount=16)",
            f"trip_circuit_breaker(up to {MAX_CHAOS_ORDERS} sequential BAEMIN_SIM webhooks -> state=OPEN + CallNotPermitted logs)",
            "verify_outage_detection(POST /api/v1/reconciliations/run -> MISMATCHED)",
            "finally_reset_chaos(DELETE /sim/chaos -> erpFailureMode=NONE)",
            "wait_half_open_and_replay(poll circuit-breaker != OPEN -> POST /api/v1/vouchers/replay-failed)",
            "verify_full_recovery(circuit-breaker CLOSED, FAILED=0, DEAD_LETTER=0, reconciliation MATCHED)",
        ],
        "retention-maintenance": [
            "warmup(GET /, GET /v3/api-docs, GET /sim/chaos, POST /api/v1/auth/login)",
            "trigger_retention_purge(POST /api/v1/admin/maintenance/retention -> 200 OK, stepErrors=[], missingUpcomingPartitions=[])",
        ],
    }
    plan: Dict[str, Any] = {
        "schema_version": 1,
        "status": "DRY_RUN",
        "mode": mode,
        "target_url": target_url,
        "allow_chaos": allow_chaos,
        "bounds": {
            "read_requests": read_requests,
            "write_orders": write_orders,
            "max_canary_read_requests": MAX_CANARY_READ_REQUESTS,
            "max_canary_write_orders": MAX_CANARY_WRITE_ORDERS,
            "max_chaos_orders": MAX_CHAOS_ORDERS,
        },
        "planned_steps": planned_steps[mode],
    }
    if baseline_url:
        plan["baseline_url"] = baseline_url
    return plan


def render_markdown_summary(report: Dict[str, Any]) -> str:
    lines: List[str] = [
        f"## Settlebook 합성 트래픽 실행 결과 (`{report.get('mode')}`)",
        "",
        f"- **최종 판정**: **`{report.get('status')}`**",
        f"- **실행 시각 (UTC)**: `{report.get('executed_at_utc', '-')}`",
        f"- **대상 주소**: `{report.get('target_url', '-')}`",
        f"- **실행 식별자**: `{report.get('run_id', '-')}`",
    ]
    if report.get("business_date"):
        lines.append(f"- **검증 영업일**: `{report['business_date']}`")
    stats = report.get("post_warmup_latency_ms") or {}
    if stats.get("count"):
        lines.append(
            f"- **워밍업 이후 지연 (`{stats['count']}`건)**: "
            f"`p50={stats['p50_ms']}ms`, `p95={stats['p95_ms']}ms`, `max={stats['max_ms']}ms`, `avg={stats['avg_ms']}ms`"
        )
    if report.get("reconciliation"):
        recon = report["reconciliation"]
        lines.append(
            f"- **최종 3자 대사**: `{recon.get('status')}` "
            f"(차액 `{recon.get('discrepancyKrw')} KRW`, 플랫폼 `{recon.get('platformTotalKrw')}`, "
            f"원장 `{recon.get('ledgerTotalKrw')}`, 전표 `{recon.get('erpVoucherTotalKrw')}`)"
        )
    if report.get("chaos_drill"):
        cd = report["chaos_drill"]
        lines.extend(
            [
                "",
                "### 장애 훈련 상세 (회계 ERP HTTP 503 → 회로 차단기 개방 → 복구)",
                f"- 장애 주입 주문 수: `{cd.get('chaos_orders_sent')}`건",
                f"- 회로 차단기 개방 탐지: `{cd.get('circuit_breaker_opened')}` "
                f"(관측 상태 `{cd.get('peak_circuit_breaker', {}).get('state')}`, "
                f"`notPermittedCalls={cd.get('peak_circuit_breaker', {}).get('notPermittedCalls')}`)",
                f"- 장애 중 실패 전표 수: `{cd.get('failed_vouchers_during_chaos')}`건 / "
                f"장애 중 3자 대사 상태: `{cd.get('outage_reconciliation_status')}`",
                f"- `DELETE /sim/chaos` 원복 확인: `{cd.get('chaos_reset_verified')}`",
                f"- 일괄 재전송 복구 건수: `{cd.get('replayed_vouchers_count')}`건 / "
                f"최종 회로 차단기 상태: `{cd.get('final_circuit_breaker', {}).get('state')}`",
            ]
        )
    if report.get("baseline_prewarm"):
        bp = report["baseline_prewarm"]
        bp_lat = bp.get("post_warmup_latency_ms") or {}
        lines.append(
            f"- **대조군 선예열 (`{bp.get('baseline_url')}`)**: `{bp.get('status')}` "
            f"(읽기 `{bp.get('total_requests')}`건, 실패 `{bp.get('failed_requests')}`건, "
            f"`p50={bp_lat.get('p50_ms', 0.0)}ms`, `p95={bp_lat.get('p95_ms', 0.0)}ms`)"
        )
    if report.get("canary_gate"):
        gate = report["canary_gate"]
        lines.append(
            f"- **카나리 표본 게이트**: `passed={gate.get('passed')}` "
            f"(요청 `{gate.get('total_requests')}`건, 실패 `{gate.get('failed_requests')}`건, "
            f"오류율 `{gate.get('error_rate')}`, `p95={gate.get('post_warmup_p95_ms')}ms`)"
        )
    if report.get("retention"):
        ret = report["retention"]
        lines.append(
            f"- **서버리스 보존 정리**: 만료 토큰 삭제 `{ret.get('purgedExpiredRefreshTokens')}`건, "
            f"완료 아웃박스 삭제 `{ret.get('purgedPublishedOutboxEvents')}`건, "
            f"향후 3개월 누락 파티션 `{len(ret.get('missingUpcomingPartitions') or [])}`건, "
            f"단계 오류 `{len(ret.get('stepErrors') or [])}`건"
        )

    failures = report.get("failures") or []
    if failures:
        lines.extend(["", "### 실패 사유"])
        for reason in failures:
            lines.append(f"- {reason}")

    steps = report.get("steps") or []
    if steps:
        lines.extend(
            [
                "",
                "| 단계 | 상태 | HTTP | 지연 (ms) | 상세 |",
                "| :--- | :---: | :---: | ---: | :--- |",
            ]
        )
        for step in steps[:40]:
            detail = str(step.get("detail") or "").replace("|", "/")
            lines.append(
                f"| `{step['name']}` | `{step['ok']}` | `{step['status']}` | "
                f"`{step['latency_ms']}` | {detail} |"
            )
        if len(steps) > 40:
            lines.append(f"\n_총 {len(steps)}단계 중 상위 40개만 표시함._")

    lines.append("")
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# Imperative Shell: HTTP execution, scenario orchestration & guaranteed cleanup
# ---------------------------------------------------------------------------


@dataclass(frozen=True)
class TrafficConfig:
    mode: str
    target_url: str
    tenant_code: str = DEFAULT_TENANT_CODE
    admin_email: str = DEFAULT_ADMIN_EMAIL
    admin_password: str = DEFAULT_ADMIN_PASSWORD
    baemin_secret: str = DEFAULT_BAEMIN_SECRET
    coupang_secret: str = DEFAULT_COUPANG_SECRET
    read_requests: int = DEFAULT_CANARY_READ_REQUESTS
    write_orders: int = 4
    baseline_url: str = ""
    skip_baseline_prewarm: bool = False
    allow_local: bool = False
    allow_chaos: bool = False
    warmup_timeout: float = WARMUP_TIMEOUT_SECONDS
    request_timeout: float = REQUEST_TIMEOUT_SECONDS
    warmup_retry_sleep: float = WARMUP_RETRY_SLEEP_SECONDS
    cb_poll_interval: float = 3.0
    cb_recovery_timeout: float = 50.0


class ScenarioRecorder:
    def __init__(self) -> None:
        self.steps: List[Dict[str, Any]] = []
        self.post_warmup_latencies: List[float] = []
        self.failures: List[str] = []

    def record(
        self,
        name: str,
        resp: HttpResponse,
        *,
        ok: bool,
        detail: str = "",
        is_warmup: bool = False,
    ) -> None:
        self.steps.append(
            {
                "name": name,
                "ok": "PASS" if ok else "FAIL",
                "status": resp.status,
                "latency_ms": resp.latency_ms,
                "detail": detail or resp.error,
            }
        )
        if not is_warmup and resp.latency_ms > 0:
            self.post_warmup_latencies.append(resp.latency_ms)
        if not ok:
            self.failures.append(f"{name}: status={resp.status} detail={detail or resp.error}")


def _request_with_coldstart_retry(
    transport: HttpTransport,
    method: str,
    url: str,
    *,
    headers: Optional[Dict[str, str]] = None,
    body: Optional[bytes] = None,
    expected_status: int = 200,
    timeout: float = WARMUP_TIMEOUT_SECONDS,
    retry_sleep: float = WARMUP_RETRY_SLEEP_SECONDS,
    sleep_fn: Callable[[float], None] = time.sleep,
) -> HttpResponse:
    last_resp = HttpResponse(status=0, body="", latency_ms=0.0, error="no attempts")
    for attempt in range(1, WARMUP_MAX_ATTEMPTS + 1):
        last_resp = transport.request(method, url, headers=headers, body=body, timeout=timeout)
        if last_resp.status == expected_status:
            return last_resp
        transient = last_resp.status in (0, 502, 503, 504)
        if not transient or attempt == WARMUP_MAX_ATTEMPTS:
            return last_resp
        sleep_fn(retry_sleep)
    return last_resp


def _warmup_and_login(
    transport: HttpTransport,
    cfg: TrafficConfig,
    rec: ScenarioRecorder,
    *,
    sleep_fn: Callable[[float], None] = time.sleep,
) -> Tuple[str, Dict[str, Any]]:
    for name, path in (
        ("warmup_web_root", "/"),
        ("warmup_api_openapi", "/v3/api-docs"),
    ):
        resp = _request_with_coldstart_retry(
            transport,
            "GET",
            f"{cfg.target_url}{path}",
            timeout=cfg.warmup_timeout,
            retry_sleep=cfg.warmup_retry_sleep,
            sleep_fn=sleep_fn,
        )
        rec.record(name, resp, ok=(resp.status == 200), detail=path, is_warmup=True)

    chaos_resp = _request_with_coldstart_retry(
        transport,
        "GET",
        f"{cfg.target_url}/sim/chaos",
        timeout=cfg.warmup_timeout,
        retry_sleep=cfg.warmup_retry_sleep,
        sleep_fn=sleep_fn,
    )
    chaos_state: Dict[str, Any] = {}
    chaos_ok = False
    if chaos_resp.status == 200:
        try:
            parsed = chaos_resp.json()
            if isinstance(parsed, dict):
                chaos_state = parsed
                chaos_ok = parsed.get("erpFailureMode") == "NONE" and int(parsed.get("latencyMs", 0)) == 0
        except (ValueError, TypeError):
            chaos_ok = False
    rec.record(
        "warmup_sim_chaos_clean",
        chaos_resp,
        ok=chaos_ok,
        detail=f"erpFailureMode={chaos_state.get('erpFailureMode')} latencyMs={chaos_state.get('latencyMs')}",
        is_warmup=True,
    )

    login_body = json.dumps({"email": cfg.admin_email, "password": cfg.admin_password}).encode("utf-8")
    login_resp = _request_with_coldstart_retry(
        transport,
        "POST",
        f"{cfg.target_url}/api/v1/auth/login",
        headers={"Content-Type": "application/json"},
        body=login_body,
        timeout=cfg.warmup_timeout,
        retry_sleep=cfg.warmup_retry_sleep,
        sleep_fn=sleep_fn,
    )
    token = ""
    if login_resp.status == 200:
        try:
            parsed = login_resp.json()
            if isinstance(parsed, dict) and parsed.get("accessToken"):
                token = str(parsed["accessToken"])
        except (ValueError, TypeError):
            token = ""
    rec.record(
        "warmup_auth_login",
        login_resp,
        ok=bool(token),
        detail="accessToken issued" if token else "missing accessToken",
        is_warmup=True,
    )
    return token, chaos_state


def _send_signed_webhook(
    transport: HttpTransport,
    cfg: TrafficConfig,
    *,
    platform_path: str,
    secret: str,
    payload: bytes,
    now_epoch_fn: Callable[[], int] = lambda: int(time.time()),
) -> HttpResponse:
    ts = now_epoch_fn()
    sig = sign_webhook(secret, ts, payload)
    return transport.request(
        "POST",
        f"{cfg.target_url}/webhooks/{platform_path}/events",
        headers={
            "Content-Type": "application/json",
            "X-Settlebook-Tenant-Code": cfg.tenant_code,
            "X-Settlebook-Timestamp": str(ts),
            "X-Settlebook-Signature": sig,
        },
        body=payload,
        timeout=cfg.request_timeout,
    )


def _fetch_json(
    transport: HttpTransport,
    method: str,
    url: str,
    *,
    token: str = "",
    body: Optional[bytes] = None,
    timeout: float = REQUEST_TIMEOUT_SECONDS,
) -> Tuple[HttpResponse, Any]:
    headers: Dict[str, str] = {}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if body is not None:
        headers["Content-Type"] = "application/json"
    resp = transport.request(method, url, headers=headers, body=body, timeout=timeout)
    parsed: Any = None
    if resp.body.strip():
        try:
            parsed = resp.json()
        except ValueError:
            parsed = None
    return resp, parsed


def _run_reconciliation(
    transport: HttpTransport,
    cfg: TrafficConfig,
    token: str,
    business_date: str,
) -> Tuple[HttpResponse, Dict[str, Any]]:
    body = json.dumps({"businessDate": business_date}).encode("utf-8")
    resp, parsed = _fetch_json(
        transport,
        "POST",
        f"{cfg.target_url}/api/v1/reconciliations/run",
        token=token,
        body=body,
        timeout=cfg.request_timeout,
    )
    return resp, parsed if isinstance(parsed, dict) else {}


def _now_utc_iso(now_fn: Callable[[], dt.datetime]) -> str:
    return now_fn().astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def run_heartbeat(
    transport: HttpTransport,
    cfg: TrafficConfig,
    *,
    run_id: str,
    now_fn: Callable[[], dt.datetime] = lambda: dt.datetime.now(dt.timezone.utc),
    sleep_fn: Callable[[float], None] = time.sleep,
) -> Dict[str, Any]:
    rec = ScenarioRecorder()
    token, _ = _warmup_and_login(transport, cfg, rec, sleep_fn=sleep_fn)
    business_date = ""
    recon_data: Dict[str, Any] = {}

    if token:
        ordered_iso = _now_utc_iso(now_fn)
        now_epoch_fn = lambda: int(now_fn().timestamp())

        # 1) BAEMIN_SIM ORDER_COMPLETED
        bm_event_id = f"syn-{run_id}-bm-1"
        bm_order_no = f"syn-ord-{run_id}-bm-1"
        bm_payload = build_baemin_payload(
            event_id=bm_event_id,
            order_no=bm_order_no,
            event_type="ORDER_COMPLETED",
            store_code="CK-GANGNAM",
            ordered_at_iso=ordered_iso,
            food_amount=28000,
        )
        r1 = _send_signed_webhook(
            transport,
            cfg,
            platform_path="baemin_sim",
            secret=cfg.baemin_secret,
            payload=bm_payload,
            now_epoch_fn=now_epoch_fn,
        )
        p1 = r1.json() if r1.status == 202 and r1.body.strip() else {}
        ok1 = (
            r1.status == 202
            and isinstance(p1, dict)
            and p1.get("status") == "PROCESSED"
            and bool(p1.get("ledgerEntryId"))
            and bool(p1.get("voucherId"))
            and bool(p1.get("businessDate"))
        )
        if ok1:
            business_date = str(p1["businessDate"])
        rec.record(
            "baemin_order_completed",
            r1,
            ok=ok1,
            detail=f"status={p1.get('status') if isinstance(p1, dict) else None} businessDate={business_date}",
        )

        # 2) Duplicate idempotency check (0 extra DB rows)
        r2 = _send_signed_webhook(
            transport,
            cfg,
            platform_path="baemin_sim",
            secret=cfg.baemin_secret,
            payload=bm_payload,
            now_epoch_fn=now_epoch_fn,
        )
        p2 = r2.json() if r2.status == 202 and r2.body.strip() else {}
        ok2 = (
            r2.status == 202
            and isinstance(p2, dict)
            and p2.get("status") == "DUPLICATE_IGNORED"
            and p2.get("ledgerEntryId") is None
            and p2.get("voucherId") is None
        )
        rec.record(
            "baemin_duplicate_idempotency",
            r2,
            ok=ok2,
            detail=f"status={p2.get('status') if isinstance(p2, dict) else None}",
        )

        # 3) COUPANG_EATS_SIM via 3-tier simulator dispatcher (duplicateCount=2)
        sim_body = build_simulator_dispatch_body(
            platform_code="COUPANG_EATS_SIM",
            tenant_code=cfg.tenant_code,
            webhook_secret=cfg.coupang_secret,
            store_code="CK-HONGDAE",
            event_id=f"syn-{run_id}-ce-1",
            order_id=f"syn-ord-{run_id}-ce-1",
            event_type="ORDER_COMPLETED",
            ordered_at_iso=ordered_iso,
            gross_amount_krw=32000,
            duplicate_count=2,
        )
        r3, p3 = _fetch_json(
            transport,
            "POST",
            f"{cfg.target_url}/sim/delivery/dispatch",
            token=token,
            body=sim_body,
            timeout=cfg.request_timeout,
        )
        ok3 = False
        detail3 = "invalid dispatch response"
        if r3.status == 200 and isinstance(p3, dict):
            codes = p3.get("statusCodes")
            resps = p3.get("responses")
            if p3.get("dispatchedCount") == 2 and codes == [202, 202] and isinstance(resps, list) and len(resps) == 2:
                try:
                    sub0 = json.loads(resps[0])
                    sub1 = json.loads(resps[1])
                    ok3 = sub0.get("status") == "PROCESSED" and sub1.get("status") == "DUPLICATE_IGNORED"
                    if not business_date and sub0.get("businessDate"):
                        business_date = str(sub0["businessDate"])
                    detail3 = f"statuses={[sub0.get('status'), sub1.get('status')]}"
                except ValueError:
                    detail3 = "unparseable nested simulator webhook JSON"
            else:
                detail3 = f"dispatchedCount={p3.get('dispatchedCount')} statusCodes={codes}"
        rec.record("simulator_coupang_dispatch", r3, ok=ok3, detail=detail3)

        # 4) Complete + Cancel reversal pair (double-entry reversal check)
        rev_order_no = f"syn-ord-{run_id}-bm-rev"
        rev_comp_payload = build_baemin_payload(
            event_id=f"syn-{run_id}-bm-rev-comp",
            order_no=rev_order_no,
            event_type="ORDER_COMPLETED",
            store_code="CK-GANGNAM",
            ordered_at_iso=ordered_iso,
            food_amount=22000,
        )
        r4a = _send_signed_webhook(
            transport,
            cfg,
            platform_path="baemin_sim",
            secret=cfg.baemin_secret,
            payload=rev_comp_payload,
            now_epoch_fn=now_epoch_fn,
        )
        p4a = r4a.json() if r4a.status == 202 and r4a.body.strip() else {}
        ok4a = r4a.status == 202 and isinstance(p4a, dict) and p4a.get("status") == "PROCESSED"
        rec.record(
            "baemin_order_for_reversal",
            r4a,
            ok=ok4a,
            detail=f"status={p4a.get('status') if isinstance(p4a, dict) else None}",
        )

        rev_cancel_payload = build_baemin_payload(
            event_id=f"syn-{run_id}-bm-rev-cancel",
            order_no=rev_order_no,
            event_type="ORDER_CANCELLED",
            store_code="CK-GANGNAM",
            ordered_at_iso=ordered_iso,
            food_amount=22000,
        )
        r4b = _send_signed_webhook(
            transport,
            cfg,
            platform_path="baemin_sim",
            secret=cfg.baemin_secret,
            payload=rev_cancel_payload,
            now_epoch_fn=now_epoch_fn,
        )
        p4b = r4b.json() if r4b.status == 202 and r4b.body.strip() else {}
        ok4b = r4b.status == 202 and isinstance(p4b, dict) and p4b.get("status") == "REVERSED"
        rec.record(
            "baemin_cancel_reversal",
            r4b,
            ok=ok4b,
            detail=f"status={p4b.get('status') if isinstance(p4b, dict) else None}",
        )

        # 5) Read reports, keyset pagination, vouchers & circuit breaker
        r_stores, stores = _fetch_json(transport, "GET", f"{cfg.target_url}/api/v1/reports/stores", token=token)
        rec.record(
            "report_stores",
            r_stores,
            ok=(r_stores.status == 200 and isinstance(stores, list) and len(stores) >= 2),
            detail=f"stores={len(stores) if isinstance(stores, list) else 'invalid'}",
        )

        bd = business_date or now_fn().astimezone(dt.timezone.utc).strftime("%Y-%m-%d")
        business_date = bd

        r_led1, led1 = _fetch_json(
            transport,
            "GET",
            f"{cfg.target_url}/api/v1/reports/ledgers?from={bd}&to={bd}&limit=20",
            token=token,
        )
        items1 = led1.get("items") if isinstance(led1, dict) else None
        rec.record(
            "report_ledgers_page1",
            r_led1,
            ok=(r_led1.status == 200 and isinstance(items1, list) and len(items1) >= 1),
            detail=f"items={len(items1) if isinstance(items1, list) else 0} hasNext={led1.get('hasNext') if isinstance(led1, dict) else None}",
        )
        if isinstance(led1, dict) and led1.get("hasNext") and led1.get("nextCursorDate") and led1.get("nextCursorId"):
            c_date = urllib.parse.quote(str(led1["nextCursorDate"]))
            c_id = urllib.parse.quote(str(led1["nextCursorId"]))
            r_led2, led2 = _fetch_json(
                transport,
                "GET",
                f"{cfg.target_url}/api/v1/reports/ledgers?from={bd}&to={bd}&limit=20&cursorDate={c_date}&cursorId={c_id}",
                token=token,
            )
            items2 = led2.get("items") if isinstance(led2, dict) else None
            rec.record(
                "report_ledgers_page2_keyset",
                r_led2,
                ok=(r_led2.status == 200 and isinstance(items2, list)),
                detail=f"items={len(items2) if isinstance(items2, list) else 0}",
            )

        r_daily, daily = _fetch_json(
            transport,
            "GET",
            f"{cfg.target_url}/api/v1/reports/daily-settlements?from={bd}&to={bd}",
            token=token,
        )
        rec.record(
            "report_daily_settlements",
            r_daily,
            ok=(r_daily.status == 200 and isinstance(daily, list)),
            detail=f"rows={len(daily) if isinstance(daily, list) else 'invalid'}",
        )

        for v_status in ("FAILED", "DEAD_LETTER"):
            r_v, v_list = _fetch_json(
                transport,
                "GET",
                f"{cfg.target_url}/api/v1/vouchers?businessDate={bd}&status={v_status}",
                token=token,
            )
            count = len(v_list) if isinstance(v_list, list) else -1
            rec.record(
                f"vouchers_{v_status.lower()}_zero",
                r_v,
                ok=(r_v.status == 200 and count == 0),
                detail=f"count={count}",
            )

        r_cb, cb = _fetch_json(transport, "GET", f"{cfg.target_url}/api/v1/vouchers/circuit-breaker", token=token)
        cb_state = cb.get("state") if isinstance(cb, dict) else None
        rec.record(
            "voucher_circuit_breaker_closed",
            r_cb,
            ok=(r_cb.status == 200 and cb_state == "CLOSED"),
            detail=f"state={cb_state}",
        )

        # 6) 3-way reconciliation
        r_rec, recon_data = _run_reconciliation(transport, cfg, token, bd)
        rec_ok = (
            r_rec.status == 200
            and recon_data.get("status") == "MATCHED"
            and recon_data.get("discrepancyKrw") == 0
        )
        rec.record(
            "reconciliation_3way_matched",
            r_rec,
            ok=rec_ok,
            detail=f"status={recon_data.get('status')} discrepancyKrw={recon_data.get('discrepancyKrw')}",
        )

    return {
        "schema_version": 1,
        "mode": "heartbeat",
        "status": "PASS" if not rec.failures else "FAIL",
        "executed_at_utc": _now_utc_iso(now_fn),
        "target_url": cfg.target_url,
        "run_id": run_id,
        "business_date": business_date,
        "post_warmup_latency_ms": summarize_latencies(rec.post_warmup_latencies),
        "reconciliation": recon_data,
        "failures": rec.failures,
        "steps": rec.steps,
    }


def _canary_read_endpoints(business_date: str) -> List[Tuple[str, str, bool]]:
    return [
        ("read_web_root", "/", False),
        ("read_openapi", "/v3/api-docs", False),
        ("read_sim_chaos", "/sim/chaos", False),
        ("read_stores", "/api/v1/reports/stores", True),
        ("read_ledgers", f"/api/v1/reports/ledgers?from={business_date}&to={business_date}&limit=20", True),
        ("read_daily_settlements", f"/api/v1/reports/daily-settlements?from={business_date}&to={business_date}", True),
        ("read_circuit_breaker", "/api/v1/vouchers/circuit-breaker", True),
    ]


def _prewarm_baseline_for_canary(
    transport: HttpTransport,
    cfg: TrafficConfig,
    baseline_url: str,
    *,
    business_date: str,
    sleep_fn: Callable[[float], None] = time.sleep,
) -> Dict[str, Any]:
    """Warm shared downstream tiers and populate baseline Cloud Monitoring samples before canary."""
    baseline_cfg = TrafficConfig(
        mode=cfg.mode,
        target_url=baseline_url,
        tenant_code=cfg.tenant_code,
        admin_email=cfg.admin_email,
        admin_password=cfg.admin_password,
        baemin_secret=cfg.baemin_secret,
        coupang_secret=cfg.coupang_secret,
        read_requests=cfg.read_requests,
        write_orders=cfg.write_orders,
        warmup_timeout=cfg.warmup_timeout,
        request_timeout=cfg.request_timeout,
        warmup_retry_sleep=cfg.warmup_retry_sleep,
    )
    baseline_rec = ScenarioRecorder()
    token, _ = _warmup_and_login(transport, baseline_cfg, baseline_rec, sleep_fn=sleep_fn)
    baseline_total = 0
    baseline_failed = 0
    if token:
        read_endpoints = _canary_read_endpoints(business_date)
        for idx in range(cfg.read_requests):
            label, path, needs_auth = read_endpoints[idx % len(read_endpoints)]
            baseline_total += 1
            resp, _ = _fetch_json(
                transport,
                "GET",
                f"{baseline_url}{path}",
                token=(token if needs_auth else ""),
                timeout=cfg.request_timeout,
            )
            ok = resp.status == 200
            if not ok:
                baseline_failed += 1
            baseline_rec.record(f"baseline_{label}_{idx + 1}", resp, ok=ok, detail=path)
    return {
        "baseline_url": baseline_url,
        "status": "PASS" if not baseline_rec.failures else "FAIL",
        "total_requests": baseline_total,
        "failed_requests": baseline_failed,
        "post_warmup_latency_ms": summarize_latencies(baseline_rec.post_warmup_latencies),
        "failures": baseline_rec.failures,
    }


def run_canary_fill(
    transport: HttpTransport,
    cfg: TrafficConfig,
    *,
    run_id: str,
    now_fn: Callable[[], dt.datetime] = lambda: dt.datetime.now(dt.timezone.utc),
    sleep_fn: Callable[[float], None] = time.sleep,
) -> Dict[str, Any]:
    if not (1 <= cfg.read_requests <= MAX_CANARY_READ_REQUESTS):
        raise ValueError(f"read_requests must be between 1 and {MAX_CANARY_READ_REQUESTS} (got {cfg.read_requests})")
    if not (1 <= cfg.write_orders <= MAX_CANARY_WRITE_ORDERS):
        raise ValueError(f"write_orders must be between 1 and {MAX_CANARY_WRITE_ORDERS} (got {cfg.write_orders})")

    resolved_baseline = resolve_canary_baseline_url(
        cfg.target_url,
        baseline_url=cfg.baseline_url,
        skip_baseline_prewarm=cfg.skip_baseline_prewarm,
        allow_local=cfg.allow_local,
    )
    baseline_prewarm: Optional[Dict[str, Any]] = None
    rec = ScenarioRecorder()
    if resolved_baseline:
        default_bd = now_fn().astimezone(dt.timezone.utc).strftime("%Y-%m-%d")
        baseline_prewarm = _prewarm_baseline_for_canary(
            transport,
            cfg,
            resolved_baseline,
            business_date=default_bd,
            sleep_fn=sleep_fn,
        )
        for reason in baseline_prewarm["failures"]:
            rec.failures.append(f"baseline_prewarm: {reason}")

    token, _ = _warmup_and_login(transport, cfg, rec, sleep_fn=sleep_fn)
    business_date = ""
    recon_data: Dict[str, Any] = {}
    total_measured = 0
    failed_measured = 0

    if token:
        ordered_iso = _now_utc_iso(now_fn)
        now_epoch_fn = lambda: int(now_fn().timestamp())
        epoch_ms = int(now_fn().timestamp() * 1000)

        for idx in range(1, cfg.write_orders + 1):
            total_measured += 1
            if idx % 2 == 1:
                payload = build_baemin_payload(
                    event_id=f"can-{run_id}-bm-{idx}",
                    order_no=f"can-ord-{run_id}-bm-{idx}",
                    event_type="ORDER_COMPLETED",
                    store_code="CK-GANGNAM",
                    ordered_at_iso=ordered_iso,
                    food_amount=24000 + (idx * 1000),
                )
                resp = _send_signed_webhook(
                    transport,
                    cfg,
                    platform_path="baemin_sim",
                    secret=cfg.baemin_secret,
                    payload=payload,
                    now_epoch_fn=now_epoch_fn,
                )
                step_name = f"canary_write_baemin_{idx}"
            else:
                payload = build_coupang_payload(
                    event_id=f"can-{run_id}-ce-{idx}",
                    order_id=f"can-ord-{run_id}-ce-{idx}",
                    action="DELIVERED",
                    store_code="CK-HONGDAE",
                    created_at_epoch_ms=epoch_ms,
                    gross_krw=29000 + (idx * 1000),
                )
                resp = _send_signed_webhook(
                    transport,
                    cfg,
                    platform_path="coupang_eats_sim",
                    secret=cfg.coupang_secret,
                    payload=payload,
                    now_epoch_fn=now_epoch_fn,
                )
                step_name = f"canary_write_coupang_{idx}"

            parsed = resp.json() if resp.status == 202 and resp.body.strip() else {}
            ok = resp.status == 202 and isinstance(parsed, dict) and parsed.get("status") == "PROCESSED"
            if ok and not business_date and parsed.get("businessDate"):
                business_date = str(parsed["businessDate"])
            if not ok:
                failed_measured += 1
            rec.record(
                step_name,
                resp,
                ok=ok,
                detail=f"status={parsed.get('status') if isinstance(parsed, dict) else None}",
            )

        bd = business_date or now_fn().astimezone(dt.timezone.utc).strftime("%Y-%m-%d")
        business_date = bd

        read_endpoints = _canary_read_endpoints(bd)
        for idx in range(cfg.read_requests):
            label, path, needs_auth = read_endpoints[idx % len(read_endpoints)]
            total_measured += 1
            resp, _ = _fetch_json(
                transport,
                "GET",
                f"{cfg.target_url}{path}",
                token=(token if needs_auth else ""),
                timeout=cfg.request_timeout,
            )
            ok = resp.status == 200
            if not ok:
                failed_measured += 1
            rec.record(f"{label}_{idx + 1}", resp, ok=ok, detail=path)

        total_measured += 1
        r_rec, recon_data = _run_reconciliation(transport, cfg, token, bd)
        rec_ok = (
            r_rec.status == 200
            and recon_data.get("status") == "MATCHED"
            and recon_data.get("discrepancyKrw") == 0
        )
        if not rec_ok:
            failed_measured += 1
        rec.record(
            "canary_reconciliation_matched",
            r_rec,
            ok=rec_ok,
            detail=f"status={recon_data.get('status')} discrepancyKrw={recon_data.get('discrepancyKrw')}",
        )

    lat_stats = summarize_latencies(rec.post_warmup_latencies)
    gate = evaluate_canary_fill_gate(
        total_requests=total_measured,
        failed_requests=failed_measured,
        post_warmup_p95_ms=float(lat_stats["p95_ms"]),
    )
    if not gate["passed"]:
        for reason in gate["reasons"]:
            rec.failures.append(f"canary_gate: {reason}")

    report: Dict[str, Any] = {
        "schema_version": 1,
        "mode": "canary-fill",
        "status": "PASS" if not rec.failures else "FAIL",
        "executed_at_utc": _now_utc_iso(now_fn),
        "target_url": cfg.target_url,
        "run_id": run_id,
        "business_date": business_date,
        "post_warmup_latency_ms": lat_stats,
        "canary_gate": gate,
        "reconciliation": recon_data,
        "failures": rec.failures,
        "steps": rec.steps,
    }
    if baseline_prewarm is not None:
        report["baseline_prewarm"] = baseline_prewarm
    return report


def run_chaos_drill(
    transport: HttpTransport,
    cfg: TrafficConfig,
    *,
    run_id: str,
    now_fn: Callable[[], dt.datetime] = lambda: dt.datetime.now(dt.timezone.utc),
    sleep_fn: Callable[[float], None] = time.sleep,
) -> Dict[str, Any]:
    if not cfg.allow_chaos:
        raise ValueError("chaos-drill requires explicit --allow-chaos confirmation")

    rec = ScenarioRecorder()
    token, _ = _warmup_and_login(transport, cfg, rec, sleep_fn=sleep_fn)
    business_date = ""
    chaos_orders_sent = 0
    cb_opened = False
    peak_cb: Dict[str, Any] = {}
    final_cb: Dict[str, Any] = {}
    failed_during_chaos = 0
    outage_recon: Dict[str, Any] = {}
    final_recon: Dict[str, Any] = {}
    chaos_reset_verified = False
    replayed_count = 0

    if token:
        r_cb0, cb0 = _fetch_json(transport, "GET", f"{cfg.target_url}/api/v1/vouchers/circuit-breaker", token=token)
        initial_not_permitted = int(cb0.get("notPermittedCalls", 0)) if isinstance(cb0, dict) else 0
        rec.record(
            "chaos_precheck_cb_closed",
            r_cb0,
            ok=(r_cb0.status == 200 and isinstance(cb0, dict) and cb0.get("state") == "CLOSED"),
            detail=f"state={cb0.get('state') if isinstance(cb0, dict) else None} notPermitted={initial_not_permitted}",
        )

        chaos_injected = False
        try:
            # 1) Inject bounded HTTP_503 failures into Accounting ERP simulator
            chaos_req = json.dumps(
                {"erpFailureMode": "HTTP_503", "failNextCount": 16, "latencyMs": 0}
            ).encode("utf-8")
            r_put, p_put = _fetch_json(
                transport,
                "PUT",
                f"{cfg.target_url}/sim/chaos",
                token=token,
                body=chaos_req,
                timeout=cfg.request_timeout,
            )
            chaos_injected = r_put.status == 200 and isinstance(p_put, dict) and p_put.get("erpFailureMode") == "HTTP_503"
            rec.record(
                "chaos_inject_erp_503",
                r_put,
                ok=chaos_injected,
                detail=f"mode={p_put.get('erpFailureMode') if isinstance(p_put, dict) else None} rem={p_put.get('remainingFailures') if isinstance(p_put, dict) else None}",
            )

            if chaos_injected:
                ordered_iso = _now_utc_iso(now_fn)
                now_epoch_fn = lambda: int(now_fn().timestamp())
                open_extra_sent = 0
                for idx in range(1, MAX_CHAOS_ORDERS + 1):
                    payload = build_baemin_payload(
                        event_id=f"chaos-{run_id}-bm-{idx}",
                        order_no=f"chaos-ord-{run_id}-bm-{idx}",
                        event_type="ORDER_COMPLETED",
                        store_code="CK-GANGNAM",
                        ordered_at_iso=ordered_iso,
                        food_amount=26000 + (idx * 500),
                    )
                    r_wh = _send_signed_webhook(
                        transport,
                        cfg,
                        platform_path="baemin_sim",
                        secret=cfg.baemin_secret,
                        payload=payload,
                        now_epoch_fn=now_epoch_fn,
                    )
                    p_wh = r_wh.json() if r_wh.status == 202 and r_wh.body.strip() else {}
                    ok_wh = r_wh.status == 202 and isinstance(p_wh, dict) and p_wh.get("status") == "PROCESSED"
                    if ok_wh and not business_date and p_wh.get("businessDate"):
                        business_date = str(p_wh["businessDate"])
                    chaos_orders_sent += 1
                    rec.record(
                        f"chaos_order_durable_ingest_{idx}",
                        r_wh,
                        ok=ok_wh,
                        detail=f"status={p_wh.get('status') if isinstance(p_wh, dict) else None}",
                    )
                    if cb_opened:
                        open_extra_sent += 1
                        if open_extra_sent >= 2:
                            break
                    elif idx >= 4:
                        r_cb_check, cb_check = _fetch_json(
                            transport,
                            "GET",
                            f"{cfg.target_url}/api/v1/vouchers/circuit-breaker",
                            token=token,
                        )
                        if isinstance(cb_check, dict):
                            peak_cb = cb_check
                            if cb_check.get("state") == "OPEN":
                                cb_opened = True

                r_cb_peak, cb_after = _fetch_json(
                    transport,
                    "GET",
                    f"{cfg.target_url}/api/v1/vouchers/circuit-breaker",
                    token=token,
                )
                if isinstance(cb_after, dict):
                    peak_cb = cb_after
                if isinstance(peak_cb, dict) and (
                    peak_cb.get("state") == "OPEN"
                    or int(peak_cb.get("notPermittedCalls", 0)) > initial_not_permitted
                ):
                    cb_opened = True
                rec.record(
                    "chaos_verify_circuit_breaker_open",
                    r_cb_peak,
                    ok=cb_opened,
                    detail=(
                        f"state={peak_cb.get('state')} failedCalls={peak_cb.get('failedCalls')} "
                        f"notPermittedCalls={peak_cb.get('notPermittedCalls')}"
                    ),
                )

                bd = business_date or now_fn().astimezone(dt.timezone.utc).strftime("%Y-%m-%d")
                business_date = bd

                r_fv, fv_list = _fetch_json(
                    transport,
                    "GET",
                    f"{cfg.target_url}/api/v1/vouchers?businessDate={bd}&status=FAILED",
                    token=token,
                )
                failed_during_chaos = len(fv_list) if isinstance(fv_list, list) else 0
                rec.record(
                    "chaos_verify_failed_vouchers_captured",
                    r_fv,
                    ok=(r_fv.status == 200 and failed_during_chaos >= 4),
                    detail=f"failed_count={failed_during_chaos}",
                )

                r_orecon, outage_recon = _run_reconciliation(transport, cfg, token, bd)
                rec.record(
                    "chaos_verify_reconciliation_detects_mismatch",
                    r_orecon,
                    ok=(r_orecon.status == 200 and outage_recon.get("status") == "MISMATCHED"),
                    detail=f"status={outage_recon.get('status')} discrepancyKrw={outage_recon.get('discrepancyKrw')}",
                )
        finally:
            # Guaranteed cleanup: ALWAYS reset simulator chaos back to NONE
            r_del, p_del = _fetch_json(
                transport,
                "DELETE",
                f"{cfg.target_url}/sim/chaos",
                token=token,
                timeout=cfg.request_timeout,
            )
            chaos_reset_verified = (
                r_del.status == 200
                and isinstance(p_del, dict)
                and p_del.get("erpFailureMode") == "NONE"
                and int(p_del.get("latencyMs", 0)) == 0
            )
            rec.record(
                "chaos_cleanup_reset_simulator",
                r_del,
                ok=chaos_reset_verified,
                detail=f"mode={p_del.get('erpFailureMode') if isinstance(p_del, dict) else None}",
            )

            # Wait for Resilience4j waitDurationInOpenState (30s) -> HALF_OPEN/CLOSED
            waited = 0.0
            cb_ready = False
            last_cb_resp = HttpResponse(status=0, body="", latency_ms=0.0, error="not polled")
            while True:
                last_cb_resp, cb_poll = _fetch_json(
                    transport,
                    "GET",
                    f"{cfg.target_url}/api/v1/vouchers/circuit-breaker",
                    token=token,
                )
                if isinstance(cb_poll, dict):
                    final_cb = cb_poll
                    if cb_poll.get("state") != "OPEN":
                        cb_ready = True
                        break
                if waited >= cfg.cb_recovery_timeout:
                    break
                sleep_fn(cfg.cb_poll_interval)
                waited += cfg.cb_poll_interval
            rec.record(
                "chaos_recovery_wait_cb_half_open",
                last_cb_resp,
                ok=cb_ready,
                detail=f"state={final_cb.get('state')} waited_s={round(waited, 1)}",
            )

            # Replay all FAILED / DEAD_LETTER vouchers (bounded up to 3 rounds)
            bd = business_date or now_fn().astimezone(dt.timezone.utc).strftime("%Y-%m-%d")
            business_date = bd
            for round_idx in range(1, 4):
                r_rep, rep_list = _fetch_json(
                    transport,
                    "POST",
                    f"{cfg.target_url}/api/v1/vouchers/replay-failed",
                    token=token,
                    timeout=cfg.request_timeout,
                )
                batch_n = len(rep_list) if isinstance(rep_list, list) else 0
                replayed_count += batch_n
                sent_n = (
                    sum(1 for item in rep_list if isinstance(item, dict) and item.get("status") == "SENT")
                    if isinstance(rep_list, list)
                    else 0
                )
                rec.record(
                    f"chaos_recovery_replay_round_{round_idx}",
                    r_rep,
                    ok=(r_rep.status == 200 and sent_n == batch_n),
                    detail=f"replayed={batch_n} sent={sent_n}",
                )
                r_rem, rem_list = _fetch_json(
                    transport,
                    "GET",
                    f"{cfg.target_url}/api/v1/vouchers?businessDate={bd}&status=FAILED",
                    token=token,
                )
                if r_rem.status == 200 and isinstance(rem_list, list) and len(rem_list) == 0:
                    break
                sleep_fn(min(cfg.cb_poll_interval, 2.0))

            r_cb_fin, cb_fin = _fetch_json(
                transport,
                "GET",
                f"{cfg.target_url}/api/v1/vouchers/circuit-breaker",
                token=token,
            )
            if isinstance(cb_fin, dict):
                final_cb = cb_fin
            rec.record(
                "chaos_recovery_cb_closed",
                r_cb_fin,
                ok=(r_cb_fin.status == 200 and final_cb.get("state") == "CLOSED"),
                detail=f"state={final_cb.get('state')}",
            )

            for v_status in ("FAILED", "DEAD_LETTER"):
                r_v, v_list = _fetch_json(
                    transport,
                    "GET",
                    f"{cfg.target_url}/api/v1/vouchers?businessDate={bd}&status={v_status}",
                    token=token,
                )
                rem_cnt = len(v_list) if isinstance(v_list, list) else -1
                rec.record(
                    f"chaos_recovery_{v_status.lower()}_zero",
                    r_v,
                    ok=(r_v.status == 200 and rem_cnt == 0),
                    detail=f"remaining={rem_cnt}",
                )

            r_frec, final_recon = _run_reconciliation(transport, cfg, token, bd)
            rec.record(
                "chaos_recovery_reconciliation_matched",
                r_frec,
                ok=(
                    r_frec.status == 200
                    and final_recon.get("status") == "MATCHED"
                    and final_recon.get("discrepancyKrw") == 0
                ),
                detail=f"status={final_recon.get('status')} discrepancyKrw={final_recon.get('discrepancyKrw')}",
            )

    return {
        "schema_version": 1,
        "mode": "chaos-drill",
        "status": "PASS" if not rec.failures else "FAIL",
        "executed_at_utc": _now_utc_iso(now_fn),
        "target_url": cfg.target_url,
        "run_id": run_id,
        "business_date": business_date,
        "post_warmup_latency_ms": summarize_latencies(rec.post_warmup_latencies),
        "chaos_drill": {
            "chaos_orders_sent": chaos_orders_sent,
            "circuit_breaker_opened": cb_opened,
            "peak_circuit_breaker": peak_cb,
            "failed_vouchers_during_chaos": failed_during_chaos,
            "outage_reconciliation_status": outage_recon.get("status"),
            "chaos_reset_verified": chaos_reset_verified,
            "replayed_vouchers_count": replayed_count,
            "final_circuit_breaker": final_cb,
        },
        "reconciliation": final_recon,
        "failures": rec.failures,
        "steps": rec.steps,
    }


def run_retention_maintenance(
    transport: HttpTransport,
    cfg: TrafficConfig,
    *,
    run_id: str,
    now_fn: Callable[[], dt.datetime] = lambda: dt.datetime.now(dt.timezone.utc),
    sleep_fn: Callable[[float], None] = time.sleep,
) -> Dict[str, Any]:
    rec = ScenarioRecorder()
    token, _ = _warmup_and_login(transport, cfg, rec, sleep_fn=sleep_fn)
    retention_data: Dict[str, Any] = {}

    if token:
        r_ret, p_ret = _fetch_json(
            transport,
            "POST",
            f"{cfg.target_url}/api/v1/admin/maintenance/retention",
            token=token,
            timeout=cfg.request_timeout,
        )
        if isinstance(p_ret, dict):
            retention_data = p_ret
        missing = retention_data.get("missingUpcomingPartitions")
        step_errors = retention_data.get("stepErrors")
        ok_ret = (
            r_ret.status == 200
            and isinstance(missing, list)
            and len(missing) == 0
            and isinstance(step_errors, list)
            and len(step_errors) == 0
        )
        rec.record(
            "retention_maintenance_purge",
            r_ret,
            ok=ok_ret,
            detail=(
                f"tokens={retention_data.get('purgedExpiredRefreshTokens')} "
                f"outbox={retention_data.get('purgedPublishedOutboxEvents')} "
                f"missingPartitions={len(missing) if isinstance(missing, list) else 'invalid'}"
            ),
        )

    return {
        "schema_version": 1,
        "mode": "retention-maintenance",
        "status": "PASS" if not rec.failures else "FAIL",
        "executed_at_utc": _now_utc_iso(now_fn),
        "target_url": cfg.target_url,
        "run_id": run_id,
        "post_warmup_latency_ms": summarize_latencies(rec.post_warmup_latencies),
        "retention": retention_data,
        "failures": rec.failures,
        "steps": rec.steps,
    }


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Settlebook Cloud Run synthetic business traffic & chaos fire-drill CLI"
    )
    parser.add_argument(
        "--mode",
        required=True,
        choices=("heartbeat", "canary-fill", "chaos-drill", "retention-maintenance"),
        help="Execution mode: heartbeat, canary-fill, chaos-drill, or retention-maintenance",
    )
    parser.add_argument("--target-url", default=DEFAULT_TARGET_URL, help="Target settlebook-web Cloud Run origin URL")
    parser.add_argument("--allow-local", action="store_true", help="Permit http(s)://localhost or 127.0.0.1 for local testing")
    parser.add_argument("--tenant-code", default=os.environ.get("SETTLEBOOK_TENANT_CODE", DEFAULT_TENANT_CODE))
    parser.add_argument("--admin-email", default=os.environ.get("SETTLEBOOK_ADMIN_EMAIL", DEFAULT_ADMIN_EMAIL))
    parser.add_argument("--admin-password", default=os.environ.get("SETTLEBOOK_ADMIN_PASSWORD", DEFAULT_ADMIN_PASSWORD))
    parser.add_argument("--baemin-secret", default=os.environ.get("SETTLEBOOK_BAEMIN_SECRET", DEFAULT_BAEMIN_SECRET))
    parser.add_argument("--coupang-secret", default=os.environ.get("SETTLEBOOK_COUPANG_SECRET", DEFAULT_COUPANG_SECRET))
    parser.add_argument(
        "--read-requests",
        type=int,
        default=DEFAULT_CANARY_READ_REQUESTS,
        help=f"Read sample count for canary-fill (1..{MAX_CANARY_READ_REQUESTS}, default {DEFAULT_CANARY_READ_REQUESTS})",
    )
    parser.add_argument("--write-orders", type=int, default=4, help=f"Bounded write orders for canary-fill (1..{MAX_CANARY_WRITE_ORDERS})")
    parser.add_argument(
        "--baseline-url",
        default="",
        help="Optional stable--- baseline URL to pre-warm before canary-fill (auto-derived when target is canary---)",
    )
    parser.add_argument(
        "--skip-baseline-prewarm",
        action="store_true",
        help="Skip automatic stable--- baseline pre-warming before canary-fill",
    )
    parser.add_argument("--allow-chaos", action="store_true", help="Explicit confirmation required to run chaos-drill")
    parser.add_argument("--dry-run", action="store_true", help="Validate inputs and emit planned steps without HTTP calls")
    parser.add_argument("--json-out", default="", help="Optional path to write structured JSON report")
    parser.add_argument("--markdown-out", default="", help="Optional path to write Markdown summary")
    return parser.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    try:
        target_url = validate_target_url(args.target_url, allow_local=args.allow_local)
        resolved_baseline: Optional[str] = None
        if args.mode == "canary-fill":
            if not (1 <= args.read_requests <= MAX_CANARY_READ_REQUESTS):
                raise ValueError(f"--read-requests must be in 1..{MAX_CANARY_READ_REQUESTS}")
            if not (1 <= args.write_orders <= MAX_CANARY_WRITE_ORDERS):
                raise ValueError(f"--write-orders must be in 1..{MAX_CANARY_WRITE_ORDERS}")
            resolved_baseline = resolve_canary_baseline_url(
                target_url,
                baseline_url=args.baseline_url,
                skip_baseline_prewarm=args.skip_baseline_prewarm,
                allow_local=args.allow_local,
            )
        if args.mode == "chaos-drill" and not args.allow_chaos:
            raise ValueError("--mode chaos-drill requires explicit --allow-chaos")
    except ValueError as exc:
        print(f"[SYNTHETIC TRAFFIC ERROR] {exc}", file=sys.stderr)
        return 2

    if args.dry_run:
        plan = build_dry_run_plan(
            mode=args.mode,
            target_url=target_url,
            read_requests=args.read_requests,
            write_orders=args.write_orders,
            allow_chaos=args.allow_chaos,
            baseline_url=resolved_baseline,
        )
        encoded = json.dumps(plan, ensure_ascii=False, indent=2)
        if args.json_out:
            Path(args.json_out).write_text(encoded + "\n", encoding="utf-8")
        print(encoded)
        return 0

    cfg = TrafficConfig(
        mode=args.mode,
        target_url=target_url,
        tenant_code=args.tenant_code,
        admin_email=args.admin_email,
        admin_password=args.admin_password,
        baemin_secret=args.baemin_secret,
        coupang_secret=args.coupang_secret,
        read_requests=args.read_requests,
        write_orders=args.write_orders,
        baseline_url=args.baseline_url,
        skip_baseline_prewarm=args.skip_baseline_prewarm,
        allow_local=args.allow_local,
        allow_chaos=args.allow_chaos,
    )
    run_id = uuid.uuid4().hex[:10]
    transport = UrllibHttpTransport()

    if args.mode == "heartbeat":
        report = run_heartbeat(transport, cfg, run_id=run_id)
    elif args.mode == "canary-fill":
        report = run_canary_fill(transport, cfg, run_id=run_id)
    elif args.mode == "retention-maintenance":
        report = run_retention_maintenance(transport, cfg, run_id=run_id)
    else:
        report = run_chaos_drill(transport, cfg, run_id=run_id)

    encoded = json.dumps(report, ensure_ascii=False, indent=2)
    if args.json_out:
        Path(args.json_out).write_text(encoded + "\n", encoding="utf-8")
    if args.markdown_out:
        Path(args.markdown_out).write_text(render_markdown_summary(report), encoding="utf-8")
    print(encoded)
    return 0 if report.get("status") == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
