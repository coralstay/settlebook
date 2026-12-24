// ---
// title: frontend/src/features/analytics/components/create-tenant-experiment-form.tsx
// description: '테넌트별 커스텀 A/B 실험 신규 등록 폼 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 신규 등록 폼과 수정 폼을 개별 파일로 분리해 300줄 파일 상한과 낮은 순환 복잡도를 유지한다.
// [동작] POST /api/v1/analytics/experiments 요청 초안을 입력받아 정규화 후 제출한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 실험 키와 변형명은 생성 완료 후 변경할 수 없다.

"use client";

import { type SyntheticEvent, useState } from "react";
import type { CreateTenantExperimentRequest } from "@/api/types";

interface CreateTenantExperimentFormProps {
  readonly creating: boolean;
  readonly onCancel: () => void;
  readonly onCreate: (createRequest: CreateTenantExperimentRequest) => Promise<boolean>;
}

const INITIAL_CREATE_DRAFT = {
  experimentKey: "",
  name: "",
  hypothesis: "",
  targetRoute: "/",
  primaryConversionTrackId: "",
  controlVariant: "control",
  treatmentVariant: "treatment",
  rolloutPercentage: 50,
  expiresAt: "",
};

type CreateDraft = typeof INITIAL_CREATE_DRAFT;

function toCreateExperimentRequest(draft: CreateDraft): CreateTenantExperimentRequest {
  return {
    experimentKey: draft.experimentKey.trim(),
    name: draft.name.trim(),
    hypothesis: draft.hypothesis.trim(),
    targetRoute: draft.targetRoute.trim() || "/",
    primaryConversionTrackId: draft.primaryConversionTrackId.trim() || null,
    controlVariant: draft.controlVariant.trim() || "control",
    treatmentVariant: draft.treatmentVariant.trim() || "treatment",
    rolloutPercentage: draft.rolloutPercentage,
    expiresAt: draft.expiresAt.trim() || null,
  };
}

export function CreateTenantExperimentForm({
  creating,
  onCancel,
  onCreate,
}: CreateTenantExperimentFormProps) {
  const [draft, setDraft] = useState<CreateDraft>(INITIAL_CREATE_DRAFT);

  async function handleSubmit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    const createdSuccessfully = await onCreate(toCreateExperimentRequest(draft));
    if (createdSuccessfully) {
      setDraft(INITIAL_CREATE_DRAFT);
      onCancel();
    }
  }

  return (
    <form
      onSubmit={(event) => void handleSubmit(event)}
      className="rounded-xl border border-indigo-200 bg-indigo-50/40 p-4 space-y-3"
    >
      <div className="grid gap-3 md:grid-cols-3">
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">실험 키 (영문 소문자·숫자·_)</span>
          <input
            type="text"
            required
            pattern="^[a-z][a-z0-9_]{2,63}$"
            value={draft.experimentKey}
            disabled={creating}
            onChange={(event) => setDraft({ ...draft, experimentKey: event.target.value })}
            placeholder="예: refund_cta_test"
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">실험 이름</span>
          <input
            type="text"
            required
            maxLength={120}
            value={draft.name}
            disabled={creating}
            onChange={(event) => setDraft({ ...draft, name: event.target.value })}
            placeholder="예: 부분 환불 하단 고정 CTA 실험"
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">대상 경로 (targetRoute)</span>
          <input
            type="text"
            maxLength={160}
            value={draft.targetRoute}
            disabled={creating}
            onChange={(event) => setDraft({ ...draft, targetRoute: event.target.value })}
            placeholder="/orders"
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
          value={draft.hypothesis}
          disabled={creating}
          onChange={(event) => setDraft({ ...draft, hypothesis: event.target.value })}
          placeholder="예: 부분 환불 CTA를 하단 고정 카드로 노출하면 완료 전환율이 상승한다"
          className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-900"
        />
      </label>

      <div className="grid gap-3 md:grid-cols-4">
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">대조군 변형명</span>
          <input
            type="text"
            value={draft.controlVariant}
            disabled={creating}
            onChange={(event) => setDraft({ ...draft, controlVariant: event.target.value })}
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">실험군 변형명</span>
          <input
            type="text"
            value={draft.treatmentVariant}
            disabled={creating}
            onChange={(event) => setDraft({ ...draft, treatmentVariant: event.target.value })}
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">전환 태그 ID (선택)</span>
          <input
            type="text"
            maxLength={96}
            value={draft.primaryConversionTrackId}
            disabled={creating}
            onChange={(event) => setDraft({ ...draft, primaryConversionTrackId: event.target.value })}
            placeholder="order-refund-submit"
            className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="text-[11px] font-semibold text-slate-700">
            초기 트래픽 비율 ({draft.rolloutPercentage}%)
          </span>
          <input
            type="range"
            min={0}
            max={100}
            step={5}
            value={draft.rolloutPercentage}
            disabled={creating}
            onChange={(event) => setDraft({ ...draft, rolloutPercentage: Number(event.target.value) })}
            className="w-full accent-indigo-600 cursor-pointer mt-1.5"
          />
        </label>
      </div>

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
          data-track-id="tenant-ab-submit-create"
          disabled={creating}
          className="rounded-xl bg-indigo-600 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
        >
          {creating ? "등록 중..." : "실험 설계 저장 및 즉시 활성화"}
        </button>
      </div>
    </form>
  );
}
