// ---
// title: frontend/src/features/rules/components/rule-version-create-form.tsx
// description: '신규 정산 규칙 불변 버전을 생성·즉시 발효하는 입력 폼 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 규칙 생성 폼의 기본값 초기화와 SettlementRuleSpec 조립을 rule-form-mapper.ts로 분리해
//   UI 컴포넌트의 순환 복잡도를 5 이하로 유지한다.
// [동작] createRuleDraft로 초기 상태를 구성하고, 입력 변경 시 단일 RuleDraft 상태를 갱신해
//   제출 시 toSettlementRuleSpec 결과를 전달한다.
// [확인] src/app/rules/page.test.tsx 및 npm run build로 검증한다.
// [한계] 계정과목 코드는 최신 규칙 스냅샷 또는 한국 표준 기본값을 그대로 승계한다.

"use client";

import { type SubmitEvent, useState } from "react";
import type { SettlementRuleSpec } from "@/api/client";
import { createRuleDraft, type RuleDraft, toSettlementRuleSpec } from "@/features/rules/model/rule-form-mapper";

interface RuleVersionCreateFormProps {
  latestRule?: SettlementRuleSpec | undefined;
  submitting: boolean;
  onSubmit: (spec: SettlementRuleSpec) => Promise<void>;
  onCancel: () => void;
}

export function RuleVersionCreateForm({
  latestRule,
  submitting,
  onSubmit,
  onCancel,
}: RuleVersionCreateFormProps) {
  const [draft, setDraft] = useState<RuleDraft>(() => createRuleDraft(latestRule));

  function updateDraft<Key extends keyof RuleDraft>(field: Key, value: RuleDraft[Key]) {
    setDraft((previous) => ({ ...previous, [field]: value }));
  }

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    await onSubmit(toSettlementRuleSpec(draft, latestRule));
  }

  return (
    <form
      onSubmit={(event) => void handleSubmit(event)}
      className="mb-5 rounded-xl border border-indigo-200 bg-indigo-50/40 p-4 space-y-3"
    >
      <p className="text-xs font-bold text-indigo-900">새 규칙 버전 즉시 발효</p>
      <div className="grid grid-cols-2 sm:grid-cols-3 gap-3 text-xs">
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">영업일 마감 (시)</span>
          <input
            type="number"
            min={0}
            max={12}
            value={draft.cutoffHour}
            onChange={(event) => updateDraft("cutoffHour", Number(event.target.value))}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">배민 수수료 (bps)</span>
          <input
            type="number"
            min={0}
            max={5000}
            value={draft.baeminBps}
            onChange={(event) => updateDraft("baeminBps", Number(event.target.value))}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">쿠팡이츠 (bps)</span>
          <input
            type="number"
            min={0}
            max={5000}
            value={draft.coupangBps}
            onChange={(event) => updateDraft("coupangBps", Number(event.target.value))}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">요기요 (bps)</span>
          <input
            type="number"
            min={0}
            max={5000}
            value={draft.yogiyoBps}
            onChange={(event) => updateDraft("yogiyoBps", Number(event.target.value))}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">로열티 전략</span>
          <select
            value={draft.royaltyType}
            onChange={(event) =>
              updateDraft("royaltyType", event.target.value as SettlementRuleSpec["royaltyPolicy"]["type"])
            }
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          >
            <option value="TIERED_PROGRESSIVE">구간 누진 (3%→4%)</option>
            <option value="FLAT_RATE">정률 (FLAT_RATE)</option>
            <option value="FIXED_PER_ORDER">건당 정액</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">쿠폰 부가세 처리</span>
          <select
            value={draft.vatTreatment}
            onChange={(event) =>
              updateDraft("vatTreatment", event.target.value as SettlementRuleSpec["couponPolicy"]["vatTreatment"])
            }
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          >
            <option value="REDUCE_SUPPLY">에누리 차감</option>
            <option value="PROMOTION_EXPENSE">판촉비 비용 처리</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">원 단위 절사</span>
          <select
            value={draft.roundingMode}
            onChange={(event) =>
              updateDraft("roundingMode", event.target.value as SettlementRuleSpec["roundingMode"])
            }
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          >
            <option value="HALF_UP">반올림 (HALF_UP)</option>
            <option value="FLOOR_KRW">원 단위 절사</option>
            <option value="CEIL_KRW">원 단위 올림</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">전표 묶음 전략</span>
          <select
            value={draft.voucherGrouping}
            onChange={(event) =>
              updateDraft("voucherGrouping", event.target.value as SettlementRuleSpec["voucherGrouping"])
            }
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          >
            <option value="PER_ORDER">건별 발행 (PER_ORDER)</option>
            <option value="DAILY_STORE_BATCH">일별 매장 합산 (DAILY_STORE_BATCH)</option>
          </select>
        </label>
      </div>

      {draft.royaltyType === "FLAT_RATE" && (
        <label className="block text-xs space-y-1">
          <span className="font-semibold text-slate-700">정률 로열티율 (bps, 예: 300 = 3.00%)</span>
          <input
            type="number"
            min={0}
            max={3000}
            value={draft.flatRateBps}
            onChange={(event) => updateDraft("flatRateBps", Number(event.target.value))}
            className="w-40 rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
      )}

      {draft.royaltyType === "FIXED_PER_ORDER" && (
        <label className="block text-xs space-y-1">
          <span className="font-semibold text-slate-700">주문 건당 정액 로열티 (원)</span>
          <input
            type="number"
            min={0}
            value={draft.fixedPerOrder}
            onChange={(event) => updateDraft("fixedPerOrder", Number(event.target.value))}
            className="w-40 rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
      )}

      <div className="flex items-center justify-end gap-2 pt-1">
        <button
          type="button"
          onClick={onCancel}
          className="rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-semibold text-slate-600 cursor-pointer"
        >
          취소
        </button>
        <button
          type="submit"
          disabled={submitting}
          className="rounded-lg bg-indigo-600 px-4 py-1.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 cursor-pointer"
        >
          {submitting ? "저장 중..." : "버전 저장 및 발효"}
        </button>
      </div>
    </form>
  );
}
