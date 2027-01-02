#!/usr/bin/env python3
# ---
# title: scripts/infra/live_pricing
# description: 'Google Cloud Billing Catalog API 기반 실시간 서울 리전 단가 조회, Settlebook 정산 주문 단위 원가 시뮬레이터 및 Infracost 리소스 비용 병합 CLI'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-14'
# updated_date: '2027-01-02'
# ---
# [왜] Infracost 정적 분석은 Terraform에 선언된 인프라 정가만 산출하며, 오늘 기준 서울 리전(asia-northeast3)
#   공식 초당·시간당 단가와 정산 주문 1건·1만 건·10만 건·100만 건당 단위 원가(Unit Cost)를 계산하지 못한다.
# [동작] 무료 Google Cloud Billing Catalog API(cloudbilling.googleapis.com)에서 기본 서버리스 모드
#   (Cloud Run v2·Cloud SQL·Artifact Registry·Secret Manager, --mode serverless) 또는 선택 GKE 모드(--mode gke)의
#   공식 SKU 단가를 실시간 조회해 월 원가·주문량별 한계/총배부 단위 원가를 계산하고 로컬 Infracost와 병합 출력한다.
# [확인] scripts/infra/test_live_pricing.py 모의 JSON 단위 테스트와 실제 make pricing 서울 리전 실측 실행으로 검증했다.
# [한계] 실제 청구서의 약정 할인(CUD)·부가가치세·네트워크 송신 변동 트래픽·무료 티어 교차 프로젝트 소진분은
#   Google Cloud Billing 콘솔 청구 정산 영역으로 경계를 두며, 런타임 서버(settlebook-api)에는 외부 호출 의존을 추가하지 않는다.

from __future__ import annotations

import argparse
import dataclasses
import datetime
import json
import os
import pathlib
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from typing import Any, Callable, Mapping, Sequence

# Google Cloud Billing Catalog 공식 서비스 식별자 (https://cloudbilling.googleapis.com/v1/services)
SERVICE_IDS: dict[str, str] = {
    "cloud_run": "152E-C115-5142",
    "gke": "CCD8-9BF1-090E",
    "cloudsql": "9662-B51E-5089",
    "pubsub": "A1E8-BE35-7EBC",
    "artifact_registry": "149C-F9EC-3994",
    "secret_manager": "EE82-7A5E-871C",
}

MODE_SERVICES: dict[str, tuple[str, ...]] = {
    "serverless": ("cloud_run", "cloudsql", "artifact_registry", "secret_manager"),
    "gke": ("gke", "cloudsql", "pubsub", "artifact_registry", "secret_manager"),
}

HOURS_PER_MONTH = 730.0
SECONDS_PER_HOUR = 3600.0
MIB_PER_GIB = 1024.0
GIB_PER_TIB = 1024.0
KIB_PER_GIB = 1024.0 * 1024.0
PUBSUB_MIN_BILLABLE_KIB = 1.0  # Google Cloud Pub/Sub 메시지 1건 최소 과금 단위 1 KiB ---- 1

GKE_FREE_CLUSTER_CREDIT_USD = 74.40
AI_ULTRA_MONTHLY_CREDIT_USD = 100.00
NET_CASH_CAP_USD = 10.00
DEFAULT_KRW_PER_USD = 1400.0

BILLING_API_BASE = "https://cloudbilling.googleapis.com/v1"


class PricingCatalogError(RuntimeError):
    """Raised when official Cloud Billing Catalog SKUs cannot be fetched or matched."""


@dataclasses.dataclass(frozen=True)
class PriceTier:
    start_usage: float
    unit_price_usd: float


@dataclasses.dataclass(frozen=True)
class SkuRate:
    key: str
    service_name: str
    sku_id: str
    description: str
    region: str
    usage_unit: str
    tiers: tuple[PriceTier, ...]
    effective_time: str = ""

    @property
    def free_tier_limit(self) -> float:
        """Returns the free usage threshold before paid billing begins."""
        if len(self.tiers) >= 2 and self.tiers[0].unit_price_usd == 0.0:
            return self.tiers[1].start_usage
        return 0.0

    @property
    def paid_unit_price_usd(self) -> float:
        """Returns the first non-zero marginal unit price (or 0.0 if always free)."""
        for tier in self.tiers:
            if tier.unit_price_usd > 0.0:
                return tier.unit_price_usd
        return 0.0

    def compute_tiered_cost(self, usage_amount: float) -> float:
        """Computes progressive tiered cost for a given usage in this SKU's usage_unit."""
        if usage_amount <= 0.0 or not self.tiers:
            return 0.0
        ordered = sorted(self.tiers, key=lambda t: t.start_usage)
        total = 0.0
        for idx, tier in enumerate(ordered):
            if usage_amount <= tier.start_usage:
                break
            upper = ordered[idx + 1].start_usage if idx + 1 < len(ordered) else usage_amount
            billable = max(0.0, min(usage_amount, upper) - tier.start_usage)
            total += billable * tier.unit_price_usd
        return total


@dataclasses.dataclass(frozen=True)
class LiveCatalogSnapshot:
    region: str
    currency: str
    fetched_at_utc: str
    rates: Mapping[str, SkuRate]


@dataclasses.dataclass(frozen=True)
class WorkloadProfile:
    """Settlebook production baseline workload & order settlement assumptions."""

    deploy_mode: str = "serverless"
    region: str = "asia-northeast3"
    monthly_orders: int = 100_000
    avg_order_cpu_ms: float = 35.0
    order_pubsub_payload_kib: float = 4.0
    order_db_footprint_kib: float = 3.0
    # Cloud Run 서버리스(web+api+sim 요청 기반 1 vCPU · 1 GiB RAM · 주문당 3회 내부/외부 요청 가정)
    serverless_order_vcpu: float = 1.0
    serverless_order_ram_gib: float = 1.0
    serverless_requests_per_order: float = 3.0
    # 선택 GKE 모드 Helm values-prod.yaml + values.yaml 파드 요청 합계 (api 0.5/0.75 + web 0.25/0.5 + sim 0.25/0.5)
    baseline_vcpu: float = 1.00
    baseline_ram_gib: float = 1.75
    baseline_ephemeral_gib: float = 3.00
    # infra/terraform/cloudsql.tf + secrets.tf 기준
    db_ssd_gib: float = 20.0
    db_backup_gib: float = 5.0
    artifact_registry_gib: float = 1.5
    secret_versions: int = 5
    secret_monthly_accesses: int = 2_000
    # 선택 GKE 모드 정적 IP 월 추정액(Infracost 병합 시 실측값 우선 반영)
    static_ip_monthly_usd: float = 10.95
    krw_per_usd: float = DEFAULT_KRW_PER_USD


@dataclasses.dataclass(frozen=True)
class InfracostResourceRow:
    resource: str
    monthly_cost_usd: float
    count: int = 1


@dataclasses.dataclass(frozen=True)
class VolumeScenario:
    monthly_orders: int
    variable_pubsub_usd: float
    variable_db_growth_usd: float
    variable_extra_compute_usd: float
    variable_total_usd: float
    gross_monthly_usd: float
    net_monthly_usd: float
    marginal_cost_per_order_usd: float
    fully_loaded_gross_per_order_usd: float
    fully_loaded_net_per_order_usd: float


@dataclasses.dataclass(frozen=True)
class PricingReport:
    snapshot: LiveCatalogSnapshot
    profile: WorkloadProfile
    baseline_breakdown_usd: dict[str, float]
    baseline_monthly_gross_usd: float
    baseline_monthly_net_usd: float
    scenarios: list[VolumeScenario]
    infracost_resources: list[InfracostResourceRow]
    infracost_source: str


# ---------------------------------------------------------------------------
# Functional Core: SKU 파싱 · 매칭 · 단위 원가 시뮬레이션 (순수 함수)
# ---------------------------------------------------------------------------


def parse_money_usd(unit_price: Mapping[str, Any]) -> float:
    """Converts Google Cloud Billing Money {units, nanos} into float USD."""
    units = int(str(unit_price.get("units", "0") or "0"))
    nanos = int(unit_price.get("nanos", 0) or 0)
    return units + (nanos / 1_000_000_000.0)


def parse_sku_rate(key: str, service_name: str, region: str, raw_sku: Mapping[str, Any]) -> SkuRate:
    """Parses a raw Cloud Billing Catalog SKU JSON object into an immutable SkuRate."""
    pricing_info = raw_sku.get("pricingInfo") or []
    if not pricing_info:
        raise PricingCatalogError(f"SKU '{raw_sku.get('skuId')}' ({key}) has empty pricingInfo")
    latest_info = pricing_info[0]
    expr = latest_info.get("pricingExpression") or {}
    raw_tiers = expr.get("tieredRates") or []
    if not raw_tiers:
        raise PricingCatalogError(f"SKU '{raw_sku.get('skuId')}' ({key}) has empty tieredRates")

    tiers = tuple(
        PriceTier(
            start_usage=float(tier.get("startUsageAmount", 0.0) or 0.0),
            unit_price_usd=parse_money_usd(tier.get("unitPrice") or {}),
        )
        for tier in raw_tiers
    )
    usage_unit = str(expr.get("usageUnitDescription") or expr.get("usageUnit") or "unit")
    sku_regions = raw_sku.get("serviceRegions") or []
    resolved_region = region if region in sku_regions else (sku_regions[0] if sku_regions else "global")
    return SkuRate(
        key=key,
        service_name=service_name,
        sku_id=str(raw_sku.get("skuId", "")),
        description=str(raw_sku.get("description", "")),
        region=resolved_region,
        usage_unit=usage_unit,
        tiers=tiers,
        effective_time=str(latest_info.get("effectiveTime", "")),
    )


def _has_any(text: str, needles: Sequence[str]) -> bool:
    return any(needle in text for needle in needles)


def build_sku_matchers(region: str) -> dict[str, dict[str, tuple[str, Callable[[Mapping[str, Any]], bool]]]]:
    """Returns per-service predicate matchers targeting Settlebook's exact SKUs for the region."""
    region_lower = region.lower()

    def is_on_demand(sku: Mapping[str, Any]) -> bool:
        usage_type = str((sku.get("category") or {}).get("usageType", ""))
        return usage_type == "OnDemand"

    def in_region(sku: Mapping[str, Any]) -> bool:
        regions = [str(r).lower() for r in (sku.get("serviceRegions") or [])]
        return region_lower in regions

    def in_region_or_global(sku: Mapping[str, Any]) -> bool:
        regions = [str(r).lower() for r in (sku.get("serviceRegions") or [])]
        return region_lower in regions or "global" in regions

    run_exclude = ("commitment", "cud", "min instance", "idle", "gpu", "nvidia", "tier 2")
    gke_exclude = (
        "spot", "gpu", "accelerator", "balanced", "performance", "arm", "scale-out",
        "c3", "c4", "n2", "t2", "g2", "a2", "a3", "h3", "windows", "commitment", "cud", "reserved",
    )
    sql_exclude = (
        "regional", "ha", "enterprise plus", "commitment", "extended", "replica",
        "trial", "fdc", "mysql", "sql server", "oracle", "hyperdisk", "archive",
    )

    return {
        "cloud_run": {
            "cloud_run_cpu_sec": (
                "Google Cloud Run v2",
                lambda s: (
                    str(s.get("skuId", "")) == "085C-A237-027A" and in_region(s)
                )
                or (
                    is_on_demand(s)
                    and in_region(s)
                    and "services cpu" in str(s.get("description", "")).lower()
                    and "request-based" in str(s.get("description", "")).lower()
                    and not _has_any(str(s.get("description", "")).lower(), run_exclude)
                ),
            ),
            "cloud_run_mem_gib_sec": (
                "Google Cloud Run v2",
                lambda s: (
                    str(s.get("skuId", "")) == "600C-3782-6708" and in_region(s)
                )
                or (
                    is_on_demand(s)
                    and in_region(s)
                    and "services memory" in str(s.get("description", "")).lower()
                    and "request-based" in str(s.get("description", "")).lower()
                    and not _has_any(str(s.get("description", "")).lower(), run_exclude)
                ),
            ),
            "cloud_run_requests": (
                "Google Cloud Run v2",
                lambda s: (
                    str(s.get("skuId", "")) == "2DA5-55D3-E679" and in_region_or_global(s)
                )
                or (
                    is_on_demand(s)
                    and in_region_or_global(s)
                    and "requests" in str(s.get("description", "")).lower()
                    and not _has_any(str(s.get("description", "")).lower(), run_exclude)
                ),
            ),
        },
        "gke": {
            "gke_autopilot_mcpu_hour": (
                "Google Kubernetes Engine Autopilot",
                lambda s: is_on_demand(s)
                and in_region(s)
                and "autopilot pod mcpu requests" in str(s.get("description", "")).lower()
                and not _has_any(str(s.get("description", "")).lower(), gke_exclude),
            ),
            "gke_autopilot_ram_gib_hour": (
                "Google Kubernetes Engine Autopilot",
                lambda s: is_on_demand(s)
                and in_region(s)
                and "autopilot pod memory requests" in str(s.get("description", "")).lower()
                and not _has_any(str(s.get("description", "")).lower(), gke_exclude),
            ),
            "gke_autopilot_ephemeral_gib_hour": (
                "Google Kubernetes Engine Autopilot",
                lambda s: is_on_demand(s)
                and in_region(s)
                and "autopilot pod ephemeral storage requests" in str(s.get("description", "")).lower()
                and not _has_any(str(s.get("description", "")).lower(), gke_exclude),
            ),
            "gke_autopilot_cluster_hour": (
                "Google Kubernetes Engine Autopilot",
                lambda s: is_on_demand(s)
                and in_region_or_global(s)
                and str(s.get("description", "")).strip().lower() == "autopilot kubernetes clusters",
            ),
        },
        "cloudsql": {
            "cloudsql_micro_hour": (
                "Cloud SQL for PostgreSQL",
                lambda s: is_on_demand(s)
                and in_region(s)
                and "postgresql" in str(s.get("description", "")).lower()
                and "zonal - micro instance" in str(s.get("description", "")).lower()
                and not _has_any(str(s.get("description", "")).lower(), sql_exclude),
            ),
            "cloudsql_ssd_gib_month": (
                "Cloud SQL for PostgreSQL",
                lambda s: is_on_demand(s)
                and in_region(s)
                and "postgresql" in str(s.get("description", "")).lower()
                and "zonal - standard storage" in str(s.get("description", "")).lower()
                and not _has_any(str(s.get("description", "")).lower(), sql_exclude),
            ),
            "cloudsql_backup_gib_month": (
                "Cloud SQL for PostgreSQL",
                lambda s: is_on_demand(s)
                and in_region(s)
                and "cloud sql: backups" in str(s.get("description", "")).lower()
                and not _has_any(str(s.get("description", "")).lower(), sql_exclude),
            ),
        },
        "pubsub": {
            "pubsub_delivery_tib": (
                "Cloud Pub/Sub",
                lambda s: is_on_demand(s)
                and in_region_or_global(s)
                and str(s.get("description", "")).strip().lower() == "message delivery basic",
            ),
        },
        "artifact_registry": {
            "artifact_registry_gib_month": (
                "Artifact Registry",
                lambda s: is_on_demand(s)
                and in_region_or_global(s)
                and str(s.get("description", "")).strip().lower() == "artifact registry storage",
            ),
        },
        "secret_manager": {
            "secret_version_month": (
                "Secret Manager",
                lambda s: is_on_demand(s)
                and in_region_or_global(s)
                and "secret version replica storage" in str(s.get("description", "")).lower(),
            ),
            "secret_access_op": (
                "Secret Manager",
                lambda s: is_on_demand(s)
                and in_region_or_global(s)
                and "secret access operations" in str(s.get("description", "")).lower(),
            ),
        },
    }


def match_service_skus(
    service_key: str,
    region: str,
    raw_skus: Sequence[Mapping[str, Any]],
    existing: dict[str, SkuRate] | None = None,
) -> dict[str, SkuRate]:
    """Matches target SKUs for a single service from a page or full list of raw SKU dicts."""
    matchers = build_sku_matchers(region)[service_key]
    found = dict(existing or {})
    for raw in raw_skus:
        if len(found) == len(matchers):
            break
        for rate_key, (display_service, predicate) in matchers.items():
            if rate_key in found:
                continue
            if predicate(raw):
                found[rate_key] = parse_sku_rate(rate_key, display_service, region, raw)
    return found


def parse_infracost_resource_json(raw_json_text: str) -> list[InfracostResourceRow]:
    """Parses `infracost inspect --group-by resource --json` array into sorted rows."""
    parsed = json.loads(raw_json_text)
    if not isinstance(parsed, list):
        raise ValueError("Expected JSON list from infracost inspect --group-by resource --json")
    rows: list[InfracostResourceRow] = []
    for entry in parsed:
        if not isinstance(entry, dict):
            continue
        columns = entry.get("columns") or {}
        resource = str(columns.get("resource") or entry.get("resource") or "").strip()
        if not resource:
            continue
        cost = float(entry.get("cost") or 0.0)
        count = int(entry.get("count") or 1)
        rows.append(InfracostResourceRow(resource=resource, monthly_cost_usd=cost, count=count))
    rows.sort(key=lambda r: (-r.monthly_cost_usd, r.resource))
    return rows


def _compute_serverless_pricing_report(
    snapshot: LiveCatalogSnapshot,
    profile: WorkloadProfile,
    infracost_resources: Sequence[InfracostResourceRow],
    infracost_source: str,
) -> PricingReport:
    rates = snapshot.rates
    required_keys = [
        "cloud_run_cpu_sec",
        "cloud_run_mem_gib_sec",
        "cloud_run_requests",
        "cloudsql_micro_hour",
        "cloudsql_ssd_gib_month",
        "cloudsql_backup_gib_month",
        "artifact_registry_gib_month",
        "secret_version_month",
        "secret_access_op",
    ]
    missing = [k for k in required_keys if k not in rates]
    if missing:
        raise PricingCatalogError(f"Missing required serverless SKU rates for simulation: {', '.join(missing)}")

    cloudsql_instance_usd = rates["cloudsql_micro_hour"].compute_tiered_cost(HOURS_PER_MONTH)
    cloudsql_ssd_usd = rates["cloudsql_ssd_gib_month"].compute_tiered_cost(profile.db_ssd_gib)
    cloudsql_backup_usd = rates["cloudsql_backup_gib_month"].compute_tiered_cost(profile.db_backup_gib)
    artifact_registry_usd = rates["artifact_registry_gib_month"].compute_tiered_cost(profile.artifact_registry_gib)
    secret_versions_usd = rates["secret_version_month"].compute_tiered_cost(float(profile.secret_versions))
    secret_access_usd = rates["secret_access_op"].compute_tiered_cost(float(profile.secret_monthly_accesses))

    baseline_breakdown = {
        "Cloud Run v2 3종 (web·api·simulator, min=0 유휴 0원 · Direct VPC Egress $0)": 0.0,
        "Cloud SQL PostgreSQL 18 db-f1-micro (단일 존 · 비공개 VPC · 730시간)": cloudsql_instance_usd,
        f"Cloud SQL PD-SSD 스토리지 ({profile.db_ssd_gib:.0f} GiB)": cloudsql_ssd_usd,
        f"Cloud SQL 자동 백업 ({profile.db_backup_gib:.0f} GiB)": cloudsql_backup_usd,
        f"Artifact Registry 컨테이너 저장소 ({profile.artifact_registry_gib:.1f} GiB, 무료 0.5 GiB 적용)": artifact_registry_usd,
        f"Secret Manager ({profile.secret_versions}버전 · 월 {profile.secret_monthly_accesses:,}회 조회, 무료 티어 적용)": secret_versions_usd + secret_access_usd,
    }
    baseline_gross = sum(baseline_breakdown.values())
    baseline_net = max(0.0, baseline_gross - AI_ULTRA_MONTHLY_CREDIT_USD)

    order_sec = profile.avg_order_cpu_ms / 1000.0
    vcpu_sec_per_order = order_sec * profile.serverless_order_vcpu
    mem_gib_sec_per_order = order_sec * profile.serverless_order_ram_gib
    reqs_per_order = profile.serverless_requests_per_order
    db_gib_per_order = profile.order_db_footprint_kib / KIB_PER_GIB
    db_ssd_per_gib = rates["cloudsql_ssd_gib_month"].paid_unit_price_usd

    marginal_compute_per_order_usd = (
        vcpu_sec_per_order * rates["cloud_run_cpu_sec"].paid_unit_price_usd
        + mem_gib_sec_per_order * rates["cloud_run_mem_gib_sec"].paid_unit_price_usd
        + reqs_per_order * rates["cloud_run_requests"].paid_unit_price_usd
    )
    marginal_db_per_order_usd = db_gib_per_order * db_ssd_per_gib
    marginal_per_order_usd = marginal_compute_per_order_usd + marginal_db_per_order_usd

    scenario_volumes = sorted({1, 10_000, 100_000, 1_000_000, max(1, profile.monthly_orders)})
    scenarios: list[VolumeScenario] = []
    for orders in scenario_volumes:
        var_compute = (
            rates["cloud_run_cpu_sec"].compute_tiered_cost(orders * vcpu_sec_per_order)
            + rates["cloud_run_mem_gib_sec"].compute_tiered_cost(orders * mem_gib_sec_per_order)
            + rates["cloud_run_requests"].compute_tiered_cost(orders * reqs_per_order)
        )
        monthly_db_gib = orders * db_gib_per_order
        extra_db_gib = max(0.0, monthly_db_gib - 10.0)
        var_db_growth = extra_db_gib * db_ssd_per_gib

        var_total = var_compute + var_db_growth
        gross = baseline_gross + var_total
        net = max(0.0, gross - AI_ULTRA_MONTHLY_CREDIT_USD)
        scenarios.append(
            VolumeScenario(
                monthly_orders=orders,
                variable_pubsub_usd=0.0,
                variable_db_growth_usd=var_db_growth,
                variable_extra_compute_usd=var_compute,
                variable_total_usd=var_total,
                gross_monthly_usd=gross,
                net_monthly_usd=net,
                marginal_cost_per_order_usd=marginal_per_order_usd,
                fully_loaded_gross_per_order_usd=gross / orders,
                fully_loaded_net_per_order_usd=net / orders,
            )
        )

    return PricingReport(
        snapshot=snapshot,
        profile=profile,
        baseline_breakdown_usd=baseline_breakdown,
        baseline_monthly_gross_usd=baseline_gross,
        baseline_monthly_net_usd=baseline_net,
        scenarios=scenarios,
        infracost_resources=list(infracost_resources),
        infracost_source=infracost_source,
    )


def compute_pricing_report(
    snapshot: LiveCatalogSnapshot,
    profile: WorkloadProfile,
    infracost_resources: Sequence[InfracostResourceRow] = (),
    infracost_source: str = "미병합",
) -> PricingReport:
    """Computes baseline monthly cost, unit-cost scenarios, and credit-adjusted net cost."""
    if profile.deploy_mode == "serverless":
        return _compute_serverless_pricing_report(snapshot, profile, infracost_resources, infracost_source)
    if profile.deploy_mode != "gke":
        raise PricingCatalogError(f"Unsupported deploy_mode: {profile.deploy_mode}")
    rates = snapshot.rates
    required_keys = [
        "gke_autopilot_mcpu_hour",
        "gke_autopilot_ram_gib_hour",
        "gke_autopilot_ephemeral_gib_hour",
        "gke_autopilot_cluster_hour",
        "cloudsql_micro_hour",
        "cloudsql_ssd_gib_month",
        "cloudsql_backup_gib_month",
        "pubsub_delivery_tib",
        "artifact_registry_gib_month",
        "secret_version_month",
        "secret_access_op",
    ]
    missing = [k for k in required_keys if k not in rates]
    if missing:
        raise PricingCatalogError(f"Missing required SKU rates for simulation: {', '.join(missing)}")

    # Infracost 병합 데이터에 ingress_ip 실측값이 있으면 우선 반영
    static_ip_usd = profile.static_ip_monthly_usd
    for row in infracost_resources:
        if row.resource == "google_compute_global_address.ingress_ip" and row.monthly_cost_usd > 0.0:
            static_ip_usd = row.monthly_cost_usd
            break

    vcpu_hour_usd = rates["gke_autopilot_mcpu_hour"].paid_unit_price_usd * 1000.0
    ram_gib_hour_usd = rates["gke_autopilot_ram_gib_hour"].paid_unit_price_usd
    ephemeral_gib_hour_usd = rates["gke_autopilot_ephemeral_gib_hour"].paid_unit_price_usd

    gke_cluster_usd = rates["gke_autopilot_cluster_hour"].compute_tiered_cost(HOURS_PER_MONTH)
    gke_pods_vcpu_usd = profile.baseline_vcpu * vcpu_hour_usd * HOURS_PER_MONTH
    gke_pods_ram_usd = profile.baseline_ram_gib * ram_gib_hour_usd * HOURS_PER_MONTH
    gke_pods_ephemeral_usd = profile.baseline_ephemeral_gib * ephemeral_gib_hour_usd * HOURS_PER_MONTH
    gke_pods_total_usd = gke_pods_vcpu_usd + gke_pods_ram_usd + gke_pods_ephemeral_usd

    cloudsql_instance_usd = rates["cloudsql_micro_hour"].compute_tiered_cost(HOURS_PER_MONTH)
    cloudsql_ssd_usd = rates["cloudsql_ssd_gib_month"].compute_tiered_cost(profile.db_ssd_gib)
    cloudsql_backup_usd = rates["cloudsql_backup_gib_month"].compute_tiered_cost(profile.db_backup_gib)
    artifact_registry_usd = rates["artifact_registry_gib_month"].compute_tiered_cost(profile.artifact_registry_gib)
    secret_versions_usd = rates["secret_version_month"].compute_tiered_cost(float(profile.secret_versions))
    secret_access_usd = rates["secret_access_op"].compute_tiered_cost(float(profile.secret_monthly_accesses))

    baseline_breakdown = {
        "GKE Autopilot 클러스터 관리비 (730시간)": gke_cluster_usd,
        f"GKE Autopilot 파드 3종 ({profile.baseline_vcpu:.2f} vCPU · {profile.baseline_ram_gib:.2f} GiB RAM · {profile.baseline_ephemeral_gib:.1f} GiB 임시디스크)": gke_pods_total_usd,
        "Cloud SQL PostgreSQL db-f1-micro (단일 존 · 730시간)": cloudsql_instance_usd,
        f"Cloud SQL PD-SSD 스토리지 ({profile.db_ssd_gib:.0f} GiB)": cloudsql_ssd_usd,
        f"Cloud SQL 자동 백업 ({profile.db_backup_gib:.0f} GiB)": cloudsql_backup_usd,
        "전역 고정 외부 IP (ingress_ip)": static_ip_usd,
        f"Artifact Registry 컨테이너 저장소 ({profile.artifact_registry_gib:.1f} GiB, 무료 0.5 GiB 적용)": artifact_registry_usd,
        f"Secret Manager ({profile.secret_versions}버전 · 월 {profile.secret_monthly_accesses:,}회 조회, 무료 티어 적용)": secret_versions_usd + secret_access_usd,
    }
    baseline_gross = sum(baseline_breakdown.values())
    baseline_net = max(0.0, baseline_gross - GKE_FREE_CLUSTER_CREDIT_USD - AI_ULTRA_MONTHLY_CREDIT_USD)

    # 순수 주문 1건당 한계 원가 계산 요소
    # Pub/Sub는 발행 1회 + 구독 전달 1회 = 2회 데이터 전송, 메시지당 최소 1 KiB 과금 ---- 2
    billable_kib_per_order = max(PUBSUB_MIN_BILLABLE_KIB, profile.order_pubsub_payload_kib) * 2.0
    tib_per_order = billable_kib_per_order / (KIB_PER_GIB * GIB_PER_TIB)
    pubsub_paid_per_tib = rates["pubsub_delivery_tib"].paid_unit_price_usd

    db_gib_per_order = profile.order_db_footprint_kib / KIB_PER_GIB
    db_ssd_per_gib = rates["cloudsql_ssd_gib_month"].paid_unit_price_usd

    # 주문 1건당 API 파드(0.5 vCPU, 0.75 GiB RAM) CPU 활성 시간 기준 한계 컴퓨팅 원가
    order_cpu_hours = (profile.avg_order_cpu_ms / 1000.0) / SECONDS_PER_HOUR
    marginal_compute_per_order_usd = order_cpu_hours * (0.5 * vcpu_hour_usd + 0.75 * ram_gib_hour_usd)
    marginal_pubsub_per_order_usd = tib_per_order * pubsub_paid_per_tib
    marginal_db_per_order_usd = db_gib_per_order * db_ssd_per_gib
    marginal_per_order_usd = marginal_compute_per_order_usd + marginal_pubsub_per_order_usd + marginal_db_per_order_usd

    # 기본 1개 API 파드(0.5 vCPU, HPA 목표 70% 활용)가 월간 소화 가능한 기준 CPU-초 여유량
    baseline_api_capacity_cpu_hours = 0.5 * 0.70 * HOURS_PER_MONTH

    scenario_volumes = sorted({1, 10_000, 100_000, 1_000_000, max(1, profile.monthly_orders)})
    scenarios: list[VolumeScenario] = []
    for orders in scenario_volumes:
        total_tib = orders * tib_per_order
        var_pubsub = rates["pubsub_delivery_tib"].compute_tiered_cost(total_tib)

        # 월 신규 원장 저장량이 기본 20 GiB 중 가용 10 GiB를 초과하는 증분분만 추가 스토리지로 반영
        monthly_db_gib = orders * db_gib_per_order
        extra_db_gib = max(0.0, monthly_db_gib - 10.0)
        var_db_growth = extra_db_gib * db_ssd_per_gib

        # 월 주문 처리 CPU-시간이 기본 1파드 여유량(70% 기준)을 넘을 때 HPA 자동 증설분 컴퓨팅 비용 반영
        needed_cpu_hours = orders * order_cpu_hours * 0.5
        extra_cpu_hours = max(0.0, needed_cpu_hours - baseline_api_capacity_cpu_hours)
        var_extra_compute = extra_cpu_hours * (vcpu_hour_usd + 1.5 * ram_gib_hour_usd)

        var_total = var_pubsub + var_db_growth + var_extra_compute
        gross = baseline_gross + var_total
        net = max(0.0, gross - GKE_FREE_CLUSTER_CREDIT_USD - AI_ULTRA_MONTHLY_CREDIT_USD)

        scenarios.append(
            VolumeScenario(
                monthly_orders=orders,
                variable_pubsub_usd=var_pubsub,
                variable_db_growth_usd=var_db_growth,
                variable_extra_compute_usd=var_extra_compute,
                variable_total_usd=var_total,
                gross_monthly_usd=gross,
                net_monthly_usd=net,
                marginal_cost_per_order_usd=marginal_per_order_usd,
                fully_loaded_gross_per_order_usd=gross / orders,
                fully_loaded_net_per_order_usd=net / orders,
            )
        )

    return PricingReport(
        snapshot=snapshot,
        profile=profile,
        baseline_breakdown_usd=baseline_breakdown,
        baseline_monthly_gross_usd=baseline_gross,
        baseline_monthly_net_usd=baseline_net,
        scenarios=scenarios,
        infracost_resources=list(infracost_resources),
        infracost_source=infracost_source,
    )


# ---------------------------------------------------------------------------
# Imperative Shell: Google Cloud Billing API 호출 · Infracost 병합 · 출력
# ---------------------------------------------------------------------------


def resolve_auth_headers_and_key() -> tuple[dict[str, str], str]:
    """Resolves GCP_ACCESS_TOKEN, GOOGLE_BILLING_API_KEY, or gcloud OAuth Bearer token."""
    env_token = os.environ.get("GCP_ACCESS_TOKEN", "").strip()
    if env_token:
        headers = {"Authorization": f"Bearer {env_token}"}
        quota_project = os.environ.get("GCP_BILLING_QUOTA_PROJECT", "").strip()
        if quota_project:
            headers["X-Goog-User-Project"] = quota_project
        return headers, ""

    api_key = os.environ.get("GOOGLE_BILLING_API_KEY", "").strip()
    if api_key:
        return {}, api_key

    gcloud_bin = shutil.which("gcloud")
    if not gcloud_bin:
        raise PricingCatalogError(
            "GOOGLE_BILLING_API_KEY 환경 변수가 없고 gcloud 명령도 찾을 수 없습니다. "
            "gcloud auth login 또는 GOOGLE_BILLING_API_KEY 설정 후 다시 실행하세요."
        )
    try:
        token = subprocess.check_output(
            [gcloud_bin, "auth", "print-access-token"],
            text=True,
            stderr=subprocess.PIPE,
            timeout=15,
        ).strip()
    except subprocess.CalledProcessError as exc:
        raise PricingCatalogError(
            f"gcloud auth print-access-token 실패: {exc.stderr.strip()}"
        ) from exc

    if not token:
        raise PricingCatalogError("gcloud에서 유효한 액세스 토큰을 가져오지 못했습니다.")

    headers = {"Authorization": f"Bearer {token}"}
    quota_project = os.environ.get("GCP_BILLING_QUOTA_PROJECT", "").strip()
    if quota_project:
        headers["X-Goog-User-Project"] = quota_project
    return headers, ""


def http_get_json(url: str, headers: Mapping[str, str], max_retries: int = 5) -> dict[str, Any]:
    """Performs GET request with polite exponential backoff on 429/503 rate limits."""
    for attempt in range(max_retries):
        req = urllib.request.Request(url, headers=dict(headers))
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            if exc.code in (429, 503) and attempt + 1 < max_retries:
                time.sleep(min(8.0, 1.5 * (2**attempt)))
                continue
            body = ""
            try:
                body = exc.read().decode("utf-8", errors="replace")[:300]
            except Exception:
                pass
            raise PricingCatalogError(f"Cloud Billing API HTTP {exc.code}: {body}") from exc
        except urllib.error.URLError as exc:
            if attempt + 1 < max_retries:
                time.sleep(1.0 * (attempt + 1))
                continue
            raise PricingCatalogError(f"Cloud Billing API 네트워크 오류: {exc.reason}") from exc
    raise PricingCatalogError("Cloud Billing API 재시도 한도 초과")


def fetch_service_skus_until_matched(
    service_key: str,
    region: str,
    currency: str,
    headers: Mapping[str, str],
    api_key: str,
    fetcher: Callable[[str, Mapping[str, str]], dict[str, Any]] = http_get_json,
) -> dict[str, SkuRate]:
    """Paginates a service's SKUs and stops early as soon as all required SKUs are found."""
    service_id = SERVICE_IDS[service_key]
    expected_count = len(build_sku_matchers(region)[service_key])
    found: dict[str, SkuRate] = {}
    page_token = ""

    while True:
        params: dict[str, Any] = {"pageSize": 5000, "currencyCode": currency}
        if page_token:
            params["pageToken"] = page_token
        if api_key:
            params["key"] = api_key
        url = f"{BILLING_API_BASE}/services/{service_id}/skus?{urllib.parse.urlencode(params)}"
        payload = fetcher(url, headers)
        found = match_service_skus(service_key, region, payload.get("skus") or [], existing=found)
        if len(found) == expected_count:
            break
        page_token = str(payload.get("nextPageToken") or "")
        if not page_token:
            break
        time.sleep(0.2)

    missing = set(build_sku_matchers(region)[service_key].keys()) - set(found.keys())
    if missing:
        raise PricingCatalogError(
            f"서비스 '{service_key}' ({service_id}) 리전 '{region}'에서 필수 SKU를 찾지 못했습니다: {sorted(missing)}"
        )
    return found


def fetch_live_catalog(region: str, currency: str = "USD", mode: str = "serverless") -> LiveCatalogSnapshot:
    """Fetches live official SKU prices for Settlebook GCP services in the chosen deploy mode."""
    service_keys = MODE_SERVICES.get(mode)
    if not service_keys:
        raise PricingCatalogError(f"지원하지 않는 배포 모드입니다: {mode}")
    headers, api_key = resolve_auth_headers_and_key()
    all_rates: dict[str, SkuRate] = {}
    for service_key in service_keys:
        service_rates = fetch_service_skus_until_matched(
            service_key=service_key,
            region=region,
            currency=currency,
            headers=headers,
            api_key=api_key,
        )
        all_rates.update(service_rates)

    fetched_at = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    return LiveCatalogSnapshot(
        region=region,
        currency=currency,
        fetched_at_utc=fetched_at,
        rates=all_rates,
    )


EXPECTED_INFRACOST_PATHS = ("infra/terraform",)
EXPECTED_INFRACOST_PROJECT_NAMES = ("settlebook-gcp-prod",)


def is_matching_infracost_summary(
    summary_payload: dict[str, Any],
    *,
    expected_paths: tuple[str, ...] = EXPECTED_INFRACOST_PATHS,
    expected_names: tuple[str, ...] = EXPECTED_INFRACOST_PROJECT_NAMES,
) -> bool:
    """Infracost v2 inspect --json 메타데이터가 Settlebook Terraform 프로젝트인지 검증한다."""
    details = summary_payload.get("project_details")
    if not isinstance(details, list) or not details:
        return False
    for item in details:
        if not isinstance(item, dict):
            continue
        path_val = str(item.get("path") or "").strip().strip("./")
        name_val = str(item.get("name") or "").strip()
        if path_val in expected_paths or name_val in expected_names:
            return True
    return False


def load_infracost_resources(infracost_json_path: str | None = None) -> tuple[list[InfracostResourceRow], str]:
    """Loads per-resource costs from an explicit JSON file or verified local `infracost inspect` cache."""
    if infracost_json_path:
        raw = pathlib.Path(infracost_json_path).read_text(encoding="utf-8")
        return parse_infracost_resource_json(raw), f"파일 ({infracost_json_path})"

    repo_root = pathlib.Path(__file__).resolve().parents[2]
    unified_bin = pathlib.Path.home() / "githubs" / "bin" / "infracost"
    infracost_bin = str(unified_bin) if unified_bin.exists() else shutil.which("infracost")
    if not infracost_bin:
        return [], "미설치 (건너뜀)"

    # 타 저장소 전역 캐시 오염을 차단하기 위해 먼저 inspect --json의 project_details 소유를 확인한다.
    try:
        meta = subprocess.run(
            [infracost_bin, "inspect", "--json", "--no-color"],
            cwd=str(repo_root),
            capture_output=True,
            text=True,
            timeout=15,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return [], "실행 불가 (건너뜀)"

    if meta.returncode != 0 or not meta.stdout.strip():
        return [], "로컬 스캔 캐시 없음 (infracost scan 선행 시 자동 병합)"

    try:
        meta_payload = json.loads(meta.stdout)
    except (ValueError, json.JSONDecodeError):
        return [], "캐시 메타데이터 JSON 파싱 불가 (건너뜀)"

    if not isinstance(meta_payload, dict) or not is_matching_infracost_summary(meta_payload):
        foreign = [
            str(d.get("path") or d.get("name") or "unknown")
            for d in (meta_payload.get("project_details") or [])
            if isinstance(d, dict)
        ]
        foreign_desc = ", ".join(foreign) or "unknown"
        return [], f"타 저장소 로컬 캐시 무시 ({foreign_desc} — settlebook에서 infracost scan 선행 필요)"

    try:
        proc = subprocess.run(
            [infracost_bin, "inspect", "--group-by", "resource", "--json", "--no-color"],
            cwd=str(repo_root),
            capture_output=True,
            text=True,
            timeout=15,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return [], "실행 불가 (건너뜀)"

    if proc.returncode != 0 or not proc.stdout.strip().startswith("["):
        return [], "로컬 스캔 캐시 없음 (infracost scan 선행 시 자동 병합)"

    try:
        return parse_infracost_resource_json(proc.stdout), f"로컬 Infracost 캐시 ({infracost_bin})"
    except (ValueError, json.JSONDecodeError):
        return [], "JSON 파싱 불가 (건너뜀)"


def format_krw(usd: float, krw_per_usd: float) -> str:
    won = usd * krw_per_usd
    if won < 1.0 and won > 0.0:
        return f"₩{won:.4f}"
    if won < 100.0 and won > 0.0:
        return f"₩{won:.2f}"
    return f"₩{won:,.0f}"


def render_markdown_report(report: PricingReport) -> str:
    """Renders a clear, human-readable terminal/markdown report."""
    s = report.snapshot
    p = report.profile
    r = s.rates
    is_serverless = p.deploy_mode == "serverless"
    lines: list[str] = []

    mode_label = "Cloud Run v2 서버리스(기본 · 스케일-투-제로)" if is_serverless else "GKE Autopilot 상시 클러스터(선택)"
    lines.append(f"# Settlebook 실시간 클라우드 단가 및 정산 단위 원가 시뮬레이션 ({s.region} · {mode_label})")
    lines.append(f"- 단가 출처: Google Cloud Billing Catalog API (`cloudbilling.googleapis.com`) · 조회 시각: `{s.fetched_at_utc}`")
    lines.append(f"- 환산 기준: `1 USD = {p.krw_per_usd:,.0f} KRW` · 월 시간: `{HOURS_PER_MONTH:.0f}h` · 평균 주문 처리 시간: `{p.avg_order_cpu_ms:.1f} ms`")
    lines.append("")

    lines.append("## 1. 실시간 공식 SKU 단가표 (서울 리전 기준)")
    lines.append("| 서비스 | 과금 항목 (SKU ID) | 공식 단가 (USD) | 보조 환산 / 무료 티어 |")
    lines.append("| :--- | :--- | ---: | :--- |")
    if is_serverless:
        lines.append(
            f"| Cloud Run v2 | 요청 기반 CPU (`{r['cloud_run_cpu_sec'].sku_id}`) | "
            f"`${r['cloud_run_cpu_sec'].paid_unit_price_usd:.6f}` / vCPU-초 | 무료 `{r['cloud_run_cpu_sec'].free_tier_limit:,.0f} vCPU-초/월` (유휴 시 `$0`) |"
        )
        lines.append(
            f"| Cloud Run v2 | 요청 기반 메모리 (`{r['cloud_run_mem_gib_sec'].sku_id}`) | "
            f"`${r['cloud_run_mem_gib_sec'].paid_unit_price_usd:.7f}` / GiB-초 | 무료 `{r['cloud_run_mem_gib_sec'].free_tier_limit:,.0f} GiB-초/월` (유휴 시 `$0`) |"
        )
        lines.append(
            f"| Cloud Run v2 | HTTP 요청 수 (`{r['cloud_run_requests'].sku_id}`) | "
            f"`${r['cloud_run_requests'].paid_unit_price_usd * 1_000_000:.2f}` / 100만 건 | 무료 `{r['cloud_run_requests'].free_tier_limit:,.0f}회/월` |"
        )
    else:
        vcpu_hr = r["gke_autopilot_mcpu_hour"].paid_unit_price_usd * 1000.0
        vcpu_sec = vcpu_hr / SECONDS_PER_HOUR
        ram_hr = r["gke_autopilot_ram_gib_hour"].paid_unit_price_usd
        ram_sec = ram_hr / SECONDS_PER_HOUR
        lines.append(
            f"| GKE Autopilot | Pod CPU 요청 (`{r['gke_autopilot_mcpu_hour'].sku_id}`) | "
            f"`${vcpu_hr:.5f}` / vCPU-시간 | 초당 `${vcpu_sec:.8f}` / vCPU-초 (`${r['gke_autopilot_mcpu_hour'].paid_unit_price_usd:.7f}`/mCPU-시간) |"
        )
        lines.append(
            f"| GKE Autopilot | Pod 메모리 요청 (`{r['gke_autopilot_ram_gib_hour'].sku_id}`) | "
            f"`${ram_hr:.7f}` / GiB-시간 | 초당 `${ram_sec:.9f}` / GiB-초 |"
        )
        lines.append(
            f"| GKE Autopilot | Pod 임시 디스크 (`{r['gke_autopilot_ephemeral_gib_hour'].sku_id}`) | "
            f"`${r['gke_autopilot_ephemeral_gib_hour'].paid_unit_price_usd:.7f}` / GiB-시간 | 월 GiB당 `${r['gke_autopilot_ephemeral_gib_hour'].paid_unit_price_usd * HOURS_PER_MONTH:.4f}` |"
        )
        lines.append(
            f"| GKE Autopilot | 클러스터 관리비 (`{r['gke_autopilot_cluster_hour'].sku_id}`) | "
            f"`${r['gke_autopilot_cluster_hour'].paid_unit_price_usd:.4f}` / 시간 | 월 `${r['gke_autopilot_cluster_hour'].paid_unit_price_usd * HOURS_PER_MONTH:.2f}` (무료 클러스터 크레딧 `$74.40` 상쇄) |"
        )
    lines.append(
        f"| Cloud SQL PG 18 | 단일 존 `db-f1-micro` (`{r['cloudsql_micro_hour'].sku_id}`) | "
        f"`${r['cloudsql_micro_hour'].paid_unit_price_usd:.4f}` / 시간 | 월 `${r['cloudsql_micro_hour'].paid_unit_price_usd * HOURS_PER_MONTH:.3f}` |"
    )
    lines.append(
        f"| Cloud SQL PG 18 | `PD-SSD` 스토리지 (`{r['cloudsql_ssd_gib_month'].sku_id}`) | "
        f"`${r['cloudsql_ssd_gib_month'].paid_unit_price_usd:.4f}` / GiB-월 | 20 GiB 기준 월 `${r['cloudsql_ssd_gib_month'].paid_unit_price_usd * 20:.2f}` |"
    )
    lines.append(
        f"| Cloud SQL PG 18 | 자동 백업 스토리지 (`{r['cloudsql_backup_gib_month'].sku_id}`) | "
        f"`${r['cloudsql_backup_gib_month'].paid_unit_price_usd:.4f}` / GiB-월 | 5 GiB 기준 월 `${r['cloudsql_backup_gib_month'].paid_unit_price_usd * 5:.2f}` |"
    )
    if not is_serverless:
        pubsub_free_gib = r["pubsub_delivery_tib"].free_tier_limit * GIB_PER_TIB
        lines.append(
            f"| Cloud Pub/Sub | 기본 메시지 전달 (`{r['pubsub_delivery_tib'].sku_id}`) | "
            f"`${r['pubsub_delivery_tib'].paid_unit_price_usd:.2f}` / TiB | 무료 `{pubsub_free_gib:.0f} GiB/월`, 초과 GiB당 `${r['pubsub_delivery_tib'].paid_unit_price_usd / GIB_PER_TIB:.5f}` |"
        )
    lines.append(
        f"| Artifact Registry | 이미지 저장소 (`{r['artifact_registry_gib_month'].sku_id}`) | "
        f"`${r['artifact_registry_gib_month'].paid_unit_price_usd:.4f}` / GiB-월 | 무료 `{r['artifact_registry_gib_month'].free_tier_limit:.1f} GiB/월` |"
    )
    lines.append(
        f"| Secret Manager | 활성 시크릿 버전 (`{r['secret_version_month'].sku_id}`) | "
        f"`${r['secret_version_month'].paid_unit_price_usd:.4f}` / 버전-월 | 무료 `{r['secret_version_month'].free_tier_limit:.0f}개/월` · 조회 `{r['secret_access_op'].free_tier_limit:,.0f}회/월` 무료 |"
    )
    lines.append("")

    section2_title = (
        "## 2. Settlebook 서버리스 기본 인프라 월 원가 분해 (Cloud Run v2 스케일-투-제로 + Cloud SQL 18)"
        if is_serverless
        else "## 2. Settlebook 상시 인프라 월 원가 분해 (Terraform 인프라 + Helm Autopilot 파드 3종 통합)"
    )
    lines.append(section2_title)
    lines.append("| 구성 항목 | 월 정가 (USD) | 월 정가 (KRW) |")
    lines.append("| :--- | ---: | ---: |")
    for item_name, cost_usd in report.baseline_breakdown_usd.items():
        lines.append(f"| {item_name} | `${cost_usd:.2f}` | {format_krw(cost_usd, p.krw_per_usd)} |")
    lines.append(
        f"| **기본 인프라 정가 합계 (Gross)** | **`${report.baseline_monthly_gross_usd:.2f}`** | **{format_krw(report.baseline_monthly_gross_usd, p.krw_per_usd)}** |"
    )
    credit_total = AI_ULTRA_MONTHLY_CREDIT_USD if is_serverless else (GKE_FREE_CLUSTER_CREDIT_USD + AI_ULTRA_MONTHLY_CREDIT_USD)
    gate_badge = "PASS" if report.baseline_monthly_net_usd <= NET_CASH_CAP_USD else "OVER CAP"
    lines.append(
        f"| **크레딧 차감 실부담 (Net, `- ${credit_total:.2f}` 적용)** | "
        f"**`${report.baseline_monthly_net_usd:.2f}` ({gate_badge})** | "
        f"**{format_krw(report.baseline_monthly_net_usd, p.krw_per_usd)}** |"
    )
    lines.append("")

    lines.append("## 3. 정산 주문량별 총 원가 및 1건당 단위 원가 (Unit Cost) 시뮬레이션")
    marginal_usd = report.scenarios[0].marginal_cost_per_order_usd
    marginal_desc = (
        f"Cloud Run 요청·컴퓨팅 `{p.avg_order_cpu_ms:.1f}ms` + `PostgreSQL` 원장 증분"
        if is_serverless
        else f"컴퓨팅 `{p.avg_order_cpu_ms:.1f}ms` + `Pub/Sub` 왕복 + `PostgreSQL` 원장 증분"
    )
    lines.append(
        f"- 순수 추가 주문 1건당 한계 변동 원가({marginal_desc}): "
        f"**`${marginal_usd:.8f}` ({format_krw(marginal_usd, p.krw_per_usd)}/건)** → 1만 건당 변동 원가 **`${marginal_usd * 10_000:.4f}` ({format_krw(marginal_usd * 10_000, p.krw_per_usd)})**"
    )
    lines.append("")
    lines.append("| 월 주문 건수 | 변동 원가 (USD) | 월 총 정가 (USD) | 크레딧 후 실부담 (USD) | 1건당 총배부 원가 (정가) | 1건당 실부담 원가 |")
    lines.append("| ---: | ---: | ---: | ---: | ---: | ---: |")
    for sc in report.scenarios:
        marker = " *" if sc.monthly_orders == p.monthly_orders else ""
        lines.append(
            f"| {sc.monthly_orders:,}건{marker} | `${sc.variable_total_usd:.4f}` | "
            f"`${sc.gross_monthly_usd:.2f}` | `${sc.net_monthly_usd:.2f}` | "
            f"`${sc.fully_loaded_gross_per_order_usd:.6f}` ({format_krw(sc.fully_loaded_gross_per_order_usd, p.krw_per_usd)}) | "
            f"`${sc.fully_loaded_net_per_order_usd:.6f}` ({format_krw(sc.fully_loaded_net_per_order_usd, p.krw_per_usd)}) |"
        )
    lines.append("")

    lines.append(f"## 4. Infracost Terraform 리소스별 월 비용 분해 병합 ({report.infracost_source})")
    if report.infracost_resources:
        paid_rows = [row for row in report.infracost_resources if row.monthly_cost_usd > 0.0]
        free_count = len(report.infracost_resources) - len(paid_rows)
        infracost_sum = sum(row.monthly_cost_usd for row in report.infracost_resources)
        lines.append("| Terraform 리소스 주소 | 수량 | Infracost 월 정가 (USD) |")
        lines.append("| :--- | ---: | ---: |")
        for row in paid_rows:
            lines.append(f"| `{row.resource}` | {row.count} | `${row.monthly_cost_usd:.3f}` |")
        lines.append(f"| 기타 무료/사용량 미지정 리소스 ({free_count}종) | {free_count} | `$0.000` |")
        lines.append(f"| **Infracost Terraform 정가 합계** | **{len(report.infracost_resources)}** | **`${infracost_sum:.3f}`** |")
    else:
        lines.append(f"- 병합 건너뜀: {report.infracost_source}")

    return "\n".join(lines)


def report_to_json_dict(report: PricingReport) -> dict[str, Any]:
    """Serializes PricingReport to a deterministic JSON-compatible dict."""
    is_serverless = report.profile.deploy_mode == "serverless"
    return {
        "deploy_mode": report.profile.deploy_mode,
        "region": report.snapshot.region,
        "currency": report.snapshot.currency,
        "fetched_at_utc": report.snapshot.fetched_at_utc,
        "sku_rates": {
            key: {
                "service": rate.service_name,
                "sku_id": rate.sku_id,
                "description": rate.description,
                "region": rate.region,
                "usage_unit": rate.usage_unit,
                "free_tier_limit": rate.free_tier_limit,
                "paid_unit_price_usd": rate.paid_unit_price_usd,
            }
            for key, rate in sorted(report.snapshot.rates.items())
        },
        "profile": dataclasses.asdict(report.profile),
        "baseline_breakdown_usd": {k: round(v, 6) for k, v in report.baseline_breakdown_usd.items()},
        "baseline_monthly_gross_usd": round(report.baseline_monthly_gross_usd, 4),
        "baseline_monthly_net_usd": round(report.baseline_monthly_net_usd, 4),
        "credits_usd": {
            "gke_free_cluster": 0.0 if is_serverless else GKE_FREE_CLUSTER_CREDIT_USD,
            "ai_ultra_monthly": AI_ULTRA_MONTHLY_CREDIT_USD,
            "net_cash_cap": NET_CASH_CAP_USD,
        },
        "scenarios": [dataclasses.asdict(sc) for sc in report.scenarios],
        "infracost_source": report.infracost_source,
        "infracost_resources": [dataclasses.asdict(row) for row in report.infracost_resources],
    }


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Google Cloud Billing Catalog API 기반 실시간 서울 리전 단가 및 Settlebook 정산 단위 원가 시뮬레이터"
    )
    parser.add_argument("--mode", choices=("serverless", "gke"), default="serverless", help="배포 아키텍처 모드 (기본값: serverless)")
    parser.add_argument("--region", default="asia-northeast3", help="GCP 리전 (기본값: asia-northeast3)")
    parser.add_argument("--orders", type=int, default=100_000, help="기준 월 정산 주문 건수 (기본값: 100000)")
    parser.add_argument("--avg-ms", type=float, default=35.0, help="주문 1건당 평균 API 처리 시간 ms (기본값: 35.0)")
    parser.add_argument("--payload-kb", type=float, default=4.0, help="주문 1건당 Pub/Sub 전표 페이로드 KiB (기본값: 4.0)")
    parser.add_argument("--db-row-kb", type=float, default=3.0, help="주문 1건당 PostgreSQL 원장 저장 크기 KiB (기본값: 3.0)")
    parser.add_argument("--krw-rate", type=float, default=DEFAULT_KRW_PER_USD, help="환산 환율 KRW/USD (기본값: 1400)")
    parser.add_argument("--infracost-json", default=None, help="infracost inspect --group-by resource --json 파일 경로")
    parser.add_argument("--no-infracost", action="store_true", help="로컬 Infracost 리소스 분해 병합 비활성화")
    parser.add_argument("--json", action="store_true", help="기계 판독 가능한 JSON 형식으로 출력")
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    args = build_arg_parser().parse_args(argv)
    if args.orders <= 0:
        print("오류: --orders는 1 이상의 정수여야 합니다.", file=sys.stderr)
        return 2
    if args.avg_ms <= 0.0 or args.payload_kb <= 0.0 or args.db_row_kb <= 0.0:
        print("오류: --avg-ms, --payload-kb, --db-row-kb는 양수여야 합니다.", file=sys.stderr)
        return 2

    try:
        snapshot = fetch_live_catalog(region=args.region, currency="USD", mode=args.mode)
    except PricingCatalogError as exc:
        print(f"[PRICING ERROR] {exc}", file=sys.stderr)
        return 1

    if args.no_infracost:
        infracost_rows, infracost_src = [], "사용자 옵션으로 비활성화"
    else:
        infracost_rows, infracost_src = load_infracost_resources(args.infracost_json)

    profile = WorkloadProfile(
        deploy_mode=args.mode,
        region=args.region,
        monthly_orders=args.orders,
        avg_order_cpu_ms=args.avg_ms,
        order_pubsub_payload_kib=args.payload_kb,
        order_db_footprint_kib=args.db_row_kb,
        krw_per_usd=args.krw_rate,
    )
    report = compute_pricing_report(
        snapshot=snapshot,
        profile=profile,
        infracost_resources=infracost_rows,
        infracost_source=infracost_src,
    )

    if args.json:
        print(json.dumps(report_to_json_dict(report), ensure_ascii=False, indent=2))
    else:
        print(render_markdown_report(report))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

# ---- 1: Google Cloud Pub/Sub 공식 과금 정책상 개별 메시지 크기가 1,024 바이트 미만이어도 최소 1 KiB 단위로 집계된다.
# ---- 2: 아웃박스 릴레이 발행(publish) 1회와 전표 워커 구독 전달(subscribe) 1회 왕복을 모두 합산해 과소 추정을 방지한다.
