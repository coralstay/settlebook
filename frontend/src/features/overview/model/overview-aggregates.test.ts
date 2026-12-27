// ---
// title: frontend/src/features/overview/model/overview-aggregates.test.ts
// description: '대시보드 집계 순수 함수의 KPI 합계·차트 영업일 오름차순·플랫폼 구성 결정적 정렬 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-27'
// ---
// [왜] 대시보드 차트는 API가 영업일 내림차순으로 주더라도 왼쪽→오른쪽 시간순으로 그려져야 하고, 플랫폼 막대는
//   응답 행 순서와 무관하게 같은 순서로 그려져야 한다.
// [동작] 준비: 영업일·점포·플랫폼이 섞인 행 → 실행: summarizeKpis·buildDailyChartData·buildPlatformBreakdown →
//   단언: 합계 값, 영업일 오름차순 라벨, 같은 날 여러 점포 합산, 입력 순서를 뒤집어도 같은 출력.
// [확인] cd frontend && npx vitest run src/features/overview/model/overview-aggregates.test.ts
// [한계] 차트 SVG 그리기 자체는 jsdom에서 확인하지 않는다.

import { describe, expect, it } from "vitest";
import { makeDaily } from "@/test/fixtures";
import { buildDailyChartData, buildPlatformBreakdown, summarizeKpis } from "@/features/overview/model/overview-aggregates";

const rows = [
  makeDaily({ id: "a", businessDate: "2026-12-14", platformCode: "COUPANG_EATS_SIM", grossSalesKrw: 30_000, netSettlementKrw: 20_000, platformFeeKrw: 3_000, royaltyFeeKrw: 900, orderCount: 3, cancelledCount: 0 }),
  makeDaily({ id: "b", businessDate: "2026-12-14", platformCode: "BAEMIN_SIM", storeCode: "HD-002", grossSalesKrw: 50_000, netSettlementKrw: 40_000, platformFeeKrw: 3_400, royaltyFeeKrw: 1_500, orderCount: 5, cancelledCount: 1 }),
  makeDaily({ id: "c", businessDate: "2026-12-02", platformCode: "BAEMIN_SIM", grossSalesKrw: 20_000, netSettlementKrw: 15_000, platformFeeKrw: 1_360, royaltyFeeKrw: 600, orderCount: 2, cancelledCount: 0 }),
  makeDaily({ id: "d", businessDate: "2026-12-09", platformCode: "COUPANG_EATS_SIM", grossSalesKrw: 10_000, netSettlementKrw: 7_000, platformFeeKrw: 980, royaltyFeeKrw: 300, orderCount: 1, cancelledCount: 2 }),
];

describe("summarizeKpis", () => {
  it("sums gross, fees (platform + royalty), net, orders and cancels", () => {
    expect(summarizeKpis(rows)).toEqual({
      gross: 110_000,
      fees: 3_000 + 900 + 3_400 + 1_500 + 1_360 + 600 + 980 + 300,
      net: 82_000,
      orders: 11,
      cancels: 3,
    });
  });

  it("returns zeros for an empty month", () => {
    expect(summarizeKpis([])).toEqual({ gross: 0, fees: 0, net: 0, orders: 0, cancels: 0 });
  });
});

describe("buildDailyChartData", () => {
  it("draws business dates left to right in ascending order even when the API sends them descending", () => {
    expect(buildDailyChartData(rows).map((p) => p.date)).toEqual(["12-02", "12-09", "12-14"]);
  });

  it("merges every store and platform row of the same business date into one bar", () => {
    const dec14 = buildDailyChartData(rows).at(-1);
    expect(dec14).toEqual({
      businessDate: "2026-12-14",
      date: "12-14",
      총매출: 80_000,
      순정산액: 60_000,
      수수료로열티: 3_000 + 900 + 3_400 + 1_500,
    });
  });

  it("keeps full YYYY-MM-DD labels and distinct keys when data spans a year boundary", () => {
    const crossYearRows = [
      makeDaily({ id: "y2", businessDate: "2027-12-01", grossSalesKrw: 40_000, netSettlementKrw: 30_000 }),
      makeDaily({ id: "y1", businessDate: "2026-12-01", grossSalesKrw: 20_000, netSettlementKrw: 15_000 }),
    ];
    expect(buildDailyChartData(crossYearRows).map((point) => ({ businessDate: point.businessDate, date: point.date }))).toEqual([
      { businessDate: "2026-12-01", date: "2026-12-01" },
      { businessDate: "2027-12-01", date: "2027-12-01" },
    ]);
  });

  it("is independent of input order", () => {
    expect(buildDailyChartData([...rows].reverse())).toEqual(buildDailyChartData(rows));
  });
});

describe("buildPlatformBreakdown", () => {
  it("orders platforms by gross sales descending", () => {
    expect(buildPlatformBreakdown(rows).map((p) => p.platformCode)).toEqual(["BAEMIN_SIM", "COUPANG_EATS_SIM"]);
    expect(buildPlatformBreakdown(rows)[0]).toEqual({ platformCode: "BAEMIN_SIM", gross: 70_000, orders: 7, fee: 4_760 });
  });

  it("keeps the same order when the first row of the response belongs to another platform", () => {
    expect(buildPlatformBreakdown([...rows].reverse())).toEqual(buildPlatformBreakdown(rows));
  });

  it("breaks gross ties by platform code so the order never flips", () => {
    const tied = [
      makeDaily({ id: "x", platformCode: "YOGIYO_SIM", grossSalesKrw: 1_000 }),
      makeDaily({ id: "y", platformCode: "BAEMIN_SIM", grossSalesKrw: 1_000 }),
    ];
    expect(buildPlatformBreakdown(tied).map((p) => p.platformCode)).toEqual(["BAEMIN_SIM", "YOGIYO_SIM"]);
  });
});
