// ---
// title: frontend/src/features/analytics/components/ux-toolbar-status-strip.tsx
// description: 'UX 분석 실험실 상단 툴바의 코호트·큐 상태 표시 및 조회 기간·CSV/JSON 내보내기 바'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] UxAnalyticsToolbar(237줄·19 props)에서 하단 상태 표시 및 내보내기 바를 분리해
//   컴포넌트 길이와 props 표면을 응집 객체로 축소한다.
// [동작] 할당 변형·코호트·대기 큐·전송 건수와 기간 프리셋·CSV/JSON 내보내기 버튼을 렌더링한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 테넌트 없는 세션에서는 CSV 다운로드 버튼이 비활성화된다.

"use client";

import { Download, FileJson } from "lucide-react";
import { REPORT_WINDOW_PRESETS } from "@/features/analytics/hooks/use-ux-ab-report";
import { cn } from "@/lib/format";

export interface UxToolbarTelemetrySummary {
  readonly assignedVariant: string;
  readonly cohortId: string | null;
  readonly pendingCount: number;
  readonly flushedCount: number;
  readonly enabled: boolean;
}

export interface UxToolbarReportSummary {
  readonly experimentKey: string;
  readonly hasTenant: boolean;
  readonly hasReport: boolean;
  readonly windowDays: number;
}

interface UxToolbarStatusStripProps {
  readonly telemetry: UxToolbarTelemetrySummary;
  readonly reportSummary: UxToolbarReportSummary;
  readonly exportingCsv: boolean;
  readonly onWindowDaysChange: (days: number) => void;
  readonly onExportCsv: () => void;
  readonly onExportJson: () => void;
}

export function UxToolbarStatusStrip({
  telemetry,
  reportSummary,
  exportingCsv,
  onWindowDaysChange,
  onExportCsv,
  onExportJson,
}: UxToolbarStatusStripProps) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-indigo-100 text-[11px] font-mono text-slate-600">
      <div className="flex flex-wrap items-center gap-3">
        <span>
          할당 변형: <strong className="text-indigo-700">{telemetry.assignedVariant}</strong>
        </span>
        <span>
          코호트: <strong>{telemetry.cohortId ?? "tenant-default"}</strong>
        </span>
        <span>
          대기 큐: <strong>{telemetry.pendingCount}건</strong>
        </span>
        <span>
          세션 전송 완료: <strong>{telemetry.flushedCount}건</strong>
        </span>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        {REPORT_WINDOW_PRESETS.map((presetDays) => (
          <button
            key={presetDays}
            type="button"
            data-track-id={`ux-lab-window-${presetDays}d`}
            onClick={() => onWindowDaysChange(presetDays)}
            className={cn(
              "rounded-lg px-2.5 py-1 text-[11px] font-semibold transition cursor-pointer",
              reportSummary.windowDays === presetDays
                ? "bg-slate-900 text-white"
                : "bg-white border border-slate-200 text-slate-600 hover:bg-slate-100"
            )}
          >
            최근 {presetDays}일
          </button>
        ))}
        <button
          type="button"
          data-track-id="ux-lab-export-csv"
          disabled={!reportSummary.hasTenant || exportingCsv}
          onClick={onExportCsv}
          className="inline-flex items-center gap-1 rounded-lg bg-white border border-slate-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50 cursor-pointer"
        >
          <Download className="h-3 w-3 text-emerald-600" />
          CSV 리포트
        </button>
        <button
          type="button"
          data-track-id="ux-lab-export-json"
          disabled={!reportSummary.hasReport}
          onClick={onExportJson}
          className="inline-flex items-center gap-1 rounded-lg bg-white border border-slate-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50 cursor-pointer"
        >
          <FileJson className="h-3 w-3 text-indigo-600" />
          JSON
        </button>
      </div>
    </div>
  );
}
