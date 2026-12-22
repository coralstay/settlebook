// ---
// title: frontend/src/api/types/settlement.ts
// description: '가맹점·정산 규칙·복식부기 원장·3자 대사·회계 마감·주문/부분환불·전표 TypeScript DTO 계약'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 핵심 정산·원장·주문·대사·회계 기간·전표 도메인의 응답 계약을 한 모듈에 응집시켜 탐색성과 변경 안전성을 높인다.
// [동작] 백엔드 OpenAPI 스키마와 1:1 대응하는 정산 도메인 인터페이스를 내보낸다.
// [확인] npm --prefix frontend run typecheck 및 src/test/builders.contract.test.ts로 검증한다.
// [한계] 금액 필드는 모두 원(KRW) 단위 정수 number로 표현한다.

export interface StoreView {
  id: string;
  storeCode: string;
  name: string;
  businessRegistrationNo: string;
  status: string;
}

export interface AccountCodeMapping {
  platformReceivable: string;
  taxableSales: string;
  exemptSales: string;
  vatPayable: string;
  deliveryFeePayable: string;
  platformCommissionExpense: string;
  royaltyExpense: string;
  royaltyPayable: string;
  hqCouponExpense: string;
  storeCouponExpense: string;
}

export interface SettlementRuleSpec {
  businessDayCutoffHour: number;
  platformCommissionBps: Record<string, number>;
  includeDeliveryFeeInCommissionBase: boolean;
  couponPolicy: {
    hqShareBps: number;
    storeShareBps: number;
    platformShareBps: number;
    vatTreatment: "REDUCE_SUPPLY" | "PROMOTION_EXPENSE";
  };
  royaltyPolicy: {
    type: "FLAT_RATE" | "TIERED_PROGRESSIVE" | "FIXED_PER_ORDER";
    flatRateBps: number;
    fixedFeePerOrderKrw: number;
    excludeDeliveryFee: boolean;
    tiers: { upToMonthlySalesKrw: number; rateBps: number }[];
    topTierRateBps: number;
  };
  roundingMode: "HALF_UP" | "FLOOR_KRW" | "CEIL_KRW";
  voucherGrouping: "PER_ORDER" | "DAILY_STORE_BATCH";
  accounts: AccountCodeMapping;
}

export interface RuleSnapshot {
  id: string;
  tenantId: string;
  version: number;
  effectiveFrom: string;
  ruleSpec: SettlementRuleSpec;
}

export interface LedgerLineView {
  lineNo: number;
  entrySide: "DEBIT" | "CREDIT";
  accountCode: string;
  accountName: string;
  amountKrw: number;
  memo: string | null;
}

export interface SettlementCalculationResult {
  businessDate: string;
  ruleVersion: number;
  grossAmountKrw: number;
  deliveryFeeKrw: number;
  platformCouponKrw: number;
  hqCouponKrw: number;
  storeCouponKrw: number;
  taxableSupplyKrw: number;
  vatPayableKrw: number;
  exemptSalesKrw: number;
  platformFeeKrw: number;
  royaltyFeeKrw: number;
  platformReceivableKrw: number;
  netStoreSettlementKrw: number;
  ledgerDraft: {
    businessDate: string;
    entryType: string;
    totalDebitKrw: number;
    totalCreditKrw: number;
    description: string;
    lines: LedgerLineView[];
  };
}

export interface DailySettlementView {
  id: string;
  storeId: string;
  storeCode: string;
  storeName: string;
  businessDate: string;
  platformCode: string;
  orderCount: number;
  cancelledCount: number;
  grossSalesKrw: number;
  platformFeeKrw: number;
  royaltyFeeKrw: number;
  deliveryFeeKrw: number;
  couponHqKrw: number;
  couponStoreKrw: number;
  vatAmountKrw: number;
  netSettlementKrw: number;
}

export interface LedgerEntryView {
  id: string;
  storeId: string;
  businessDate: string;
  ruleVersion: number;
  entryType: string;
  reversedEntryId: string | null;
  totalDebitKrw: number;
  totalCreditKrw: number;
  description: string;
  postedAt: string;
  lines: LedgerLineView[];
}

export interface KeysetLedgerPage {
  items: LedgerEntryView[];
  hasNext: boolean;
  nextCursorDate: string | null;
  nextCursorId: string | null;
}

export interface ReconciliationDetails {
  ledgerPlatformNetTotalKrw?: number;
  platformVsLedgerDiscrepancyKrw?: number;
  ledgerVsErpDiscrepancyKrw?: number;
  ledgerOriginalKrw?: number;
  ledgerAdjustmentKrw?: number;
  ledgerReversalKrw?: number;
  erpSentOriginalKrw?: number;
  erpSentAdjustmentKrw?: number;
  erpSentReversalKrw?: number;
  pendingVoucherCount?: number;
  freshPendingVoucherCount?: number;
  stalePendingVoucherCount?: number;
  failedVoucherCount?: number;
  deadLetterVoucherCount?: number;
  reasonCode?: string;
  alertable?: boolean;
  [key: string]: number | string | boolean | undefined;
}

export interface ReconciliationRunView {
  id: string;
  businessDate: string;
  status: "MATCHED" | "MISMATCHED";
  platformTotalKrw: number;
  ledgerTotalKrw: number;
  erpVoucherTotalKrw: number;
  discrepancyKrw: number;
  details: ReconciliationDetails;
  executedAt: string;
}

export interface ExternalPlatformOrderItem {
  platformCode: string;
  externalOrderId: string;
  netPaymentKrw: number;
}

export interface ExternalGroundTruthReport {
  businessDate: string;
  status: "MATCHED" | "MISMATCHED";
  alertable: boolean;
  reasonCodes: string[];
  internalRun: ReconciliationRunView;
  externalPlatformOrderCount: number;
  internalOrderCount: number;
  externalErpVoucherCount: number;
  internalSentVoucherCount: number;
  missingInSettlebookOrders: string[];
  extraInSettlebookOrders: string[];
  platformAmountDriftOrders: string[];
  missingInExternalErpVouchers: string[];
  orphanInExternalErpVouchers: string[];
  erpAmountDriftVouchers: string[];
}

export interface ExternalReconciliationDiffView {
  id: string;
  businessDate: string;
  status: "MATCHED" | "MISMATCHED";
  alertable: boolean;
  reasonCodes: string[];
  internalRunId: string;
  externalPlatformOrderCount: number;
  internalOrderCount: number;
  externalErpVoucherCount: number;
  internalSentVoucherCount: number;
  missingInSettlebookCount: number;
  extraInSettlebookCount: number;
  platformAmountDriftCount: number;
  missingInErpCount: number;
  orphanInErpCount: number;
  erpAmountDriftCount: number;
  details: Record<string, unknown>;
  executedByEmail: string;
  executedAt: string;
}

export interface AccountingPeriodEventView {
  id: string;
  action: "CLOSED" | "REOPENED";
  closedThroughDate: string | null;
  previousClosedThroughDate: string | null;
  reason: string;
  actorEmail: string;
  approvalMode: "SOLO_SELF_APPROVED" | "DUAL_APPROVED";
  createdAt: string;
}

export interface AccountingPeriodStatusView {
  closedThroughDate: string | null;
  soloApprovalMode: boolean;
  approvalMode: "SOLO_SELF_APPROVED" | "DUAL_APPROVED";
  recentEvents: AccountingPeriodEventView[];
}

export interface ManualAdjustmentResultView {
  ledgerEntryId: string;
  voucherId: string | null;
  storeId: string;
  businessDate: string;
  amountKrw: number;
  approvalMode: "SOLO_SELF_APPROVED" | "DUAL_APPROVED";
  duplicateIgnored: boolean;
  description: string;
  postedAt: string;
}

export interface OrderSummaryView {
  id: string;
  storeId: string;
  storeCode: string;
  storeName: string;
  businessDate: string;
  platformCode: string;
  externalOrderId: string;
  orderStatus: "COMPLETED" | "PARTIALLY_CANCELLED" | "CANCELLED" | "ADJUSTED";
  orderedAt: string;
  grossAmountKrw: number;
  deliveryFeeKrw: number;
  platformCouponKrw: number;
  hqCouponKrw: number;
  storeCouponKrw: number;
  vatExemptKrw: number;
  netPaymentKrw: number;
}

export interface OrderLedgerLineView {
  lineNo: number;
  entrySide: "DEBIT" | "CREDIT";
  accountCode: string;
  accountName: string;
  amountKrw: number;
  memo: string | null;
}

export interface OrderLedgerView {
  id: string;
  businessDate: string;
  ruleVersion: number;
  entryType: "ORIGINAL" | "REVERSAL" | "ADJUSTMENT";
  reversedEntryId: string | null;
  totalDebitKrw: number;
  totalCreditKrw: number;
  description: string;
  postedAt: string;
  lines: OrderLedgerLineView[];
}

export interface OrderVoucherView {
  id: string;
  businessDate: string;
  ledgerEntryId: string;
  idempotencyKey: string;
  erpProvider: string;
  status: "PENDING" | "SENT" | "FAILED" | "DEAD_LETTER";
  externalVoucherNo: string | null;
  attemptCount: number;
  lastError: string | null;
  sentAt: string | null;
  entryType: "ORIGINAL" | "REVERSAL" | "ADJUSTMENT";
  totalAmountKrw: number;
}

export interface OrderDetailView {
  order: OrderSummaryView;
  totalRefundedKrw: number;
  remainingRefundableKrw: number;
  ledgerEntries: OrderLedgerView[];
  vouchers: OrderVoucherView[];
}

export interface PartialRefundResultView {
  orderId: string;
  ledgerEntryId: string;
  voucherId: string | null;
  businessDate: string;
  refundAmountKrw: number;
  remainingRefundableKrw: number;
  orderStatus: "COMPLETED" | "PARTIALLY_CANCELLED" | "CANCELLED" | "ADJUSTED";
  duplicateIgnored: boolean;
  description: string;
  postedAt: string;
}

export interface VoucherView {
  id: string;
  businessDate: string;
  ledgerEntryId: string;
  idempotencyKey: string;
  erpProvider: string;
  status: "PENDING" | "SENT" | "FAILED" | "DEAD_LETTER";
  externalVoucherNo: string | null;
  attemptCount: number;
  lastError: string | null;
  sentAt: string | null;
  entryType: string;
  totalAmountKrw: number;
}

export interface DailyBatchGenerationResult {
  businessDate: string;
  batchesCreated: number;
  entriesConsolidated: number;
  createdVoucherIds: string[];
}

export interface CircuitBreakerStatus {
  name: string;
  state: "CLOSED" | "OPEN" | "HALF_OPEN" | "DISABLED" | "FORCED_OPEN" | "METRICS_ONLY";
  failureRate: number;
  failedCalls: number;
  successfulCalls: number;
  notPermittedCalls: number;
}
