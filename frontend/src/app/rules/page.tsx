// ---
// title: frontend/src/app/rules/page.tsx
// description: '버전 관리 고객사 정산 규칙 이력 조회, 신규 버전 생성 및 복식부기 미리보기 시뮬레이터 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 고객사별 상이한 정산 정책을 버전 스냅샷으로 관리하고 발효 전 분개를 시뮬레이션하는 화면을
//   훅과 하위 컴포넌트 조합으로 간결하게 유지한다.
// [동작] useRulesConsole 훅이 /api/v1/rules 조회·생성을 조율하고 RuleVersionCreateForm,
//   RuleVersionHistoryList, SettlementPreviewSimulator에 props를 전달한다.
// [확인] src/app/rules/page.test.tsx 및 npm run build로 검증한다.
// [한계] 계정과목 매핑 코드는 최신 규칙 스냅샷의 한국 표준 기본값을 그대로 승계한다.

"use client";

import { Lock, Plus } from "lucide-react";
import { PageContextGuide } from "@/components/common/page-context-guide";
import { SnapshotRefreshControl } from "@/components/common/snapshot-refresh-control";
import {
  RULES_CONTEXT_GUIDE,
  RuleVersionCreateForm,
  RuleVersionHistoryList,
  SettlementPreviewSimulator,
  useRulesConsole,
} from "@/features/rules";

export default function RulesPage() {
  const consoleState = useRulesConsole();
  const latestSnapshot = consoleState.rules[0];

  return (
    <div className="space-y-6">
      <PageContextGuide guide={RULES_CONTEXT_GUIDE} />

      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-xs font-medium text-slate-500">
          정산 규칙 이력은 수동 조회 시점 기준으로 표시됩니다.
        </p>
        <SnapshotRefreshControl
          lastFetchedAt={consoleState.lastFetchedAt}
          loading={consoleState.loading}
          onRefresh={() => void consoleState.loadRules()}
          trackId="rules-refresh"
        />
      </div>

      <div className="grid grid-cols-1 xl:grid-cols-12 gap-6">
        <section className="xl:col-span-6 space-y-4">
          <div className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
            <div className="flex items-center justify-between mb-4">
              <div>
                <h2 className="text-sm font-bold text-slate-900">고객사 정산 규칙 스냅샷 이력</h2>
                <p className="text-xs text-slate-500 mt-0.5">
                  모든 규칙 변경은 불변 버전(JSONB)으로 누적되어 과거 주문 재계산·역분개 정합성을 보장합니다.
                </p>
              </div>
              <button
                type="button"
                disabled={!consoleState.canWrite}
                onClick={() => consoleState.setShowCreate((previous) => !previous)}
                className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer shrink-0"
              >
                {consoleState.canWrite ? <Plus className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
                신규 버전
              </button>
            </div>

            {consoleState.showCreate && consoleState.canWrite && (
              <RuleVersionCreateForm
                key={latestSnapshot?.id ?? "initial"}
                latestRule={latestSnapshot?.ruleSpec}
                submitting={consoleState.creating}
                onSubmit={consoleState.handleCreateVersion}
                onCancel={() => consoleState.setShowCreate(false)}
              />
            )}

            <RuleVersionHistoryList rules={consoleState.rules} />
          </div>
        </section>

        {consoleState.accessToken && (
          <SettlementPreviewSimulator
            accessToken={consoleState.accessToken}
            onError={consoleState.notifyError}
          />
        )}
      </div>
    </div>
  );
}
