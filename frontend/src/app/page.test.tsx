// ---
// title: frontend/src/app/page.test.tsx
// description: '통합 대시보드 화면의 조회 기간·차트 입력 순서·플랫폼/원장/가맹점 배치·새로고침·오류 알림 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-27'
// ---
// [왜] 대시보드는 다섯 API 응답을 한 화면에 모으므로, 조회 기간(당월 1일~오늘)이 어긋나거나 차트에 영업일 내림차순
//   그대로 넘기거나 새로고침이 같은 범위를 다시 부르지 않으면 숫자가 다른 기간을 가리킨다.
// [동작] 준비: apiClient·useAuth 모의, 차트 컴포넌트는 받은 날짜 순서를 글자로 그리는 대역으로 교체, Date만 고정 →
//   실행: OverviewPage render, 새로고침 클릭 → 단언: 호출 인자(기간·키셋 6건), 차트 날짜 오름차순, 플랫폼 순서,
//   KPI·대사·회로 차단기 값, 활성 점포 수, 새로고침 재호출, 조회 실패 알림.
// [확인] cd frontend && npx vitest run src/app/page.test.tsx
// [한계] Recharts 실제 막대 그리기는 대역으로 바꿔 검증하지 않는다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/features/auth";
import type { DailyChartPoint } from "@/features/overview/components/daily-sales-trend-chart";
import { authValue, makeCircuitBreaker, makeDaily, makeEntry, makePage, makeRecon } from "@/test/fixtures";
import OverviewPage from "./page";

const api = vi.hoisted(() => ({
  listDailySettlements: vi.fn<typeof apiClient.listDailySettlements>(),
  listLedgersKeyset: vi.fn<typeof apiClient.listLedgersKeyset>(),
  listReconciliations: vi.fn<typeof apiClient.listReconciliations>(),
  circuitBreakerStatus: vi.fn<typeof apiClient.circuitBreakerStatus>(),
  listStores: vi.fn<typeof apiClient.listStores>(),
}));

vi.mock("@/features/auth", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));
vi.mock("@/features/overview/components/daily-sales-trend-chart", () => ({
  DailySalesTrendChart: ({ data }: { data: DailyChartPoint[] }) => (
    <p data-testid="chart-dates">{data.map((point) => point.date).join(",")}</p>
  ),
}));

describe("OverviewPage", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-15T03:00:00+09:00"));
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    api.listDailySettlements.mockResolvedValue([
      makeDaily({ id: "a", businessDate: "2026-12-14", platformCode: "COUPANG_EATS_SIM", grossSalesKrw: 10_000 }),
      makeDaily({ id: "b", businessDate: "2026-12-14", platformCode: "BAEMIN_SIM", grossSalesKrw: 50_000 }),
      makeDaily({ id: "c", businessDate: "2026-12-03", platformCode: "BAEMIN_SIM", grossSalesKrw: 20_000 }),
    ]);
    api.listLedgersKeyset.mockResolvedValue(makePage([makeEntry({ description: "최근 분개" })]));
    api.listReconciliations.mockResolvedValue([makeRecon({ businessDate: "2026-12-14" }), makeRecon({ id: "old", businessDate: "2026-12-13" })]);
    api.circuitBreakerStatus.mockResolvedValue(makeCircuitBreaker());
    api.listStores.mockResolvedValue([
      { id: "s1", storeCode: "GN-001", name: "강남점", businessRegistrationNo: "111", status: "ACTIVE" },
      { id: "s2", storeCode: "HD-002", name: "홍대점", businessRegistrationNo: "222", status: "ACTIVE" },
    ]);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("queries month-to-date data and hands the chart ascending business dates", async () => {
    render(<OverviewPage />);
    expect(
      await screen.findByText(
        "당월 누적 집계 (2026-12-01 ~ 2026-12-15) · 활성 점포 2개",
        {},
        { timeout: 5_000 }
      )
    ).toBeTruthy();
    expect(api.listDailySettlements).toHaveBeenCalledWith("access-token", "2026-12-01", "2026-12-15");
    expect(api.listLedgersKeyset).toHaveBeenCalledWith("access-token", {
      from: "2026-12-01",
      to: "2026-12-15",
      cursorDate: null,
      cursorId: null,
      limit: 6,
    });
    expect(screen.getByTestId("chart-dates").textContent).toBe("12-03,12-14");
    expect(screen.getAllByText(/_SIM$/).map((el) => el.textContent)).toEqual(["BAEMIN_SIM", "COUPANG_EATS_SIM"]);
    expect(screen.getByText("80,000원")).toBeTruthy();
    expect(screen.getByText("기준 영업일 2026-12-14")).toBeTruthy();
    expect(screen.getByText("CLOSED")).toBeTruthy();
    expect(screen.getByText("최근 분개")).toBeTruthy();
  });

  it("reloads the same range on refresh", async () => {
    render(<OverviewPage />);
    await screen.findByText("최근 분개");
    fireEvent.click(screen.getByRole("button", { name: "새로고침" }));
    await waitFor(() => expect(api.listDailySettlements).toHaveBeenCalledTimes(2));
    expect(api.listDailySettlements).toHaveBeenLastCalledWith("access-token", "2026-12-01", "2026-12-15");
    const refreshButton = screen.getByRole<HTMLButtonElement>("button", { name: "새로고침" });
    expect(refreshButton.disabled).toBe(true);
    expect(refreshButton.textContent).toMatch(/\([123]s\)/);
  });

  it("reports a failed dashboard load", async () => {
    api.listStores.mockRejectedValue(new Error("HTTP 502 요청 처리 중 오류가 발생했습니다."));
    render(<OverviewPage />);
    await waitFor(() => expect(auth.notify).toHaveBeenCalledWith("error", "HTTP 502 요청 처리 중 오류가 발생했습니다."));
  });

  it("renders read-only OpenFeature A/B treatment insight banner only when assigned to treatment", async () => {
    // Control variant hides treatment banner
    const { unmount } = render(<OverviewPage />);
    await screen.findByText("최근 분개");
    expect(screen.queryByTestId("ab-treatment-insight-banner")).toBeNull();
    unmount();

    // Treatment variant displays effective fee rate, reconciliation status, and revision metadata
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        capabilities: {
          environment: "prod",
          tenantId: "tenant-1",
          role: "TENANT_ADMIN",
          features: { dashboard_overview: true },
          releaseFlags: [],
          revision: "settlebook-api-00008-ab1",
          experiments: { dashboard_insight_layout: "treatment" },
        },
        experimentVariant: () => "treatment",
      })
    );
    render(<OverviewPage />);
    const banner = await screen.findByTestId("ab-treatment-insight-banner");
    expect(banner.textContent).toContain("OpenFeature A/B · treatment");
    expect(banner.textContent).toContain("api rev settlebook-api-00008-ab1");
    expect(banner.textContent).toContain("MATCHED");
    expect(screen.getByRole("link", { name: "3자 대사 점검" })).toBeTruthy();

    // Hides reconciliation/concurrency-lab shortcuts inside treatment banner when reconciliation_audit feature is disabled
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        capabilities: {
          environment: "prod",
          tenantId: "tenant-1",
          role: "TENANT_ADMIN",
          features: { dashboard_overview: true, reconciliation_audit: false },
          releaseFlags: [],
          revision: "settlebook-api-00008-ab1",
          experiments: { dashboard_insight_layout: "treatment" },
        },
        hasFeature: (feature) => feature !== "reconciliation_audit",
        experimentVariant: () => "treatment",
      })
    );
    const { container } = render(<OverviewPage />);
    await screen.findAllByTestId("ab-treatment-insight-banner");
    expect(container.querySelector('a[href="/reconciliation"]')).toBeNull();
    expect(container.querySelector('a[href="/labs/concurrency"]')).toBeNull();
  });
});
