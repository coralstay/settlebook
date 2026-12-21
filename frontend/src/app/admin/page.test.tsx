// ---
// title: frontend/src/app/admin/page.test.tsx
// description: '운영 관리 콘솔(/admin) 4개 탭(매장·사용자·웹훅 비밀키 로테이션·운영 보존 점검)과 읽기 전용 권한 잠금 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-21'
// ---
// [왜] 매장 CRUD, 사용자 추가·비활성화, 웹훅 HMAC 비밀키 1회성 로테이션 표시, 운영 상태 조회 및 보존 정리 트리거가
//   관리자 권한에서만 동작하고 읽기 전용 계정에서는 차단되는지 구현 전 테스트(Red)로 먼저 고정한다.
// [동작] apiClient·useAuth 모의 후 4개 탭 전환, 매장 생성·상태 변경, 사용자 생성·비활성화, 비밀키 로테이션 1회 원문 배너,
//   보존 정리 실행 및 FINANCE_VIEWER 잠금 화면을 단언한다.
// [확인] cd frontend && npx vitest run src/app/admin/page.test.tsx
// [한계] 실제 백엔드 최후 활성 관리자 409 차단과 HMAC 서명 전환은 백엔드 통합 테스트에서 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { authValue } from "@/test/fixtures";
import AdminPage from "./page";

const api = vi.hoisted(() => ({
  listAdminStores: vi.fn<typeof apiClient.listAdminStores>(),
  createAdminStore: vi.fn<typeof apiClient.createAdminStore>(),
  updateAdminStore: vi.fn<typeof apiClient.updateAdminStore>(),
  listAdminUsers: vi.fn<typeof apiClient.listAdminUsers>(),
  createAdminUser: vi.fn<typeof apiClient.createAdminUser>(),
  updateAdminUser: vi.fn<typeof apiClient.updateAdminUser>(),
  listWebhookSecrets: vi.fn<typeof apiClient.listWebhookSecrets>(),
  rotateWebhookSecret: vi.fn<typeof apiClient.rotateWebhookSecret>(),
  getAdminOpsStatus: vi.fn<typeof apiClient.getAdminOpsStatus>(),
  triggerRetentionPurge: vi.fn<typeof apiClient.triggerRetentionPurge>(),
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
      {
        id: "00000000-0000-4000-8000-000000000901",
        email: "admin@settlebook.dev",
        role: "TENANT_ADMIN",
        enabled: true,
        createdAt: "2026-12-01T00:00:00Z",
        updatedAt: "2026-12-01T00:00:00Z",
      },
      {
        id: "00000000-0000-4000-8000-000000000902",
        email: "viewer@settlebook.dev",
        role: "FINANCE_VIEWER",
        enabled: true,
        createdAt: "2026-12-01T00:00:00Z",
        updatedAt: "2026-12-01T00:00:00Z",
      },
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

  it("manages users, rotates webhook secrets once, and triggers retention purge across tabs", async () => {
    api.createAdminUser.mockResolvedValue({
      id: "00000000-0000-4000-8000-000000000909",
      email: "newops@settlebook.dev",
      role: "FINANCE_VIEWER",
      enabled: true,
      createdAt: "2026-12-20T09:00:00Z",
      updatedAt: "2026-12-20T09:00:00Z",
    });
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
      missingUpcomingPartitions: [],
      stepErrors: [],
      executedAt: "2026-12-20T09:01:00Z",
    });

    render(<AdminPage />);
    await screen.findByText("강남직영점");

    // Tab 2: Users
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
  });
});
