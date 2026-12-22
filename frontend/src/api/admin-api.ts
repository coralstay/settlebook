// ---
// title: frontend/src/api/admin-api.ts
// description: '테넌트 관리자 전용 매장·사용자·잠금해제·MFA초기화·비밀키 회전·보안 감사·이식성 반환·오프보딩 API 호출 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] TENANT_ADMIN 권한 전용 운영 관리 및 규제 준수 API(/api/v1/admin/*)를 독립 모듈로 분리해
//   일반 재무 업무 API와 권한 경계를 코드 구조에서도 명확히 드러낸다.
// [동작] http-core의 requestJson·requestTextWithAuthRetry를 통해 18개 관리자 엔드포인트를 타입 안전하게 호출한다.
// [확인] src/api/client.test.ts, src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 권한 차단은 UI 가드와 별도로 백엔드 @PreAuthorize가 최종 강제한다.

import { API_BASE, requestJson, requestTextWithAuthRetry } from "./http-core";
import type {
  AdminStoreView,
  AdminUserView,
  OnboardTenantRequest,
  OnboardTenantResponse,
  OpsStatusView,
  RetentionPurgeSummary,
  RotateWebhookSecretResponse,
  SecurityAuditLogView,
  SecurityAuditSummaryView,
  TenantComplianceExportView,
  TenantOffboardingReceiptView,
  TenantUiProfileView,
  TenantUsageMeterView,
  UpdateTenantUiProfileRequest,
  WebhookSecretSummaryView,
} from "./types";

export const adminApi = {
  listAdminStores(token: string, signal?: AbortSignal): Promise<AdminStoreView[]> {
    return requestJson<AdminStoreView[]>(`${API_BASE}/api/v1/admin/stores`, { signal: signal ?? null }, token);
  },
  createAdminStore(
    token: string,
    payload: { storeCode: string; name: string; businessRegistrationNo: string }
  ): Promise<AdminStoreView> {
    return requestJson<AdminStoreView>(
      `${API_BASE}/api/v1/admin/stores`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  updateAdminStore(
    token: string,
    storeId: string,
    payload: { name: string; businessRegistrationNo: string; status: "ACTIVE" | "INACTIVE" | "CLOSED" }
  ): Promise<AdminStoreView> {
    return requestJson<AdminStoreView>(
      `${API_BASE}/api/v1/admin/stores/${encodeURIComponent(storeId)}`,
      { method: "PATCH", body: JSON.stringify(payload) },
      token
    );
  },
  listAdminUsers(token: string, signal?: AbortSignal): Promise<AdminUserView[]> {
    return requestJson<AdminUserView[]>(`${API_BASE}/api/v1/admin/users`, { signal: signal ?? null }, token);
  },
  createAdminUser(
    token: string,
    payload: { email: string; password: string; role: "TENANT_ADMIN" | "FINANCE_VIEWER" }
  ): Promise<AdminUserView> {
    return requestJson<AdminUserView>(
      `${API_BASE}/api/v1/admin/users`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  updateAdminUser(
    token: string,
    userId: string,
    payload: { role: "TENANT_ADMIN" | "FINANCE_VIEWER"; enabled: boolean }
  ): Promise<AdminUserView> {
    return requestJson<AdminUserView>(
      `${API_BASE}/api/v1/admin/users/${encodeURIComponent(userId)}`,
      { method: "PATCH", body: JSON.stringify(payload) },
      token
    );
  },
  unlockAdminUser(token: string, userId: string): Promise<AdminUserView> {
    return requestJson<AdminUserView>(
      `${API_BASE}/api/v1/admin/users/${encodeURIComponent(userId)}/unlock`,
      { method: "POST" },
      token
    );
  },
  resetAdminUserMfa(token: string, userId: string): Promise<AdminUserView> {
    return requestJson<AdminUserView>(
      `${API_BASE}/api/v1/admin/users/${encodeURIComponent(userId)}/reset-mfa`,
      { method: "POST" },
      token
    );
  },
  listSecurityAuditLogs(
    token: string,
    params: { category?: string; outcome?: string; from?: string; to?: string; limit?: number } = {},
    signal?: AbortSignal
  ): Promise<SecurityAuditLogView[]> {
    const qs = new URLSearchParams();
    if (params.category) qs.set("category", params.category);
    if (params.outcome) qs.set("outcome", params.outcome);
    if (params.from) qs.set("from", params.from);
    if (params.to) qs.set("to", params.to);
    if (params.limit !== undefined) qs.set("limit", String(params.limit));
    const query = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<SecurityAuditLogView[]>(
      `${API_BASE}/api/v1/admin/audit-logs${query}`,
      { signal: signal ?? null },
      token
    );
  },
  summarizeSecurityAuditLogs(
    token: string,
    params: { from?: string; to?: string } = {},
    signal?: AbortSignal
  ): Promise<SecurityAuditSummaryView> {
    const qs = new URLSearchParams();
    if (params.from) qs.set("from", params.from);
    if (params.to) qs.set("to", params.to);
    const query = qs.toString() ? `?${qs.toString()}` : "";
    return requestJson<SecurityAuditSummaryView>(
      `${API_BASE}/api/v1/admin/audit-logs/summary${query}`,
      { signal: signal ?? null },
      token
    );
  },
  recordMonthlyAuditInspection(
    token: string,
    payload: { inspectionPeriod: string; reviewerNote?: string }
  ): Promise<SecurityAuditLogView> {
    return requestJson<SecurityAuditLogView>(
      `${API_BASE}/api/v1/admin/audit-logs/inspections`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  exportSecurityAuditLogsCsv(
    token: string,
    params: { category?: string; outcome?: string; from?: string; to?: string; limit?: number } = {}
  ): Promise<string> {
    const qs = new URLSearchParams();
    if (params.category) qs.set("category", params.category);
    if (params.outcome) qs.set("outcome", params.outcome);
    if (params.from) qs.set("from", params.from);
    if (params.to) qs.set("to", params.to);
    if (params.limit !== undefined) qs.set("limit", String(params.limit));
    const query = qs.toString() ? `?${qs.toString()}` : "";
    return requestTextWithAuthRetry(
      `${API_BASE}/api/v1/admin/audit-logs/export.csv${query}`,
      token,
      "보안 감사 로그 CSV 다운로드 실패"
    );
  },
  exportTenantComplianceBundle(token: string): Promise<TenantComplianceExportView> {
    return requestJson<TenantComplianceExportView>(`${API_BASE}/api/v1/admin/compliance/tenant-export`, {}, token);
  },
  getTenantUsageMeter(
    token: string,
    billingMonth?: string,
    signal?: AbortSignal
  ): Promise<TenantUsageMeterView> {
    const query = billingMonth ? `?billingMonth=${encodeURIComponent(billingMonth)}` : "";
    return requestJson<TenantUsageMeterView>(
      `${API_BASE}/api/v1/admin/compliance/usage-meter${query}`,
      { signal: signal ?? null },
      token
    );
  },
  onboardTenant(token: string, payload: OnboardTenantRequest): Promise<OnboardTenantResponse> {
    return requestJson<OnboardTenantResponse>(
      `${API_BASE}/api/v1/admin/tenants/onboard`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  offboardTenant(
    token: string,
    payload: { confirmationPhrase: string; anonymizeUserPii: boolean; reason?: string }
  ): Promise<TenantOffboardingReceiptView> {
    return requestJson<TenantOffboardingReceiptView>(
      `${API_BASE}/api/v1/admin/compliance/offboard`,
      { method: "POST", body: JSON.stringify(payload) },
      token
    );
  },
  listWebhookSecrets(token: string, signal?: AbortSignal): Promise<WebhookSecretSummaryView[]> {
    return requestJson<WebhookSecretSummaryView[]>(
      `${API_BASE}/api/v1/admin/webhook-secrets`,
      { signal: signal ?? null },
      token
    );
  },
  rotateWebhookSecret(token: string, platformCode: string): Promise<RotateWebhookSecretResponse> {
    return requestJson<RotateWebhookSecretResponse>(
      `${API_BASE}/api/v1/admin/webhook-secrets/rotate`,
      { method: "POST", body: JSON.stringify({ platformCode }) },
      token
    );
  },
  getAdminOpsStatus(token: string, signal?: AbortSignal): Promise<OpsStatusView> {
    return requestJson<OpsStatusView>(`${API_BASE}/api/v1/admin/ops/status`, { signal: signal ?? null }, token);
  },
  triggerRetentionPurge(token: string): Promise<RetentionPurgeSummary> {
    return requestJson<RetentionPurgeSummary>(
      `${API_BASE}/api/v1/admin/maintenance/retention`,
      { method: "POST" },
      token
    );
  },
  getTenantUiProfile(
    token: string,
    tenantId?: string | null,
    signal?: AbortSignal
  ): Promise<TenantUiProfileView> {
    const querySuffix = tenantId ? `?tenantId=${encodeURIComponent(tenantId)}` : "";
    return requestJson<TenantUiProfileView>(
      `${API_BASE}/api/v1/admin/ui-profile${querySuffix}`,
      { signal: signal ?? null },
      token
    );
  },
  updateTenantUiProfile(
    token: string,
    updatePayload: UpdateTenantUiProfileRequest,
    tenantId?: string | null
  ): Promise<TenantUiProfileView> {
    const querySuffix = tenantId ? `?tenantId=${encodeURIComponent(tenantId)}` : "";
    return requestJson<TenantUiProfileView>(
      `${API_BASE}/api/v1/admin/ui-profile${querySuffix}`,
      { method: "PUT", body: JSON.stringify(updatePayload) },
      token
    );
  },
};
