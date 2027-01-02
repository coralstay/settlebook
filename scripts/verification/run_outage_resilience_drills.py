#!/usr/bin/env python3
# ---
# title: scripts.verification.run_outage_resilience_drills
# description: '실제 Docker PostgreSQL 18·Valkey 8·Pub/Sub 에뮬레이터·settlebook-api·settlebook-web 스택에서 3대 장애(Valkey/DB/WAS 사망)를 강제 주입하고 무손실·0원 오차를 실측하는 훈련 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-28'
# updated_date: '2027-01-02'
# ---
# [왜] 단위·모의 테스트만으로는 실제 프로세스·컨테이너 강제 종료 시의 연결 끊김·HTTP 202 무상태 버퍼링·
#   재기동 자동 드레인·중복 멱등성·3자 대사 0원 일치를 증명하기 부족하므로 실제 풀스택 강제 장애 훈련 CLI가 필요하다.
# [동작] 입력: --output(JSON 결과 경로) | --dry-run ->
#   처리: 임시 Docker 컨테이너(postgres:18, valkey:8, pubsub-emulator)와 실제 settlebook-api(JAR)·settlebook-web(Next.js) 기동 후
#   1) Valkey docker stop Fail-Open, 2) PostgreSQL docker stop 중 5건 웹훅 HTTP 202 버퍼링->복구 드레인,
#   3) settlebook-api 강제 종료 중 5건 웹훅 HTTP 202 버퍼링->재기동 드레인·3자 대사 0원 검증 수행(finally 정리) ->
#   출력: 결정론적 JSON 보고서 및 PASS/FAIL 종료 코드(0/1).
# [확인] python3 scripts/verification/run_outage_resilience_drills.py --output docs/reports/outage-drills/latest.json, scripts/verification/test_run_outage_resilience_drills.py.
# [한계] 로컬 Docker 데몬·Java 25·Node.js 24 환경이 필요하며, 상용 Cloud Run OIDC 푸시 경로는 Terraform 테스트와 통합 테스트로 병행 검증한다.

"""Live full-stack outage drill CLI for Valkey, PostgreSQL 18, and settlebook-api (WAS) failures."""

from __future__ import annotations

import argparse
import base64
import datetime as dt
import hashlib
import hmac
import json
import os
import signal
import socket
import subprocess
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Any

REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_TENANT_CODE = "CHICKEN_KING"
DEFAULT_STORE_CODE = "CK-GANGNAM"
DEFAULT_DEMO_ADMIN_EMAIL = "admin@settlebook.dev"
DEFAULT_DEMO_ADMIN_PASSWORD = "Settlebook!2026"
DEFAULT_WEBHOOK_SECRETS: dict[str, str] = {
    "BAEMIN_SIM": "dev-baemin-hmac-secret",
    "COUPANG_EATS_SIM": "dev-coupang-hmac-secret",
    "YOGIYO_SIM": "dev-yogiyo-hmac-secret",
}
RAW_WEBHOOK_TOPIC = "settlebook.webhooks.raw"
RAW_WEBHOOK_SUBSCRIPTION = "settlebook.webhooks.raw.sub"
VOUCHER_CREATED_TOPIC = "settlebook.vouchers.created"
VOUCHER_CREATED_SUBSCRIPTION = "settlebook.vouchers.created.sub"
PUBSUB_PROJECT_ID = "settlebook-drill-local"
RECONCILIATION_MATCH_TIMEOUT_SECONDS = 60.0


@dataclass(frozen=True)
class DrillPorts:
    """Ephemeral localhost TCP ports isolated from any developer services."""

    postgres_port: int
    valkey_port: int
    pubsub_port: int
    sim_port: int
    api_port: int
    web_port: int


def compute_webhook_hmac_signature(secret_key: str, timestamp_seconds: int, raw_body_bytes: bytes) -> str:
    """Compute canonical Settlebook HMAC-SHA256 webhook signature (v1=<hex>)."""
    mac = hmac.new(secret_key.encode("utf-8"), digestmod=hashlib.sha256)
    mac.update(f"{timestamp_seconds}.".encode())
    mac.update(raw_body_bytes)
    return f"v1={mac.hexdigest()}"


def build_delivery_webhook_payload(
    platform_code: str,
    event_id: str,
    order_id: str,
    store_code: str,
    ordered_at_utc: dt.datetime,
    food_amount_krw: int,
) -> bytes:
    """Build canonical delivery webhook JSON bytes for BAEMIN_SIM, COUPANG_EATS_SIM, or YOGIYO_SIM."""
    normalized_platform = platform_code.strip().upper()
    iso_timestamp = ordered_at_utc.strftime("%Y-%m-%dT%H:%M:%SZ")
    if normalized_platform == "BAEMIN_SIM":
        payload: dict[str, Any] = {
            "eventId": event_id,
            "eventType": "ORDER_COMPLETED",
            "storeCode": store_code,
            "orderNo": order_id,
            "orderedAt": iso_timestamp,
            "amounts": {
                "foodAmount": food_amount_krw,
                "deliveryTip": 3000,
                "baeminCoupon": 0,
                "brandCoupon": 0,
                "storeCoupon": 0,
                "sharedPromoCoupon": 0,
                "vatExemptAmount": 0,
            },
        }
    elif normalized_platform == "COUPANG_EATS_SIM":
        payload = {
            "event_id": event_id,
            "action": "DELIVERED",
            "merchant_store_id": store_code,
            "order_id": order_id,
            "created_at_epoch_ms": int(ordered_at_utc.timestamp() * 1000),
            "gross_krw": food_amount_krw,
            "rider_fee_krw": 2500,
            "platform_coupon_krw": 0,
            "brand_coupon_krw": 0,
            "store_coupon_krw": 0,
            "promo_shared_krw": 0,
            "tax_free_krw": 0,
        }
    elif normalized_platform == "YOGIYO_SIM":
        payload = {
            "meta": {"eventId": event_id, "eventType": "COMPLETED", "occurredAt": iso_timestamp},
            "shop": {"code": store_code},
            "order": {
                "id": order_id,
                "grossKrw": food_amount_krw,
                "deliveryKrw": 2000,
                "yogiyoDiscountKrw": 0,
                "franchiseDiscountKrw": 0,
                "shopDiscountKrw": 0,
                "coPromoDiscountKrw": 0,
                "nonTaxableKrw": 0,
            },
        }
    else:
        raise ValueError(f"Unsupported delivery platform for outage drill: {platform_code!r}")
    return json.dumps(payload, separators=(",", ":")).encode("utf-8")


def evaluate_drill_results(drill_records: dict[str, dict[str, Any]]) -> dict[str, Any]:
    """Pure functional verdict evaluator across Valkey, Database, and Web Application Server drills."""
    failed_checks: list[str] = []
    for drill_name in ("valkey_outage", "database_outage", "was_outage"):
        record = drill_records.get(drill_name)
        if not isinstance(record, dict) or not record.get("passed"):
            failed_checks.append(f"{drill_name}: failed or missing")
    return {
        "schema_version": 1,
        "verdict": "PASS" if not failed_checks else "FAIL",
        "failed_checks": failed_checks,
        "drills": drill_records,
    }


def _allocate_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return int(sock.getsockname()[1])


def _http_request(
    method: str,
    url: str,
    *,
    headers: dict[str, str] | None = None,
    body_bytes: bytes | None = None,
    timeout_seconds: float = 15.0,
) -> tuple[int, bytes]:
    request = urllib.request.Request(url, data=body_bytes, headers=headers or {}, method=method)
    try:
        with urllib.request.urlopen(request, timeout=timeout_seconds) as response:
            return int(response.status), response.read()
    except urllib.error.HTTPError as http_error:
        return int(http_error.code), http_error.read()


def _wait_http_ok(url: str, timeout_seconds: float, *, accepted_statuses: tuple[int, ...] = (200,)) -> None:
    deadline = time.monotonic() + timeout_seconds
    last_error = "no response"
    while time.monotonic() < deadline:
        try:
            status_code, _ = _http_request("GET", url, timeout_seconds=3.0)
            if status_code in accepted_statuses:
                return
            last_error = f"HTTP {status_code}"
        except Exception as exc:  # noqa: BLE001
            last_error = str(exc)
        time.sleep(0.5)
    raise RuntimeError(f"Timed out waiting for {url} ({last_error})")


def _run_checked(command: list[str], *, cwd: Path = REPOSITORY_ROOT) -> str:
    completed = subprocess.run(command, cwd=str(cwd), capture_output=True, text=True, check=False)
    if completed.returncode != 0:
        raise RuntimeError(f"Command failed ({completed.returncode}): {' '.join(command)}\n{completed.stderr.strip()}")
    return completed.stdout.strip()


def _provision_pubsub_topic_and_subscription(pubsub_port: int) -> None:
    """Provision both the raw webhook buffer and the voucher outbox topic/subscription pairs in the emulator."""
    base_url = f"http://127.0.0.1:{pubsub_port}/v1/projects/{PUBSUB_PROJECT_ID}"
    json_headers = {"Content-Type": "application/json"}
    for topic_name, subscription_name in (
        (RAW_WEBHOOK_TOPIC, RAW_WEBHOOK_SUBSCRIPTION),
        (VOUCHER_CREATED_TOPIC, VOUCHER_CREATED_SUBSCRIPTION),
    ):
        topic_path = f"projects/{PUBSUB_PROJECT_ID}/topics/{topic_name}"
        status_topic, body_topic = _http_request(
            "PUT", f"{base_url}/topics/{topic_name}", headers=json_headers, body_bytes=b"{}"
        )
        if status_topic not in (200, 409):
            raise RuntimeError(
                f"Failed creating Pub/Sub topic {topic_name} ({status_topic}): {body_topic.decode('utf-8', 'ignore')}"
            )
        subscription_payload = json.dumps({"topic": topic_path, "ackDeadlineSeconds": 10}).encode("utf-8")
        status_subscription, body_subscription = _http_request(
            "PUT",
            f"{base_url}/subscriptions/{subscription_name}",
            headers=json_headers,
            body_bytes=subscription_payload,
        )
        if status_subscription not in (200, 409):
            raise RuntimeError(
                f"Failed creating Pub/Sub subscription {subscription_name} "
                f"({status_subscription}): {body_subscription.decode('utf-8', 'ignore')}"
            )


def _authenticate_demo_admin(api_base_url: str) -> str:
    body = json.dumps({
        "tenantCode": DEFAULT_TENANT_CODE,
        "email": DEFAULT_DEMO_ADMIN_EMAIL,
        "password": DEFAULT_DEMO_ADMIN_PASSWORD,
    }).encode("utf-8")
    status_code, response_bytes = _http_request(
        "POST",
        f"{api_base_url}/api/v1/auth/login",
        headers={"Content-Type": "application/json"},
        body_bytes=body,
    )
    if status_code != 200:
        raise RuntimeError(f"Demo admin login failed (HTTP {status_code}): {response_bytes.decode('utf-8', 'ignore')}")
    payload = json.loads(response_bytes.decode("utf-8"))
    token = str(payload.get("accessToken") or "").strip()
    if not token:
        raise RuntimeError("Demo admin login returned empty accessToken")
    return token


def _fetch_order_ids(api_base_url: str, access_token: str, business_date: str) -> set[str]:
    status_code, response_bytes = _http_request(
        "GET",
        f"{api_base_url}/api/v1/orders?from={business_date}&to={business_date}&limit=200",
        headers={"Authorization": f"Bearer {access_token}"},
    )
    if status_code != 200:
        raise RuntimeError(f"Order list query failed (HTTP {status_code}): {response_bytes.decode('utf-8', 'ignore')}")
    payload = json.loads(response_bytes.decode("utf-8"))
    order_items = payload if isinstance(payload, list) else (payload.get("items") or payload.get("content") or [])
    return {str(item.get("externalOrderId") or "") for item in order_items if isinstance(item, dict)}


def _run_reconciliation(api_base_url: str, access_token: str, business_date: str) -> dict[str, Any]:
    status_code, response_bytes = _http_request(
        "POST",
        f"{api_base_url}/api/v1/reconciliations/run",
        headers={"Authorization": f"Bearer {access_token}", "Content-Type": "application/json"},
        body_bytes=json.dumps({"businessDate": business_date}).encode("utf-8"),
    )
    if status_code not in (200, 201):
        raise RuntimeError(f"Reconciliation failed (HTTP {status_code}): {response_bytes.decode('utf-8', 'ignore')}")
    return dict(json.loads(response_bytes.decode("utf-8")))


def _wait_for_reconciliation_matched(
    api_base_url: str,
    access_token: str,
    business_date: str,
    timeout_seconds: float = RECONCILIATION_MATCH_TIMEOUT_SECONDS,
) -> tuple[dict[str, Any], float]:
    """Poll 3-way reconciliation until MATCHED (asynchronous voucher pipeline settles) or the timeout elapses."""
    started = time.monotonic()
    reconciliation_view = _run_reconciliation(api_base_url, access_token, business_date)
    while time.monotonic() - started < timeout_seconds:
        if reconciliation_view.get("status") == "MATCHED" and int(reconciliation_view.get("discrepancyKrw", -1)) == 0:
            break
        time.sleep(1.0)
        reconciliation_view = _run_reconciliation(api_base_url, access_token, business_date)
    return reconciliation_view, round(time.monotonic() - started, 2)


def _send_signed_webhook_to_edge(
    web_base_url: str,
    platform_code: str,
    event_id: str,
    order_id: str,
    ordered_at_utc: dt.datetime,
    amount_krw: int,
) -> tuple[int, dict[str, Any]]:
    raw_bytes = build_delivery_webhook_payload(
        platform_code, event_id, order_id, DEFAULT_STORE_CODE, ordered_at_utc, amount_krw
    )
    timestamp_seconds = int(time.time())
    signature = compute_webhook_hmac_signature(DEFAULT_WEBHOOK_SECRETS[platform_code], timestamp_seconds, raw_bytes)
    status_code, body_bytes = _http_request(
        "POST",
        f"{web_base_url}/webhooks/{platform_code.lower()}/events",
        headers={
            "Content-Type": "application/json",
            "X-Settlebook-Tenant": DEFAULT_TENANT_CODE,
            "X-Settlebook-Timestamp": str(timestamp_seconds),
            "X-Settlebook-Signature": signature,
        },
        body_bytes=raw_bytes,
    )
    parsed = json.loads(body_bytes.decode("utf-8")) if body_bytes else {}
    return status_code, parsed


def _wait_for_orders_drained(
    api_base_url: str,
    access_token: str,
    business_date: str,
    expected_order_ids: set[str],
    timeout_seconds: float = 45.0,
) -> float:
    started = time.monotonic()
    deadline = started + timeout_seconds
    last_error = "orders not yet visible"
    while time.monotonic() < deadline:
        try:
            current_ids = _fetch_order_ids(api_base_url, access_token, business_date)
            if expected_order_ids.issubset(current_ids):
                return round(time.monotonic() - started, 2)
            last_error = f"visible={len(expected_order_ids.intersection(current_ids))}/{len(expected_order_ids)}"
        except Exception as poll_error:  # noqa: BLE001
            last_error = str(poll_error)
        time.sleep(0.5)
    raise RuntimeError(f"Timed out waiting for orders {sorted(expected_order_ids)} to drain ({last_error})")


def _spawn_simulator_process(sim_jar_path: Path, ports: DrillPorts, log_file: Path) -> subprocess.Popen[bytes]:
    env = os.environ.copy()
    env.update({
        "SERVER_PORT": str(ports.sim_port),
        "SIMULATOR_TARGET_API_BASE_URL": f"http://127.0.0.1:{ports.api_port}",
    })
    handle = log_file.open("ab")
    return subprocess.Popen(
        ["java", "-Xmx256m", "-jar", str(sim_jar_path)],
        cwd=str(REPOSITORY_ROOT),
        env=env,
        stdout=handle,
        stderr=subprocess.STDOUT,
    )


def _spawn_api_process(jar_path: Path, ports: DrillPorts, log_file: Path) -> subprocess.Popen[bytes]:
    env = os.environ.copy()
    env.update({
        "SERVER_PORT": str(ports.api_port),
        "SPRING_PROFILES_ACTIVE": "demo",
        "SPRING_DATASOURCE_URL": f"jdbc:postgresql://127.0.0.1:{ports.postgres_port}/settlebook_settlement",
        "SPRING_DATASOURCE_USERNAME": "settlebook_app",
        "SPRING_DATASOURCE_PASSWORD": "settlebook_app_dev",
        "SPRING_FLYWAY_USER": "settlebook_admin",
        "SPRING_FLYWAY_PASSWORD": "settlebook_admin_dev",
        "GCP_PROJECT_ID": PUBSUB_PROJECT_ID,
        "GCP_PUBSUB_ENABLED": "true",
        "SPRING_CLOUD_GCP_PUBSUB_EMULATOR_HOST": f"127.0.0.1:{ports.pubsub_port}",
        "SETTLEBOOK_PUBSUB_RAW_WEBHOOK_SUB": RAW_WEBHOOK_SUBSCRIPTION,
        "SETTLEBOOK_PUBSUB_RAW_WEBHOOK_SUBSCRIBER_ENABLED": "true",
        "SETTLEBOOK_PUBSUB_VOUCHER_SUB": VOUCHER_CREATED_SUBSCRIPTION,
        "SETTLEBOOK_PUBSUB_SUBSCRIBER_ENABLED": "true",
        "SETTLEBOOK_OUTBOX_INLINE_FLUSH": "true",
        "SETTLEBOOK_ERP_BASE_URL": f"http://127.0.0.1:{ports.sim_port}",
        "SETTLEBOOK_CACHE_L2_PROVIDER": "valkey",
        "SETTLEBOOK_CACHE_L2_URI": f"redis://127.0.0.1:{ports.valkey_port}",
        "SETTLEBOOK_CACHE_L2_TIMEOUT_MS": "200",
        "SETTLEBOOK_SECURITY_WEBHOOK_ENCRYPTION_KEY_BASE64": base64.b64encode(b"0123456789abcdef0123456789abcdef").decode("ascii"),
    })
    handle = log_file.open("ab")
    return subprocess.Popen(
        ["java", "-Xmx512m", "-jar", str(jar_path)],
        cwd=str(REPOSITORY_ROOT),
        env=env,
        stdout=handle,
        stderr=subprocess.STDOUT,
    )


def _spawn_web_process(ports: DrillPorts, log_file: Path) -> subprocess.Popen[bytes]:
    standalone_server = REPOSITORY_ROOT / "frontend" / ".next" / "standalone" / "server.js"
    if not standalone_server.is_file():
        raise RuntimeError(
            "frontend/.next/standalone/server.js not found; run 'npm --prefix frontend run build' first"
        )
    env = os.environ.copy()
    env.update({
        "PORT": str(ports.web_port),
        "HOSTNAME": "127.0.0.1",
        "INTERNAL_API_URL": f"http://127.0.0.1:{ports.api_port}",
        "WEBHOOK_PUBSUB_INGEST_ENABLED": "true",
        "GCP_PROJECT_ID": PUBSUB_PROJECT_ID,
        "WEBHOOK_PUBSUB_TOPIC": RAW_WEBHOOK_TOPIC,
        "PUBSUB_EMULATOR_HOST": f"127.0.0.1:{ports.pubsub_port}",
    })
    handle = log_file.open("ab")
    return subprocess.Popen(
        ["node", str(standalone_server)],
        cwd=str(standalone_server.parent),
        env=env,
        stdout=handle,
        stderr=subprocess.STDOUT,
    )


def _terminate_process(proc: subprocess.Popen[bytes] | None) -> None:
    if proc is None or proc.poll() is not None:
        return
    proc.send_signal(signal.SIGTERM)
    try:
        proc.wait(timeout=10)
    except subprocess.TimeoutExpired:
        proc.kill()
        proc.wait(timeout=5)


def _find_boot_jar(module_name: str) -> Path:
    libs_dir = REPOSITORY_ROOT / "backend" / module_name / "build" / "libs"
    candidates = sorted(p for p in libs_dir.glob("*.jar") if not p.name.endswith("-plain.jar"))
    if not candidates:
        raise RuntimeError(f"{module_name} bootJar not found; run './backend/gradlew -p backend :{module_name}:bootJar'")
    return candidates[-1]


def _execute_valkey_outage_drill(
    valkey_container: str,
    api_base_url: str,
    access_token: str,
    business_date: str,
) -> dict[str, Any]:
    headers = {"Authorization": f"Bearer {access_token}"}
    warm_status, _ = _http_request("GET", f"{api_base_url}/api/v1/rules", headers=headers)
    _run_checked(["docker", "stop", valkey_container])
    fail_open_statuses: list[int] = []
    for _ in range(5):
        status_code, _ = _http_request("GET", f"{api_base_url}/api/v1/rules", headers=headers)
        fail_open_statuses.append(status_code)
    recon = _run_reconciliation(api_base_url, access_token, business_date)
    _run_checked(["docker", "start", valkey_container])
    time.sleep(1.5)
    recovered_status, _ = _http_request("GET", f"{api_base_url}/api/v1/rules", headers=headers)
    passed = (
        warm_status == 200
        and all(code == 200 for code in fail_open_statuses)
        and recovered_status == 200
        and int(recon.get("discrepancyKrw", -1)) == 0
    )
    return {
        "passed": passed,
        "warm_read_status": warm_status,
        "fail_open_read_statuses": fail_open_statuses,
        "http_5xx_count": sum(1 for code in fail_open_statuses if code >= 500),
        "recovered_read_status": recovered_status,
        "reconciliation_discrepancy_krw": int(recon.get("discrepancyKrw", -1)),
    }


def _execute_database_outage_drill(
    postgres_container: str,
    web_base_url: str,
    api_base_url: str,
    access_token: str,
    business_date: str,
    ordered_at_utc: dt.datetime,
) -> dict[str, Any]:
    _run_checked(["docker", "stop", postgres_container])
    time.sleep(1.5)
    db_down_read_status, _ = _http_request(
        "GET", f"{api_base_url}/api/v1/orders?from={business_date}&to={business_date}",
        headers={"Authorization": f"Bearer {access_token}"},
    )
    platforms = ("BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM", "BAEMIN_SIM", "COUPANG_EATS_SIM")
    expected_ids: set[str] = set()
    edge_statuses: list[int] = []
    for idx, platform in enumerate(platforms, 1):
        order_id = f"DRILL-DB-{idx:02d}"
        expected_ids.add(order_id)
        status_code, _ = _send_signed_webhook_to_edge(
            web_base_url, platform, f"evt-drill-db-{idx:02d}", order_id, ordered_at_utc, 15_000 + idx * 1_000
        )
        edge_statuses.append(status_code)

    _run_checked(["docker", "start", postgres_container])
    drain_seconds = _wait_for_orders_drained(api_base_url, access_token, business_date, expected_ids, timeout_seconds=60.0)
    # Re-send duplicate of order #1 to prove idempotency after DB recovery
    dup_status, _ = _send_signed_webhook_to_edge(
        web_base_url, "BAEMIN_SIM", "evt-drill-db-01", "DRILL-DB-01", ordered_at_utc, 16_000
    )
    time.sleep(2.0)
    final_ids = _fetch_order_ids(api_base_url, access_token, business_date)
    recon, reconciliation_settle_seconds = _wait_for_reconciliation_matched(api_base_url, access_token, business_date)
    recovered_count = len(expected_ids.intersection(final_ids))
    passed = (
        db_down_read_status >= 500
        and all(code == 202 for code in edge_statuses)
        and dup_status == 202
        and recovered_count == len(expected_ids)
        and recon.get("status") == "MATCHED"
        and int(recon.get("discrepancyKrw", -1)) == 0
    )
    return {
        "passed": passed,
        "db_down_api_status": db_down_read_status,
        "webhooks_sent_during_outage": len(expected_ids),
        "edge_http_202_count": sum(1 for code in edge_statuses if code == 202),
        "duplicate_redelivery_edge_status": dup_status,
        "orders_recovered_after_db_restart": recovered_count,
        "drain_elapsed_seconds": drain_seconds,
        "reconciliation_status": recon.get("status"),
        "reconciliation_settle_seconds": reconciliation_settle_seconds,
        "reconciliation_discrepancy_krw": int(recon.get("discrepancyKrw", -1)),
    }


def _execute_was_outage_drill(
    jar_path: Path,
    ports: DrillPorts,
    api_proc: subprocess.Popen[bytes],
    api_log: Path,
    web_base_url: str,
    api_base_url: str,
    business_date: str,
    ordered_at_utc: dt.datetime,
) -> tuple[dict[str, Any], subprocess.Popen[bytes]]:
    _terminate_process(api_proc)
    was_unreachable = False
    try:
        _http_request("GET", f"{api_base_url}/actuator/health/liveness", timeout_seconds=2.0)
    except Exception:  # noqa: BLE001
        was_unreachable = True

    platforms = ("YOGIYO_SIM", "BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM", "BAEMIN_SIM")
    expected_ids: set[str] = set()
    edge_statuses: list[int] = []
    for idx, platform in enumerate(platforms, 1):
        order_id = f"DRILL-WAS-{idx:02d}"
        expected_ids.add(order_id)
        status_code, _ = _send_signed_webhook_to_edge(
            web_base_url, platform, f"evt-drill-was-{idx:02d}", order_id, ordered_at_utc, 20_000 + idx * 1_000
        )
        edge_statuses.append(status_code)

    restarted_api = _spawn_api_process(jar_path, ports, api_log)
    _wait_http_ok(f"{api_base_url}/actuator/health/liveness", timeout_seconds=90.0)
    access_token = _authenticate_demo_admin(api_base_url)
    drain_seconds = _wait_for_orders_drained(api_base_url, access_token, business_date, expected_ids, timeout_seconds=60.0)
    final_ids = _fetch_order_ids(api_base_url, access_token, business_date)
    recon, reconciliation_settle_seconds = _wait_for_reconciliation_matched(api_base_url, access_token, business_date)
    recovered_count = len(expected_ids.intersection(final_ids))
    passed = (
        was_unreachable
        and all(code == 202 for code in edge_statuses)
        and recovered_count == len(expected_ids)
        and recon.get("status") == "MATCHED"
        and int(recon.get("discrepancyKrw", -1)) == 0
    )
    return {
        "passed": passed,
        "was_confirmed_unreachable": was_unreachable,
        "webhooks_sent_during_outage": len(expected_ids),
        "edge_http_202_count": sum(1 for code in edge_statuses if code == 202),
        "orders_recovered_after_was_restart": recovered_count,
        "drain_elapsed_seconds": drain_seconds,
        "reconciliation_status": recon.get("status"),
        "reconciliation_settle_seconds": reconciliation_settle_seconds,
        "reconciliation_discrepancy_krw": int(recon.get("discrepancyKrw", -1)),
    }, restarted_api


def run_live_outage_drills() -> dict[str, Any]:
    """Spin up isolated Docker PG18+Valkey8+Pub/Sub + live Simulator + live API + live Web and run all 3 outage drills."""
    jar_path = _find_boot_jar("settlebook-api")
    sim_jar_path = _find_boot_jar("external-simulator")
    ports = DrillPorts(
        postgres_port=_allocate_free_port(),
        valkey_port=_allocate_free_port(),
        pubsub_port=_allocate_free_port(),
        sim_port=_allocate_free_port(),
        api_port=_allocate_free_port(),
        web_port=_allocate_free_port(),
    )
    suffix = str(int(time.time()))[-6:]
    pg_name = f"settlebook-drill-pg-{suffix}"
    vk_name = f"settlebook-drill-vk-{suffix}"
    ps_name = f"settlebook-drill-ps-{suffix}"
    log_dir = Path("/tmp") / f"settlebook-outage-drill-{suffix}"
    log_dir.mkdir(parents=True, exist_ok=True)
    sim_log = log_dir / "simulator.log"
    api_log = log_dir / "api.log"
    web_log = log_dir / "web.log"

    sim_proc: subprocess.Popen[bytes] | None = None
    api_proc: subprocess.Popen[bytes] | None = None
    web_proc: subprocess.Popen[bytes] | None = None
    try:
        init_sql_dir = REPOSITORY_ROOT / "infra" / "local" / "postgres"
        _run_checked([
            "docker", "run", "-d", "--name", pg_name,
            "-e", "POSTGRES_DB=settlebook_settlement",
            "-e", "POSTGRES_USER=settlebook_admin",
            "-e", "POSTGRES_PASSWORD=settlebook_admin_dev",
            "-v", f"{init_sql_dir}:/docker-entrypoint-initdb.d:ro",
            "-p", f"127.0.0.1:{ports.postgres_port}:5432",
            "postgres:18-alpine",
        ])
        _run_checked([
            "docker", "run", "-d", "--name", vk_name,
            "-p", f"127.0.0.1:{ports.valkey_port}:6379",
            "valkey/valkey:8-alpine",
        ])
        _run_checked([
            "docker", "run", "-d", "--name", ps_name,
            "-p", f"127.0.0.1:{ports.pubsub_port}:8085",
            "gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators",
            "gcloud", "beta", "emulators", "pubsub", "start",
            "--host-port=0.0.0.0:8085",
            f"--project={PUBSUB_PROJECT_ID}",
        ])
        # Wait for PostgreSQL and Pub/Sub emulator readiness
        for _ in range(40):
            ready = subprocess.run(
                ["docker", "exec", pg_name, "pg_isready", "-U", "settlebook_admin", "-d", "settlebook_settlement"],
                capture_output=True, check=False,
            )
            if ready.returncode == 0:
                break
            time.sleep(0.5)
        _wait_http_ok(f"http://127.0.0.1:{ports.pubsub_port}/v1/projects/{PUBSUB_PROJECT_ID}/topics", timeout_seconds=45.0)
        _provision_pubsub_topic_and_subscription(ports.pubsub_port)

        sim_base_url = f"http://127.0.0.1:{ports.sim_port}"
        api_base_url = f"http://127.0.0.1:{ports.api_port}"
        web_base_url = f"http://127.0.0.1:{ports.web_port}"
        sim_proc = _spawn_simulator_process(sim_jar_path, ports, sim_log)
        api_proc = _spawn_api_process(jar_path, ports, api_log)
        web_proc = _spawn_web_process(ports, web_log)
        _wait_http_ok(f"{sim_base_url}/actuator/health/liveness", timeout_seconds=60.0)
        _wait_http_ok(f"{api_base_url}/actuator/health/liveness", timeout_seconds=90.0)
        _wait_http_ok(f"{web_base_url}/health", timeout_seconds=30.0)

        access_token = _authenticate_demo_admin(api_base_url)
        now_utc = dt.datetime.now(dt.timezone.utc)
        business_date = (now_utc + dt.timedelta(hours=9)).strftime("%Y-%m-%d")

        valkey_result = _execute_valkey_outage_drill(vk_name, api_base_url, access_token, business_date)
        database_result = _execute_database_outage_drill(
            pg_name, web_base_url, api_base_url, access_token, business_date, now_utc
        )
        was_result, api_proc = _execute_was_outage_drill(
            jar_path, ports, api_proc, api_log, web_base_url, api_base_url, business_date, now_utc
        )

        report = evaluate_drill_results({
            "valkey_outage": valkey_result,
            "database_outage": database_result,
            "was_outage": was_result,
        })
        report["executed_at_utc"] = now_utc.strftime("%Y-%m-%dT%H:%M:%SZ")
        report["stack"] = {
            "postgres_image": "postgres:18-alpine",
            "valkey_image": "valkey/valkey:8-alpine",
            "pubsub_image": "gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators",
            "edge_gateway": "settlebook-web (Next.js standalone, WEBHOOK_PUBSUB_INGEST_ENABLED=true)",
            "api_runtime": "settlebook-api (Java 25 JVM, PubSubRawWebhookSubscriber)",
        }
        return report
    finally:
        _terminate_process(web_proc)
        _terminate_process(api_proc)
        _terminate_process(sim_proc)
        for container_name in (pg_name, vk_name, ps_name):
            subprocess.run(["docker", "rm", "-f", container_name], capture_output=True, check=False)


def main(argv: list[str] | None = None) -> int:
    """CLI entry point for live 3-tier outage resilience drills."""
    parser = argparse.ArgumentParser(description="Run live Valkey, PostgreSQL 18, and WAS outage resilience drills.")
    parser.add_argument("--dry-run", action="store_true", help="Print drill scenario plan without launching containers")
    parser.add_argument("--output", default="", help="Optional JSON file path to persist drill report")
    parsed_args = parser.parse_args(argv)

    if parsed_args.dry_run:
        plan = {
            "schema_version": 1,
            "mode": "dry-run",
            "drills": ["valkey_outage", "database_outage", "was_outage"],
            "raw_webhook_topic": RAW_WEBHOOK_TOPIC,
            "raw_webhook_subscription": RAW_WEBHOOK_SUBSCRIPTION,
        }
        print(json.dumps(plan, ensure_ascii=False, indent=2))
        return 0

    report = run_live_outage_drills()
    rendered = json.dumps(report, ensure_ascii=False, indent=2) + "\n"
    if parsed_args.output:
        output_path = Path(parsed_args.output)
        output_path.parent.mkdir(parents=True, exist_ok=True)
        output_path.write_text(rendered, encoding="utf-8")
    print(rendered)
    return 0 if report.get("verdict") == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
