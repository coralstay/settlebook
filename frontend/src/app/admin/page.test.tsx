// ---
// title: frontend/src/app/admin/page.test.tsx
// description: '운영 관리 콘솔(/admin) 5개 탭(매장·사용자/잠금해제/MFA초기화·웹훅 비밀키·운영 보존·보안 감사/규제 준수)과 권한 잠금 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-22'
// ---
// [왜] 매장 CRUD, 사용자 추가·비활성화·잠금 해제·MFA 초기화, 웹훅 HMAC 비밀키 1회성 로테이션 표시,
//   운영 보존 점검 및 PIPA 제8조 월간 접속기록 점검·이상행위 조회가 관리자 권한에서만 동작하는지 고정한다.
// [동작] apiClient·useAuth 모의 후 5개 탭 전환, 매장 생성·상태 변경, 사용자 생성·잠금 해제·MFA 초기화,
//   비밀키 로테이션 1회 원문 배너, 보존 정리 실행, 보안 감사 요약·월간 점검 서명 및 FINANCE_VIEWER 잠금 화면을 단언한다.
// [확인] cd frontend && npx vitest run src/app/admin/page.test.tsx
// [한계] 실제 백엔드 최후 활성 관리자 409 차단과 HMAC 서명 전환은 백엔드 통합 테스트에서 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import {
  authValue,
  makeAdminUser,
  makeSecurityAuditLog,
  makeSecurityAuditSummary,
  makeTenantComplianceExport,
  makeTenantOffboardingReceipt,
  makeTenantUsageMeter,
} from "@/test/fixtures";
import AdminPage from "./page";

const api = vi.hoisted(() => ({
  listAdminStores: vi.fn<typeof apiClient.listAdminStores>(),
  createAdminStore: vi.fn<typeof apiClient.createAdminStore>(),
  updateAdminStore: vi.fn<typeof apiClient.updateAdminStore>(),
  listAdminUsers: vi.fn<typeof apiClient.listAdminUsers>(),
  createAdminUser: vi.fn<typeof apiClient.createAdminUser>(),
  updateAdminUser: vi.fn<typeof apiClient.updateAdminUser>(),
  unlockAdminUser: vi.fn<typeof apiClient.unlockAdminUser>(),
  resetAdminUserMfa: vi.fn<typeof apiClient.resetAdminUserMfa>(),
  listWebhookSecrets: vi.fn<typeof apiClient.listWebhookSecrets>(),
  rotateWebhookSecret: vi.fn<typeof apiClient.rotateWebhookSecret>(),
  getAdminOpsStatus: vi.fn<typeof apiClient.getAdminOpsStatus>(),
  triggerRetentionPurge: vi.fn<typeof apiClient.triggerRetentionPurge>(),
  listSecurityAuditLogs: vi.fn<typeof apiClient.listSecurityAuditLogs>(),
  summarizeSecurityAuditLogs: vi.fn<typeof apiClient.summarizeSecurityAuditLogs>(),
  recordMonthlyAuditInspection: vi.fn<typeof apiClient.recordMonthlyAuditInspection>(),
  exportSecurityAuditLogsCsv: vi.fn<typeof apiClient.exportSecurityAuditLogsCsv>(),
  exportTenantComplianceBundle: vi.fn<typeof apiClient.exportTenantComplianceBundle>(),
  getTenantUsageMeter: vi.fn<typeof apiClient.getTenantUsageMeter>(),
  offboardTenant: vi.fn<typeof apiClient.offboardTenant>(),
}));

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

describe("AdminPage", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    vi.clearAllMocks();
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    api.listAdminStores.mockResolvedValue([
      {
        id: "00000000-0000-4000-8000-000000000201",
        storeCode: "CK-GANGNAM",
        name: "강남직영점",
        businessRegistrationNo: "120-81-00001",
        status: "ACTIVE",
        createdAt: "2026-12-01T00:00:00Z",
        updatedAt: "2026-12-01T00:00:00Z",
      },
    ]);
    api.listAdminUsers.mockResolvedValue([
      makeAdminUser({
        id: "00000000-0000-4000-8000-000000000901",
        email: "admin@settlebook.dev",
        role: "TENANT_ADMIN",
        enabled: true,
        totpEnabled: true,
      }),
      makeAdminUser({
        id: "00000000-0000-4000-8000-000000000902",
        email: "viewer@settlebook.dev",
        role: "FINANCE_VIEWER",
        enabled: true,
        failedLoginAttempts: 5,
        locked: true,
        lockedUntil: "2026-12-21T12:00:00Z",
      }),
    ]);
    api.listWebhookSecrets.mockResolvedValue([
      {
        id: "00000000-0000-4000-8000-000000000951",
        platformCode: "BAEMIN_SIM",
        maskedSecret: "dev-****cret",
        active: true,
        createdAt: "2026-12-01T00:00:00Z",
        rotatedAt: null,
      },
    ]);
    api.getAdminOpsStatus.mockResolvedValue({
      revision: "settlebook-api-00012-abc",
      activeStoreCount: 2,
      activeUserCount: 2,
      activeWebhookSecretCount: 3,
      pendingVoucherCount: 0,
      failedVoucherCount: 0,
      deadLetterVoucherCount: 0,
      pendingOutboxCount: 0,
      deadLetterOutboxCount: 0,
      accountingClosedThroughDate: "2026-12-14",
      checkedAt: "2026-12-20T09:00:00Z",
    });
    api.summarizeSecurityAuditLogs.mockResolvedValue(makeSecurityAuditSummary());
    api.listSecurityAuditLogs.mockResolvedValue([makeSecurityAuditLog()]);
    api.recordMonthlyAuditInspection.mockResolvedValue(
      makeSecurityAuditLog({ action: "AUDIT_LOG_MONTHLY_INSPECTION_RECORDED" })
    );
    api.exportSecurityAuditLogsCsv.mockResolvedValue("id,createdAt\n1,2026-12-21T09:00:00Z\n");
    api.exportTenantComplianceBundle.mockResolvedValue(makeTenantComplianceExport());
    api.getTenantUsageMeter.mockResolvedValue(makeTenantUsageMeter());
    api.offboardTenant.mockResolvedValue(makeTenantOffboardingReceipt());
  });

  it("blocks admin API fetches and displays both context guide and admin-only notice for FINANCE_VIEWER", () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ canWrite: false }));
    render(<AdminPage />);
    const guide = screen.getByTestId("admin-secret-rotation-guide");
    expect(guide.textContent).toContain("왜 운영 관리와 웹훅 비밀키 회전이 필요한가?");
    expect(guide.textContent).toContain("HMAC-SHA256");
    expect(guide.textContent).toContain("Secret Rotation");
    expect(screen.getByText(/관리자 전용/)).toBeTruthy();
    expect(api.listAdminStores).not.toHaveBeenCalled();
    expect(api.listAdminUsers).not.toHaveBeenCalled();
    expect(api.listWebhookSecrets).not.toHaveBeenCalled();
  });

  it("creates and updates stores in the stores tab", async () => {
    api.createAdminStore.mockResolvedValue({
      id: "00000000-0000-4000-8000-000000000209",
      storeCode: "CK-SEONGSU",
      name: "성수직영점",
      businessRegistrationNo: "123-45-67890",
      status: "ACTIVE",
      createdAt: "2026-12-20T09:00:00Z",
      updatedAt: "2026-12-20T09:00:00Z",
    });
    api.updateAdminStore.mockResolvedValue({
      id: "00000000-0000-4000-8000-000000000201",
      storeCode: "CK-GANGNAM",
      name: "강남직영점",
      businessRegistrationNo: "120-81-00001",
      status: "INACTIVE",
      createdAt: "2026-12-01T00:00:00Z",
      updatedAt: "2026-12-20T09:00:00Z",
    });

    render(<AdminPage />);
    await screen.findByText("강남직영점");

    fireEvent.change(screen.getByLabelText("매장 코드"), { target: { value: "CK-SEONGSU" } });
    fireEvent.change(screen.getByLabelText("매장명"), { target: { value: "성수직영점" } });
    fireEvent.change(screen.getByLabelText("사업자등록번호"), { target: { value: "123-45-67890" } });
    fireEvent.click(screen.getByRole("button", { name: "매장 등록" }));

    await waitFor(() =>
      expect(api.createAdminStore).toHaveBeenCalledWith("access-token", {
        storeCode: "CK-SEONGSU",
        name: "성수직영점",
        businessRegistrationNo: "123-45-67890",
      })
    );

    const [firstDeactivate] = screen.getAllByRole("button", { name: "비활성 전환" });
    if (!firstDeactivate) throw new Error("deactivate button not rendered");
    fireEvent.click(firstDeactivate);
    await waitFor(() =>
      expect(api.updateAdminStore).toHaveBeenCalledWith("access-token", "00000000-0000-4000-8000-000000000201", {
        name: "강남직영점",
        businessRegistrationNo: "120-81-00001",
        status: "INACTIVE",
      })
    );
  });

  it("manages users, unlocks/resets MFA, rotates secrets, triggers purge, and records monthly compliance inspection", async () => {
    api.createAdminUser.mockResolvedValue(
      makeAdminUser({
        id: "00000000-0000-4000-8000-000000000909",
        email: "newops@settlebook.dev",
        role: "FINANCE_VIEWER",
      })
    );
    api.unlockAdminUser.mockResolvedValue(
      makeAdminUser({
        id: "00000000-0000-4000-8000-000000000902",
        email: "viewer@settlebook.dev",
        role: "FINANCE_VIEWER",
        failedLoginAttempts: 0,
        locked: false,
      })
    );
    api.resetAdminUserMfa.mockResolvedValue(
      makeAdminUser({
        id: "00000000-0000-4000-8000-000000000901",
        email: "admin@settlebook.dev",
        role: "TENANT_ADMIN",
        totpEnabled: false,
      })
    );
    api.rotateWebhookSecret.mockResolvedValue({
      id: "00000000-0000-4000-8000-000000000959",
      platformCode: "BAEMIN_SIM",
      maskedSecret: "abcd****ef01",
      rawSecretOnce: "abcd00000000000000000000000000000000000000000000000000000000ef01",
      active: true,
      createdAt: "2026-12-20T09:00:00Z",
    });
    api.triggerRetentionPurge.mockResolvedValue({
      purgedExpiredRefreshTokens: 3,
      purgedPublishedOutboxEvents: 12,
      purgedUxTelemetryEvents: 18,
      missingUpcomingPartitions: [],
      stepErrors: [],
      executedAt: "2026-12-20T09:01:00Z",
    });

    render(<AdminPage />);
    await screen.findByText("강남직영점");

    // Tab 2: Users + Unlock + MFA Reset
    fireEvent.click(screen.getByRole("tab", { name: "사용자 · 권한" }));
    await screen.findByText("viewer@settlebook.dev");
    fireEvent.change(screen.getByLabelText("사용자 이메일"), { target: { value: "newops@settlebook.dev" } });
    fireEvent.change(screen.getByLabelText("초기 비밀번호"), { target: { value: "InitPass2026" } });
    fireEvent.click(screen.getByRole("button", { name: "사용자 생성" }));
    await waitFor(() =>
      expect(api.createAdminUser).toHaveBeenCalledWith("access-token", {
        email: "newops@settlebook.dev",
        password: "InitPass2026",
        role: "FINANCE_VIEWER",
      })
    );
    fireEvent.click(screen.getByRole("button", { name: "잠금 해제" }));
    await waitFor(() =>
      expect(api.unlockAdminUser).toHaveBeenCalledWith("access-token", "00000000-0000-4000-8000-000000000902")
    );
    fireEvent.click(screen.getByRole("button", { name: "MFA 초기화" }));
    await waitFor(() =>
      expect(api.resetAdminUserMfa).toHaveBeenCalledWith("access-token", "00000000-0000-4000-8000-000000000901")
    );

    // Tab 3: Webhook Secrets Rotation
    fireEvent.click(screen.getByRole("tab", { name: "웹훅 HMAC 비밀키" }));
    await screen.findByText("dev-****cret");
    fireEvent.click(screen.getByRole("button", { name: "BAEMIN_SIM 비밀키 즉시 회전" }));
    await waitFor(() => expect(api.rotateWebhookSecret).toHaveBeenCalledWith("access-token", "BAEMIN_SIM"));
    expect(await screen.findByText("abcd00000000000000000000000000000000000000000000000000000000ef01")).toBeTruthy();

    // Tab 4: Ops Status & Retention Purge
    fireEvent.click(screen.getByRole("tab", { name: "운영 · 보존 점검" }));
    await screen.findByText("settlebook-api-00012-abc");
    fireEvent.click(screen.getByRole("button", { name: "보존 정리 · 파티션 점검 실행" }));
    await waitFor(() => expect(api.triggerRetentionPurge).toHaveBeenCalledWith("access-token"));
    expect(auth.notify).toHaveBeenCalledWith("success", expect.stringContaining("만료 토큰 3건"));

    // Tab 5: Compliance & Audit Inspection, CSV/JSON Export, Category Filter, and Confirmed Offboarding
    const createObjectURL = vi.spyOn(URL, "createObjectURL").mockReturnValue("blob:test-download");
    const revokeObjectURL = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => undefined);
    const clickAnchor = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => undefined);

    fireEvent.click(screen.getByRole("tab", { name: "보안 감사 · 규제 준수" }));
    expect(await screen.findByText("ACCOUNT_LOCKOUT_TRIGGERED")).toBeTruthy();
    expect(screen.getByTestId("b2b-usage-meter-card").textContent).toContain("asia-northeast3");
    fireEvent.change(screen.getByLabelText("점검 대상 월"), { target: { value: "2026-12" } });
    fireEvent.change(screen.getByLabelText("점검 소견"), { target: { value: "월간 점검 이상 없음" } });
    fireEvent.click(screen.getByRole("button", { name: "월간 점검 완료 서명 기록" }));
    await waitFor(() =>
      expect(api.recordMonthlyAuditInspection).toHaveBeenCalledWith("access-token", {
        inspectionPeriod: "2026-12",
        reviewerNote: "월간 점검 이상 없음",
      })
    );

    fireEvent.change(screen.getByLabelText("감사 분류"), { target: { value: "AUTH" } });
    await waitFor(() =>
      expect(api.listSecurityAuditLogs).toHaveBeenCalledWith("access-token", { category: "AUTH", limit: 100 }, expect.any(AbortSignal))
    );

    fireEvent.click(screen.getByRole("button", { name: "테넌트 이식성 번들(JSON) 다운로드" }));
    await waitFor(() => expect(api.exportTenantComplianceBundle).toHaveBeenCalledWith("access-token"));

    fireEvent.click(screen.getByRole("button", { name: "감사 로그 CSV 다운로드" }));
    await waitFor(() =>
      expect(api.exportSecurityAuditLogsCsv).toHaveBeenCalledWith("access-token", { category: "AUTH", limit: 500 })
    );

    fireEvent.change(screen.getByLabelText("확인 문구 (OFFBOARD-테넌트코드)"), {
      target: { value: "OFFBOARD-CHICKEN_KING" },
    });
    fireEvent.change(screen.getByLabelText("종료 사유"), { target: { value: "계약 만료" } });
    fireEvent.click(screen.getByRole("button", { name: "테넌트 오프보딩 확정 실행" }));
    await waitFor(() =>
      expect(api.offboardTenant).toHaveBeenCalledWith("access-token", {
        confirmationPhrase: "OFFBOARD-CHICKEN_KING",
        anonymizeUserPii: true,
        reason: "계약 만료",
      })
    );
    expect(await screen.findByText(/오프보딩 영수증: CHICKEN_KING/)).toBeTruthy();

    createObjectURL.mockRestore();
    revokeObjectURL.mockRestore();
    clickAnchor.mockRestore();
  });
});
