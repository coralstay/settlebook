// ---
// title: frontend/src/features/reconciliation/components/external-recon-panel.tsx
// description: '2계층 외부 정본 대사 실행(플랫폼 정산서·외부 ERP 키 단위 차집합) 및 불변 영속 감사 이력 패널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-24'
// ---
// [왜] 2계층 외부 정본 대사 폼을 상태 훅(useExternalRecon)과 결과·이력 컴포넌트
//   (LatestExternalReconReport·ExternalReconHistoryTable)로 분리해 가독성을 높인다.
// [동작] 기준 영업일과 플랫폼 정산서 JSON 배열 입력을 받아 대사 실행 및 이력 갱신을 트리거한다.
// [확인] src/app/reconciliation/page.test.tsx 및 npm run verify로 검증한다.
// [한계] 플랫폼 정산서 JSON 배열 직접 입력을 지원하며 대용량 CSV 정산서 업로드는 후속 확장 대상이다.

"use client";

import { FileSearch, Lock, Play, RefreshCw } from "lucide-react";
import {
  ExternalReconHistoryTable,
  LatestExternalReconReport,
} from "@/features/reconciliation/components/external-recon-history-table";
import { useExternalRecon } from "@/features/reconciliation/hooks/use-external-recon";
import { cn } from "@/lib/format";

const SAMPLE_EXTERNAL_ORDERS_JSON = JSON.stringify(
  [{ platformCode: "BAEMIN_SIM", externalOrderId: "ORD-SAMPLE-001", netPaymentKrw: 30000 }],
  null,
  2
);

export function ExternalReconPanel() {
  const recon = useExternalRecon();

  return (
    <div className="space-y-6">
      <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <FileSearch className="h-4 w-4 text-indigo-600" />
            <h2 className="text-sm font-bold text-slate-900">
              2계층 외부 정본 대사 실행 (플랫폼 정산서 · 외부 ERP 키 대조)
            </h2>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => recon.setOrdersJson("[]")}
              className="rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 cursor-pointer"
            >
              ERP 축만 대조 ([])
            </button>
            <button
              type="button"
              onClick={() => recon.setOrdersJson(SAMPLE_EXTERNAL_ORDERS_JSON)}
              className="rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 cursor-pointer"
            >
              샘플 정산서 채우기
            </button>
          </div>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-4 gap-4 items-start">
          <div>
            <label htmlFor="ext-recon-date" className="block text-[11px] font-semibold text-slate-500 mb-1">
              대사 기준 영업일
            </label>
            <input
              id="ext-recon-date"
              type="date"
              value={recon.businessDate}
              onChange={(event) => recon.setBusinessDate(event.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
            />
            <p className="mt-2 text-[11px] text-slate-500 leading-relaxed">
              빈 배열 <code className="font-mono">[]</code>을 전달하면 내부 전송 전표와 외부 회계 ERP 원장 간 키·금액 차집합을 즉시 대조하고 불변 감사 이력에 기록합니다.
            </p>
          </div>
          <div className="md:col-span-3">
            <label htmlFor="ext-recon-orders" className="block text-[11px] font-semibold text-slate-500 mb-1">
              외부 배달 플랫폼 정산서 JSON 배열 (platformCode · externalOrderId · netPaymentKrw)
            </label>
            <textarea
              id="ext-recon-orders"
              rows={4}
              value={recon.ordersJson}
              onChange={(event) => recon.setOrdersJson(event.target.value)}
              className="w-full rounded-xl border border-slate-200 p-3 font-mono text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
            />
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <button
            type="button"
            disabled={!recon.canWrite || recon.running}
            onClick={() => void recon.handleVerify()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
          >
            {recon.canWrite ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
            {recon.running ? "외부 정본 대조 중..." : "2계층 외부 정본 대사 실행"}
          </button>
          <button
            type="button"
            onClick={() => void recon.loadHistory()}
            disabled={recon.loading}
            className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", recon.loading && "animate-spin")} />
            감사 이력 갱신
          </button>
        </div>
      </section>

      {recon.latestReport && <LatestExternalReconReport report={recon.latestReport} />}

      <ExternalReconHistoryTable history={recon.history} />
    </div>
  );
}
