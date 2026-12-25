// ---
// title: frontend/src/features/analytics/components/experiment-rollout-control-card.tsx
// description: '재배포 없이 OpenFeature A/B 실험 트래픽 비율(0~100%) 조정·treatment 승격·control 즉시 롤백을 제어하는 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] A/B 리포트에서 승자를 확인하거나 UX 회귀를 탐지했을 때 관리자가 콘솔에서 곧바로 트래픽 비율을 조정하고
//   승격(100%)·롤백(0%)을 실행하며 변경 사유와 감사 이력을 일관되게 남겨야 한다.
// [동작] ExperimentRolloutControlView를 표시하고, 쓰기 권한(TENANT_ADMIN·SUPER_ADMIN) 보유 시 슬라이더(0~100%),
//   사유 입력, 비율 적용·Treatment 100% 승격·Control 0% 즉시 롤백 버튼을 제공한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 Playwright E2E로 검증한다.
// [한계] 읽기 전용 FINANCE_VIEWER 역할에서는 현재 비율과 출처만 조회하고 변경 버튼을 잠근다.

"use client";

import { useState } from "react";
import { Lock, RotateCcw, Rocket, Sliders } from "lucide-react";
import type { ExperimentRolloutAction, ExperimentRolloutControlView } from "@/api/types";
import { cn, formatKstDateTime } from "@/lib/format";

interface ExperimentRolloutControlCardProps {
  control: ExperimentRolloutControlView;
  canWrite: boolean;
  updating: boolean;
  onApply: (action: ExperimentRolloutAction, rolloutPercentage: number | null, reason: string) => void;
}

const STATUS_BADGE: Record<ExperimentRolloutControlView["status"], { label: string; tone: string }> = {
  RUNNING: { label: "실험 진행 중 (RUNNING)", tone: "bg-indigo-100 text-indigo-800 border-indigo-200" },
  PROMOTED_TREATMENT: { label: "Treatment 100% 승격 완료", tone: "bg-emerald-100 text-emerald-800 border-emerald-200" },
  ROLLED_BACK_CONTROL: { label: "Control 0% 롤백 완료", tone: "bg-rose-100 text-rose-800 border-rose-200" },
  PAUSED: { label: "일시 중지 (PAUSED)", tone: "bg-amber-100 text-amber-800 border-amber-200" },
};

export function ExperimentRolloutControlCard({
  control,
  canWrite,
  updating,
  onApply,
}: ExperimentRolloutControlCardProps) {
  const [draftState, setDraftState] = useState<{ baseVersion: number; rolloutPercentage: number }>({
    baseVersion: control.version,
    rolloutPercentage: control.rolloutPercentage,
  });
  const [reason, setReason] = useState("");
  const effectiveRolloutPercentage =
    draftState.baseVersion === control.version ? draftState.rolloutPercentage : control.rolloutPercentage;
  const badge = STATUS_BADGE[control.status];

  return (
    <section
      className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4"
      data-track-section="ab-rollout-control"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="inline-flex items-center gap-1.5 text-xs font-bold text-slate-900">
              <Sliders className="h-3.5 w-3.5 text-indigo-600" />
              런타임 OpenFeature A/B 제어면 (재배포 없음)
            </span>
            <span className={cn("rounded-full border px-2.5 py-0.5 text-[10px] font-semibold", badge.tone)}>
              {badge.label}
            </span>
            <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-mono text-slate-600">
              {control.source === "TENANT_DB_OVERRIDE" ? "DB 런타임 오버라이드" : "기본 설정(50/50)"}
            </span>
          </div>
          <p className="text-[11px] text-slate-600">
            <code className="font-mono text-slate-800">{control.experimentKey}</code> 현재 배분:{" "}
            <strong className="text-indigo-700">Treatment {control.rolloutPercentage}%</strong> /{" "}
            <strong>Control {100 - control.rolloutPercentage}%</strong> · 최근 변경{" "}
            <span className="font-mono">{control.updatedBy}</span> ({formatKstDateTime(control.updatedAt)}, v{control.version})
            {control.reason ? ` · 사유: ${control.reason}` : ""}
          </p>
        </div>
      </div>

      <div className="h-2.5 w-full overflow-hidden rounded-full bg-slate-200 flex">
        <div
          className="h-full bg-indigo-600 transition-all"
          style={{ width: `${control.rolloutPercentage}%` }}
          aria-label={`Treatment ${control.rolloutPercentage}%`}
        />
        <div
          className="h-full bg-slate-400 transition-all"
          style={{ width: `${100 - control.rolloutPercentage}%` }}
          aria-label={`Control ${100 - control.rolloutPercentage}%`}
        />
      </div>

      {canWrite ? (
        <div className="grid gap-3 md:grid-cols-[1fr_1fr_auto] items-end pt-1">
          <label className="space-y-1.5 block">
            <span className="text-[11px] font-semibold text-slate-700 flex items-center justify-between">
              <span>목표 Treatment 트래픽 비율</span>
              <span className="font-mono text-indigo-700">{effectiveRolloutPercentage}%</span>
            </span>
            <input
              type="range"
              min={0}
              max={100}
              step={5}
              value={effectiveRolloutPercentage}
              disabled={updating}
              onChange={(event) =>
                setDraftState({
                  baseVersion: control.version,
                  rolloutPercentage: Number(event.target.value),
                })
              }
              aria-label="목표 Treatment 트래픽 비율"
              className="w-full accent-indigo-600 cursor-pointer"
            />
          </label>

          <label className="space-y-1 block">
            <span className="text-[11px] font-semibold text-slate-700">변경 사유 (감사 로그 기록)</span>
            <input
              type="text"
              maxLength={240}
              value={reason}
              disabled={updating}
              onChange={(event) => setReason(event.target.value)}
              placeholder="예: p=0.01 유의 승리 확인 후 100% 승격"
              className="w-full rounded-xl border border-slate-200 px-3 py-1.5 text-xs text-slate-800 placeholder:text-slate-400 focus:border-indigo-400 focus:outline-none"
            />
          </label>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              data-track-id="ab-control-set-rollout"
              disabled={updating}
              onClick={() => onApply("SET_ROLLOUT", effectiveRolloutPercentage, reason)}
              className="inline-flex items-center gap-1.5 rounded-xl border border-indigo-200 bg-indigo-50 px-3 py-2 text-xs font-semibold text-indigo-800 hover:bg-indigo-100 disabled:opacity-50 cursor-pointer"
            >
              <Sliders className="h-3.5 w-3.5" />
              비율 적용 ({effectiveRolloutPercentage}%)
            </button>
            <button
              type="button"
              data-track-id="ab-control-promote-100"
              disabled={updating}
              onClick={() => onApply("PROMOTE_TREATMENT", 100, reason || "콘솔 승자 확정(100% 승격)")}
              className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-3 py-2 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50 cursor-pointer"
            >
              <Rocket className="h-3.5 w-3.5" />
              Treatment 100% 승격
            </button>
            <button
              type="button"
              data-track-id="ab-control-rollback-0"
              disabled={updating}
              onClick={() => onApply("ROLLBACK_CONTROL", 0, reason || "콘솔 Control 0% 즉시 롤백")}
              className="inline-flex items-center gap-1.5 rounded-xl bg-rose-600 px-3 py-2 text-xs font-semibold text-white hover:bg-rose-700 disabled:opacity-50 cursor-pointer"
            >
              <RotateCcw className="h-3.5 w-3.5" />
              Control 0% 즉시 롤백
            </button>
          </div>
        </div>
      ) : (
        <div className="flex items-center gap-2 rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs text-slate-600">
          <Lock className="h-3.5 w-3.5 text-slate-400 shrink-0" />
          읽기 전용 역할(FINANCE_VIEWER)은 현재 A/B 트래픽 비율 조회만 가능하며, 승격·롤백은 TENANT_ADMIN 이상에서 수행합니다.
        </div>
      )}
    </section>
  );
}
