// ---
// title: frontend/src/features/analytics/components/tenant-experiment-registry-card.tsx
// description: '테넌트 ID별 등록 A/B 실험 선택·가설 조회·메타 수정·보관·복구 및 신규 등록 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 10개 개별 props를 4개 응집 props(experiments·selectedExperimentKey·permissions·actions)로 정리해
//   레지스트리 카드의 호출 계약과 가독성을 높인다.
// [동작] 등록된 TenantAbExperimentView 목록을 선택 탭으로 표시하고, 선택 실험 상세·수정·신규 폼을 조율한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright E2E(labs-ux-and-seo.spec.ts)로 검증한다.
// [한계] 테넌트당 커스텀 실험은 최대 50개까지 허용되며 실험 키와 변형명은 생성 후 불변이다.

"use client";

import { useState } from "react";
import { FlaskConical, Plus, X } from "lucide-react";
import type {
  CreateTenantExperimentRequest,
  TenantAbExperimentView,
  UpdateTenantExperimentRequest,
} from "@/api/types";
import { CreateTenantExperimentForm } from "@/features/analytics/components/create-tenant-experiment-form";
import { EditTenantExperimentForm } from "@/features/analytics/components/edit-tenant-experiment-form";
import { SelectedExperimentDetails } from "@/features/analytics/components/selected-experiment-details";
import { cn } from "@/lib/format";

export interface TenantExperimentPermissions {
  readonly canWrite: boolean;
  readonly creating: boolean;
  readonly mutatingExperiment: boolean;
}

export interface TenantExperimentRegistryActions {
  readonly onSelect: (experimentKey: string) => void;
  readonly onCreate: (payload: CreateTenantExperimentRequest) => Promise<boolean>;
  readonly onUpdate: (experimentKey: string, payload: UpdateTenantExperimentRequest) => Promise<boolean>;
  readonly onArchive: (experimentKey: string) => Promise<boolean>;
  readonly onRestore: (experimentKey: string) => Promise<boolean>;
}

interface TenantExperimentRegistryCardProps {
  readonly experiments: readonly TenantAbExperimentView[];
  readonly selectedExperimentKey: string;
  readonly permissions: TenantExperimentPermissions;
  readonly actions: TenantExperimentRegistryActions;
}

function resolveExperimentBadgeLabel(experiment: TenantAbExperimentView): string {
  if (experiment.status === "ARCHIVED") {
    return "보관됨";
  }
  return experiment.source === "BUILTIN_CATALOG" ? "기본" : "커스텀";
}

function resolveEditableCustomExperiment(
  editOpen: boolean,
  canWrite: boolean,
  selectedExperiment: TenantAbExperimentView | null
): TenantAbExperimentView | null {
  if (!editOpen || !canWrite || selectedExperiment === null) {
    return null;
  }
  return selectedExperiment.source === "TENANT_CUSTOM" ? selectedExperiment : null;
}

function ExperimentTabList({
  experiments,
  selectedExperimentKey,
  onSelect,
}: {
  readonly experiments: readonly TenantAbExperimentView[];
  readonly selectedExperimentKey: string;
  readonly onSelect: (experimentKey: string) => void;
}) {
  return (
    <div className="flex flex-wrap gap-2" role="tablist" aria-label="테넌트 등록 A/B 실험 목록">
      {experiments.map((experiment) => {
        const isSelected = experiment.experimentKey === selectedExperimentKey;
        return (
          <button
            key={experiment.experimentKey}
            type="button"
            role="tab"
            aria-selected={isSelected}
            data-track-id={`tenant-ab-select-${experiment.experimentKey}`}
            onClick={() => onSelect(experiment.experimentKey)}
            className={cn(
              "inline-flex items-center gap-2 rounded-xl border px-3 py-1.5 text-xs transition cursor-pointer",
              isSelected
                ? "border-indigo-600 bg-indigo-50 text-indigo-900 font-semibold"
                : "border-slate-200 bg-white text-slate-700 hover:bg-slate-50",
              experiment.status === "ARCHIVED" && "opacity-65"
            )}
          >
            <span className="font-mono">{experiment.experimentKey}</span>
            <span className="text-[10px] rounded-md px-1.5 py-0.5 bg-white/80 border border-slate-200 text-slate-600">
              {resolveExperimentBadgeLabel(experiment)}
            </span>
            <span className="text-[10px] font-mono text-indigo-700">{experiment.rolloutPercentage}%</span>
          </button>
        );
      })}
    </div>
  );
}

function RegistryCardHeader({
  experimentCount,
  canWrite,
  formOpen,
  onToggleForm,
}: {
  readonly experimentCount: number;
  readonly canWrite: boolean;
  readonly formOpen: boolean;
  readonly onToggleForm: () => void;
}) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3">
      <div className="space-y-1">
        <div className="flex flex-wrap items-center gap-2">
          <span className="inline-flex items-center gap-1.5 text-xs font-bold text-slate-900">
            <FlaskConical className="h-3.5 w-3.5 text-indigo-600" />
            테넌트별 A/B 실험 설계 레지스트리 ({experimentCount}건)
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
          onClick={onToggleForm}
          className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white hover:bg-slate-800 transition cursor-pointer"
        >
          {formOpen ? <X className="h-3.5 w-3.5" /> : <Plus className="h-3.5 w-3.5" />}
          {formOpen ? "설계 폼 닫기" : "새 A/B 실험 설계 추가"}
        </button>
      )}
    </div>
  );
}

export function TenantExperimentRegistryCard({
  experiments,
  selectedExperimentKey,
  permissions,
  actions,
}: TenantExperimentRegistryCardProps) {
  const [formOpen, setFormOpen] = useState(false);
  const [editOpen, setEditOpen] = useState(false);

  const selectedExperiment =
    experiments.find((item) => item.experimentKey === selectedExperimentKey) ?? experiments[0] ?? null;
  const editableCustomExperiment = resolveEditableCustomExperiment(
    editOpen,
    permissions.canWrite,
    selectedExperiment
  );
  const showCreateForm = formOpen && permissions.canWrite;

  return (
    <section
      className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4"
      data-track-section="tenant-experiment-registry"
    >
      <RegistryCardHeader
        experimentCount={experiments.length}
        canWrite={permissions.canWrite}
        formOpen={formOpen}
        onToggleForm={() => {
          setEditOpen(false);
          setFormOpen((previous) => !previous);
        }}
      />

      <ExperimentTabList
        experiments={experiments}
        selectedExperimentKey={selectedExperimentKey}
        onSelect={(key) => {
          setEditOpen(false);
          actions.onSelect(key);
        }}
      />

      {selectedExperiment && (
        <SelectedExperimentDetails
          experiment={selectedExperiment}
          canWrite={permissions.canWrite}
          mutatingExperiment={permissions.mutatingExperiment}
          onStartEdit={() => {
            setFormOpen(false);
            setEditOpen(true);
          }}
          onArchive={actions.onArchive}
          onRestore={actions.onRestore}
        />
      )}

      {editableCustomExperiment && (
        <EditTenantExperimentForm
          key={editableCustomExperiment.experimentKey}
          experiment={editableCustomExperiment}
          saving={permissions.mutatingExperiment}
          onCancel={() => setEditOpen(false)}
          onUpdate={actions.onUpdate}
        />
      )}

      {showCreateForm && (
        <CreateTenantExperimentForm
          creating={permissions.creating}
          onCancel={() => setFormOpen(false)}
          onCreate={actions.onCreate}
        />
      )}
    </section>
  );
}
