// ---
// title: frontend/src/features/overview/model/overview-aggregates.ts
// description: '통합 대시보드 KPI 합계·일자별 차트 시계열·플랫폼별 매출 구성을 결정적 순서로 집계하는 순수 함수'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-27'
// ---
// [왜] 대시보드 페이지 안 useMemo에 묻혀 있던 집계는 렌더링 없이 검증할 수 없었고, 플랫폼 구성 순서가 API 응답의
//   첫 등장 순서(영업일 내림차순·점포 코드 오름차순)를 따라가 날마다 막대 순서가 뒤바뀔 수 있었다.
// [동작] 입력: DailySettlementView[](점포·플랫폼·영업일 단위 행) → 처리: KPI 합산, 영업일별 합산 후 영업일
//   오름차순 정렬, 플랫폼별 합산 후 총매출 내림차순·플랫폼 코드 오름차순 정렬 → 출력: 카드·차트·사이드바 입력값.
// [확인] src/features/overview/model/overview-aggregates.test.ts (입력 순서를 섞어도 같은 출력 순서인지 단언).
// [한계] 원화 정수 합산만 하며 오버플로 검사는 하지 않는다(Number.MAX_SAFE_INTEGER 이하 전제).

import type { DailySettlementView } from "@/api/types";
import type { DailyChartPoint } from "@/features/overview/components/daily-sales-trend-chart";
import type { OverviewKpiSummary } from "@/features/overview/components/overview-kpi-cards";
import type { PlatformBreakdownEntry } from "@/features/overview/components/platform-and-store-sidebar";

export function summarizeKpis(daily: readonly DailySettlementView[]): OverviewKpiSummary {
  return daily.reduce<OverviewKpiSummary>(
    (totals, row) => ({
      gross: totals.gross + row.grossSalesKrw,
      fees: totals.fees + row.platformFeeKrw + row.royaltyFeeKrw,
      net: totals.net + row.netSettlementKrw,
      orders: totals.orders + row.orderCount,
      cancels: totals.cancels + row.cancelledCount,
    }),
    { gross: 0, fees: 0, net: 0, orders: 0, cancels: 0 }
  );
}

function compareCodeUnits(left: string, right: string): number {
  if (left < right) {
    return -1;
  }
  if (left > right) {
    return 1;
  }
  return 0;
}

export function buildDailyChartData(daily: readonly DailySettlementView[]): DailyChartPoint[] {
  const byDate = new Map<string, DailyChartPoint>();
  for (const row of daily) {
    const point = byDate.get(row.businessDate) ?? {
      businessDate: row.businessDate,
      date: row.businessDate.slice(5),
      총매출: 0,
      순정산액: 0,
      수수료로열티: 0,
    };
    point.총매출 += row.grossSalesKrw;
    point.순정산액 += row.netSettlementKrw;
    point.수수료로열티 += row.platformFeeKrw + row.royaltyFeeKrw;
    byDate.set(row.businessDate, point);
  }
  const sortedEntries = [...byDate.entries()].sort(([leftDate], [rightDate]) =>
    compareCodeUnits(leftDate, rightDate)
  );
  const firstEntry = sortedEntries[0];
  const lastEntry = sortedEntries.at(-1);
  const spansMultipleYears =
    firstEntry !== undefined &&
    lastEntry !== undefined &&
    firstEntry[0].slice(0, 4) !== lastEntry[0].slice(0, 4);
  return sortedEntries.map(([businessDate, point]) => ({
    ...point,
    date: spansMultipleYears ? businessDate : businessDate.slice(5),
  }));
}

export function buildPlatformBreakdown(daily: readonly DailySettlementView[]): PlatformBreakdownEntry[] {
  const byPlatform = new Map<string, PlatformBreakdownEntry>();
  for (const row of daily) {
    const entry = byPlatform.get(row.platformCode) ?? { platformCode: row.platformCode, gross: 0, orders: 0, fee: 0 };
    entry.gross += row.grossSalesKrw;
    entry.orders += row.orderCount;
    entry.fee += row.platformFeeKrw;
    byPlatform.set(row.platformCode, entry);
  }
  return [...byPlatform.values()].sort(
    (left, right) => right.gross - left.gross || compareCodeUnits(left.platformCode, right.platformCode)
  );
}
