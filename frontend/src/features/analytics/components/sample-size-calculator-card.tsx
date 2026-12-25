// ---
// title: frontend/src/features/analytics/components/sample-size-calculator-card.tsx
// description: 'A/B 실험 시작 전 최소 표본 크기(변형당 세션 수)와 예상 기간을 계산하는 인터랙티브 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] A/B 실험 설계 시 조기 종료 오류(Peeking Bias)를 막기 위해 기준 전환율·최소 탐지 리프트·일일 트래픽으로
//   필요 표본 크기와 예상 실험 일수를 콘솔 안에서 즉시 산출할 수 있어야 한다.
// [동작] estimateAbSampleSize 순수 함수를 호출해 변형당 필요 세션 수·총 필요 세션 수·예상 실험 기간을 계산 표시한다.
// [확인] src/features/analytics/model/sample-size.test.ts 및 src/app/labs/ux-analytics/page.test.tsx로 검증한다.
// [한계] 양측 유의수준 5%, 통계적 검정력 80%, 50:50 배분 기준 추정치이다.

"use client";

import { useState } from "react";
import { Calculator } from "lucide-react";
import { estimateAbSampleSize } from "@/features/analytics/model/sample-size";

export function SampleSizeCalculatorCard() {
  const [baselineRatePercent, setBaselineRatePercent] = useState(20);
  const [minimumRelativeLiftPercent, setMinimumRelativeLiftPercent] = useState(20);
  const [dailySessionsTotal, setDailySessionsTotal] = useState(300);

  const estimate = estimateAbSampleSize({
    baselineConversionRatePercent: baselineRatePercent,
    minimumDetectableRelativeLiftPercent: minimumRelativeLiftPercent,
    dailySessionsTotal,
  });

  return (
    <section
      className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4"
      data-track-section="sample-size-calculator"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Calculator className="h-4 w-4 text-indigo-600" />
          <h3 className="text-sm font-bold text-slate-900">
            최소 표본 크기 · 예상 실험 기간 계산기 (유의수준 5% · 검정력 80%)
          </h3>
        </div>
        <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[10px] font-mono text-slate-600">
          조기 종료 오류(Peeking Bias) 예방
        </span>
      </div>

      <div className="grid gap-3 md:grid-cols-3 text-xs">
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">기준 전환율 (%)</span>
          <input
            type="number"
            min={1}
            max={90}
            step={1}
            value={baselineRatePercent}
            onChange={(event) => setBaselineRatePercent(Number(event.target.value))}
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 font-mono text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">최소 탐지 상대 리프트 (%)</span>
          <input
            type="number"
            min={1}
            max={300}
            step={1}
            value={minimumRelativeLiftPercent}
            onChange={(event) => setMinimumRelativeLiftPercent(Number(event.target.value))}
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 font-mono text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">일일 유입 세션 수 (전체)</span>
          <input
            type="number"
            min={1}
            max={1_000_000}
            step={10}
            value={dailySessionsTotal}
            onChange={(event) => setDailySessionsTotal(Number(event.target.value))}
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 font-mono text-slate-900"
          />
        </label>
      </div>

      {estimate.valid ? (
        <div className="grid grid-cols-2 md:grid-cols-4 gap-3 text-xs">
          <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
            <p className="text-[11px] text-slate-500">목표 실험군 전환율</p>
            <p className="mt-1 text-base font-bold font-mono text-slate-900">
              {estimate.baselineRatePercent.toFixed(1)}% → {estimate.targetTreatmentRatePercent.toFixed(1)}%
            </p>
          </div>
          <div className="rounded-xl border border-indigo-200 bg-indigo-50/60 p-3">
            <p className="text-[11px] text-indigo-700">변형당 필요 세션 수</p>
            <p className="mt-1 text-base font-bold font-mono text-indigo-900">
              {estimate.requiredSessionsPerVariant.toLocaleString("ko-KR")}세션
            </p>
          </div>
          <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
            <p className="text-[11px] text-slate-500">총 필요 세션 (2개 변형 합계)</p>
            <p className="mt-1 text-base font-bold font-mono text-slate-900">
              {estimate.totalRequiredSessions.toLocaleString("ko-KR")}세션
            </p>
          </div>
          <div className="rounded-xl border border-emerald-200 bg-emerald-50/60 p-3">
            <p className="text-[11px] text-emerald-800">예상 실험 소요 기간</p>
            <p className="mt-1 text-base font-bold font-mono text-emerald-900">
              {estimate.estimatedDays !== null ? `약 ${estimate.estimatedDays}일` : "-"}
            </p>
          </div>
        </div>
      ) : (
        <p className="text-xs text-rose-700">
          기준 전환율(1~90%)과 목표 전환율(100% 미만)이 유효한 범위인지 확인해 주십시오.
        </p>
      )}
    </section>
  );
}
