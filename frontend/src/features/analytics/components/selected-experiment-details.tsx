// ---
// title: frontend/src/features/analytics/components/selected-experiment-details.tsx
// description: '선택된 테넌트 A/B 실험의 가설·대상 경로·변형명 요약 및 커스텀 실험 수정·보관·복구 조치 바'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] TenantExperimentRegistryCard에서 선택된 실험 상세 요약과 조치 버튼을 분리해
//   300줄 파일 상한과 단일 책임 경계를 유지한다.
// [동작] 선택된 TenantAbExperimentView의 가설·경로·변형·전환 태그를 표시하고 커스텀 실험 조치 버튼을 제공한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 기본 카탈로그(BUILTIN_CATALOG) 실험은 메타 수정·보관 버튼을 노출하지 않는다.

"use client";

import { Archive, Pencil, RotateCcw } from "lucide-react";
import type { TenantAbExperimentView } from "@/api/types";

interface SelectedExperimentDetailsProps {
  readonly experiment: TenantAbExperimentView;
  readonly canWrite: boolean;
  readonly mutatingExperiment: boolean;
  readonly onStartEdit: () => void;
  readonly onArchive: (experimentKey: string) => Promise<boolean>;
  readonly onRestore: (experimentKey: string) => Promise<boolean>;
}

export function SelectedExperimentDetails({
  experiment,
  canWrite,
  mutatingExperiment,
  onStartEdit,
  onArchive,
  onRestore,
}: SelectedExperimentDetailsProps) {
  const showCustomActions = canWrite && experiment.source === "TENANT_CUSTOM";

  return (
    <div className="rounded-xl border border-slate-100 bg-slate-50/80 px-4 py-3 text-xs text-slate-700 space-y-2.5">
      <div className="grid gap-2 md:grid-cols-2">
        <div>
          <span className="font-semibold text-slate-900">{experiment.name}</span>
          <p className="mt-0.5 text-[11px] text-slate-600">가설: {experiment.hypothesis}</p>
        </div>
        <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11px] font-mono text-slate-600 md:justify-end">
          <span>
            대상 경로: <strong className="text-slate-900">{experiment.targetRoute}</strong>
          </span>
          <span>
            변형: <strong className="text-slate-900">{experiment.controlVariant}</strong> vs{" "}
            <strong className="text-indigo-700">{experiment.treatmentVariant}</strong>
          </span>
          {experiment.primaryConversionTrackId && (
            <span>
              전환 태그: <strong className="text-slate-900">{experiment.primaryConversionTrackId}</strong>
            </span>
          )}
        </div>
      </div>

      {showCustomActions && (
        <div className="flex flex-wrap items-center justify-end gap-2 pt-2 border-t border-slate-200/70">
          {experiment.status !== "ARCHIVED" ? (
            <>
              <button
                type="button"
                disabled={mutatingExperiment}
                onClick={onStartEdit}
                className="inline-flex items-center gap-1 rounded-lg border border-slate-300 bg-white px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 disabled:opacity-50 cursor-pointer"
              >
                <Pencil className="h-3 w-3" />
                가설 · 메타 수정
              </button>
              <button
                type="button"
                disabled={mutatingExperiment}
                onClick={() => void onArchive(experiment.experimentKey)}
                className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-2.5 py-1 text-[11px] font-semibold text-rose-800 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
              >
                <Archive className="h-3 w-3" />
                실험 보관 (중단)
              </button>
            </>
          ) : (
            <button
              type="button"
              disabled={mutatingExperiment}
              onClick={() => void onRestore(experiment.experimentKey)}
              className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 bg-emerald-50 px-2.5 py-1 text-[11px] font-semibold text-emerald-800 hover:bg-emerald-100 disabled:opacity-50 cursor-pointer"
            >
              <RotateCcw className="h-3 w-3" />
              실험 복구 (50% 재개)
            </button>
          )}
        </div>
      )}
    </div>
  );
}
