// ---
// title: frontend/src/app/page.tsx
// description: '핵심 정산 KPI, Recharts 일별·플랫폼별 매출·비용 차트, 대사·회로 차단기 실시간 현황을 보여주는 통합 대시보드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 경영진과 재무 운영자가 로그인 직후 당월 매출·수수료·순정산액, 플랫폼별 비중,
//   최근 3자 대사 일치 여부, 외부 회계 회로 차단기 건전성을 한 화면에서 즉시 파악해야 한다.
// [동작] 일별 정산 집계, 최근 복식부기 원장, 3자 대사 이력, 회로 차단기 상태, 점포 목록을
//   Promise.all로 병렬 조회해 KPI 카드, Recharts BarChart, 최근 원장 피드로 시각화한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 배포 대시보드 검증으로 확인한다.
// [한계] 차트 집계 기간은 당월 1일부터 오늘(Asia/Seoul 기준)로 고정되며 실시간 웹소켓 푸시 대신 수동 새로고침을 사용한다.

"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useState } from "react";
import {
  ArrowRight,
  BookOpen,
  CheckCircle2,
  FlaskConical,
  RefreshCw,
  Scale,
  ShieldAlert,
  ShieldCheck,
  Store,
  TrendingUp,
  Wallet,
} from "lucide-react";
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import {
  apiClient,
  CircuitBreakerStatus,
  DailySettlementView,
  LedgerEntryView,
  ReconciliationRunView,
  StoreView,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { cn, formatCompactKrw, formatKrw, monthStartKstIso, todayKstIso } from "@/lib/format";

export default function OverviewPage() {
  const { session, notify } = useAuth();
  const [loading, setLoading] = useState(true);
  const [daily, setDaily] = useState<DailySettlementView[]>([]);
  const [ledgers, setLedgers] = useState<LedgerEntryView[]>([]);
  const [recons, setRecons] = useState<ReconciliationRunView[]>([]);
  const [cb, setCb] = useState<CircuitBreakerStatus | null>(null);
  const [stores, setStores] = useState<StoreView[]>([]);

  const load = useCallback(async () => {
    if (!session) return;
    setLoading(true);
    try {
      const from = monthStartKstIso();
      const to = todayKstIso();
      const [d, l, r, c, s] = await Promise.all([
        apiClient.listDailySettlements(session.accessToken, from, to),
        apiClient.listLedgersKeyset(session.accessToken, from, to, null, null, 6),
        apiClient.listReconciliations(session.accessToken),
        apiClient.circuitBreakerStatus(session.accessToken),
        apiClient.listStores(session.accessToken),
      ]);
      setDaily(d);
      setLedgers(l.items);
      setRecons(r);
      setCb(c);
      setStores(s);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "대시보드 데이터 조회에 실패했습니다.");
    } finally {
      setLoading(false);
    }
  }, [session, notify]);

  useEffect(() => {
    void load();
  }, [load]);

  const kpis = useMemo(() => {
    return daily.reduce(
      (acc, row) => ({
        gross: acc.gross + row.grossSalesKrw,
        fees: acc.fees + row.platformFeeKrw + row.royaltyFeeKrw,
        net: acc.net + row.netSettlementKrw,
        orders: acc.orders + row.orderCount,
        cancels: acc.cancels + row.cancelledCount,
      }),
      { gross: 0, fees: 0, net: 0, orders: 0, cancels: 0 }
    );
  }, [daily]);

  const chartData = useMemo(() => {
    const map = new Map<string, { date: string; 총매출: number; 순정산액: number; 수수료로열티: number }>();
    for (const row of daily) {
      const prev = map.get(row.businessDate) ?? {
        date: row.businessDate.slice(5),
        총매출: 0,
        순정산액: 0,
        수수료로열티: 0,
      };
      prev.총매출 += row.grossSalesKrw;
      prev.순정산액 += row.netSettlementKrw;
      prev.수수료로열티 += row.platformFeeKrw + row.royaltyFeeKrw;
      map.set(row.businessDate, prev);
    }
    return Array.from(map.entries())
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([, v]) => v);
  }, [daily]);

  const platformBreakdown = useMemo(() => {
    const byPlatform = new Map<string, { gross: number; orders: number; fee: number }>();
    for (const row of daily) {
      const cur = byPlatform.get(row.platformCode) ?? { gross: 0, orders: 0, fee: 0 };
      cur.gross += row.grossSalesKrw;
      cur.orders += row.orderCount;
      cur.fee += row.platformFeeKrw;
      byPlatform.set(row.platformCode, cur);
    }
    return Array.from(byPlatform.entries());
  }, [daily]);

  const latestRecon = recons[0] ?? null;

  return (
    <div className="space-y-6">
      {/* Header action strip */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <p className="text-xs font-medium text-slate-500">
            당월 누적 집계 ({monthStartKstIso()} ~ {todayKstIso()}) · 활성 점포 {stores.length}개
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Link
            href="/simulator"
            className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3.5 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition"
          >
            <FlaskConical className="h-3.5 w-3.5 text-indigo-600" />
            배달 주문 시뮬레이션
          </Link>
          <button
            type="button"
            onClick={() => void load()}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 transition cursor-pointer"
          >
            <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
            새로고침
          </button>
        </div>
      </div>

      {/* 4 KPI Cards */}
      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
        <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-500">당월 배달 총매출</span>
            <span className="h-8 w-8 rounded-xl bg-indigo-50 flex items-center justify-center">
              <TrendingUp className="h-4 w-4 text-indigo-600" />
            </span>
          </div>
          <p className="mt-3 text-2xl font-bold text-slate-900 tabular-nums">{formatKrw(kpis.gross)}</p>
          <p className="mt-1.5 text-xs text-slate-500 tabular-nums">
            완료 {kpis.orders.toLocaleString("ko-KR")}건 · 취소 {kpis.cancels.toLocaleString("ko-KR")}건
          </p>
        </div>

        <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-500">가맹점 순정산 예정액</span>
            <span className="h-8 w-8 rounded-xl bg-emerald-50 flex items-center justify-center">
              <Wallet className="h-4 w-4 text-emerald-600" />
            </span>
          </div>
          <p className="mt-3 text-2xl font-bold text-emerald-700 tabular-nums">{formatKrw(kpis.net)}</p>
          <p className="mt-1.5 text-xs text-slate-500 tabular-nums">
            수수료·로열티 합계 {formatKrw(kpis.fees)}
          </p>
        </div>

        <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-500">최근 3자 차액 대사</span>
            <span
              className={cn(
                "h-8 w-8 rounded-xl flex items-center justify-center",
                latestRecon?.status === "MISMATCHED" ? "bg-rose-50" : "bg-emerald-50"
              )}
            >
              <Scale
                className={cn(
                  "h-4 w-4",
                  latestRecon?.status === "MISMATCHED" ? "text-rose-600" : "text-emerald-600"
                )}
              />
            </span>
          </div>
          <div className="mt-3 flex items-baseline gap-2">
            <p className="text-2xl font-bold text-slate-900 tabular-nums">
              {latestRecon ? formatKrw(latestRecon.discrepancyKrw) : "실행 이력 없음"}
            </p>
            {latestRecon && (
              <span
                className={cn(
                  "rounded-full px-2 py-0.5 text-[10px] font-bold",
                  latestRecon.status === "MATCHED"
                    ? "bg-emerald-100 text-emerald-700"
                    : "bg-rose-100 text-rose-700"
                )}
              >
                {latestRecon.status}
              </span>
            )}
          </div>
          <p className="mt-1.5 text-xs text-slate-500">
            {latestRecon ? `기준 영업일 ${latestRecon.businessDate}` : "3자 대사 탭에서 실행 가능"}
          </p>
        </div>

        <div className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-500">회계 전표 회로 차단기</span>
            <span
              className={cn(
                "h-8 w-8 rounded-xl flex items-center justify-center",
                cb?.state === "CLOSED" ? "bg-emerald-50" : "bg-amber-50"
              )}
            >
              {cb?.state === "CLOSED" ? (
                <ShieldCheck className="h-4 w-4 text-emerald-600" />
              ) : (
                <ShieldAlert className="h-4 w-4 text-amber-600" />
              )}
            </span>
          </div>
          <p
            className={cn(
              "mt-3 text-2xl font-bold tracking-tight",
              cb?.state === "CLOSED" ? "text-emerald-700" : "text-amber-700"
            )}
          >
            {cb?.state ?? "LOADING"}
          </p>
          <p className="mt-1.5 text-xs text-slate-500 tabular-nums">
            성공 {cb?.successfulCalls ?? 0} · 실패 {cb?.failedCalls ?? 0} · 차단 {cb?.notPermittedCalls ?? 0}
          </p>
        </div>
      </div>

      {/* Main Analytics + Platform & Stores Panel */}
      <div className="grid grid-cols-1 xl:grid-cols-12 gap-6">
        <section className="xl:col-span-8 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
          <div className="flex items-center justify-between mb-5">
            <div>
              <h2 className="text-sm font-bold text-slate-900">일별 배달 매출 · 순정산액 추이</h2>
              <p className="text-xs text-slate-500 mt-0.5">
                영업일 기준 총매출, 가맹점 순정산액, 수수료·로열티 합계 비교
              </p>
            </div>
            <Link
              href="/ledgers"
              className="inline-flex items-center gap-1 text-xs font-semibold text-indigo-600 hover:text-indigo-700"
            >
              상세 원장 보기
              <ArrowRight className="h-3.5 w-3.5" />
            </Link>
          </div>

          {chartData.length === 0 ? (
            <div className="h-64 rounded-xl border border-dashed border-slate-200 flex flex-col items-center justify-center text-center p-6">
              <p className="text-sm font-semibold text-slate-700">아직 집계된 주문 데이터가 없습니다</p>
              <p className="text-xs text-slate-500 mt-1">
                외부 시뮬레이터에서 배달 주문 웹훅을 발송하면 실시간으로 원장과 차트가 갱신됩니다.
              </p>
              <Link
                href="/simulator"
                className="mt-4 inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700"
              >
                첫 주문 웹훅 발송하기
                <ArrowRight className="h-3.5 w-3.5" />
              </Link>
            </div>
          ) : (
            <div className="h-72 w-full">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={chartData} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}>
                  <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" vertical={false} />
                  <XAxis dataKey="date" tick={{ fontSize: 11, fill: "#64748b" }} axisLine={false} tickLine={false} />
                  <YAxis
                    tickFormatter={(v: number) => formatCompactKrw(v)}
                    tick={{ fontSize: 11, fill: "#64748b" }}
                    axisLine={false}
                    tickLine={false}
                    width={64}
                  />
                  <Tooltip
                    formatter={(value) => formatKrw(Number(value ?? 0))}
                    contentStyle={{
                      borderRadius: "12px",
                      borderColor: "#e2e8f0",
                      fontSize: "12px",
                    }}
                  />
                  <Legend wrapperStyle={{ fontSize: "12px" }} />
                  <Bar dataKey="총매출" fill="#4f46e5" radius={[6, 6, 0, 0]} maxBarSize={36} />
                  <Bar dataKey="순정산액" fill="#10b981" radius={[6, 6, 0, 0]} maxBarSize={36} />
                  <Bar dataKey="수수료로열티" fill="#f59e0b" radius={[6, 6, 0, 0]} maxBarSize={36} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}
        </section>

        <section className="xl:col-span-4 space-y-6">
          <div className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
            <h2 className="text-sm font-bold text-slate-900 mb-4">배달 플랫폼별 매출 구성</h2>
            {platformBreakdown.length === 0 ? (
              <p className="text-xs text-slate-500">집계 데이터가 없습니다.</p>
            ) : (
              <div className="space-y-3.5">
                {platformBreakdown.map(([code, stat]) => {
                  const pct = kpis.gross > 0 ? Math.round((stat.gross / kpis.gross) * 100) : 0;
                  return (
                    <div key={code} className="space-y-1.5">
                      <div className="flex items-center justify-between text-xs">
                        <span className="font-semibold text-slate-800">{code}</span>
                        <span className="tabular-nums text-slate-600">
                          {formatKrw(stat.gross)} ({pct}%)
                        </span>
                      </div>
                      <div className="h-2 rounded-full bg-slate-100 overflow-hidden">
                        <div
                          className={cn(
                            "h-full rounded-full",
                            code === "BAEMIN_SIM" ? "bg-indigo-600" : "bg-emerald-500"
                          )}
                          style={{ width: `${Math.max(4, pct)}%` }}
                        />
                      </div>
                      <p className="text-[11px] text-slate-400 tabular-nums">
                        주문 {stat.orders}건 · 플랫폼 중개수수료 {formatKrw(stat.fee)}
                      </p>
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          <div className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
            <div className="flex items-center gap-2 mb-3">
              <Store className="h-4 w-4 text-indigo-600" />
              <h2 className="text-sm font-bold text-slate-900">등록 가맹점 ({stores.length})</h2>
            </div>
            <div className="space-y-2">
              {stores.map((store) => (
                <div
                  key={store.id}
                  className="flex items-center justify-between rounded-xl bg-slate-50 border border-slate-100 px-3.5 py-2.5"
                >
                  <div>
                    <p className="text-xs font-semibold text-slate-800">{store.name}</p>
                    <p className="text-[11px] text-slate-500 font-mono">
                      {store.storeCode} · {store.businessNumber}
                    </p>
                  </div>
                  <span className="inline-flex items-center gap-1 rounded-full bg-emerald-50 px-2 py-0.5 text-[10px] font-semibold text-emerald-700">
                    <CheckCircle2 className="h-3 w-3" />
                    {store.status}
                  </span>
                </div>
              ))}
            </div>
          </div>
        </section>
      </div>

      {/* Recent Immutable Double-Entry Ledgers */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
        <div className="flex items-center justify-between mb-4">
          <div className="flex items-center gap-2">
            <BookOpen className="h-4 w-4 text-indigo-600" />
            <h2 className="text-sm font-bold text-slate-900">최근 기입된 불변 복식부기 원장</h2>
          </div>
          <Link
            href="/ledgers"
            className="inline-flex items-center gap-1 text-xs font-semibold text-indigo-600 hover:text-indigo-700"
          >
            전체 원장 · T-계정 보기
            <ArrowRight className="h-3.5 w-3.5" />
          </Link>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500 uppercase">
                <th className="py-2.5 pr-4">영업일</th>
                <th className="py-2.5 pr-4">유형</th>
                <th className="py-2.5 pr-4">적용 규칙</th>
                <th className="py-2.5 pr-4 text-right">차변 합계</th>
                <th className="py-2.5 pr-4 text-right">대변 합계</th>
                <th className="py-2.5">적요</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-xs">
              {ledgers.length === 0 ? (
                <tr>
                  <td colSpan={6} className="py-8 text-center text-slate-400">
                    기입된 원장이 없습니다.
                  </td>
                </tr>
              ) : (
                ledgers.map((entry) => (
                  <tr key={entry.id} className="hover:bg-slate-50/80">
                    <td className="py-3 pr-4 font-mono text-slate-600">{entry.businessDate}</td>
                    <td className="py-3 pr-4">
                      <span
                        className={cn(
                          "inline-flex rounded-full px-2 py-0.5 text-[10px] font-bold",
                          entry.entryType === "REVERSAL"
                            ? "bg-rose-100 text-rose-700"
                            : "bg-indigo-100 text-indigo-700"
                        )}
                      >
                        {entry.entryType}
                      </span>
                    </td>
                    <td className="py-3 pr-4 font-mono text-slate-600">v{entry.ruleVersion}</td>
                    <td className="py-3 pr-4 text-right font-semibold tabular-nums text-slate-900">
                      {formatKrw(entry.totalDebitKrw)}
                    </td>
                    <td className="py-3 pr-4 text-right font-semibold tabular-nums text-slate-900">
                      {formatKrw(entry.totalCreditKrw)}
                    </td>
                    <td className="py-3 text-slate-600 truncate max-w-md">{entry.description}</td>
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
