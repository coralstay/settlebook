// ---
// title: frontend/src/features/reconciliation/components/external-recon-history-table.tsx
// description: '2계층 외부 정본 대사 6종 차집합 요약 카드 및 최근 50건 영속 감사 이력 테이블 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ExternalReconPanel의 결과 요약 카드와 감사 이력 표를 분리해 300줄 이하 파일 경계와 낮은 복잡도를 지킨다.
// [동작] 방금 실행된 6종 차집합 카드와 영속 감사 이력 테이블을 각각 선언적으로 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx로 검증한다.
// [한계] 개별 차집합 키 목록은 카드당 상위 3건만 미리 표시한다.

"use client";

import { AlertTriangle, CheckCircle2 } from "lucide-react";
import type { ExternalGroundTruthReport, ExternalReconciliationDiffView } from "@/api/client";
import { cn, formatKstDateTime } from "@/lib/format";

function DiffCountCard({
  label,
  items,
}: {
  readonly label: string;
  readonly items: readonly string[];
}) {
  const isZero = items.length === 0;
  return (
    <div
      className={cn(
        "rounded-xl border p-3",
        isZero ? "border-emerald-200 bg-emerald-50/40" : "border-rose-200 bg-rose-50/60"
      )}
    >
      <p className="text-[11px] font-semibold text-slate-600">{label}</p>
      <p className={cn("mt-1 text-lg font-bold tabular-nums", isZero ? "text-emerald-700" : "text-rose-700")}>
        {items.length}건
      </p>
      {items.length > 0 && (
        <ul className="mt-1.5 space-y-0.5 font-mono text-[10px] text-rose-800 break-all">
          {items.slice(0, 3).map((item) => (
            <li key={item}>{item}</li>
          ))}
          {items.length > 3 && <li>외 {items.length - 3}건</li>}
        </ul>
      )}
    </div>
  );
}

export function LatestExternalReconReport({
  report,
}: {
  readonly report: ExternalGroundTruthReport;
}) {
  const isMatched = report.status === "MATCHED";
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-sm font-bold text-slate-900">
          방금 실행한 2계층 대사 결과 ({report.businessDate})
        </h3>
        <span
          className={cn(
            "inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-bold",
            isMatched
              ? "bg-emerald-50 text-emerald-700 border border-emerald-200"
              : "bg-rose-50 text-rose-700 border border-rose-200"
          )}
        >
          {isMatched ? <CheckCircle2 className="h-3.5 w-3.5" /> : <AlertTriangle className="h-3.5 w-3.5" />}
          {report.status} ({report.reasonCodes.join(", ")})
        </span>
      </div>

      <div className="grid grid-cols-2 md:grid-cols-6 gap-2.5 text-xs">
        <DiffCountCard label="내부 누락 주문" items={report.missingInSettlebookOrders} />
        <DiffCountCard label="내부 잉여 주문" items={report.extraInSettlebookOrders} />
        <DiffCountCard label="플랫폼 단가 차이" items={report.platformAmountDriftOrders} />
        <DiffCountCard label="ERP 누락 전표" items={report.missingInExternalErpVouchers} />
        <DiffCountCard label="ERP 고아 전표" items={report.orphanInExternalErpVouchers} />
        <DiffCountCard label="ERP 금액 차이" items={report.erpAmountDriftVouchers} />
      </div>
    </section>
  );
}

export function ExternalReconHistoryTable({
  history,
}: {
  readonly history: readonly ExternalReconciliationDiffView[];
}) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
      <h3 className="text-sm font-bold text-slate-900 mb-4">2계층 외부 차집합 영속 감사 이력 (최근 50건)</h3>
      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
              <th className="py-2.5 pr-3">영업일</th>
              <th className="py-2.5 pr-3">판정</th>
              <th className="py-2.5 pr-3">원인 코드</th>
              <th className="py-2.5 pr-3 text-right">주문(외부/내부)</th>
              <th className="py-2.5 pr-3 text-right">ERP(외부/내부)</th>
              <th className="py-2.5 pr-3 text-right">플랫폼 차집합(누락/잉여/단가)</th>
              <th className="py-2.5 pr-3 text-right">ERP 차집합(누락/고아/금액)</th>
              <th className="py-2.5 pr-3">실행자</th>
              <th className="py-2.5">실행 시각</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-xs">
            {history.length === 0 ? (
              <tr>
                <td colSpan={9} className="py-10 text-center text-slate-400">
                  저장된 2계층 외부 정본 대사 감사 이력이 없습니다.
                </td>
              </tr>
            ) : (
              history.map((row) => (
                <tr key={row.id} className="hover:bg-slate-50/70">
                  <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{row.businessDate}</td>
                  <td className="py-3 pr-3">
                    <span
                      className={cn(
                        "inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                        row.status === "MATCHED" ? "bg-emerald-100 text-emerald-700" : "bg-rose-100 text-rose-700"
                      )}
                    >
                      {row.status}
                    </span>
                  </td>
                  <td className="py-3 pr-3 font-mono text-[11px] text-slate-600">{row.reasonCodes.join(", ")}</td>
                  <td className="py-3 pr-3 text-right tabular-nums">
                    {row.externalPlatformOrderCount} / {row.internalOrderCount}
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums">
                    {row.externalErpVoucherCount} / {row.internalSentVoucherCount}
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums">
                    {row.missingInSettlebookCount} / {row.extraInSettlebookCount} / {row.platformAmountDriftCount}
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums">
                    {row.missingInErpCount} / {row.orphanInErpCount} / {row.erpAmountDriftCount}
                  </td>
                  <td className="py-3 pr-3 text-[11px] text-slate-600">{row.executedByEmail}</td>
                  <td className="py-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(row.executedAt)}</td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </section>
  );
}
