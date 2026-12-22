// ---
// title: frontend/src/components/analytics/tenant-experiment-registry-card.tsx
// description: '테넌트 ID별 등록 A/B 실험 선택·가설 조회·메타 수정·보관·복구 및 신규 등록 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] B2B 테넌트 ID마다 기본 카탈로그 실험 외에 자체 UX 가설과 A/B 실험을 동적으로 설계·수정·보관하고,
//   실험별 리포트와 런타임 트래픽 비율 제어를 한 콘솔에서 전환해 확인할 수 있어야 한다.
// [동작] 등록된 TenantAbExperimentView 목록을 선택 탭으로 표시하고, 선택 실험의 가설·경로·전환 CTA·변형명을
//   요약하며, 쓰기 권한 보유 시 tenant-experiment-forms.tsx로 등록·수정·보관·복구 작업을 수행한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright E2E(labs-ux-and-seo.spec.ts)로 검증한다.
// [한계] 테넌트당 커스텀 실험은 최대 50개까지 허용되며 실험 키와 변형명은 생성 후 불변이다.

"use client";

import { useState } from "react";
import { Archive, FlaskConical, Pencil, Plus, RotateCcw, X } from "lucide-react";
import type {
  CreateTenantExperimentRequest,
  TenantAbExperimentView,
  UpdateTenantExperimentRequest,
} from "@/api/types";
import {
  CreateTenantExperimentForm,
  EditTenantExperimentForm,
} from "@/components/analytics/tenant-experiment-forms";
import { cn } from "@/lib/format";

interface TenantExperimentRegistryCardProps {
  experiments: TenantAbExperimentView[];
  selectedExperimentKey: string;
  canWrite: boolean;
  creating: boolean;
  mutatingExperiment: boolean;
  onSelect: (experimentKey: string) => void;
  onCreate: (payload: CreateTenantExperimentRequest) => Promise<boolean>;
  onUpdate: (experimentKey: string, payload: UpdateTenantExperimentRequest) => Promise<boolean>;
  onArchive: (experimentKey: string) => Promise<boolean>;
  onRestore: (experimentKey: string) => Promise<boolean>;
}

export function TenantExperimentRegistryCard({
  experiments,
  selectedExperimentKey,
  canWrite,
  creating,
  mutatingExperiment,
  onSelect,
  onCreate,
  onUpdate,
  onArchive,
  onRestore,
}: TenantExperimentRegistryCardProps) {
  const [formOpen, setFormOpen] = useState(false);
  const [editOpen, setEditOpen] = useState(false);

  const selectedExperiment =
    experiments.find((item) => item.experimentKey === selectedExperimentKey) ?? experiments[0] ?? null;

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
            각 테넌트 ID가 자체 A/B 실험을 동적으로 설계·등록·수정·보관하고 통계 리포트와 비율을 개별 제어합니다.
          </p>
        </div>

        {canWrite && (
          <button
            type="button"
            data-track-id="tenant-ab-toggle-create-form"
            onClick={() => {
              setEditOpen(false);
              setFormOpen((prev) => !prev);
            }}
            className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white hover:bg-slate-800 transition cursor-pointer"
          >
            {formOpen ? <X className="h-3.5 w-3.5" /> : <Plus className="h-3.5 w-3.5" />}
            {formOpen ? "설계 폼 닫기" : "새 A/B 실험 설계 추가"}
          </button>
        )}
      </div>

      <div className="flex flex-wrap gap-2" role="tablist" aria-label="테넌트 등록 A/B 실험 목록">
        {experiments.map((experiment) => {
          const isSelected = experiment.experimentKey === selectedExperimentKey;
          const isArchived = experiment.status === "ARCHIVED";
          return (
            <button
              key={experiment.experimentKey}
              type="button"
              role="tab"
              aria-selected={isSelected}
              data-track-id={`tenant-ab-select-${experiment.experimentKey}`}
              onClick={() => {
                setEditOpen(false);
                onSelect(experiment.experimentKey);
              }}
              className={cn(
                "inline-flex items-center gap-2 rounded-xl border px-3 py-1.5 text-xs transition cursor-pointer",
                isSelected
                  ? "border-indigo-600 bg-indigo-50 text-indigo-900 font-semibold"
                  : "border-slate-200 bg-white text-slate-700 hover:bg-slate-50",
                isArchived && "opacity-65"
              )}
            >
              <span className="font-mono">{experiment.experimentKey}</span>
              <span className="text-[10px] rounded-md px-1.5 py-0.5 bg-white/80 border border-slate-200 text-slate-600">
                {isArchived ? "보관됨" : experiment.source === "BUILTIN_CATALOG" ? "기본" : "커스텀"}
              </span>
              <span className="text-[10px] font-mono text-indigo-700">{experiment.rolloutPercentage}%</span>
            </button>
          );
        })}
      </div>

      {selectedExperiment && (
        <div className="rounded-xl border border-slate-100 bg-slate-50/80 px-4 py-3 text-xs text-slate-700 space-y-2.5">
          <div className="grid gap-2 md:grid-cols-2">
            <div>
              <span className="font-semibold text-slate-900">{selectedExperiment.name}</span>
              <p className="mt-0.5 text-[11px] text-slate-600">가설: {selectedExperiment.hypothesis}</p>
            </div>
            <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11px] font-mono text-slate-600 md:justify-end">
              <span>
                대상 경로: <strong className="text-slate-900">{selectedExperiment.targetRoute}</strong>
              </span>
              <span>
                변형: <strong className="text-slate-900">{selectedExperiment.controlVariant}</strong> vs{" "}
                <strong className="text-indigo-700">{selectedExperiment.treatmentVariant}</strong>
              </span>
              {selectedExperiment.primaryConversionTrackId && (
                <span>
                  전환 태그: <strong className="text-slate-900">{selectedExperiment.primaryConversionTrackId}</strong>
                </span>
              )}
            </div>
          </div>

          {canWrite && selectedExperiment.source === "TENANT_CUSTOM" && (
            <div className="flex flex-wrap items-center justify-end gap-2 pt-2 border-t border-slate-200/70">
              {selectedExperiment.status !== "ARCHIVED" ? (
                <>
                  <button
                    type="button"
                    disabled={mutatingExperiment}
                    onClick={() => {
                      setFormOpen(false);
                      setEditOpen(true);
                    }}
                    className="inline-flex items-center gap-1 rounded-lg border border-slate-300 bg-white px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 disabled:opacity-50 cursor-pointer"
                  >
                    <Pencil className="h-3 w-3" />
                    가설 · 메타 수정
                  </button>
                  <button
                    type="button"
                    disabled={mutatingExperiment}
                    onClick={() => void onArchive(selectedExperiment.experimentKey)}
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
                  onClick={() => void onRestore(selectedExperiment.experimentKey)}
                  className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 bg-emerald-50 px-2.5 py-1 text-[11px] font-semibold text-emerald-800 hover:bg-emerald-100 disabled:opacity-50 cursor-pointer"
                >
                  <RotateCcw className="h-3 w-3" />
                  실험 복구 (50% 재개)
                </button>
              )}
            </div>
          )}
        </div>
      )}

      {editOpen && canWrite && selectedExperiment?.source === "TENANT_CUSTOM" && (
        <EditTenantExperimentForm
          key={selectedExperiment.experimentKey}
          experiment={selectedExperiment}
          saving={mutatingExperiment}
          onCancel={() => setEditOpen(false)}
          onUpdate={onUpdate}
        />
      )}

      {formOpen && canWrite && (
        <CreateTenantExperimentForm
          creating={creating}
          onCancel={() => setFormOpen(false)}
          onCreate={onCreate}
        />
      )}
    </section>
  );
}
