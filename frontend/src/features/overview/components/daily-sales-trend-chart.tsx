// ---
// title: frontend/src/features/overview/components/daily-sales-trend-chart.tsx
// description: 'Recharts 기반 일별 배달 매출·순정산액·수수료 추이 막대 차트 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-27'
// ---
// [왜] Recharts 시각화 설정을 대시보드 페이지 본문에서 분리해 데이터 조율과 차트 렌더링 책임을 나눈다.
// [동작] 일별 시계열 배열이 비어 있으면 시뮬레이터 유도 빈 상태를, 데이터가 있으면 SERIES 한 곳에 정의한 3계열 막대를 그리고 범례도 같은 순서로 정렬한다(Recharts 3 기본값인 이름순 정렬을 쓰지 않음).
// [확인] e2e/dashboard.spec.ts(Playwright: x축 영업일 오름차순·범례와 막대 계열 순서 일치) 및 npm run build(Next.js 프로덕션 빌드)로 검증한다.
// [한계] 차트 기간 선택기나 CSV 내보내기 기능은 포함하지 않는다.

"use client";

import Link from "next/link";
import { ArrowRight } from "lucide-react";
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { formatCompactKrw, formatKrw } from "@/lib/format";

export interface DailyChartPoint {
  businessDate: string;
  date: string;
  총매출: number;
  순정산액: number;
  수수료로열티: number;
}

const SERIES = [
  { key: "총매출", color: "#4f46e5" },
  { key: "순정산액", color: "#10b981" },
  { key: "수수료로열티", color: "#f59e0b" },
] as const;

const seriesRank = (item: { value: string | undefined }): number =>
  SERIES.findIndex((series) => series.key === item.value);

export function DailySalesTrendChart({ data }: { data: DailyChartPoint[] }) {
  const displayLabelByBusinessDate = new Map(data.map((point) => [point.businessDate, point.date]));
  return (
    <section className="xl:col-span-8 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
      <div className="flex items-center justify-between mb-5">
        <div>
          <h2 className="text-sm font-bold text-slate-900">일별 배달 매출 · 순정산액 추이</h2>
          <p className="text-xs text-slate-500 mt-0.5">
            영업일 기준 총매출, 가맹점 순정산액, 수수료·로열티 합계 비교
          </p>
        </div>
        <Link
          href="/ledgers"
          className="inline-flex items-center gap-1 text-xs font-semibold text-indigo-600 hover:text-indigo-700"
        >
          상세 원장 보기
          <ArrowRight className="h-3.5 w-3.5" />
        </Link>
      </div>

      {data.length === 0 ? (
        <div className="h-64 rounded-xl border border-dashed border-slate-200 flex flex-col items-center justify-center text-center p-6">
          <p className="text-sm font-semibold text-slate-700">아직 집계된 주문 데이터가 없습니다</p>
          <p className="text-xs text-slate-500 mt-1">
            외부 시뮬레이터에서 배달 주문 웹훅을 발송한 뒤 상단 새로고침을 누르면 원장과 차트에 반영됩니다.
          </p>
          <Link
            href="/labs/simulator"
            className="mt-4 inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700"
          >
            첫 주문 웹훅 발송하기
            <ArrowRight className="h-3.5 w-3.5" />
          </Link>
        </div>
      ) : (
        <div className="h-72 w-full">
          <ResponsiveContainer width="100%" height="100%">
            <BarChart data={data} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}>
              <CartesianGrid strokeDasharray="3 3" stroke="var(--chart-grid, #e2e8f0)" vertical={false} />
              <XAxis
                dataKey="businessDate"
                tickFormatter={(businessDate: string) =>
                  displayLabelByBusinessDate.get(businessDate) ?? businessDate.slice(5)
                }
                tick={{ fontSize: 11, fill: "var(--chart-tick, #64748b)" }}
                axisLine={false}
                tickLine={false}
              />
              <YAxis
                tickFormatter={(axisValue: number) => formatCompactKrw(axisValue)}
                tick={{ fontSize: 11, fill: "var(--chart-tick, #64748b)" }}
                axisLine={false}
                tickLine={false}
                width={64}
              />
              <Tooltip
                formatter={(value) => formatKrw(Number(value ?? 0))}
                contentStyle={{
                  borderRadius: "12px",
                  borderColor: "var(--chart-tooltip-border, #e2e8f0)",
                  backgroundColor: "var(--chart-tooltip-bg, #ffffff)",
                  color: "var(--chart-tooltip-text, #0f172a)",
                  fontSize: "12px",
                }}
              />
              <Legend wrapperStyle={{ fontSize: "12px" }} itemSorter={seriesRank} />
              {SERIES.map((series) => (
                <Bar key={series.key} dataKey={series.key} fill={series.color} radius={[6, 6, 0, 0]} maxBarSize={36} />
              ))}
            </BarChart>
          </ResponsiveContainer>
        </div>
      )}
    </section>
  );
}
