// ---
// title: frontend/src/components/analytics/tenant-experiment-registry-card.tsx
// description: '테넌트 ID별 등록 A/B 실험 선택·가설 조회 및 신규 커스텀 A/B 실험 설계 등록(V16) 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] B2B 테넌트 ID마다 기본 카탈로그 실험 외에 자체 UX 가설과 A/B 실험을 동적으로 설계·등록하고,
//   실험별 리포트와 런타임 트래픽 비율 제어를 한 콘솔에서 전환해 확인할 수 있어야 한다.
// [동작] 등록된 TenantAbExperimentView 목록을 선택 탭으로 표시하고, 선택 실험의 가설·경로·전환 CTA·변형명을
//   요약하며, 쓰기 권한(TENANT_ADMIN·SUPER_ADMIN) 보유 시 인라인 등록 폼으로 POST /api/v1/analytics/experiments를 호출한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright E2E(labs-ux-and-seo.spec.ts)로 검증한다.
// [한계] 테넌트당 커스텀 실험은 최대 50개까지 허용되며 실험 키와 변형명은 생성 후 불변이다.

"use client";

import { useState, type SyntheticEvent } from "react";
import { FlaskConical, Plus, X } from "lucide-react";
import type { CreateTenantExperimentRequest, TenantAbExperimentView } from "@/api/types";
import { cn } from "@/lib/format";

interface TenantExperimentRegistryCardProps {
  experiments: TenantAbExperimentView[];
  selectedExperimentKey: string;
  canWrite: boolean;
  creating: boolean;
  onSelect: (experimentKey: string) => void;
  onCreate: (payload: CreateTenantExperimentRequest) => Promise<boolean>;
}

const INITIAL_DRAFT = {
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

export function TenantExperimentRegistryCard({
  experiments,
  selectedExperimentKey,
  canWrite,
  creating,
  onSelect,
  onCreate,
}: TenantExperimentRegistryCardProps) {
  const [formOpen, setFormOpen] = useState(false);
  const [draft, setDraft] = useState(INITIAL_DRAFT);

  const selected = experiments.find((item) => item.experimentKey === selectedExperimentKey) ?? experiments[0] ?? null;

  async function handleSubmit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    const ok = await onCreate({
      experimentKey: draft.experimentKey.trim(),
      name: draft.name.trim(),
      hypothesis: draft.hypothesis.trim(),
      targetRoute: draft.targetRoute.trim() || "/",
      primaryConversionTrackId: draft.primaryConversionTrackId.trim() || null,
      controlVariant: draft.controlVariant.trim() || "control",
      treatmentVariant: draft.treatmentVariant.trim() || "treatment",
      rolloutPercentage: draft.rolloutPercentage,
      expiresAt: draft.expiresAt.trim() || null,
    });
    if (ok) {
      setDraft(INITIAL_DRAFT);
      setFormOpen(false);
    }
  }

  return (
    <section
      className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4"
      data-track-section="tenant-experiment-registry"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="inline-flex items-center gap-1.5 text-xs font-bold text-slate-900">
              <FlaskConical className="h-3.5 w-3.5 text-indigo-600" />
              테넌트별 A/B 실험 설계 레지스트리 ({experiments.length}건)
            </span>
            <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-mono text-slate-600">
              PostgreSQL 행 수준 보안(RLS) 테넌트 독립 격리
            </span>
          </div>
          <p className="text-[11px] text-slate-600">
            각 테넌트 ID가 자체 A/B 실험을 동적으로 설계·등록하고, 선택한 실험의 통계 리포트와 런타임 비율을 개별 제어합니다.
          </p>
        </div>

        {canWrite && (
          <button
            type="button"
            data-track-id="tenant-ab-toggle-create-form"
            onClick={() => setFormOpen((prev) => !prev)}
            className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white hover:bg-slate-800 transition cursor-pointer"
          >
            {formOpen ? <X className="h-3.5 w-3.5" /> : <Plus className="h-3.5 w-3.5" />}
            {formOpen ? "설계 폼 닫기" : "새 A/B 실험 설계 추가"}
          </button>
        )}
      </div>

      <div className="flex flex-wrap gap-2" role="tablist" aria-label="테넌트 등록 A/B 실험 목록">
        {experiments.map((exp) => {
          const active = exp.experimentKey === selectedExperimentKey;
          return (
            <button
              key={exp.experimentKey}
              type="button"
              role="tab"
              aria-selected={active}
              data-track-id={`tenant-ab-select-${exp.experimentKey}`}
              onClick={() => onSelect(exp.experimentKey)}
              className={cn(
                "inline-flex items-center gap-2 rounded-xl border px-3 py-1.5 text-xs transition cursor-pointer",
                active
                  ? "border-indigo-600 bg-indigo-50 text-indigo-900 font-semibold"
                  : "border-slate-200 bg-white text-slate-700 hover:bg-slate-50"
              )}
            >
              <span className="font-mono">{exp.experimentKey}</span>
              <span className="text-[10px] rounded-md px-1.5 py-0.5 bg-white/80 border border-slate-200 text-slate-600">
                {exp.source === "BUILTIN_CATALOG" ? "기본" : "커스텀"}
              </span>
              <span className="text-[10px] font-mono text-indigo-700">{exp.rolloutPercentage}%</span>
            </button>
          );
        })}
      </div>

      {selected && (
        <div className="rounded-xl border border-slate-100 bg-slate-50/80 px-4 py-3 text-xs text-slate-700 grid gap-2 md:grid-cols-2">
          <div>
            <span className="font-semibold text-slate-900">{selected.name}</span>
            <p className="mt-0.5 text-[11px] text-slate-600">가설: {selected.hypothesis}</p>
          </div>
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11px] font-mono text-slate-600 md:justify-end">
            <span>대상 경로: <strong className="text-slate-900">{selected.targetRoute}</strong></span>
            <span>변형: <strong className="text-slate-900">{selected.controlVariant}</strong> vs <strong className="text-indigo-700">{selected.treatmentVariant}</strong></span>
            {selected.primaryConversionTrackId && (
              <span>전환 태그: <strong className="text-slate-900">{selected.primaryConversionTrackId}</strong></span>
            )}
          </div>
        </div>
      )}

      {formOpen && canWrite && (
        <form
          onSubmit={(e) => void handleSubmit(e)}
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
                onChange={(e) => setDraft({ ...draft, experimentKey: e.target.value })}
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
                onChange={(e) => setDraft({ ...draft, name: e.target.value })}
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
                onChange={(e) => setDraft({ ...draft, targetRoute: e.target.value })}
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
              onChange={(e) => setDraft({ ...draft, hypothesis: e.target.value })}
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
                onChange={(e) => setDraft({ ...draft, controlVariant: e.target.value })}
                className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900"
              />
            </label>
            <label className="space-y-1 block">
              <span className="text-[11px] font-semibold text-slate-700">실험군 변형명</span>
              <input
                type="text"
                value={draft.treatmentVariant}
                disabled={creating}
                onChange={(e) => setDraft({ ...draft, treatmentVariant: e.target.value })}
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
                onChange={(e) => setDraft({ ...draft, primaryConversionTrackId: e.target.value })}
                placeholder="order-refund-submit"
                className="w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900"
              />
            </label>
            <label className="space-y-1 block">
              <span className="text-[11px] font-semibold text-slate-700">초기 트래픽 비율 ({draft.rolloutPercentage}%)</span>
              <input
                type="range"
                min={0}
                max={100}
                step={5}
                value={draft.rolloutPercentage}
                disabled={creating}
                onChange={(e) => setDraft({ ...draft, rolloutPercentage: Number(e.target.value) })}
                className="w-full accent-indigo-600 cursor-pointer mt-1.5"
              />
            </label>
          </div>

          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setFormOpen(false)}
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
      )}
    </section>
  );
}
