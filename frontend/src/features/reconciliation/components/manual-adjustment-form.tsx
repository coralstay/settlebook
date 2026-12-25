// ---
// title: frontend/src/features/reconciliation/components/manual-adjustment-form.tsx
// description: '단독 운영자 수동 보정 복식부기 2행 전표(ADJUSTMENT) 입력·발행 폼 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 회계 기간 잠금 제어와 수동 보정 전표 폼을 별도 컴포넌트로 분리해 각 파일의 책임과 길이를 작게 유지한다.
// [동작] 대상 매장, 개방 영업일, 보정 금액, 멱등 키, 차변/대변 계정과목, 보정 사유를 입력받아 onSubmit으로 전달한다.
// [확인] src/app/reconciliation/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 차변=대변 불변식 및 마감일 차단은 백엔드 AccountingPeriodService가 최종 검증한다.

"use client";

import { useState } from "react";
import { FilePlus2 } from "lucide-react";
import type { StoreView } from "@/api/client";
import type { ManualAdjustmentDraft } from "@/features/reconciliation/hooks/use-accounting-period";
import { todayKstIso } from "@/lib/format";

interface ManualAdjustmentFormProps {
  readonly stores: readonly StoreView[];
  readonly canWrite: boolean;
  readonly submitting: boolean;
  readonly onSubmit: (draft: ManualAdjustmentDraft) => Promise<boolean | undefined>;
}

export function ManualAdjustmentForm({
  stores,
  canWrite,
  submitting,
  onSubmit,
}: ManualAdjustmentFormProps) {
  const [selectedStoreId, setSelectedStoreId] = useState("");
  const [adjustmentDate, setAdjustmentDate] = useState(todayKstIso());
  const [debitCode, setDebitCode] = useState("1080");
  const [debitName, setDebitName] = useState("외상매출금(플랫폼)");
  const [creditCode, setCreditCode] = useState("4010");
  const [creditName, setCreditName] = useState("과세매출");
  const [amountKrw, setAmountKrw] = useState("10000");
  const [adjustmentReason, setAdjustmentReason] = useState("");
  const [idempotencyKey, setIdempotencyKey] = useState(`adj-${todayKstIso()}-01`);

  const effectiveStoreId = selectedStoreId || (stores[0]?.id ?? "");

  async function handleSubmit() {
    const succeeded = await onSubmit({
      storeId: effectiveStoreId,
      businessDate: adjustmentDate,
      debitAccountCode: debitCode,
      debitAccountName: debitName,
      creditAccountCode: creditCode,
      creditAccountName: creditName,
      amountKrw: Number(amountKrw),
      reason: adjustmentReason,
      idempotencyKey,
    });
    if (succeeded) {
      setAdjustmentReason("");
      setIdempotencyKey(`adj-${adjustmentDate}-${Date.now().toString(36).slice(-4)}`);
    }
  }

  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-4">
      <div className="flex items-center gap-2">
        <FilePlus2 className="h-4 w-4 text-indigo-600" />
        <h2 className="text-sm font-bold text-slate-900">단독 운영자 수동 보정 전표 발행 (ADJUSTMENT · 복식부기 2행)</h2>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
        <div>
          <label htmlFor="adj-store" className="block text-[11px] font-semibold text-slate-500 mb-1">
            대상 매장
          </label>
          <select
            id="adj-store"
            value={effectiveStoreId}
            onChange={(event) => setSelectedStoreId(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
          >
            {stores.map((store) => (
              <option key={store.id} value={store.id}>
                {store.name} ({store.storeCode})
              </option>
            ))}
          </select>
        </div>
        <div>
          <label htmlFor="adj-date" className="block text-[11px] font-semibold text-slate-500 mb-1">
            개방 영업일
          </label>
          <input
            id="adj-date"
            type="date"
            value={adjustmentDate}
            onChange={(event) => setAdjustmentDate(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
          />
        </div>
        <div>
          <label htmlFor="adj-amount" className="block text-[11px] font-semibold text-slate-500 mb-1">
            보정 금액 (KRW)
          </label>
          <input
            id="adj-amount"
            type="number"
            min={1}
            value={amountKrw}
            onChange={(event) => setAmountKrw(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 tabular-nums"
          />
        </div>
        <div>
          <label htmlFor="adj-idem" className="block text-[11px] font-semibold text-slate-500 mb-1">
            멱등 키 (중복 방지)
          </label>
          <input
            id="adj-idem"
            type="text"
            value={idempotencyKey}
            onChange={(event) => setIdempotencyKey(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono text-xs text-slate-800"
          />
        </div>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
        <div>
          <label htmlFor="adj-debit-code" className="block text-[11px] font-semibold text-slate-500 mb-1">
            차변 계정코드
          </label>
          <input
            id="adj-debit-code"
            type="text"
            value={debitCode}
            onChange={(event) => setDebitCode(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono text-xs text-slate-800"
          />
        </div>
        <div>
          <label htmlFor="adj-debit-name" className="block text-[11px] font-semibold text-slate-500 mb-1">
            차변 계정명
          </label>
          <input
            id="adj-debit-name"
            type="text"
            value={debitName}
            onChange={(event) => setDebitName(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
          />
        </div>
        <div>
          <label htmlFor="adj-credit-code" className="block text-[11px] font-semibold text-slate-500 mb-1">
            대변 계정코드
          </label>
          <input
            id="adj-credit-code"
            type="text"
            value={creditCode}
            onChange={(event) => setCreditCode(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono text-xs text-slate-800"
          />
        </div>
        <div>
          <label htmlFor="adj-credit-name" className="block text-[11px] font-semibold text-slate-500 mb-1">
            대변 계정명
          </label>
          <input
            id="adj-credit-name"
            type="text"
            value={creditName}
            onChange={(event) => setCreditName(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
          />
        </div>
      </div>

      <div className="flex flex-wrap items-end gap-3">
        <div className="flex-1 min-w-[240px]">
          <label htmlFor="adj-reason" className="block text-[11px] font-semibold text-slate-500 mb-1">
            보정 사유 (필수 · 원장 적요에 기록)
          </label>
          <input
            id="adj-reason"
            type="text"
            placeholder="예: 배달앱 프로모션 수수료 정정 차액 반영"
            value={adjustmentReason}
            onChange={(event) => setAdjustmentReason(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
          />
        </div>
        <button
          type="button"
          disabled={!canWrite || submitting}
          onClick={() => void handleSubmit()}
          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 cursor-pointer"
        >
          <FilePlus2 className="h-3.5 w-3.5" />
          {submitting ? "보정 전표 기장 중..." : "수동 보정 전표 발행"}
        </button>
      </div>
    </section>
  );
}
