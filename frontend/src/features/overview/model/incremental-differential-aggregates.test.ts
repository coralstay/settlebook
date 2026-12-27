// ---
// title: frontend/src/features/overview/model/incremental-differential-aggregates.test.ts
// description: '대시보드 정산 집계(KPI·연도 경계 일자별 추이·플랫폼 구성)의 독립 BigInt 차분 오라클·단건 스텝 델타·증분 병합 동형성 속성 기반 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 대시보드 KPI·일자별 차트·플랫폼 매출 구성 집계는 366일 조회 범위에서 연도 경계(2026-12-01 vs 2027-12-01) 충돌,
//   대규모 원화 합계, 동일 총매출 동점 플랫폼 정렬, 음수 보정 행이 섞일 때 1원 드리프트나 x축 충돌이 발생하면 원장과 어긋난다.
// [동작] fast-check로 연도 경계와 _SIM 플랫폼 코드·대규모 원화·동점 케이스를 포함한 DailySettlementView 배치를 생성해
//   (1) 독립 BigInt 기준 오라클과 차분 비교, (2) 매 단건 추가 시 f(S_t)-f(S_{t-1}) 정확 델타,
//   (3) f(S ++ Δ) == merge(f(S), f(Δ)) 증분 병합 항등식과 순열 불변성을 0원 오차로 검증한다.
// [확인] cd frontend && npx vitest run src/features/overview/model/incremental-differential-aggregates.test.ts
// [한계] Number.MAX_SAFE_INTEGER 범위 이내의 원화 정수 합산을 전제한다.

import { describe, expect, it } from "vitest";
import * as fc from "fast-check";
import type { DailySettlementView } from "@/api/types";
import type { DailyChartPoint } from "@/features/overview/components/daily-sales-trend-chart";
import type { OverviewKpiSummary } from "@/features/overview/components/overview-kpi-cards";
import type { PlatformBreakdownEntry } from "@/features/overview/components/platform-and-store-sidebar";
import {
  buildDailyChartData,
  buildPlatformBreakdown,
  summarizeKpis,
} from "./overview-aggregates";

const CROSS_YEAR_BUSINESS_DATES = [
  "2026-12-01",
  "2026-12-15",
  "2026-12-31",
  "2027-01-01",
  "2027-06-15",
  "2027-12-01",
] as const;

const PLATFORM_CODES = [
  "BAEMIN_SIM",
  "COUPANG_EATS_SIM",
  "YOGIYO_SIM",
  "MANUAL_ADJUSTMENT",
] as const;

const dailySettlementRowArbitrary: fc.Arbitrary<DailySettlementView> = fc.record({
  id: fc.uuid(),
  storeId: fc.constantFrom("store-1", "store-2", "store-3"),
  storeCode: fc.constantFrom("ST-001", "ST-002", "ST-003"),
  storeName: fc.constantFrom("강남점", "서초점", "판교점"),
  businessDate: fc.constantFrom(...CROSS_YEAR_BUSINESS_DATES),
  platformCode: fc.constantFrom(...PLATFORM_CODES),
  orderCount: fc.integer({ min: 0, max: 500 }),
  cancelledCount: fc.integer({ min: 0, max: 100 }),
  grossSalesKrw: fc.oneof(
    fc.constantFrom(-100_000, 0, 100_000, 100_000_000_000),
    fc.integer({ min: -500_000, max: 5_000_000 })
  ),
  platformFeeKrw: fc.integer({ min: -100_000, max: 500_000 }),
  royaltyFeeKrw: fc.integer({ min: -100_000, max: 500_000 }),
  deliveryFeeKrw: fc.integer({ min: -100_000, max: 500_000 }),
  couponHqKrw: fc.integer({ min: -100_000, max: 300_000 }),
  couponStoreKrw: fc.integer({ min: -100_000, max: 300_000 }),
  vatAmountKrw: fc.integer({ min: -100_000, max: 500_000 }),
  netSettlementKrw: fc.oneof(
    fc.constantFrom(-100_000, 0, 100_000, 90_000_000_000),
    fc.integer({ min: -500_000, max: 5_000_000 })
  ),
});

function compareCodeUnits(left: string, right: string): number {
  if (left < right) {
    return -1;
  }
  if (left > right) {
    return 1;
  }
  return 0;
}

/**
 * Independent BigInt reference oracle computing KPI, year-safe daily series, and platform breakdown from scratch.
 */
function referenceAggregateWithBigInt(rows: readonly DailySettlementView[]): {
  readonly kpis: OverviewKpiSummary;
  readonly dailyChart: DailyChartPoint[];
  readonly platformBreakdown: PlatformBreakdownEntry[];
} {
  let gross = 0n;
  let fees = 0n;
  let net = 0n;
  let orders = 0n;
  let cancels = 0n;

  const byDate = new Map<string, { gross: bigint; net: bigint; fees: bigint }>();
  const byPlatform = new Map<string, { gross: bigint; orders: bigint; fee: bigint }>();

  for (const row of rows) {
    const rowGross = BigInt(row.grossSalesKrw);
    const rowPlatformFee = BigInt(row.platformFeeKrw);
    const rowRoyaltyFee = BigInt(row.royaltyFeeKrw);
    const rowFees = rowPlatformFee + rowRoyaltyFee;
    const rowNet = BigInt(row.netSettlementKrw);
    const rowOrders = BigInt(row.orderCount);
    const rowCancels = BigInt(row.cancelledCount);

    gross += rowGross;
    fees += rowFees;
    net += rowNet;
    orders += rowOrders;
    cancels += rowCancels;

    const existingDate = byDate.get(row.businessDate) ?? { gross: 0n, net: 0n, fees: 0n };
    byDate.set(row.businessDate, {
      gross: existingDate.gross + rowGross,
      net: existingDate.net + rowNet,
      fees: existingDate.fees + rowFees,
    });

    const existingPlatform = byPlatform.get(row.platformCode) ?? { gross: 0n, orders: 0n, fee: 0n };
    byPlatform.set(row.platformCode, {
      gross: existingPlatform.gross + rowGross,
      orders: existingPlatform.orders + rowOrders,
      fee: existingPlatform.fee + rowPlatformFee,
    });
  }

  const sortedDates = [...byDate.entries()].sort(([leftDate], [rightDate]) =>
    compareCodeUnits(leftDate, rightDate)
  );
  const firstDate = sortedDates[0]?.[0];
  const lastDate = sortedDates.at(-1)?.[0];
  const spansMultipleYears =
    firstDate !== undefined && lastDate !== undefined && firstDate.slice(0, 4) !== lastDate.slice(0, 4);

  const dailyChart = sortedDates.map(([businessDate, totals]) => ({
    businessDate,
    date: spansMultipleYears ? businessDate : businessDate.slice(5),
    총매출: Number(totals.gross),
    순정산액: Number(totals.net),
    수수료로열티: Number(totals.fees),
  }));

  const platformBreakdown = [...byPlatform.entries()]
    .map(([platformCode, totals]) => ({
      platformCode,
      gross: Number(totals.gross),
      orders: Number(totals.orders),
      fee: Number(totals.fee),
    }))
    .sort((left, right) => right.gross - left.gross || compareCodeUnits(left.platformCode, right.platformCode));

  return {
    kpis: {
      gross: Number(gross),
      fees: Number(fees),
      net: Number(net),
      orders: Number(orders),
      cancels: Number(cancels),
    },
    dailyChart,
    platformBreakdown,
  };
}

function mergeKpiSummaries(left: OverviewKpiSummary, right: OverviewKpiSummary): OverviewKpiSummary {
  return {
    gross: left.gross + right.gross,
    fees: left.fees + right.fees,
    net: left.net + right.net,
    orders: left.orders + right.orders,
    cancels: left.cancels + right.cancels,
  };
}

function mergeDailyCharts(left: readonly DailyChartPoint[], right: readonly DailyChartPoint[]): DailyChartPoint[] {
  const merged = new Map<string, DailyChartPoint>();
  for (const point of [...left, ...right]) {
    const current = merged.get(point.businessDate) ?? {
      businessDate: point.businessDate,
      date: point.businessDate.slice(5),
      총매출: 0,
      순정산액: 0,
      수수료로열티: 0,
    };
    merged.set(point.businessDate, {
      businessDate: point.businessDate,
      date: point.businessDate.slice(5),
      총매출: current.총매출 + point.총매출,
      순정산액: current.순정산액 + point.순정산액,
      수수료로열티: current.수수료로열티 + point.수수료로열티,
    });
  }
  const sorted = [...merged.values()].sort((first, second) =>
    compareCodeUnits(first.businessDate, second.businessDate)
  );
  const firstPoint = sorted[0];
  const lastPoint = sorted.at(-1);
  const spansMultipleYears =
    firstPoint !== undefined &&
    lastPoint !== undefined &&
    firstPoint.businessDate.slice(0, 4) !== lastPoint.businessDate.slice(0, 4);
  return sorted.map((point) => ({
    ...point,
    date: spansMultipleYears ? point.businessDate : point.businessDate.slice(5),
  }));
}

function mergePlatformBreakdowns(
  left: readonly PlatformBreakdownEntry[],
  right: readonly PlatformBreakdownEntry[]
): PlatformBreakdownEntry[] {
  const merged = new Map<string, PlatformBreakdownEntry>();
  for (const entry of [...left, ...right]) {
    const current = merged.get(entry.platformCode) ?? {
      platformCode: entry.platformCode,
      gross: 0,
      orders: 0,
      fee: 0,
    };
    merged.set(entry.platformCode, {
      platformCode: entry.platformCode,
      gross: current.gross + entry.gross,
      orders: current.orders + entry.orders,
      fee: current.fee + entry.fee,
    });
  }
  return [...merged.values()].sort(
    (first, second) => second.gross - first.gross || compareCodeUnits(first.platformCode, second.platformCode)
  );
}

describe("Overview aggregates differential and incremental homomorphism verification", () => {
  it("matches independent BigInt reference oracle across 500 cross-year and high-value batches", async () => {
    await fc.assert(
      fc.property(fc.array(dailySettlementRowArbitrary, { minLength: 0, maxLength: 30 }), (rows) => {
        const reference = referenceAggregateWithBigInt(rows);
        const dailyChart = buildDailyChartData(rows);

        expect(summarizeKpis(rows)).toEqual(reference.kpis);
        expect(dailyChart).toEqual(reference.dailyChart);
        expect(buildPlatformBreakdown(rows)).toEqual(reference.platformBreakdown);

        // No duplicate x-axis display labels even when same MM-DD occurs across two years
        const uniqueDisplayDates = new Set(dailyChart.map((point) => point.date));
        expect(uniqueDisplayDates.size).toBe(dailyChart.length);
      }),
      { numRuns: 500 }
    );
  });

  it("satisfies batch homomorphism f(S ++ Δ) == merge(f(S), f(Δ)) across year boundaries", async () => {
    await fc.assert(
      fc.property(
        fc.array(dailySettlementRowArbitrary, { minLength: 0, maxLength: 20 }),
        fc.array(dailySettlementRowArbitrary, { minLength: 0, maxLength: 10 }),
        (baseRows, deltaRows) => {
          const combinedRows = [...baseRows, ...deltaRows];

          expect(summarizeKpis(combinedRows)).toEqual(
            mergeKpiSummaries(summarizeKpis(baseRows), summarizeKpis(deltaRows))
          );
          expect(buildDailyChartData(combinedRows)).toEqual(
            mergeDailyCharts(buildDailyChartData(baseRows), buildDailyChartData(deltaRows))
          );
          expect(buildPlatformBreakdown(combinedRows)).toEqual(
            mergePlatformBreakdowns(buildPlatformBreakdown(baseRows), buildPlatformBreakdown(deltaRows))
          );
        }
      ),
      { numRuns: 500 }
    );
  });

  it("verifies exact single-row step delta f(S_t) - f(S_{t-1}) for every incremental append", async () => {
    await fc.assert(
      fc.property(fc.array(dailySettlementRowArbitrary, { minLength: 1, maxLength: 15 }), (stream) => {
        const prefixRows: DailySettlementView[] = [];
        let previousKpi = summarizeKpis(prefixRows);

        for (const nextRow of stream) {
          prefixRows.push(nextRow);
          const currentKpi = summarizeKpis(prefixRows);

          expect(currentKpi.gross - previousKpi.gross).toBe(nextRow.grossSalesKrw);
          expect(currentKpi.fees - previousKpi.fees).toBe(nextRow.platformFeeKrw + nextRow.royaltyFeeKrw);
          expect(currentKpi.net - previousKpi.net).toBe(nextRow.netSettlementKrw);
          expect(currentKpi.orders - previousKpi.orders).toBe(nextRow.orderCount);
          expect(currentKpi.cancels - previousKpi.cancels).toBe(nextRow.cancelledCount);

          previousKpi = currentKpi;
        }
      }),
      { numRuns: 300 }
    );
  });

  it("is strictly invariant under row order reversal and deterministic shuffling", async () => {
    await fc.assert(
      fc.property(fc.array(dailySettlementRowArbitrary, { minLength: 0, maxLength: 25 }), (rows) => {
        const reversed = [...rows].reverse();
        const interleaved = rows
          .filter((_, index) => index % 2 === 0)
          .concat(rows.filter((_, index) => index % 2 === 1));

        expect(summarizeKpis(reversed)).toEqual(summarizeKpis(rows));
        expect(buildDailyChartData(reversed)).toEqual(buildDailyChartData(rows));
        expect(buildPlatformBreakdown(reversed)).toEqual(buildPlatformBreakdown(rows));

        expect(summarizeKpis(interleaved)).toEqual(summarizeKpis(rows));
        expect(buildDailyChartData(interleaved)).toEqual(buildDailyChartData(rows));
        expect(buildPlatformBreakdown(interleaved)).toEqual(buildPlatformBreakdown(rows));
      }),
      { numRuns: 300 }
    );
  });
});
