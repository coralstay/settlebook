// ---
// title: frontend/src/features/analytics/components/acquisition-funnel-card.tsx
// description: '최초 유입(First-Touch) 채널별 방문자 수·신원 연결 로그인 전환율 퍼널 리포트 카드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 공개 테넌트 진입 포털(/tenants/[tenantCode])로 유입된 UTM·Referrer 방문자가 실제 로그인 신원 연결까지
//   얼마나 전환되는지 테넌트별 퍼널 표로 즉시 확인할 수 있어야 한다.
// [동작] AcquisitionFunnelSummaryView를 받아 상단 4종 요약 지표(총 유입 터치·고유 방문자·신원 연결 사용자·
//   전체 로그인 전환율)와 채널별 최초 유입(First-Touch) 퍼널 표를 렌더링한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright E2E(labs-ux-and-seo.spec.ts)로 검증한다.
// [한계] 최근 조회 기간(days) 내 최초 유입 기준 집계이며 멀티터치 기여도 분배는 포함하지 않는다.

"use client";

import Link from "next/link";
import { Compass, ExternalLink, UserCheck, Users } from "lucide-react";
import type { AcquisitionFunnelSummaryView } from "@/api/client";

interface AcquisitionFunnelCardProps {
  summary: AcquisitionFunnelSummaryView;
}

export function AcquisitionFunnelCard({ summary }: AcquisitionFunnelCardProps) {
  return (
    <section
      className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4"
      data-track-section="acquisition-funnel"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <Compass className="h-4 w-4 text-indigo-600" />
            <h3 className="text-sm font-bold text-slate-900">
              유입 귀속 · 로그인 전환 퍼널 (최초 유입 기준, 최근 {summary.windowDays}일)
            </h3>
          </div>
          <p className="text-xs text-slate-500">
            공개 포털 <code className="font-mono text-indigo-700">/tenants/[tenantCode]</code> 유입(UTM · Referrer)과
            로그인 시 <code className="font-mono">X-Settlebook-Visitor</code> 자동 신원 연결(Identity Stitching)
            결과를 채널별로 집계합니다.
          </p>
        </div>

        <Link
          href="/tenants/chicken-king?utm_source=blog&utm_medium=organic&utm_campaign=launch_2026"
          data-track-id="acquisition-open-sample-portal"
          className="inline-flex items-center gap-1 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 text-[11px] font-semibold text-slate-700 hover:bg-slate-100"
        >
          공개 유입 포털 미리보기
          <ExternalLink className="h-3 w-3" />
        </Link>
      </div>

      <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500">총 유입 터치</p>
          <p className="mt-1 text-lg font-bold font-mono text-slate-900">
            {summary.totalTouches.toLocaleString("ko-KR")}건
          </p>
        </div>
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500 flex items-center gap-1">
            <Users className="h-3 w-3 text-slate-400" />
            고유 익명 방문자
          </p>
          <p className="mt-1 text-lg font-bold font-mono text-slate-900">
            {summary.uniqueVisitors.toLocaleString("ko-KR")}명
          </p>
        </div>
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500 flex items-center gap-1">
            <UserCheck className="h-3 w-3 text-emerald-600" />
            신원 연결 사용자
          </p>
          <p className="mt-1 text-lg font-bold font-mono text-emerald-700">
            {summary.stitchedUsers.toLocaleString("ko-KR")}명
          </p>
        </div>
        <div className="rounded-xl border border-indigo-200 bg-indigo-50/60 p-3">
          <p className="text-[11px] text-indigo-700">전체 로그인 전환율</p>
          <p className="mt-1 text-lg font-bold font-mono text-indigo-900">
            {summary.overallLoginConversionRatePct.toFixed(2)}%
          </p>
        </div>
      </div>

      {summary.channels.length === 0 ? (
        <div className="rounded-xl border border-dashed border-slate-200 bg-slate-50/50 px-4 py-6 text-center text-xs text-slate-500">
          선택한 기간에 기록된 공개 유입 데이터가 없습니다.{" "}
          <code className="font-mono text-slate-700">/tenants/chicken-king?utm_source=blog&amp;utm_medium=organic</code>{" "}
          경로로 진입하면 최초 유입과 로그인 전환이 자동 집계됩니다.
        </div>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] text-slate-500">
                <th className="py-2 pr-3 font-semibold">소스 / 매체 (UTM)</th>
                <th className="py-2 px-3 font-semibold">캠페인</th>
                <th className="py-2 px-3 font-semibold">유입 호스트</th>
                <th className="py-2 px-3 font-semibold text-right">고유 방문자</th>
                <th className="py-2 px-3 font-semibold text-right">총 터치</th>
                <th className="py-2 px-3 font-semibold text-right">로그인 연결</th>
                <th className="py-2 pl-3 font-semibold text-right">전환율</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 font-mono">
              {summary.channels.map((channelRow) => (
                <tr
                  key={`${channelRow.utmSource}:${channelRow.utmMedium}:${channelRow.utmCampaign}:${channelRow.referrerHost}`}
                  className="hover:bg-slate-50/70"
                >
                  <td className="py-2 pr-3 text-slate-900 font-semibold">
                    {channelRow.utmSource} / {channelRow.utmMedium}
                  </td>
                  <td className="py-2 px-3 text-slate-600">{channelRow.utmCampaign}</td>
                  <td className="py-2 px-3 text-slate-600">{channelRow.referrerHost}</td>
                  <td className="py-2 px-3 text-right text-slate-800">{channelRow.uniqueVisitors}</td>
                  <td className="py-2 px-3 text-right text-slate-600">{channelRow.totalTouches}</td>
                  <td className="py-2 px-3 text-right text-emerald-700 font-semibold">
                    {channelRow.convertedUsers}
                  </td>
                  <td className="py-2 pl-3 text-right text-indigo-700 font-semibold">
                    {channelRow.loginConversionRatePct.toFixed(2)}%
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
