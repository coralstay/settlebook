// ---
// title: frontend/src/features/analytics/components/ux-analytics-toolbar.tsx
// description: 'UX 분석 실험실 상단 헤더, Opt-in/Opt-out 동의 제어, 샘플 버스트 및 플러시 툴바'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 19개 개별 props를 4개 응집 객체(telemetry·reportSummary·activity·actions)로 압축하고
//   하단 상태 바를 UxToolbarStatusStrip으로 분리해 컴포넌트 가독성과 복잡도를 개선한다.
// [동작] 텔레메트리 동의 전환·샘플 A/B 태그 버스트·즉시 플러시 버튼과 하단 UxToolbarStatusStrip을 렌더링한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 테넌트 없는 세션에서는 샘플 전송 및 CSV 다운로드 버튼이 비활성화된다.

"use client";

import Link from "next/link";
import { Activity, ArrowLeft, RefreshCw, Send, ShieldCheck } from "lucide-react";
import {
  type UxToolbarReportSummary,
  UxToolbarStatusStrip,
  type UxToolbarTelemetrySummary,
} from "@/features/analytics/components/ux-toolbar-status-strip";
import { cn } from "@/lib/format";

export interface UxToolbarActivityState {
  readonly simulating: boolean;
  readonly flushing: boolean;
  readonly isLoading: boolean;
  readonly exportingCsv: boolean;
}

export interface UxToolbarActions {
  readonly onToggleConsent: () => void;
  readonly onSimulateBurst: () => void;
  readonly onFlushAndRefresh: () => void;
  readonly onWindowDaysChange: (days: number) => void;
  readonly onExportCsv: () => void;
  readonly onExportJson: () => void;
}

interface UxAnalyticsToolbarProps {
  readonly telemetry: UxToolbarTelemetrySummary;
  readonly reportSummary: UxToolbarReportSummary;
  readonly activity: UxToolbarActivityState;
  readonly actions: UxToolbarActions;
}

export function UxAnalyticsToolbar({
  telemetry,
  reportSummary,
  activity,
  actions,
}: UxAnalyticsToolbarProps) {
  const isBusyRefreshing = activity.flushing || activity.isLoading;

  return (
    <section className="rounded-2xl border border-indigo-200/80 bg-gradient-to-r from-indigo-50/80 via-white to-emerald-50/70 p-5 space-y-4">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="space-y-1.5 max-w-3xl">
          <div className="flex flex-wrap items-center gap-2">
            <Link
              href="/labs"
              data-track-id="ux-lab-back-to-hub"
              className="inline-flex items-center gap-1 text-[11px] font-semibold text-slate-600 hover:text-indigo-700"
            >
              <ArrowLeft className="h-3.5 w-3.5" />
              실험실 맵으로 돌아가기
            </Link>
            <span className="inline-flex items-center gap-1 rounded-full bg-indigo-600 px-2.5 py-0.5 text-[10px] font-semibold text-white">
              <Activity className="h-3 w-3" />
              퍼스트파티 $0 UX 태깅 · OpenFeature A/B 리포트
            </span>
          </div>
          <h2 className="text-lg font-bold text-slate-900">
            클릭 · 스크롤 · Web Vitals 태깅 → 백엔드 OpenFeature A/B 통계 리포트
          </h2>
          <p className="text-xs text-slate-600 leading-relaxed">
            외부 유료 분석 SaaS 없이 프론트엔드에서 수집한 시맨틱 클릭(<code className="font-mono">data-track-id</code>),
            스크롤 깊이(25/50/75/100%), 분노 클릭, 브라우저 네이티브 Web Vitals를{" "}
            <code className="font-mono text-indigo-700">POST /api/v1/analytics/events</code>로 전송하고, 서버가
            확정한 OpenFeature 변형(<code className="font-mono">{reportSummary.experimentKey}</code>)과 결합해{" "}
            <code className="font-mono text-indigo-700">GET /api/v1/analytics/reports/ab-summary</code>에서 즉시
            리포트를 산출합니다.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            data-track-id="ux-lab-toggle-consent"
            onClick={actions.onToggleConsent}
            className={cn(
              "inline-flex items-center gap-1.5 rounded-xl border px-3 py-2 text-xs font-semibold transition cursor-pointer",
              telemetry.enabled
                ? "bg-emerald-50 border-emerald-300 text-emerald-800"
                : "bg-slate-100 border-slate-300 text-slate-600"
            )}
          >
            <ShieldCheck className="h-3.5 w-3.5" />
            {telemetry.enabled ? "UX 태깅 활성 (Opt-in)" : "UX 태깅 중지 (Opt-out)"}
          </button>
          <button
            type="button"
            data-track-id="ux-lab-simulate-burst"
            disabled={!reportSummary.hasTenant || activity.simulating}
            onClick={actions.onSimulateBurst}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 transition cursor-pointer"
          >
            <Send className="h-3.5 w-3.5" />
            {activity.simulating ? "전송 중..." : "샘플 A/B 전환 태그 전송"}
          </button>
          <button
            type="button"
            data-track-id="ux-lab-flush-refresh"
            disabled={activity.flushing}
            onClick={actions.onFlushAndRefresh}
            className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", isBusyRefreshing && "animate-spin")} />
            즉시 플러시 · 갱신
          </button>
        </div>
      </div>

      <UxToolbarStatusStrip
        telemetry={telemetry}
        reportSummary={reportSummary}
        exportingCsv={activity.exportingCsv}
        onWindowDaysChange={actions.onWindowDaysChange}
        onExportCsv={actions.onExportCsv}
        onExportJson={actions.onExportJson}
      />
    </section>
  );
}
