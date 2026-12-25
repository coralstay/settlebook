// ---
// title: frontend/src/features/rules/components/rule-version-history-list.tsx
// description: '불변 버전 정산 규칙 스냅샷 이력을 표시하는 카드 목록 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 정산 규칙 버전 이력 표시 마크업을 페이지에서 분리해 재사용성과 가독성을 높인다.
// [동작] 최신 활성 버전을 강조 표시하고 수수료율·영업일 마감·로열티·절사 정책을 카드별로 렌더링한다.
// [확인] npm run build 및 src/app/rules/page.test.tsx로 검증한다.
// [한계] 규칙 간 차이(diff) 하이라이트는 포함하지 않는다.

"use client";

import type { RuleSnapshot } from "@/api/client";
import { cn, formatBps, formatKstDateTime } from "@/lib/format";

export function RuleVersionHistoryList({ rules }: { rules: RuleSnapshot[] }) {
  return (
    <div className="space-y-3">
      {rules.map((ruleSnapshot, index) => (
        <div
          key={ruleSnapshot.id}
          className={cn(
            "rounded-xl border p-4 transition",
            index === 0 ? "border-indigo-200 bg-indigo-50/30" : "border-slate-200/80 bg-white"
          )}
        >
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="font-mono text-sm font-bold text-slate-900">v{ruleSnapshot.version}</span>
              {index === 0 && (
                <span className="rounded-full bg-indigo-600 px-2 py-0.5 text-[10px] font-bold text-white">
                  ACTIVE
                </span>
              )}
            </div>
            <span className="text-[11px] font-mono text-slate-500">
              발효 {formatKstDateTime(ruleSnapshot.effectiveFrom)}
            </span>
          </div>
          <div className="mt-3 grid grid-cols-2 sm:grid-cols-4 gap-2 text-[11px]">
            <div className="rounded-lg bg-white border border-slate-100 p-2">
              <p className="text-slate-400">배민 / 쿠팡</p>
              <p className="font-semibold text-slate-800 tabular-nums mt-0.5">
                {formatBps(ruleSnapshot.ruleSpec.platformCommissionBps.BAEMIN_SIM ?? 0)} /{" "}
                {formatBps(ruleSnapshot.ruleSpec.platformCommissionBps.COUPANG_EATS_SIM ?? 0)}
              </p>
            </div>
            <div className="rounded-lg bg-white border border-slate-100 p-2">
              <p className="text-slate-400">영업일 마감</p>
              <p className="font-semibold text-slate-800 mt-0.5">익일 {ruleSnapshot.ruleSpec.businessDayCutoffHour}시</p>
            </div>
            <div className="rounded-lg bg-white border border-slate-100 p-2">
              <p className="text-slate-400">로열티</p>
              <p className="font-semibold text-slate-800 mt-0.5 truncate">{ruleSnapshot.ruleSpec.royaltyPolicy.type}</p>
            </div>
            <div className="rounded-lg bg-white border border-slate-100 p-2">
              <p className="text-slate-400">부가세 · 절사</p>
              <p className="font-semibold text-slate-800 mt-0.5 truncate">{ruleSnapshot.ruleSpec.roundingMode}</p>
            </div>
          </div>
        </div>
      ))}
    </div>
  );
}
