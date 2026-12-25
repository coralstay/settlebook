// ---
// title: frontend/src/features/reconciliation/components/reconciliation-console.tsx
// description: '1계층 3자 대사·2계층 외부 정본 대사·회계 기간 마감 3탭 조합 콘솔'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] app/reconciliation/page.tsx(118줄)를 얇은 라우트 진입점으로 유지하고 대사 탭 조합 UI를 reconciliation 피처에 응집시킨다.
// [동작] useReconciliationConsole과 useTenantExperimentSlot을 조율해 맥락 안내·실험 슬롯·탭 패널을 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx, e2e/operations.spec.ts, e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 다중 영업일 일괄 대사 예약과 불일치 건 자동 재전송은 별도 회계 전표 탭과 연계해 수동 수행한다.

"use client";

import Link from "next/link";
import { ArrowRight, CalendarCheck, FileSearch, Gauge, Scale } from "lucide-react";
import { PageContextGuide } from "@/components/common/page-context-guide";
import { useTenantExperimentSlot } from "@/features/analytics";
import { AccountingPeriodPanel } from "@/features/reconciliation/components/accounting-period-panel";
import { ExternalReconPanel } from "@/features/reconciliation/components/external-recon-panel";
import { Tier1ReconTab } from "@/features/reconciliation/components/tier1-recon-tab";
import {
  type ReconciliationTabId,
  useReconciliationConsole,
} from "@/features/reconciliation/hooks/use-reconciliation-console";
import { RECONCILIATION_CONTEXT_GUIDE } from "@/features/reconciliation/model/context-guide";
import { cn } from "@/lib/format";

const RECONCILIATION_TABS: readonly { id: ReconciliationTabId; label: string; icon: typeof Scale }[] = [
  { id: "tier1", label: "1계층 3자 대사", icon: Scale },
  { id: "external", label: "2계층 외부 정본 대사", icon: FileSearch },
  { id: "accounting", label: "회계 기간 마감 · 수동 보정", icon: CalendarCheck },
];

export function ReconciliationConsole() {
  const reconciliationConsole = useReconciliationConsole();
  const {
    variant: reconciliationActionVariant,
    isTreatment: showReconciliationActionTreatment,
    observeVisibility: observeReconciliationActionSlot,
  } = useTenantExperimentSlot("reconciliation_action_bar", "control");

  return (
    <div className="space-y-6">
      <PageContextGuide guide={RECONCILIATION_CONTEXT_GUIDE} />

      {showReconciliationActionTreatment && (
        <section
          ref={observeReconciliationActionSlot}
          data-testid="reconciliation-ab-action-slot"
          data-track-section="reconciliation-ab-action-slot"
          className="rounded-2xl border border-amber-200 bg-amber-50/70 px-4 py-3 text-xs text-amber-950 flex flex-wrap items-center justify-between gap-2"
        >
          <span>
            <strong>불일치 우선 조치 바 ({reconciliationActionVariant})</strong>: 1계층 차액 발견 시 2계층 외부
            정본 대사로 누락 주문을 특정한 뒤 회계 전표 재전송을 실행하십시오.
          </span>
          <span className="font-mono text-[11px] text-amber-800">OpenFeature A/B · reconciliation_action_bar</span>
        </section>
      )}

      <section className="rounded-2xl border border-indigo-200/80 bg-indigo-50/70 px-5 py-3.5 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5 text-xs text-slate-700">
          <Gauge className="h-4 w-4 text-indigo-600 shrink-0" />
          <span>
            <strong className="text-slate-900">3자 대사 차액이 왜 동시성 경합과 트랜잭션 경계에서 생기는지</strong>{" "}
            Flyway·jOOQ·JPA 플러시 시점과 PostgreSQL 18 동시성 제어 전략 A/B/C 실측으로 직접 비교해 볼 수 있습니다.
          </span>
        </div>
        <Link
          href="/labs/concurrency"
          className="shrink-0 inline-flex items-center gap-1.5 rounded-xl border border-indigo-300 bg-white px-3 py-1.5 text-xs font-semibold text-indigo-700 hover:bg-indigo-50 transition"
        >
          동시성 제어 4축 실험실로 이동
          <ArrowRight className="h-3.5 w-3.5" />
        </Link>
      </section>

      <section className="flex flex-wrap items-center gap-2 border-b border-slate-200 pb-3">
        {RECONCILIATION_TABS.map((tab) => (
          <button
            key={tab.id}
            type="button"
            onClick={() => reconciliationConsole.setActiveTab(tab.id)}
            className={cn(
              "inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold transition cursor-pointer",
              reconciliationConsole.activeTab === tab.id
                ? "bg-indigo-600 text-white shadow-xs"
                : "bg-white border border-slate-200 text-slate-700 hover:bg-slate-50"
            )}
          >
            <tab.icon className="h-3.5 w-3.5" />
            {tab.label}
          </button>
        ))}
      </section>

      {reconciliationConsole.activeTab === "external" && <ExternalReconPanel />}
      {reconciliationConsole.activeTab === "accounting" && <AccountingPeriodPanel />}
      {reconciliationConsole.activeTab === "tier1" && (
        <Tier1ReconTab
          canWrite={reconciliationConsole.canWrite}
          businessDate={reconciliationConsole.businessDate}
          onBusinessDateChange={reconciliationConsole.setBusinessDate}
          reconciliationRuns={reconciliationConsole.reconciliationRuns}
          latestRun={reconciliationConsole.latestRun}
          loading={reconciliationConsole.loading}
          running={reconciliationConsole.running}
          lastFetchedAt={reconciliationConsole.lastFetchedAt}
          onLoadRuns={() => void reconciliationConsole.loadRuns()}
          onRunReconciliation={() => void reconciliationConsole.runReconciliation()}
        />
      )}
    </div>
  );
}
