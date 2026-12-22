// ---
// title: frontend/src/api/types/admin.ts
// description: '운영 관리 콘솔·규제 감사·데이터 이식성·오프보딩·B2B 온보딩·월간 사용량 미터링 TypeScript DTO 계약'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 관리자 전용 운영·규제 준수·B2B 과금/온보딩 타입을 일반 정산 도메인 타입과 분리해 권한·변경 경계를 명확히 한다.
// [동작] 매장/사용자 관리, 웹훅 비밀키, 보안 감사, 이식성 번들, 오프보딩, 테넌트 온보딩, 월간 사용량 미터링 인터페이스를 내보낸다.
// [확인] npm --prefix frontend run typecheck 및 src/test/builders.contract.test.ts로 검증한다.
// [한계] 일회성 원문 비밀키 필드(rawSecretOnce)는 수신 직후 화면에만 표시하고 전역 상태나 스토리지에 저장하지 않는다.

export interface AdminStoreView {
  id: string;
  storeCode: string;
  name: string;
  businessRegistrationNo: string;
  status: "ACTIVE" | "INACTIVE" | "CLOSED";
  createdAt: string;
  updatedAt: string;
}

export interface AdminUserView {
  id: string;
  email: string;
  role: "TENANT_ADMIN" | "FINANCE_VIEWER";
  enabled: boolean;
  failedLoginAttempts: number;
  locked: boolean;
  lockedUntil: string | null;
  totpEnabled: boolean;
  passwordChangedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface WebhookSecretSummaryView {
  id: string;
  platformCode: string;
  maskedSecret: string;
  active: boolean;
  createdAt: string;
  rotatedAt: string | null;
}

export interface RotateWebhookSecretResponse {
  id: string;
  platformCode: string;
  maskedSecret: string;
  rawSecretOnce: string;
  active: boolean;
  createdAt: string;
}

export interface OpsStatusView {
  revision: string;
  activeStoreCount: number;
  activeUserCount: number;
  activeWebhookSecretCount: number;
  pendingVoucherCount: number;
  failedVoucherCount: number;
  deadLetterVoucherCount: number;
  pendingOutboxCount: number;
  deadLetterOutboxCount: number;
  accountingClosedThroughDate: string | null;
  checkedAt: string;
}

export interface RetentionPurgeSummary {
  purgedExpiredRefreshTokens: number;
  purgedPublishedOutboxEvents: number;
  purgedUxTelemetryEvents: number;
  missingUpcomingPartitions: string[];
  stepErrors: string[];
  executedAt: string;
}

export interface SecurityAuditLogView {
  id: string;
  actorUserId: string | null;
  actorEmailMasked: string;
  actorRole: string;
  eventCategory: "AUTH" | "ACCESS_CONTROL" | "SECRET_MANAGEMENT" | "DATA_EXPORT" | "ACCOUNTING_CONTROL";
  action: string;
  targetType: string | null;
  targetId: string | null;
  outcome: "SUCCESS" | "FAILURE" | "LOCKED" | "DENIED";
  clientIp: string;
  detail: string | null;
  createdAt: string;
}

export interface SecurityAuditAnomalyView {
  ruleCode: string;
  severity: "CRITICAL" | "HIGH" | "MEDIUM";
  subject: string;
  count: number;
  description: string;
}

export interface SecurityAuditSummaryView {
  from: string;
  to: string;
  totalEvents: number;
  authFailureCount: number;
  accountLockoutCount: number;
  mfaFailureCount: number;
  refreshReuseCount: number;
  dataExportCount: number;
  privilegeChangeCount: number;
  offHoursEventCount: number;
  lastMonthlyInspectionAt: string | null;
  anomalies: SecurityAuditAnomalyView[];
}

export interface StatutoryRetentionPolicyView {
  dataCategory: string;
  legalBasis: string;
  minimumRetentionYears: number;
  enforcementMechanism: string;
}

export interface TenantOffboardingReceiptView {
  tenantId: string;
  tenantCode: string;
  newTenantStatus: "ARCHIVED";
  offboardedAt: string;
  disabledUserCount: number;
  userPiiAnonymized: boolean;
  revokedSessionCount: number;
  deactivatedWebhookSecretCount: number;
  preservedStatutoryRecords: StatutoryRetentionPolicyView[];
}

export interface TenantExportCountsView {
  storeCount: number;
  userCount: number;
  settlementRuleCount: number;
  normalizedOrderCount: number;
  ledgerEntryCount: number;
  accountingVoucherCount: number;
  reconciliationRunCount: number;
  accountingPeriodCount: number;
  securityAuditLogCount: number;
}

export interface TenantExportRuleSummaryView {
  id: string;
  version: number;
  effectiveFrom: string;
  createdBy: string;
  createdAt: string;
}

export interface TenantComplianceExportView {
  schemaVersion: string;
  exportedAt: string;
  dataResidencyRegion: string;
  tenantId: string;
  tenantCode: string;
  tenantName: string;
  tenantStatus: "ACTIVE" | "SUSPENDED" | "ARCHIVED";
  recordCounts: TenantExportCountsView;
  statutoryRetentionPolicies: StatutoryRetentionPolicyView[];
  stores: AdminStoreView[];
  users: AdminUserView[];
  settlementRules: TenantExportRuleSummaryView[];
  recentAuditLogs: SecurityAuditLogView[];
}

export interface ProvisionedWebhookSecretView {
  platformCode: "BAEMIN_SIM" | "COUPANG_EATS_SIM" | "YOGIYO_SIM";
  maskedSecret: string;
  rawSecretOnce: string;
}

export interface OnboardTenantRequest {
  tenantCode: string;
  tenantName: string;
  adminEmail: string;
  adminPassword: string;
  initialStoreCode?: string | null;
  initialStoreName?: string | null;
  initialBusinessRegistrationNo?: string | null;
}

export interface OnboardTenantResponse {
  tenantId: string;
  tenantCode: string;
  tenantName: string;
  tenantStatus: "ACTIVE";
  adminUserId: string;
  adminEmail: string;
  initialStoreId: string | null;
  initialRuleVersion: number;
  dataResidencyRegion: string;
  webhookSecretsOnce: ProvisionedWebhookSecretView[];
  onboardedAt: string;
}

export interface TenantUsageMeterView {
  tenantId: string;
  tenantCode: string;
  billingMonth: string;
  periodStart: string;
  periodEnd: string;
  dataResidencyRegion: string;
  activeStoreCount: number;
  activeUserCount: number;
  monthlyOrderCount: number;
  monthlyPartialRefundCount: number;
  monthlyLedgerEntryCount: number;
  monthlySentVoucherCount: number;
  monthlyPendingOrFailedVoucherCount: number;
  monthlyDeadLetterVoucherCount: number;
  monthlyDailySettlementRowCount: number;
  monthlySecurityAuditLogCount: number;
  monthlyGrossSalesKrw: number;
  measuredAt: string;
}

export type TenantDefaultHomeRoute =
  | "/"
  | "/ledgers"
  | "/orders"
  | "/rules"
  | "/reconciliation"
  | "/vouchers";

export interface TenantUiProfileView {
  tenantId: string;
  tenantCode: string;
  displayName: string;
  brandAccentToken: "indigo" | "emerald" | "sky" | "amber" | "rose";
  landingHeadline: string;
  landingSubheadline: string;
  defaultHomeRoute: TenantDefaultHomeRoute;
  featureEntitlements: Record<string, boolean>;
  source: "DEFAULT_PROFILE" | "TENANT_DB_PROFILE";
  updatedBy: string;
  updatedAt: string;
  version: number;
}

export interface UpdateTenantUiProfileRequest {
  tenantId?: string | null;
  displayName: string;
  brandAccentToken: "indigo" | "emerald" | "sky" | "amber" | "rose";
  landingHeadline: string;
  landingSubheadline: string;
  defaultHomeRoute: TenantDefaultHomeRoute;
  featureEntitlements: Record<string, boolean>;
}
