// ---
// title: frontend/src/features/vouchers/components/daily-batch-bar.tsx
// description: 'DAILY_STORE_BATCH 규칙용 일별 매장 합산 전표 생성 입력 막대 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] vouchers/page.tsx에서 일별 합산 전표 실행 UI를 분리해 각 카드의 책임을 단순화한다.
// [동작] 기준 영업일을 선택받아 일별 매장 합산 전표 생성 명령을 호출한다.
// [확인] src/app/vouchers/page.test.tsx로 검증한다.
// [한계] 단건 영업일 선택만 지원한다.

"use client";

import { Layers, Lock } from "lucide-react";

interface DailyBatchBarProps {
  readonly batchDate: string;
  readonly canWrite: boolean;
  readonly replayBusy: boolean;
  readonly generatingBatch: boolean;
  readonly onBatchDateChange: (nextDate: string) => void;
  readonly onGenerate: () => void;
}

export function DailyBatchBar({
  batchDate,
  canWrite,
  replayBusy,
  generatingBatch,
  onBatchDateChange,
  onGenerate,
}: DailyBatchBarProps) {
  return (
    <section className="rounded-2xl border border-indigo-200/80 bg-indigo-50/40 p-4 shadow-xs flex flex-wrap items-end justify-between gap-3">
      <div>
        <h2 className="text-xs font-bold text-indigo-950 flex items-center gap-1.5">
          <Layers className="h-3.5 w-3.5 text-indigo-600" />
          일별 매장 합산 전표 생성 (DAILY_STORE_BATCH)
        </h2>
        <p className="text-[11px] text-slate-600 mt-0.5">
          DAILY_STORE_BATCH 정산 규칙으로 보류(BATCH_DEFERRED)된 미전표 원본 분개를 영업일·매장별 1건의 합산 ERP 전표로 묶어 발행합니다.
        </p>
      </div>
      <div className="flex flex-wrap items-end gap-2">
        <label className="text-xs space-y-1">
          <span className="block text-[11px] font-semibold text-slate-700">일별 합산 기준 영업일</span>
          <input
            type="date"
            aria-label="일별 합산 기준 영업일"
            value={batchDate}
            onChange={(event) => onBatchDateChange(event.target.value)}
            className="rounded-xl border border-slate-200 bg-white px-3 py-1.5 text-xs font-mono text-slate-800"
          />
        </label>
        <button
          type="button"
          disabled={!canWrite || replayBusy || !batchDate}
          onClick={onGenerate}
          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
        >
          {canWrite ? <Layers className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
          {generatingBatch ? "합산 생성 중..." : "일별 합산 전표 생성"}
        </button>
      </div>
    </section>
  );
}
