// ---
// title: frontend/src/features/analytics/components/edit-tenant-experiment-form.tsx
// description: '테넌트별 커스텀 A/B 실험 메타데이터 수정 폼 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 커스텀 A/B 실험 메타데이터 수정 폼을 독립 파일로 분리해 300줄 파일 상한과 단일 책임을 지킨다.
// [동작] PATCH /api/v1/analytics/experiments/{key} 수정 초안을 입력받아 제출한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 실험 키·변형명은 불변이므로 이름·가설·대상 경로·전환 태그 ID만 수정할 수 있다.

"use client";

import { type SyntheticEvent, useState } from "react";
import type { TenantAbExperimentView, UpdateTenantExperimentRequest } from "@/api/types";

interface EditTenantExperimentFormProps {
  readonly experiment: TenantAbExperimentView;
  readonly saving: boolean;
  readonly onCancel: () => void;
  readonly onUpdate: (experimentKey: string, updateRequest: UpdateTenantExperimentRequest) => Promise<boolean>;
}

export function EditTenantExperimentForm({
  experiment,
  saving,
  onCancel,
  onUpdate,
}: EditTenantExperimentFormProps) {
  const [editDraft, setEditDraft] = useState({
    name: experiment.name,
    hypothesis: experiment.hypothesis,
    targetRoute: experiment.targetRoute,
    primaryConversionTrackId: experiment.primaryConversionTrackId ?? "",
  });

  async function handleSubmit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    const updatedSuccessfully = await onUpdate(experiment.experimentKey, {
      name: editDraft.name.trim(),
      hypothesis: editDraft.hypothesis.trim(),
      targetRoute: editDraft.targetRoute.trim() || "/",
      primaryConversionTrackId: editDraft.primaryConversionTrackId.trim() || null,
      expiresAt: experiment.expiresAt,
    });
    if (updatedSuccessfully) {
      onCancel();
    }
  }

  return (
    <form
      onSubmit={(event) => void handleSubmit(event)}
      className="rounded-xl border border-amber-200 bg-amber-50/40 p-4 space-y-3"
    >
      <p className="text-xs font-bold text-slate-900">
        커스텀 A/B 실험 수정 · <code className="font-mono text-indigo-700">{experiment.experimentKey}</code>
      </p>
      <div className="grid gap-3 md:grid-cols-3">
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">실험 이름</span>
          <input
            type="text"
            required
            maxLength={120}
            value={editDraft.name}
            disabled={saving}
            onChange={(event) => setEditDraft({ ...editDraft, name: event.target.value })}
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">대상 경로</span>
          <input
            type="text"
            maxLength={160}
            value={editDraft.targetRoute}
            disabled={saving}
            onChange={(event) => setEditDraft({ ...editDraft, targetRoute: event.target.value })}
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">전환 태그 ID</span>
          <input
            type="text"
            maxLength={96}
            value={editDraft.primaryConversionTrackId}
            disabled={saving}
            onChange={(event) => setEditDraft({ ...editDraft, primaryConversionTrackId: event.target.value })}
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900"
          />
        </label>
      </div>
      <label className="space-y-1 block">
        <span className="text-[11px] font-semibold text-slate-700">실험 가설</span>
        <input
          type="text"
          required
          maxLength={400}
          value={editDraft.hypothesis}
          disabled={saving}
          onChange={(event) => setEditDraft({ ...editDraft, hypothesis: event.target.value })}
          className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-900"
        />
      </label>
      <div className="flex justify-end gap-2">
        <button
          type="button"
          onClick={onCancel}
          className="rounded-xl border border-slate-300 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
        >
          취소
        </button>
        <button
          type="submit"
          disabled={saving}
          className="rounded-xl bg-indigo-600 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
        >
          {saving ? "저장 중..." : "실험 수정 저장"}
        </button>
      </div>
    </form>
  );
}
