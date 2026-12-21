// ---
// title: frontend/src/app/vouchers/page.tsx
// description: '외부 회계 전표 발행 이력, 일별 매장 합산 전표 생성, Resilience4j 회로 차단기 실시간 관측 및 단건·일괄 재전송 페이지'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] 외부 회계 전사적 자원 관리 시스템 장애 시 Resilience4j 회로 차단기 상태 전환(CLOSED/OPEN/HALF_OPEN)과
//   실패·보관 전표의 멱등 재전송 복구 과정을 운영자가 실시간으로 제어·추적하고, DAILY_STORE_BATCH 규칙에서
//   미전표 원본 분개를 일별·매장별 단일 전표로 합산 발행해야 한다.
// [동작] /api/v1/vouchers와 /api/v1/vouchers/circuit-breaker를 AbortController·요청 순번으로 보호해 병렬 조회하고,
//   상태 필터링·단건/일괄 재전송 상호 잠금과 POST /api/v1/vouchers/generate-daily-batch 호출을 제공한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 배포 전표 전송·재전송 시나리오로 검증한다. Vitest 회귀 테스트 src/app/vouchers/page.test.tsx도 실행한다.
// [한계] 전표 목록 조회는 백엔드 정책에 따라 최신 200건까지 반환한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Layers, Lock, RefreshCw, RotateCcw, ShieldAlert, ShieldCheck } from "lucide-react";
import { apiClient, CircuitBreakerStatus, VoucherView } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { PageContextGuide } from "@/components/page-context-guide";
import { VOUCHERS_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { cn, formatKrw, formatKstDateTime, todayKstIso } from "@/lib/format";

const STATUS_FILTERS = [
  { value: "", label: "전체" },
  { value: "SENT", label: "전송 완료 (SENT)" },
  { value: "PENDING", label: "대기 (PENDING)" },
  { value: "FAILED", label: "실패 (FAILED)" },
  { value: "DEAD_LETTER", label: "격리 보관 (DEAD_LETTER)" },
];

export default function VouchersPage() {
  const { session, canWrite, notify } = useAuth();
  const [filter, setFilter] = useState("");
  const [vouchers, setVouchers] = useState<VoucherView[]>([]);
  const [cb, setCb] = useState<CircuitBreakerStatus | null>(null);
  const [loading, setLoading] = useState(false);
  const [replayingId, setReplayingId] = useState<string | null>(null);
  const [replayingBatch, setReplayingBatch] = useState(false);
  const [batchDate, setBatchDate] = useState(() => todayKstIso());
  const [generatingBatch, setGeneratingBatch] = useState(false);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const abortControllerRef = useRef<AbortController | null>(null);
  const requestSeqRef = useRef(0);
  const userId = session?.userId ?? null;

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  const load = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token) return;
    abortControllerRef.current?.abort();
    const controller = new AbortController();
    abortControllerRef.current = controller;
    const seq = ++requestSeqRef.current;
    setLoading(true);
    try {
      const [list, status] = await Promise.all([
        apiClient.listVouchers(token, filter || undefined, controller.signal),
        apiClient.circuitBreakerStatus(token, controller.signal),
      ]);
      if (controller.signal.aborted || seq !== requestSeqRef.current) return;
      setVouchers(list);
      setCb(status);
    } catch (err) {
      if (controller.signal.aborted || seq !== requestSeqRef.current) return;
      notify("error", err instanceof Error ? err.message : "전표 목록 조회에 실패했습니다.");
    } finally {
      if (seq === requestSeqRef.current) {
        setLoading(false);
      }
    }
  }, [filter, notify]);

  useEffect(() => {
    if (!userId) return;
    void load();
    return () => {
      abortControllerRef.current?.abort();
    };
  }, [userId, load]);

  const replayBusy = replayingBatch || replayingId !== null || generatingBatch;

  async function handleGenerateDailyBatch() {
    if (!session || !canWrite || replayBusy || !batchDate) return;
    setGeneratingBatch(true);
    try {
      const result = await apiClient.generateDailyBatchVouchers(session.accessToken, batchDate);
      if (result.batchesCreated > 0) {
        notify(
          "success",
          `${result.businessDate} 일별 합산 전표 ${result.batchesCreated}건 생성 (분개 ${result.entriesConsolidated}건 통합)`
        );
      } else {
        notify("info", `${result.businessDate} 기준 합산할 미전표 원본 분개가 없습니다.`);
      }
      await load();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "일별 합산 전표 생성에 실패했습니다.");
    } finally {
      setGeneratingBatch(false);
    }
  }

  async function handleReplayOne(voucherId: string) {
    if (!session || !canWrite || replayBusy) return;
    setReplayingId(voucherId);
    try {
      await apiClient.replayVoucher(session.accessToken, voucherId);
      notify("success", "단건 회계 전표 재전송 요청을 완료했습니다.");
      await load();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "단건 재전송에 실패했습니다.");
    } finally {
      setReplayingId(null);
    }
  }

  async function handleReplayBatch() {
    if (!session || !canWrite || replayBusy) return;
    setReplayingBatch(true);
    try {
      const outcomes = await apiClient.replayFailedVouchers(session.accessToken);
      notify("success", `미전송·실패·보관 전표 ${outcomes.length}건 일괄 재전송을 완료했습니다.`);
      await load();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "일괄 재전송에 실패했습니다.");
    } finally {
      setReplayingBatch(false);
    }
  }

  return (
    <div className="space-y-6">
      <PageContextGuide guide={VOUCHERS_CONTEXT_GUIDE} />

      {/* Circuit Breaker Telemetry Card */}
      <section
        className={cn(
          "rounded-2xl border p-5 shadow-xs flex flex-wrap items-center justify-between gap-4",
          cb?.state === "CLOSED"
            ? "bg-emerald-50/60 border-emerald-200"
            : "bg-amber-50/70 border-amber-200"
        )}
      >
        <div className="flex items-center gap-3.5">
          <div
            className={cn(
              "h-11 w-11 rounded-2xl flex items-center justify-center",
              cb?.state === "CLOSED" ? "bg-emerald-100 text-emerald-700" : "bg-amber-100 text-amber-700"
            )}
          >
            {cb?.state === "CLOSED" ? (
              <ShieldCheck className="h-6 w-6" />
            ) : (
              <ShieldAlert className="h-6 w-6" />
            )}
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-bold text-slate-900">
                Resilience4j 회로 차단기 ({cb?.name ?? "accounting-erp"})
              </h2>
              <span
                className={cn(
                  "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                  cb?.state === "CLOSED" ? "bg-emerald-600 text-white" : "bg-amber-600 text-white"
                )}
              >
                {cb?.state ?? "LOADING"}
              </span>
            </div>
            <p className="text-xs text-slate-600 mt-1 tabular-nums">
              성공 {cb?.successfulCalls ?? 0}건 · 실패 {cb?.failedCalls ?? 0}건 · 즉시 차단{" "}
              {cb?.notPermittedCalls ?? 0}건 · 실패율{" "}
              {cb && cb.failureRate >= 0 ? `${cb.failureRate.toFixed(1)}%` : "측정 대기"}
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            disabled={!canWrite || replayBusy}
            onClick={() => void handleReplayBatch()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-4 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-40 transition cursor-pointer"
          >
            {canWrite ? <RotateCcw className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
            {replayingBatch ? "재전송 중..." : "실패·보관 일괄 재전송"}
          </button>
          <button
            type="button"
            onClick={() => void load()}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
            갱신
          </button>
        </div>
      </section>

      {/* Daily Store Batch Voucher Consolidation Bar */}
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
              onChange={(e) => setBatchDate(e.target.value)}
              className="rounded-xl border border-slate-200 bg-white px-3 py-1.5 text-xs font-mono text-slate-800"
            />
          </label>
          <button
            type="button"
            disabled={!canWrite || replayBusy || !batchDate}
            onClick={() => void handleGenerateDailyBatch()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
          >
            {canWrite ? <Layers className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
            {generatingBatch ? "합산 생성 중..." : "일별 합산 전표 생성"}
          </button>
        </div>
      </section>

      {/* Filter Pills & Voucher Table */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap gap-1.5">
            {STATUS_FILTERS.map((item) => (
              <button
                key={item.value}
                type="button"
                aria-pressed={filter === item.value}
                onClick={() => setFilter(item.value)}
                className={cn(
                  "rounded-xl px-3 py-1.5 text-xs font-semibold transition cursor-pointer",
                  filter === item.value
                    ? "bg-indigo-600 text-white"
                    : "bg-slate-100 text-slate-600 hover:bg-slate-200"
                )}
              >
                {item.label}
              </button>
            ))}
          </div>
          <span className="text-xs font-semibold text-slate-500">{vouchers.length}건</span>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2.5 pr-3">영업일</th>
                <th className="py-2.5 pr-3">상태</th>
                <th className="py-2.5 pr-3">유형</th>
                <th className="py-2.5 pr-3 text-right">전표 금액</th>
                <th className="py-2.5 pr-3">외부 회계 전표 번호</th>
                <th className="py-2.5 pr-3">멱등 키</th>
                <th className="py-2.5 pr-3 text-right">시도</th>
                <th className="py-2.5 pr-3">전송 시각 / 오류</th>
                <th className="py-2.5 text-right">조치</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-xs">
              {vouchers.length === 0 ? (
                <tr>
                  <td colSpan={9} className="py-10 text-center text-slate-400">
                    표시할 회계 전표가 없습니다.
                  </td>
                </tr>
              ) : (
                vouchers.map((v) => (
                  <tr key={v.id} className="hover:bg-slate-50/80">
                    <td className="py-3 pr-3 font-mono text-slate-600">{v.businessDate}</td>
                    <td className="py-3 pr-3">
                      <span
                        className={cn(
                          "inline-flex rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                          v.status === "SENT" && "bg-emerald-100 text-emerald-700",
                          v.status === "PENDING" && "bg-indigo-100 text-indigo-700",
                          v.status === "FAILED" && "bg-amber-100 text-amber-800",
                          v.status === "DEAD_LETTER" && "bg-rose-100 text-rose-700"
                        )}
                      >
                        {v.status}
                      </span>
                    </td>
                    <td className="py-3 pr-3 font-semibold text-slate-700">{v.entryType}</td>
                    <td className="py-3 pr-3 text-right tabular-nums font-bold text-slate-900">
                      {formatKrw(v.totalAmountKrw)}
                    </td>
                    <td className="py-3 pr-3 font-mono text-indigo-700 font-semibold">
                      {v.externalVoucherNo ?? "-"}
                    </td>
                    <td className="py-3 pr-3 font-mono text-[11px] text-slate-500 max-w-[200px] truncate">
                      {v.idempotencyKey}
                    </td>
                    <td className="py-3 pr-3 text-right tabular-nums text-slate-600">{v.attemptCount}</td>
                    <td className="py-3 pr-3 max-w-[240px] truncate">
                      {v.lastError ? (
                        <span className="text-rose-600 text-[11px]" title={v.lastError}>
                          {v.lastError}
                        </span>
                      ) : (
                        <span className="font-mono text-[11px] text-slate-500">
                          {formatKstDateTime(v.sentAt)}
                        </span>
                      )}
                    </td>
                    <td className="py-3 text-right">
                      {v.status !== "SENT" ? (
                        <button
                          type="button"
                          disabled={!canWrite || replayBusy}
                          onClick={() => void handleReplayOne(v.id)}
                          className="inline-flex items-center gap-1 rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-1 text-[11px] font-semibold text-indigo-700 hover:bg-indigo-100 disabled:opacity-40 cursor-pointer"
                        >
                          <RotateCcw className="h-3 w-3" />
                          재전송
                        </button>
                      ) : (
                        <span className="text-[11px] text-slate-400">완료</span>
                      )}
                    </td>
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
