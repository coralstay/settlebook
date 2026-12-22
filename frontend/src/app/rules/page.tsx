// ---
// title: frontend/src/app/rules/page.tsx
// description: '버전 관리 고객사 정산 규칙 이력 조회, 신규 버전 생성 및 실시간 복식부기 미리보기 시뮬레이터 페이지'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] 고객사별 상이한 정산 정책을 버전 스냅샷으로 관리하고 발효 전 분개를 시뮬레이션하는 화면을 하위 컴포넌트 조합으로 간결하게 유지한다.
// [동작] /api/v1/rules 이력을 로드해 RuleVersionCreateForm, RuleVersionHistoryList, SettlementPreviewSimulator를 조율한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 배포 규칙 미리보기·버전 생성 검증으로 확인한다. Vitest 회귀 테스트 src/app/rules/page.test.tsx도 실행한다.
// [한계] 계정과목 매핑 코드(AccountCodeMapping)는 최신 규칙 스냅샷의 한국 표준 기본값을 그대로 승계한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Lock, Plus } from "lucide-react";
import { apiClient, RuleSnapshot, SettlementRuleSpec } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { PageContextGuide } from "@/components/page-context-guide";
import { RULES_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { RuleVersionCreateForm } from "@/components/rules/rule-version-create-form";
import { RuleVersionHistoryList } from "@/components/rules/rule-version-history-list";
import { SettlementPreviewSimulator } from "@/components/rules/settlement-preview-simulator";

export default function RulesPage() {
  const { session, canWrite, notify } = useAuth();
  const [rules, setRules] = useState<RuleSnapshot[]>([]);
  const [showCreate, setShowCreate] = useState(false);
  const [creating, setCreating] = useState(false);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const userId = session?.userId ?? null;

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  const loadRules = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token) return;
    try {
      setRules(await apiClient.listRules(token));
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "정산 규칙 조회에 실패했습니다.");
    }
  }, [notify]);

  useEffect(() => {
    if (!userId) return;
    const token = accessTokenRef.current;
    if (!token) return;
    let cancelled = false;
    void apiClient
      .listRules(token)
      .then((data) => {
        if (!cancelled) setRules(data);
      })
      .catch((err: unknown) => {
        if (!cancelled) notify("error", err instanceof Error ? err.message : "정산 규칙 조회에 실패했습니다.");
      });
    return () => {
      cancelled = true;
    };
  }, [userId, notify]);

  async function handleCreateVersion(spec: SettlementRuleSpec) {
    if (!session || !canWrite) return;
    setCreating(true);
    try {
      const created = await apiClient.createRuleVersion(session.accessToken, new Date().toISOString(), spec);
      notify("success", `신규 정산 규칙 v${created.version}이(가) 즉시 발효되었습니다.`);
      setShowCreate(false);
      await loadRules();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "규칙 버전 생성에 실패했습니다.");
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="space-y-6">
      <PageContextGuide guide={RULES_CONTEXT_GUIDE} />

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
                disabled={!canWrite}
                onClick={() => setShowCreate((v) => !v)}
                className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer shrink-0"
              >
                {canWrite ? <Plus className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
                신규 버전
              </button>
            </div>

            {showCreate && canWrite && (
              <RuleVersionCreateForm
                key={rules[0]?.id ?? "initial"}
                latestRule={rules[0]?.ruleSpec}
                submitting={creating}
                onSubmit={handleCreateVersion}
                onCancel={() => setShowCreate(false)}
              />
            )}

            <RuleVersionHistoryList rules={rules} />
          </div>
        </section>

        {session && (
          <SettlementPreviewSimulator
            accessToken={session.accessToken}
            onError={(msg) => notify("error", msg)}
          />
        )}
      </div>
    </div>
  );
}
