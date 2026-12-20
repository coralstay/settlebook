// ---
// title: frontend/src/components/reconciliation/external-recon-panel.tsx
// description: '2계층 외부 정본 대사 실행(플랫폼 정산서·외부 ERP 키 단위 차집합) 및 불변 영속 감사 이력 패널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] 1계층 합계 대사만으로는 플랫폼 웹훅 누락, 외부 ERP 고아 전표, +X/-X 상쇄 착시를 탐지할 수 없으므로
//   운영자가 콘솔에서 직접 2계층 외부 정본 대사를 실행하고 영속 차집합 이력을 검토할 수 있어야 한다.
// [동작] POST /api/v1/reconciliations/verify-external로 6종 차집합 결과를 실시간 표시하고,
//   GET /api/v1/reconciliations/external-history로 최근 50건의 불변 감사 기록을 표로 렌더링한다.
// [확인] src/app/reconciliation/page.test.tsx 및 npm run typecheck / npm run lint / npm run build로 검증한다.
// [한계] 플랫폼 정산서 JSON 배열 직접 입력을 지원하며 대용량 CSV 정산서 업로드는 후속 확장 대상이다.

"use client";

import { useCallback, useEffect, useState } from "react";
import { AlertTriangle, CheckCircle2, FileSearch, Lock, Play, RefreshCw } from "lucide-react";
import {
  apiClient,
  ExternalGroundTruthReport,
  ExternalPlatformOrderItem,
  ExternalReconciliationDiffView,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { cn, formatKstDateTime, todayKstIso } from "@/lib/format";

const SAMPLE_EXTERNAL_ORDERS_JSON = JSON.stringify(
  [
    { platformCode: "BAEMIN_SIM", externalOrderId: "ORD-SAMPLE-001", netPaymentKrw: 30000 },
  ],
  null,
  2
);

export function ExternalReconPanel() {
  const { session, canWrite, notify } = useAuth();
  const [businessDate, setBusinessDate] = useState(todayKstIso());
  const [ordersJson, setOrdersJson] = useState("[]");
  const [latestReport, setLatestReport] = useState<ExternalGroundTruthReport | null>(null);
  const [history, setHistory] = useState<ExternalReconciliationDiffView[]>([]);
  const [loading, setLoading] = useState(false);
  const [running, setRunning] = useState(false);

  const loadHistory = useCallback(async () => {
    if (!session) return;
    setLoading(true);
    try {
      setHistory(await apiClient.listExternalReconciliations(session.accessToken));
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "외부 정본 대사 이력 조회에 실패했습니다.");
    } finally {
      setLoading(false);
    }
  }, [session, notify]);

  useEffect(() => {
    if (!session) return;
    let cancelled = false;
    void apiClient
      .listExternalReconciliations(session.accessToken)
      .then((data) => {
        if (!cancelled) setHistory(data);
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          notify("error", err instanceof Error ? err.message : "외부 정본 대사 이력 조회에 실패했습니다.");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [session, notify]);

  async function handleVerify() {
    if (!session || !canWrite) return;
    let parsed: unknown;
    try {
      parsed = JSON.parse(ordersJson);
    } catch {
      notify("error", "외부 플랫폼 정산서 JSON 형식이 올바르지 않습니다.");
      return;
    }
    if (!Array.isArray(parsed)) {
      notify("error", "외부 플랫폼 정산서는 JSON 배열([])이어야 합니다.");
      return;
    }
    const items = parsed as ExternalPlatformOrderItem[];
    setRunning(true);
    try {
      const report = await apiClient.verifyExternalReconciliation(session.accessToken, businessDate, items);
      setLatestReport(report);
      notify(
        report.status === "MATCHED" ? "success" : "error",
        `${report.businessDate} 2계층 외부 정본 대사: ${report.status} (${report.reasonCodes.join(", ")})`
      );
      await loadHistory();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "2계층 외부 정본 대사 실행에 실패했습니다.");
    } finally {
      setRunning(false);
    }
  }

  return (
    <div className="space-y-6">
      <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <FileSearch className="h-4 w-4 text-indigo-600" />
            <h2 className="text-sm font-bold text-slate-900">2계층 외부 정본 대사 실행 (플랫폼 정산서 · 외부 ERP 키 대조)</h2>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => setOrdersJson("[]")}
              className="rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 cursor-pointer"
            >
              ERP 축만 대조 ([])
            </button>
            <button
              type="button"
              onClick={() => setOrdersJson(SAMPLE_EXTERNAL_ORDERS_JSON)}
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
              value={businessDate}
              onChange={(e) => setBusinessDate(e.target.value)}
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
              value={ordersJson}
              onChange={(e) => setOrdersJson(e.target.value)}
              className="w-full rounded-xl border border-slate-200 p-3 font-mono text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
            />
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <button
            type="button"
            disabled={!canWrite || running}
            onClick={() => void handleVerify()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
          >
            {canWrite ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
            {running ? "외부 정본 대조 중..." : "2계층 외부 정본 대사 실행"}
          </button>
          <button
            type="button"
            onClick={() => void loadHistory()}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
            감사 이력 갱신
          </button>
        </div>
      </section>

      {latestReport && (
        <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-sm font-bold text-slate-900">
              방금 실행한 2계층 대사 결과 ({latestReport.businessDate})
            </h3>
            <span
              className={cn(
                "inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-bold",
                latestReport.status === "MATCHED"
                  ? "bg-emerald-50 text-emerald-700 border border-emerald-200"
                  : "bg-rose-50 text-rose-700 border border-rose-200"
              )}
            >
              {latestReport.status === "MATCHED" ? (
                <CheckCircle2 className="h-3.5 w-3.5" />
              ) : (
                <AlertTriangle className="h-3.5 w-3.5" />
              )}
              {latestReport.status} ({latestReport.reasonCodes.join(", ")})
            </span>
          </div>

          <div className="grid grid-cols-2 md:grid-cols-6 gap-2.5 text-xs">
            <DiffCountCard label="내부 누락 주문" count={latestReport.missingInSettlebookOrders.length} items={latestReport.missingInSettlebookOrders} />
            <DiffCountCard label="내부 잉여 주문" count={latestReport.extraInSettlebookOrders.length} items={latestReport.extraInSettlebookOrders} />
            <DiffCountCard label="플랫폼 단가 차이" count={latestReport.platformAmountDriftOrders.length} items={latestReport.platformAmountDriftOrders} />
            <DiffCountCard label="ERP 누락 전표" count={latestReport.missingInExternalErpVouchers.length} items={latestReport.missingInExternalErpVouchers} />
            <DiffCountCard label="ERP 고아 전표" count={latestReport.orphanInExternalErpVouchers.length} items={latestReport.orphanInExternalErpVouchers} />
            <DiffCountCard label="ERP 금액 차이" count={latestReport.erpAmountDriftVouchers.length} items={latestReport.erpAmountDriftVouchers} />
          </div>
        </section>
      )}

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
    </div>
  );
}

function DiffCountCard({ label, count, items }: { label: string; count: number; items: string[] }) {
  return (
    <div
      className={cn(
        "rounded-xl border p-3",
        count === 0 ? "border-emerald-200 bg-emerald-50/40" : "border-rose-200 bg-rose-50/60"
      )}
    >
      <p className="text-[11px] font-semibold text-slate-600">{label}</p>
      <p className={cn("mt-1 text-lg font-bold tabular-nums", count === 0 ? "text-emerald-700" : "text-rose-700")}>
        {count}건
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
