// ---
// title: frontend/src/api/settlement-api.ts
// description: '매장·기능 플래그·정산 규칙·일별 정산/원장·주문/부분 환불·3자 대사·회계 마감·전표 API 호출 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 핵심 정산·원장·주문·대사·회계 마감·전표 API 호출을 단일 도메인 모듈로 모아 가독성을 확보한다.
// [동작] http-core의 requestJson 및 requestTextWithAuthRetry를 통해 모든 핵심 업무 REST 경로를 타입 안전하게 호출한다.
// [확인] src/api/client.test.ts 및 전체 페이지 회귀 테스트·Playwright OpenAPI 계약 검증으로 확인한다.
// [한계] 관리자 규제 준수 API와 실험실/시뮬레이터 API는 admin-api.ts와 experiment-sim-api.ts로 분리한다.

import {
  API_BASE,
  appendScopedTenantParam,
  buildQueryString,
  getOrCreateStickyCohortId,
  requestJson,
  requestTextWithAuthRetry,
  SAFE_COHORT_ID_PATTERN,
  withScopedTenantBody,
} from "./http-core";
import type {
  AccountingPeriodEventView,
  AccountingPeriodStatusView,
  CapabilitiesView,
  CircuitBreakerStatus,
  DailyBatchGenerationResult,
  DailySettlementView,
  ExternalGroundTruthReport,
  ExternalPlatformOrderItem,
  ExternalReconciliationDiffView,
  KeysetLedgerPage,
  ManualAdjustmentResultView,
  OrderDetailView,
  OrderSummaryView,
  PartialRefundResultView,
  ReconciliationRunView,
  RuleSnapshot,
  SettlementCalculationResult,
  SettlementRuleSpec,
  StoreView,
  VoucherView,
} from "./types";

export interface LedgerKeysetQuery {
  readonly from: string;
  readonly to: string;
  readonly cursorDate?: string | null | undefined;
  readonly cursorId?: string | null | undefined;
  readonly limit?: number | undefined;
}

export const settlementApi = {
  listStores(token: string): Promise<StoreView[]> {
    return requestJson<StoreView[]>(appendScopedTenantParam(`${API_BASE}/api/v1/reports/stores`), {}, token);
  },
  getCapabilities(token: string, cohortId?: string | null, tenantId?: string | null): Promise<CapabilitiesView> {
    const resolvedCohort = cohortId === undefined ? getOrCreateStickyCohortId() : cohortId;
    const headers: Record<string, string> = {};
    if (resolvedCohort && SAFE_COHORT_ID_PATTERN.test(resolvedCohort)) {
      headers["X-Settlebook-Cohort"] = resolvedCohort;
    }
    const querySuffix = tenantId ? `?tenantId=${encodeURIComponent(tenantId)}` : "";
    return requestJson<CapabilitiesView>(`${API_BASE}/api/v1/capabilities${querySuffix}`, { headers }, token);
  },
  listRules(token: string): Promise<RuleSnapshot[]> {
    return requestJson<RuleSnapshot[]>(appendScopedTenantParam(`${API_BASE}/api/v1/rules`), {}, token);
  },
  createRuleVersion(token: string, effectiveFrom: string, ruleSpec: SettlementRuleSpec): Promise<RuleSnapshot> {
    return requestJson<RuleSnapshot>(
      `${API_BASE}/api/v1/rules`,
      { method: "POST", body: JSON.stringify(withScopedTenantBody({ effectiveFrom, ruleSpec })) },
      token
    );
  },
  previewSettlement(
    token: string,
    sampleOrder: Record<string, unknown>,
    overrideRuleSpec?: SettlementRuleSpec
  ): Promise<SettlementCalculationResult> {
    return requestJson<SettlementCalculationResult>(
      `${API_BASE}/api/v1/rules/preview`,
      { method: "POST", body: JSON.stringify(withScopedTenantBody({ sampleOrder, overrideRuleSpec })) },
      token
    );
  },
  listDailySettlements(token: string, from: string, to: string, signal?: AbortSignal): Promise<DailySettlementView[]> {
    const params = new URLSearchParams({ from, to });
    return requestJson<DailySettlementView[]>(
      appendScopedTenantParam(`${API_BASE}/api/v1/reports/daily-settlements?${params}`),
      { signal: signal ?? null },
      token
    );
  },
  listLedgersKeyset(token: string, query: LedgerKeysetQuery, signal?: AbortSignal): Promise<KeysetLedgerPage> {
    const suffix = buildQueryString({
      from: query.from,
      to: query.to,
      limit: query.limit ?? 15,
      ...(query.cursorDate && query.cursorId ? { cursorDate: query.cursorDate, cursorId: query.cursorId } : {}),
    });
    return requestJson<KeysetLedgerPage>(
      appendScopedTenantParam(`${API_BASE}/api/v1/reports/ledgers${suffix}`),
      { signal: signal ?? null },
      token
    );
  },
  async downloadDailySettlementsCsv(token: string, from: string, to: string): Promise<string> {
    const params = new URLSearchParams();
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    return requestTextWithAuthRetry(
      appendScopedTenantParam(`${API_BASE}/api/v1/reports/daily-settlements/export.csv?${params}`),
      token,
      "일별 정산 CSV 다운로드 실패"
    );
  },
  async downloadLedgersCsv(token: string, from: string, to: string, limit = 500): Promise<string> {
    const params = new URLSearchParams({ limit: String(limit) });
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    return requestTextWithAuthRetry(
      appendScopedTenantParam(`${API_BASE}/api/v1/reports/ledgers/export.csv?${params}`),
      token,
      "복식부기 원장 CSV 다운로드 실패"
    );
  },
  listOrders(
    token: string,
    filters: { from?: string; to?: string; storeId?: string; platformCode?: string; status?: string; query?: string; limit?: number } = {},
    signal?: AbortSignal
  ): Promise<OrderSummaryView[]> {
    const suffix = buildQueryString(filters);
    return requestJson<OrderSummaryView[]>(
      appendScopedTenantParam(`${API_BASE}/api/v1/orders${suffix}`),
      { signal: signal ?? null },
      token
    );
  },
  getOrderDetail(token: string, orderId: string, signal?: AbortSignal): Promise<OrderDetailView> {
    return requestJson<OrderDetailView>(
      appendScopedTenantParam(`${API_BASE}/api/v1/orders/${encodeURIComponent(orderId)}`),
      { signal: signal ?? null },
      token
    );
  },
  createPartialRefund(
    token: string,
    orderId: string,
    payload: { businessDate: string; refundAmountKrw: number; reason: string; idempotencyKey: string }
  ): Promise<PartialRefundResultView> {
    return requestJson<PartialRefundResultView>(
      `${API_BASE}/api/v1/orders/${encodeURIComponent(orderId)}/partial-refund`,
      { method: "POST", body: JSON.stringify(withScopedTenantBody(payload)) },
      token
    );
  },
  runReconciliation(token: string, businessDate: string): Promise<ReconciliationRunView> {
    return requestJson<ReconciliationRunView>(
      `${API_BASE}/api/v1/reconciliations/run`,
      { method: "POST", body: JSON.stringify(withScopedTenantBody({ businessDate })) },
      token
    );
  },
  listReconciliations(token: string): Promise<ReconciliationRunView[]> {
    return requestJson<ReconciliationRunView[]>(appendScopedTenantParam(`${API_BASE}/api/v1/reconciliations`), {}, token);
  },
  verifyExternalReconciliation(
    token: string,
    businessDate: string,
    externalPlatformOrders: ExternalPlatformOrderItem[],
    verifyPlatformStatement?: boolean
  ): Promise<ExternalGroundTruthReport> {
    return requestJson<ExternalGroundTruthReport>(
      `${API_BASE}/api/v1/reconciliations/verify-external`,
      {
        method: "POST",
        body: JSON.stringify(
          withScopedTenantBody({
            businessDate,
            externalPlatformOrders,
            ...(verifyPlatformStatement !== undefined ? { verifyPlatformStatement } : {}),
          })
        ),
      },
      token
    );
  },
  listExternalReconciliations(token: string, from?: string, to?: string): Promise<ExternalReconciliationDiffView[]> {
    const suffix = buildQueryString({ from, to });
    return requestJson<ExternalReconciliationDiffView[]>(
      appendScopedTenantParam(`${API_BASE}/api/v1/reconciliations/external-history${suffix}`),
      {},
      token
    );
  },
  getAccountingPeriods(token: string): Promise<AccountingPeriodStatusView> {
    return requestJson<AccountingPeriodStatusView>(appendScopedTenantParam(`${API_BASE}/api/v1/accounting/periods`), {}, token);
  },
  closeAccountingPeriod(token: string, closedThroughDate: string, reason: string): Promise<AccountingPeriodEventView> {
    return requestJson<AccountingPeriodEventView>(
      `${API_BASE}/api/v1/accounting/periods/close`,
      { method: "POST", body: JSON.stringify(withScopedTenantBody({ closedThroughDate, reason })) },
      token
    );
  },
  reopenAccountingPeriod(token: string, newClosedThroughDate: string | null, reason: string): Promise<AccountingPeriodEventView> {
    return requestJson<AccountingPeriodEventView>(
      `${API_BASE}/api/v1/accounting/periods/reopen`,
      { method: "POST", body: JSON.stringify(withScopedTenantBody({ newClosedThroughDate, reason })) },
      token
    );
  },
  createManualAdjustment(
    token: string,
    payload: {
      storeId: string;
      businessDate: string;
      debitAccountCode: string;
      debitAccountName: string;
      creditAccountCode: string;
      creditAccountName: string;
      amountKrw: number;
      reason: string;
      idempotencyKey: string;
    }
  ): Promise<ManualAdjustmentResultView> {
    return requestJson<ManualAdjustmentResultView>(
      `${API_BASE}/api/v1/accounting/adjustments`,
      { method: "POST", body: JSON.stringify(withScopedTenantBody(payload)) },
      token
    );
  },
  listVouchers(token: string, status?: string, signal?: AbortSignal): Promise<VoucherView[]> {
    const qs = status ? `?status=${encodeURIComponent(status)}` : "";
    return requestJson<VoucherView[]>(
      appendScopedTenantParam(`${API_BASE}/api/v1/vouchers${qs}`),
      { signal: signal ?? null },
      token
    );
  },
  replayVoucher(token: string, voucherId: string): Promise<unknown> {
    return requestJson(
      appendScopedTenantParam(`${API_BASE}/api/v1/vouchers/${encodeURIComponent(voucherId)}/replay`),
      { method: "POST" },
      token
    );
  },
  replayFailedVouchers(token: string): Promise<unknown[]> {
    return requestJson<unknown[]>(appendScopedTenantParam(`${API_BASE}/api/v1/vouchers/replay-failed`), { method: "POST" }, token);
  },
  generateDailyBatchVouchers(token: string, businessDate: string): Promise<DailyBatchGenerationResult> {
    return requestJson<DailyBatchGenerationResult>(
      `${API_BASE}/api/v1/vouchers/generate-daily-batch`,
      { method: "POST", body: JSON.stringify(withScopedTenantBody({ businessDate })) },
      token
    );
  },
  circuitBreakerStatus(token: string, signal?: AbortSignal): Promise<CircuitBreakerStatus> {
    return requestJson<CircuitBreakerStatus>(`${API_BASE}/api/v1/vouchers/circuit-breaker`, { signal: signal ?? null }, token);
  },
};
