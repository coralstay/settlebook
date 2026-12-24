// ---
// title: frontend/src/features/analytics/components/ab-comparison-panel.tsx
// description: 'OpenFeature A/B 변형(control vs treatment) 전환율·스크롤 퍼널·p95 Web Vitals·2표본 z-검정 판정을 표시하는 순수 표현 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] A/B 실험 결과 표의 부호 포맷·Web Vitals p95 포맷·표본 비율 불일치 배지를 작은 순수 함수와
//   서브 컴포넌트로 분리해 패널의 순환 복잡도를 5 이하로 유지한다.
// [동작] UxAbReportView를 받아 통계 판정 요약 배너와 변형별 지표 비교 테이블을 렌더링한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 빈도주의 양측 z-검정 결과 해석만 표시하며 베이지안 사후확률 그래프는 포함하지 않는다.

"use client";

import { AlertTriangle, BarChart3, CheckCircle2, HelpCircle, ShieldCheck, TrendingUp } from "lucide-react";
import type { AbStatisticalVerdict, UxAbReportView } from "@/api/types";
import { cn } from "@/lib/format";

interface AbComparisonPanelProps {
  readonly report: UxAbReportView;
}

const VERDICT_META: Record<AbStatisticalVerdict, { label: string; tone: string }> = {
  TREATMENT_WINS: {
    label: "통계적 유의 승리 (treatment 우세 · p < 0.05)",
    tone: "bg-emerald-50 border-emerald-200 text-emerald-900",
  },
  CONTROL_WINS: {
    label: "통계적 유의 우세 (control 유지 · p < 0.05)",
    tone: "bg-amber-50 border-amber-200 text-amber-900",
  },
  NO_SIGNIFICANT_DIFFERENCE: {
    label: "유의미한 차이 없음 (p >= 0.05)",
    tone: "bg-slate-50 border-slate-200 text-slate-800",
  },
  INSUFFICIENT_SAMPLE: {
    label: "표본 수집 중 (변형당 최소 20세션 필요)",
    tone: "bg-indigo-50 border-indigo-200 text-indigo-900",
  },
};

function formatSignedNumber(value: number, fractionDigits: number): string {
  const prefix = value >= 0 ? "+" : "";
  return `${prefix}${value.toFixed(fractionDigits)}`;
}

function formatWebVitalsP95(variantMetrics: UxAbReportView["variants"][number]): string {
  const lcpLabel = variantMetrics.p95LcpMs !== null ? `${variantMetrics.p95LcpMs}ms` : "-";
  const inpLabel = variantMetrics.p95InpMs !== null ? `${variantMetrics.p95InpMs}ms` : "-";
  const clsLabel =
    variantMetrics.p95ClsMilli !== null ? (variantMetrics.p95ClsMilli / 1000).toFixed(3) : "-";
  return `${lcpLabel} / ${inpLabel} / ${clsLabel}`;
}

function SrmStatusBadge({ comparison }: { readonly comparison: UxAbReportView["comparison"] }) {
  const isMismatch = comparison.sampleRatioMismatchDetected;
  const label = isMismatch
    ? `표본 비율 불일치 경고 (χ²=${comparison.sampleRatioChiSquare.toFixed(2)}, p=${comparison.sampleRatioPValue.toFixed(4)})`
    : `배분 비율 정상 (기대 ${comparison.expectedTreatmentRolloutPct}% · p=${comparison.sampleRatioPValue.toFixed(3)})`;

  return (
    <span
      data-testid="srm-status-badge"
      className={cn(
        "inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-[11px] font-semibold font-mono",
        isMismatch
          ? "bg-rose-50 border-rose-300 text-rose-900"
          : "bg-slate-50 border-slate-200 text-slate-700"
      )}
    >
      {isMismatch ? (
        <AlertTriangle className="h-3.5 w-3.5 text-rose-600" />
      ) : (
        <ShieldCheck className="h-3.5 w-3.5 text-emerald-600" />
      )}
      {label}
    </span>
  );
}

export function AbComparisonPanel({ report }: AbComparisonPanelProps) {
  const { comparison, variants } = report;
  const verdictInfo = VERDICT_META[comparison.verdict];

  return (
    <section className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <BarChart3 className="h-4 w-4 text-indigo-600" />
          <h3 className="text-sm font-bold text-slate-900">
            OpenFeature A/B 변형 비교 · <code className="font-mono text-indigo-700">{report.experimentKey}</code>
          </h3>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <SrmStatusBadge comparison={comparison} />
          <span
            className={cn(
              "inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-[11px] font-semibold",
              verdictInfo.tone
            )}
          >
            {comparison.statisticallySignificant ? (
              <CheckCircle2 className="h-3.5 w-3.5" />
            ) : (
              <HelpCircle className="h-3.5 w-3.5" />
            )}
            {verdictInfo.label}
          </span>
        </div>
      </div>

      {comparison.sampleRatioMismatchDetected && (
        <div className="rounded-xl border border-rose-300 bg-rose-50 px-4 py-3 text-xs text-rose-900">
          <strong>표본 비율 불일치(Sample Ratio Mismatch) 탐지:</strong> 설정된 실험군 비율(
          {comparison.expectedTreatmentRolloutPct}%)과 실제 수집 세션 비율이 카이제곱 적합도 검정(p &lt; 0.01)에서
          유의하게 어긋났습니다. 승격 전 리디렉션·필터·캐시 오염 여부를 먼저 점검하십시오.
        </div>
      )}

      <div className="grid grid-cols-2 lg:grid-cols-5 gap-3 text-xs">
        <div className="rounded-xl bg-slate-50 border border-slate-200 p-3">
          <p className="text-[11px] text-slate-500">control 전환율</p>
          <p className="mt-1 text-lg font-bold font-mono text-slate-900">{comparison.controlRatePct.toFixed(2)}%</p>
        </div>
        <div className="rounded-xl bg-indigo-50/60 border border-indigo-200 p-3">
          <p className="text-[11px] text-indigo-700">treatment 전환율</p>
          <p className="mt-1 text-lg font-bold font-mono text-indigo-900">{comparison.treatmentRatePct.toFixed(2)}%</p>
        </div>
        <div className="rounded-xl bg-slate-50 border border-slate-200 p-3">
          <p className="text-[11px] text-slate-500 inline-flex items-center gap-1">
            <TrendingUp className="h-3 w-3" />
            절대 / 상대 리프트
          </p>
          <p className="mt-1 text-base font-bold font-mono text-slate-900">
            {formatSignedNumber(comparison.absoluteLiftPct, 2)}%p (
            {formatSignedNumber(comparison.relativeLiftPct, 1)}%)
          </p>
        </div>
        <div className="rounded-xl bg-slate-50 border border-slate-200 p-3">
          <p className="text-[11px] text-slate-500">2표본 z-score · 양측 p-value</p>
          <p className="mt-1 text-base font-bold font-mono text-slate-900">
            z={comparison.zScore.toFixed(3)} · p={comparison.pValue.toFixed(4)}
          </p>
        </div>
        <div className="rounded-xl bg-slate-50 border border-slate-200 p-3">
          <p className="text-[11px] text-slate-500">95% 신뢰구간 (차이 %p)</p>
          <p className="mt-1 text-base font-bold font-mono text-slate-900">
            [{comparison.confidenceInterval95LowPct.toFixed(1)}, {comparison.confidenceInterval95HighPct.toFixed(1)}]
          </p>
        </div>
      </div>

      <div className="overflow-x-auto">
        <table className="w-full text-xs text-left border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] text-slate-500">
              <th className="py-2 pr-3 font-semibold">변형 (Variant)</th>
              <th className="py-2 px-2 font-semibold text-right">세션</th>
              <th className="py-2 px-2 font-semibold text-right">노출 (할당/조회)</th>
              <th className="py-2 px-2 font-semibold text-right">페이지뷰</th>
              <th className="py-2 px-2 font-semibold text-right">클릭</th>
              <th className="py-2 px-2 font-semibold text-right">전환 세션 (%)</th>
              <th className="py-2 px-2 font-semibold text-right">스크롤 25/50/75/100%</th>
              <th className="py-2 px-2 font-semibold text-right">분노 클릭</th>
              <th className="py-2 pl-2 font-semibold text-right">p95 LCP / INP / CLS</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 font-mono">
            {variants.map((variantMetrics) => (
              <tr key={variantMetrics.variant} className="hover:bg-slate-50/80">
                <td className="py-2.5 pr-3 font-semibold text-slate-900">{variantMetrics.variant}</td>
                <td className="py-2.5 px-2 text-right">{variantMetrics.uniqueSessions}</td>
                <td className="py-2.5 px-2 text-right text-slate-600">
                  {variantMetrics.assignedExposures} / {variantMetrics.viewedExposures}
                </td>
                <td className="py-2.5 px-2 text-right">{variantMetrics.pageViews}</td>
                <td className="py-2.5 px-2 text-right">{variantMetrics.uiClicks}</td>
                <td className="py-2.5 px-2 text-right text-indigo-700 font-semibold">
                  {variantMetrics.convertedSessions} ({variantMetrics.conversionRatePct.toFixed(1)}%)
                </td>
                <td className="py-2.5 px-2 text-right text-slate-600">
                  {variantMetrics.scrollDepth25RatePct.toFixed(0)} / {variantMetrics.scrollDepth50RatePct.toFixed(0)} /{" "}
                  {variantMetrics.scrollDepth75RatePct.toFixed(0)} / {variantMetrics.scrollDepth100RatePct.toFixed(0)}%
                </td>
                <td className="py-2.5 px-2 text-right text-rose-700">
                  {variantMetrics.rageClicks} ({variantMetrics.rageClickRatePct.toFixed(1)}%)
                </td>
                <td className="py-2.5 pl-2 text-right text-slate-600">
                  {formatWebVitalsP95(variantMetrics)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  );
}
