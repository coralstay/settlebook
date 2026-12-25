// ---
// title: frontend/src/components/common/page-context-guide.tsx
// description: '주요 운영 화면 상단에 배경·필요성·단계별 흐름·핵심 용어를 처음부터 순서대로 설명하는 공용 안내 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 원장·주문·정산 규칙·3자 대사·회계 전표·외부 시뮬레이터·운영 관리 화면에서
//   기능 제어 UI보다 앞서 "왜 이 장치가 필요하고 어떤 흐름에서 동작하는지"를 일관된 시각 구조로 설명해야 한다.
// [동작] PageContextGuideSpec 데이터를 받아 상단 도입, 배경 vs 부재 시 문제 2단 카드,
//   1~4단계 순차 흐름 카드, 핵심 용어 3단 카드를 반응형 그리드로 렌더링한다.
// [확인] src/app/ledgers/page.test.tsx, src/app/orders/page.test.tsx, src/app/rules/page.test.tsx, src/app/reconciliation/page.test.tsx, src/app/vouchers/page.test.tsx, src/app/labs/simulator/page.test.tsx, src/app/admin/page.test.tsx 및 npm run verify로 검증한다.
// [한계] 정적 설명 전용 컴포넌트이며 별도 API 호출이나 페이지 간 링크를 추가하지 않는다.

"use client";

import { AlertTriangle, BookOpen, Compass, GitBranch } from "lucide-react";

export interface ContextFlowStep {
  readonly stepLabel: string;
  readonly title: string;
  readonly detail: string;
}

export interface ContextGlossaryItem {
  readonly term: string;
  readonly scope: string;
  readonly summary: string;
}

export interface PageContextGuideSpec {
  readonly testId: string;
  readonly badge: string;
  readonly title: string;
  readonly lead: string;
  readonly contextTitle: string;
  readonly contextBody: string;
  readonly withoutTitle: string;
  readonly withoutBody: string;
  readonly flowHeading: string;
  readonly steps: readonly ContextFlowStep[];
  readonly glossaryHeading: string;
  readonly glossary: readonly ContextGlossaryItem[];
}

export function PageContextGuide({ guide }: { guide: PageContextGuideSpec }) {
  return (
    <section
      data-testid={guide.testId}
      className="rounded-2xl border border-indigo-200 bg-indigo-50/40 p-5 shadow-xs space-y-4"
    >
      <div className="space-y-1.5 max-w-4xl">
        <div className="inline-flex items-center gap-1.5 rounded-full bg-indigo-100 px-2.5 py-0.5 text-[11px] font-bold text-indigo-800">
          <Compass className="h-3.5 w-3.5" />
          {guide.badge}
        </div>
        <h2 className="text-base font-bold text-slate-900">{guide.title}</h2>
        <p className="text-xs text-slate-700 leading-relaxed">{guide.lead}</p>
      </div>

      {/* Why it exists: Context & Flow vs Failure Mode Without It */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-3 text-xs">
        <div className="rounded-xl border border-indigo-200 bg-white p-3.5 space-y-1.5">
          <p className="font-bold text-slate-900 inline-flex items-center gap-1.5">
            <GitBranch className="h-3.5 w-3.5 text-indigo-600 shrink-0" />
            {guide.contextTitle}
          </p>
          <p className="text-slate-600 leading-relaxed">{guide.contextBody}</p>
        </div>
        <div className="rounded-xl border border-amber-200 bg-white p-3.5 space-y-1.5">
          <p className="font-bold text-slate-900 inline-flex items-center gap-1.5">
            <AlertTriangle className="h-3.5 w-3.5 text-amber-600 shrink-0" />
            {guide.withoutTitle}
          </p>
          <p className="text-slate-600 leading-relaxed">{guide.withoutBody}</p>
        </div>
      </div>

      {/* Step-by-step chronological flow */}
      <div className="space-y-2">
        <p className="text-xs font-bold text-slate-900">{guide.flowHeading}</p>
        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-4 gap-2.5 text-xs">
          {guide.steps.map((item) => (
            <div
              key={item.stepLabel}
              className="rounded-xl border border-slate-200 bg-white p-3 space-y-1"
            >
              <span className="inline-flex rounded-full bg-indigo-50 px-2 py-0.5 text-[10px] font-bold text-indigo-700">
                {item.stepLabel}
              </span>
              <p className="font-bold text-slate-900 text-[11px]">{item.title}</p>
              <p className="text-[11px] text-slate-600 leading-relaxed">{item.detail}</p>
            </div>
          ))}
        </div>
      </div>

      {/* Core terminology */}
      <div className="rounded-xl border border-indigo-200 bg-white p-3.5 space-y-2.5">
        <div className="inline-flex items-center gap-1.5 text-xs font-bold text-slate-900">
          <BookOpen className="h-3.5 w-3.5 text-indigo-600" />
          {guide.glossaryHeading}
        </div>
        <div className="grid grid-cols-1 md:grid-cols-3 gap-2.5 text-xs">
          {guide.glossary.map((item) => (
            <div
              key={item.term}
              className="rounded-lg border border-slate-200 bg-slate-50 p-2.5 space-y-1"
            >
              <div className="flex flex-wrap items-center justify-between gap-1">
                <p className="font-bold text-slate-900 text-[11px]">{item.term}</p>
                <span className="rounded-full bg-indigo-50 px-2 py-0.5 text-[10px] font-semibold text-indigo-700">
                  {item.scope}
                </span>
              </div>
              <p className="text-[11px] text-slate-600 leading-relaxed">{item.summary}</p>
            </div>
          ))}
        </div>
      </div>
    </section>
  );
}
