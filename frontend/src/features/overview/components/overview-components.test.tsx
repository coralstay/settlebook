// ---
// title: frontend/src/features/overview/components/overview-components.test.tsx
// description: '대시보드 KPI 카드·최근 원장 표·플랫폼/가맹점 사이드바의 렌더링 순서·빈 상태 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] 대시보드 카드와 표의 칸 순서는 운영자가 숫자를 읽는 기준이라, 카드 순서·열 순서·행 순서가 바뀌면 다른 값을
//   다른 이름으로 읽게 된다.
// [동작] 준비: 픽스처 KPI·원장·플랫폼·가맹점 → 실행: 각 컴포넌트 render → 단언: 카드 제목 순서, 표 머리글 순서,
//   API 순서 그대로의 행 순서, 비율 표시, 실행 이력 없음·LOADING·빈 표 같은 비어 있는 상태.
// [확인] cd frontend && npx vitest run src/components/overview
// [한계] Recharts 막대 차트(DailySalesTrendChart)는 jsdom에서 크기가 0이라 그리기를 검증하지 않는다.

import { render, screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { firstCellTexts, headerTexts, makeCircuitBreaker, makeEntry, makeRecon } from "@/test/fixtures";
import { OverviewKpiCards } from "@/features/overview/components/overview-kpi-cards";
import { PlatformAndStoreSidebar } from "@/features/overview/components/platform-and-store-sidebar";
import { RecentLedgersTable } from "@/features/overview/components/recent-ledgers-table";

const KPIS = { gross: 1_234_567, fees: 98_765, net: 1_000_000, orders: 1_200, cancels: 12 };

describe("OverviewKpiCards", () => {
  it("renders the four KPI cards in the fixed reading order", () => {
    const { container } = render(
      <OverviewKpiCards kpis={KPIS} latestRecon={makeRecon()} circuitBreaker={makeCircuitBreaker()} />
    );
    const titles = [...container.querySelectorAll(":scope > div > div > div:first-child > span:first-child")].map(
      (el) => el.textContent
    );
    expect(titles).toEqual(["당월 배달 총매출", "가맹점 순정산 예정액", "최근 3자 차액 대사", "회계 전표 회로 차단기"]);
  });

  it("formats each card value with its own figure", () => {
    render(<OverviewKpiCards kpis={KPIS} latestRecon={makeRecon({ discrepancyKrw: 300, status: "MISMATCHED" })} circuitBreaker={makeCircuitBreaker({ state: "OPEN", successfulCalls: 2, failedCalls: 3, notPermittedCalls: 4 })} />);
    expect(screen.getByText("1,234,567원")).toBeTruthy();
    expect(screen.getByText("완료 1,200건 · 취소 12건")).toBeTruthy();
    expect(screen.getByText("1,000,000원")).toBeTruthy();
    expect(screen.getByText("수수료·로열티 합계 98,765원")).toBeTruthy();
    expect(screen.getByText("300원")).toBeTruthy();
    expect(screen.getByText("MISMATCHED")).toBeTruthy();
    expect(screen.getByText("OPEN")).toBeTruthy();
    expect(screen.getByText("성공 2 · 실패 3 · 차단 4")).toBeTruthy();
  });

  it("shows explicit empty states before reconciliation and circuit breaker data arrive", () => {
    render(<OverviewKpiCards kpis={KPIS} latestRecon={null} circuitBreaker={null} />);
    expect(screen.getByText("실행 이력 없음")).toBeTruthy();
    expect(screen.getByText("3자 대사 탭에서 실행 가능")).toBeTruthy();
    expect(screen.getByText("LOADING")).toBeTruthy();
  });
});

describe("RecentLedgersTable", () => {
  it("keeps the column order and the newest-first row order from the API", () => {
    render(
      <RecentLedgersTable
        ledgers={[
          makeEntry({ id: "e3", businessDate: "2026-12-14", entryType: "REVERSAL", ruleVersion: 4 }),
          makeEntry({ id: "e2", businessDate: "2026-12-13" }),
          makeEntry({ id: "e1", businessDate: "2026-12-01" }),
        ]}
      />
    );
    const table = screen.getByRole("table");
    expect(headerTexts(table)).toEqual(["영업일", "유형", "적용 규칙", "차변 합계", "대변 합계", "적요"]);
    expect(firstCellTexts(table)).toEqual(["2026-12-14", "2026-12-13", "2026-12-01"]);
    const firstRow = within(table).getAllByRole("row")[1];
    expect(firstRow?.textContent).toContain("REVERSAL");
    expect(firstRow?.textContent).toContain("v4");
  });

  it("renders a single full-width empty row when nothing is posted", () => {
    render(<RecentLedgersTable ledgers={[]} />);
    const cell = screen.getByText("기입된 원장이 없습니다.");
    expect(cell.getAttribute("colspan")).toBe("6");
  });
});

describe("PlatformAndStoreSidebar", () => {
  it("renders platforms in the given order with rounded share and stores in API order", () => {
    render(
      <PlatformAndStoreSidebar
        totalGross={300}
        platformBreakdown={[
          { platformCode: "BAEMIN_SIM", gross: 200, orders: 2, fee: 14 },
          { platformCode: "COUPANG_EATS_SIM", gross: 100, orders: 1, fee: 10 },
        ]}
        stores={[
          { id: "s1", storeCode: "GN-001", name: "강남점", businessRegistrationNo: "111", status: "ACTIVE" },
          { id: "s2", storeCode: "HD-002", name: "홍대점", businessRegistrationNo: "222", status: "ACTIVE" },
        ]}
      />
    );
    const platformNames = screen.getAllByText(/_SIM$/).map((el) => el.textContent);
    expect(platformNames).toEqual(["BAEMIN_SIM", "COUPANG_EATS_SIM"]);
    expect(screen.getByText("200원 (67%)")).toBeTruthy();
    expect(screen.getByText("100원 (33%)")).toBeTruthy();
    expect(screen.getByText("등록 가맹점 (2)")).toBeTruthy();
    expect(screen.getAllByText(/점$/).map((el) => el.textContent)).toEqual(["강남점", "홍대점"]);
  });

  it("shows the empty aggregate message and avoids dividing by zero", () => {
    render(<PlatformAndStoreSidebar totalGross={0} platformBreakdown={[]} stores={[]} />);
    expect(screen.getByText("집계 데이터가 없습니다.")).toBeTruthy();
    expect(screen.getByText("등록 가맹점 (0)")).toBeTruthy();
  });
});
