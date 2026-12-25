// ---
// title: frontend/src/app/tenants/[tenantCode]/page.test.tsx
// description: '비인증 공개 테넌트 포털(/tenants/[tenantCode]) 브랜드 카드·유입 귀속 기록·오류 상태 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 비인증 공개 테넌트 포털이 브랜드 강조색·제목·UTM 유입 귀속 기록·오류 복귀 링크를 정확히 표시하는지
//   단위 테스트로 회귀를 방지한다.
// [동작] useParams와 apiClient.getPublicTenantPortal·recordPublicAcquisition을 목킹해 로딩·정상·오류 상태를 검증한다.
// [확인] npm --prefix frontend run test -- "src/app/tenants/[tenantCode]/page.test.tsx"
// [한계] 실제 브라우저 히스토리 내비게이션과 CORS 헤더는 Playwright E2E가 검증한다.

import { render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient, type PublicTenantPortalView } from "@/api/client";
import PublicTenantLandingPage from "./page";

const useParamsMock = vi.fn<() => { tenantCode: string }>();

vi.mock("next/navigation", () => ({
  useParams: () => useParamsMock(),
}));

const SAMPLE_PORTAL: PublicTenantPortalView = {
  tenantCode: "CHICKEN_KING",
  tenantName: "치킨킹 본사 정산 포털",
  brandAccentToken: "emerald",
  landingHeadline: "치킨킹 가맹점 정산 포털",
  landingSubheadline: "배달 매출과 불변 복식부기 원장을 확인합니다.",
  active: true,
};

describe("PublicTenantLandingPage", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    useParamsMock.mockReturnValue({ tenantCode: "CHICKEN_KING" });
    window.history.replaceState(
      {},
      "",
      "/tenants/CHICKEN_KING?utm_source=partner&utm_medium=email&utm_campaign=launch"
    );
  });

  it("renders portal brand metadata and records public acquisition telemetry", async () => {
    vi.spyOn(apiClient, "getPublicTenantPortal").mockResolvedValue(SAMPLE_PORTAL);
    const recordSpy = vi.spyOn(apiClient, "recordPublicAcquisition").mockResolvedValue({
      accepted: true,
      anonymousVisitorId: "anon-1",
      normalizedSource: "partner",
      normalizedMedium: "email",
    });

    render(<PublicTenantLandingPage />);

    expect(screen.getByText(/불러오는 중/)).toBeTruthy();

    await waitFor(() => {
      expect(screen.getByText("치킨킹 가맹점 정산 포털")).toBeTruthy();
    });
    expect(screen.getByText("CHICKEN_KING")).toBeTruthy();
    expect(screen.getByRole("link", { name: /콘솔 로그인으로 이동/ })).toBeTruthy();

    await waitFor(() => {
      expect(recordSpy).toHaveBeenCalledWith(
        expect.objectContaining({
          tenantCode: "CHICKEN_KING",
          utmSource: "partner",
          utmMedium: "email",
          utmCampaign: "launch",
        })
      );
    });
  });

  it("shows fallback error panel when tenant portal lookup fails", async () => {
    vi.spyOn(apiClient, "getPublicTenantPortal").mockRejectedValue(new Error("not found"));

    render(<PublicTenantLandingPage />);

    await waitFor(() => {
      expect(screen.getByText(/찾을 수 없거나 비활성 상태/)).toBeTruthy();
    });
    expect(screen.getByRole("link", { name: /기본 로그인 콘솔로 돌아가기/ })).toBeTruthy();
  });
});
