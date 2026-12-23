// ---
// title: frontend/src/app/reconciliation/page.tsx
// description: '배달 플랫폼·복식부기 원장·회계 전표 3자 차액 대사 실행·이력 및 동시성 제어 4축 실험실 연결 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] 1계층 3자 대사·2계층 외부 정본 대사·회계 기간 마감 3개 탭의 상위 레이아웃만 페이지에 남겨
//   각 대사 계층의 UI와 상태 책임을 독립 컴포넌트·훅으로 분리한다.
// [동작] useReconciliationConsole과 useTenantExperimentSlot을 조율해 탭 버튼과 선택된 탭 패널을 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx(Vitest), e2e/operations.spec.ts, e2e/dp-exhaustive-paths.spec.ts(Playwright)로 검증한다.
// [한계] 다중 영업일 일괄 대사 예약과 불일치 건 자동 재전송 트리거는 별도 회계 전표 탭과 연계해 수동 수행한다.

"use client";

import Link from "next/link";
import { ArrowRight, CalendarCheck, FileSearch, Gauge, Scale } from "lucide-react";
import { PageContextGuide } from "@/components/page-context-guide";
import { RECONCILIATION_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { AccountingPeriodPanel } from "@/components/reconciliation/accounting-period-panel";
import { ExternalReconPanel } from "@/components/reconciliation/external-recon-panel";
import { Tier1ReconTab } from "@/components/reconciliation/tier1-recon-tab";
import {
  type ReconciliationTabId,
  useReconciliationConsole,
} from "@/components/reconciliation/use-reconciliation-console";
import { useTenantExperimentSlot } from "@/hooks/use-tenant-experiment-slot";
import { cn } from "@/lib/format";

const RECON_TABS: readonly { id: ReconciliationTabId; label: string; icon: typeof Scale }[] = [
  { id: "tier1", label: "1계층 3자 대사", icon: Scale },
  { id: "external", label: "2계층 외부 정본 대사", icon: FileSearch },
  { id: "accounting", label: "회계 기간 마감 · 수동 보정", icon: CalendarCheck },
];

export default function ReconciliationPage() {
  const reconConsole = useReconciliationConsole();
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
            <strong className="text-slate-900">3자 대사 차액이 왜 동시성 경합과 트랜잭션 경계에서 생기는지</strong> Flyway·jOOQ·JPA 플러시 시점과
            PostgreSQL 18 동시성 제어 전략 A/B/C 실측으로 직접 비교해 볼 수 있습니다.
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
        {RECON_TABS.map((tab) => (
          <button
            key={tab.id}
            type="button"
            onClick={() => reconConsole.setActiveTab(tab.id)}
            className={cn(
              "inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold transition cursor-pointer",
              reconConsole.activeTab === tab.id
                ? "bg-indigo-600 text-white shadow-xs"
                : "bg-white border border-slate-200 text-slate-700 hover:bg-slate-50"
            )}
          >
            <tab.icon className="h-3.5 w-3.5" />
            {tab.label}
          </button>
        ))}
      </section>

      {reconConsole.activeTab === "external" && <ExternalReconPanel />}
      {reconConsole.activeTab === "accounting" && <AccountingPeriodPanel />}
      {reconConsole.activeTab === "tier1" && (
        <Tier1ReconTab
          canWrite={reconConsole.canWrite}
          businessDate={reconConsole.businessDate}
          onBusinessDateChange={reconConsole.setBusinessDate}
          reconciliationRuns={reconConsole.reconciliationRuns}
          latestRun={reconConsole.latestRun}
          loading={reconConsole.loading}
          running={reconConsole.running}
          onLoadRuns={() => void reconConsole.loadRuns()}
          onRunReconciliation={() => void reconConsole.runReconciliation()}
        />
      )}
    </div>
  );
}
