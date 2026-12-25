// ---
// title: frontend/src/features/analytics/components/live-tag-stream-card.tsx
// description: '상위 클릭 UI 요소·경로별 스크롤 참여도·현재 브라우저 세션의 실시간 UX 태그 스트림을 표시하는 표현 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 사용자가 마우스 클릭·스크롤·Web Vitals 태그가 어떤 형식으로 개인정보 없이 수집되고 백엔드 리포트에
//   어떻게 집계되는지 한눈에 검증할 수 있도록 실시간 스트림과 집계 표를 분리 렌더링한다.
// [동작] 백엔드 topElements·routeBreakdown 테이블과 현재 세션의 recentEvents 링 버퍼를 나란히 출력한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright UX 태깅 E2E로 검증한다.
// [한계] 브라우저 실시간 스트림은 현재 탭 세션 최근 60건만 메모리에 보관한다.

"use client";

import { MousePointerClick, Radio, Route } from "lucide-react";
import type { RouteEngagementView, TrackedElementSummaryView } from "@/api/types";
import type { CapturedUxEventRecord } from "@/lib/ux-telemetry/tracker";

interface LiveTagStreamCardProps {
  readonly topElements: readonly TrackedElementSummaryView[];
  readonly routeBreakdown: readonly RouteEngagementView[];
  readonly recentEvents: readonly CapturedUxEventRecord[];
}

export function LiveTagStreamCard({ topElements, routeBreakdown, recentEvents }: LiveTagStreamCardProps) {
  return (
    <div className="grid grid-cols-1 xl:grid-cols-12 gap-5">
      <section className="xl:col-span-6 rounded-2xl border border-slate-200 bg-white p-5 space-y-4">
        <div className="flex items-center gap-2">
          <MousePointerClick className="h-4 w-4 text-indigo-600" />
          <h3 className="text-sm font-bold text-slate-900">상위 태깅 UI 요소 (data-track-id 집계)</h3>
        </div>
        {topElements.length === 0 ? (
          <p className="text-xs text-slate-500">아직 백엔드에 집계된 클릭 태그가 없습니다. 메뉴를 클릭하거나 샘플 전송을 실행하세요.</p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-xs text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 text-[11px] text-slate-500">
                  <th className="py-1.5 pr-2">trackId</th>
                  <th className="py-1.5 px-2">섹션</th>
                  <th className="py-1.5 px-2 text-right">클릭</th>
                  <th className="py-1.5 px-2 text-right">전환</th>
                  <th className="py-1.5 pl-2 text-right">분노 클릭</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 font-mono">
                {topElements.map((trackedElement) => (
                  <tr key={`${trackedElement.trackId}:${trackedElement.trackSection}`}>
                    <td className="py-2 pr-2 font-semibold text-slate-900">{trackedElement.trackId}</td>
                    <td className="py-2 px-2 text-slate-500">{trackedElement.trackSection}</td>
                    <td className="py-2 px-2 text-right">{trackedElement.clicks}</td>
                    <td className="py-2 px-2 text-right text-emerald-700 font-semibold">{trackedElement.conversions}</td>
                    <td className="py-2 pl-2 text-right text-rose-600">{trackedElement.rageClicks}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        <div className="pt-3 border-t border-slate-100 space-y-2.5">
          <div className="flex items-center gap-2">
            <Route className="h-4 w-4 text-emerald-600" />
            <h4 className="text-xs font-bold text-slate-900">경로별 페이지뷰 · 스크롤 75% 도달률</h4>
          </div>
          {routeBreakdown.length === 0 ? (
            <p className="text-xs text-slate-500">집계된 경로 이력이 없습니다.</p>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-xs text-left border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 text-[11px] text-slate-500">
                    <th className="py-1.5 pr-2">경로</th>
                    <th className="py-1.5 px-2 text-right">세션</th>
                    <th className="py-1.5 px-2 text-right">페이지뷰</th>
                    <th className="py-1.5 px-2 text-right">스크롤 75%+</th>
                    <th className="py-1.5 pl-2 text-right">클릭</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 font-mono">
                  {routeBreakdown.map((routeMetrics) => (
                    <tr key={routeMetrics.routePath}>
                      <td className="py-1.5 pr-2 font-semibold text-slate-900">{routeMetrics.routePath}</td>
                      <td className="py-1.5 px-2 text-right">{routeMetrics.uniqueSessions}</td>
                      <td className="py-1.5 px-2 text-right">{routeMetrics.pageViews}</td>
                      <td className="py-1.5 px-2 text-right text-indigo-700">{routeMetrics.scroll75RatePct.toFixed(1)}%</td>
                      <td className="py-1.5 pl-2 text-right">{routeMetrics.clicks}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </section>

      <section className="xl:col-span-6 rounded-2xl border border-slate-200 bg-white p-5 space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Radio className="h-4 w-4 text-emerald-600" />
            <h3 className="text-sm font-bold text-slate-900">현재 세션 실시간 UX 태그 캡처 스트림</h3>
          </div>
          <span className="text-[11px] font-mono text-slate-500">최근 {recentEvents.length}건 (PII 미수집)</span>
        </div>
        {recentEvents.length === 0 ? (
          <p className="text-xs text-slate-500">현재 세션에서 아직 수집된 이벤트가 없습니다.</p>
        ) : (
          <ul className="space-y-1.5 max-h-[360px] overflow-y-auto pr-1 text-[11px] font-mono">
            {recentEvents.slice(0, 25).map((item) => (
              <li
                key={item.id}
                className="rounded-xl border border-slate-100 bg-slate-50/80 px-3 py-2 flex flex-wrap items-center justify-between gap-2"
              >
                <div className="flex items-center gap-2 min-w-0">
                  <span className="rounded bg-indigo-100 text-indigo-800 px-1.5 py-0.5 font-bold">
                    {item.event.eventType}
                  </span>
                  <span className="text-slate-700 truncate">{item.event.routePath}</span>
                  {item.event.trackId && <span className="text-slate-500 truncate">#{item.event.trackId}</span>}
                  {item.event.scrollDepthPct !== undefined && item.event.scrollDepthPct !== null && (
                    <span className="text-emerald-700">{item.event.scrollDepthPct}%</span>
                  )}
                  {item.event.vitalName && (
                    <span className="text-amber-700">
                      {item.event.vitalName}={item.event.vitalValueMillis}ms
                    </span>
                  )}
                </div>
                <span className="text-[10px] text-slate-400">{item.event.viewportBucket}</span>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
