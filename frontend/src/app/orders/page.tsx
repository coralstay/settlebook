// ---
// title: frontend/src/app/orders/page.tsx
// description: '배달 주문 필터 검색, 주문-원장-회계 전표 1:1 상세 추적 및 부분 환불 실행 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-22'
// ---
// [왜] 운영자가 특정 배달 주문 번호·점포·플랫폼·상태로 개별 주문을 검색하고, 해당 주문에 연결된
//   복식부기 원장과 ERP 전표를 1:1로 대조한 뒤 개방 영업일에 부분 환불을 멱등 실행할 수 있어야 한다.
// [동작] GET /api/v1/orders로 주문 목록을 조회하고, 행 선택 시 GET /api/v1/orders/{orderId}로 원장·전표·잔여 환불 가능액을
//   표시하며, 쓰기 권한 사용자가 POST /api/v1/orders/{orderId}/partial-refund를 실행하면 상세와 목록을 즉시 갱신한다.
// [확인] src/app/orders/page.test.tsx(Vitest), e2e/auth-and-navigation.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 단일 검색 결과는 백엔드 상한 200건 제한을 따른다.

"use client";

import { useCallback, useEffect, useState } from "react";
import { Receipt, RefreshCw, Search } from "lucide-react";
import { apiClient, OrderDetailView, OrderSummaryView, StoreView } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { OrderDetailPanel, OrderStatusBadge } from "@/components/orders/order-detail-panel";
import { PageContextGuide } from "@/components/page-context-guide";
import { ORDERS_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { useTenantExperimentSlot } from "@/hooks/use-tenant-experiment-slot";
import { cn, formatKrw, formatKstDateTime, monthStartKstIso, todayKstIso } from "@/lib/format";
import { useStableAccessToken } from "@/lib/use-stable-access-token";

export default function OrdersPage() {
  const { session, canWrite, notify } = useAuth();
  const {
    variant: refundGuidanceVariant,
    isTreatment: showRefundGuidanceTreatment,
    observeVisibility: observeRefundGuidanceSlot,
  } = useTenantExperimentSlot("orders_refund_guidance", "control");
  const [from, setFrom] = useState(monthStartKstIso());
  const [to, setTo] = useState(todayKstIso());
  const [storeId, setStoreId] = useState("");
  const [platformCode, setPlatformCode] = useState("");
  const [statusFilter, setStatusFilter] = useState("");
  const [queryText, setQueryText] = useState("");

  const [stores, setStores] = useState<StoreView[]>([]);
  const [orders, setOrders] = useState<OrderSummaryView[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [detail, setDetail] = useState<OrderDetailView | null>(null);
  const [loading, setLoading] = useState(false);
  const [loadingDetail, setLoadingDetail] = useState(false);

  const [refundDate, setRefundDate] = useState(todayKstIso());
  const [refundAmount, setRefundAmount] = useState("5000");
  const [refundReason, setRefundReason] = useState("");
  const [refundIdemKey, setRefundIdemKey] = useState(`pref-${todayKstIso()}-01`);
  const [submittingRefund, setSubmittingRefund] = useState(false);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const userId = session?.userId ?? null;

  const fetchOrders = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token) return;
    if (from && to && from > to) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    setLoading(true);
    try {
      const list = await apiClient.listOrders(token, {
        ...(from ? { from } : {}),
        ...(to ? { to } : {}),
        ...(storeId ? { storeId } : {}),
        ...(platformCode ? { platformCode } : {}),
        ...(statusFilter ? { status: statusFilter } : {}),
        ...(queryText.trim() ? { query: queryText.trim() } : {}),
        limit: 100,
      });
      setOrders(list);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "주문 목록 조회에 실패했습니다.");
    } finally {
      setLoading(false);
    }
  }, [accessTokenRef, from, to, storeId, platformCode, statusFilter, queryText, notify]);

  useEffect(() => {
    if (!userId) return;
    if (from && to && from > to) return;
    const token = accessTokenRef.current;
    if (!token) return;
    let cancelled = false;
    void Promise.all([
      apiClient.listStores(token),
      apiClient.listOrders(token, { from, to, limit: 100 }),
    ])
      .then(([storeList, orderList]) => {
        if (cancelled) return;
        setStores(storeList);
        setOrders(orderList);
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          notify("error", err instanceof Error ? err.message : "주문 데이터 조회에 실패했습니다.");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [accessTokenRef, userId, from, to, notify]);

  async function handleSelectOrder(orderId: string) {
    const token = accessTokenRef.current;
    if (!token) return;
    setSelectedId(orderId);
    setLoadingDetail(true);
    try {
      const d = await apiClient.getOrderDetail(token, orderId);
      setDetail(d);
      setRefundIdemKey(`pref-${d.order.externalOrderId.slice(-12)}-${d.ledgerEntries.length + 1}`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "주문 상세 조회에 실패했습니다.");
    } finally {
      setLoadingDetail(false);
    }
  }

  async function handlePartialRefund() {
    if (!session || !canWrite || !detail) return;
    const parsedAmount = Number(refundAmount);
    if (!Number.isFinite(parsedAmount) || parsedAmount <= 0) {
      notify("error", "부분 환불 금액(원)은 1원 이상이어야 합니다.");
      return;
    }
    if (!refundReason.trim() || !refundIdemKey.trim()) {
      notify("error", "부분 환불 사유와 멱등 키를 모두 입력해야 합니다.");
      return;
    }
    setSubmittingRefund(true);
    try {
      const res = await apiClient.createPartialRefund(session.accessToken, detail.order.id, {
        businessDate: refundDate,
        refundAmountKrw: Math.trunc(parsedAmount),
        reason: refundReason.trim(),
        idempotencyKey: refundIdemKey.trim(),
      });
      notify(
        "success",
        res.duplicateIgnored
          ? `동일 멱등 키의 기존 부분 환불 결과를 반환했습니다 (${formatKrw(res.refundAmountKrw)}).`
          : `부분 환불 ${formatKrw(res.refundAmountKrw)} 처리 완료 (잔여 환불 가능액 ${formatKrw(res.remainingRefundableKrw)}).`
      );
      setRefundReason("");
      await Promise.all([handleSelectOrder(detail.order.id), fetchOrders()]);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "부분 환불 실행에 실패했습니다.");
    } finally {
      setSubmittingRefund(false);
    }
  }

  return (
    <div className="space-y-6">
      <PageContextGuide guide={ORDERS_CONTEXT_GUIDE} />

      {showRefundGuidanceTreatment && (
        <section
          ref={observeRefundGuidanceSlot}
          data-testid="orders-refund-ab-slot"
          data-track-section="orders-refund-ab-slot"
          className="rounded-2xl border border-emerald-200 bg-emerald-50/70 px-4 py-3 text-xs text-emerald-950 flex flex-wrap items-center justify-between gap-2"
        >
          <span>
            <strong>부분 환불 안전 체크리스트 ({refundGuidanceVariant})</strong>: 마감되지 않은 영업일과 고유
            멱등 키를 확인하면 부분 환불 역분개와 ERP 전표가 1회만 발행됩니다.
          </span>
          <span className="font-mono text-[11px] text-emerald-800">OpenFeature A/B · orders_refund_guidance</span>
        </section>
      )}

      {/* Search Filter Bar */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs space-y-3">
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-6 gap-3 items-end">
          <div>
            <label htmlFor="orders-from" className="block text-[11px] font-semibold text-slate-500 mb-1">시작 영업일</label>
            <input
              id="orders-from"
              type="date"
              value={from}
              onChange={(e) => setFrom(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="orders-to" className="block text-[11px] font-semibold text-slate-500 mb-1">종료 영업일</label>
            <input
              id="orders-to"
              type="date"
              value={to}
              onChange={(e) => setTo(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="orders-store" className="block text-[11px] font-semibold text-slate-500 mb-1">매장</label>
            <select
              id="orders-store"
              value={storeId}
              onChange={(e) => setStoreId(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
            >
              <option value="">전체 매장</option>
              {stores.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name} ({s.storeCode})
                </option>
              ))}
            </select>
          </div>
          <div>
            <label htmlFor="orders-platform" className="block text-[11px] font-semibold text-slate-500 mb-1">플랫폼</label>
            <select
              id="orders-platform"
              value={platformCode}
              onChange={(e) => setPlatformCode(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
            >
              <option value="">전체 플랫폼</option>
              <option value="BAEMIN_SIM">BAEMIN_SIM</option>
              <option value="COUPANG_EATS_SIM">COUPANG_EATS_SIM</option>
              <option value="YOGIYO_SIM">YOGIYO_SIM</option>
            </select>
          </div>
          <div>
            <label htmlFor="orders-status" className="block text-[11px] font-semibold text-slate-500 mb-1">주문 상태</label>
            <select
              id="orders-status"
              value={statusFilter}
              onChange={(e) => setStatusFilter(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
            >
              <option value="">전체 상태</option>
              <option value="COMPLETED">COMPLETED</option>
              <option value="PARTIALLY_CANCELLED">PARTIALLY_CANCELLED</option>
              <option value="CANCELLED">CANCELLED</option>
            </select>
          </div>
          <div>
            <label htmlFor="orders-query" className="block text-[11px] font-semibold text-slate-500 mb-1">외부 주문번호 검색</label>
            <input
              id="orders-query"
              type="text"
              placeholder="예: BM-ORD-1001"
              value={queryText}
              onChange={(e) => setQueryText(e.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
        </div>
        <div className="flex items-center justify-between gap-3">
          <p className="text-[11px] text-slate-500">
            주문 행을 클릭하면 연결된 복식부기 원장·ERP 전표 1:1 명세와 부분 환불 패널이 열립니다.
          </p>
          <button
            type="button"
            onClick={() => void fetchOrders()}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 cursor-pointer"
          >
            {loading ? <RefreshCw className="h-3.5 w-3.5 animate-spin" /> : <Search className="h-3.5 w-3.5" />}
            주문 검색
          </button>
        </div>
      </section>

      {/* Orders List Table */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
        <div className="flex items-center justify-between mb-4">
          <div className="flex items-center gap-2">
            <Receipt className="h-4 w-4 text-indigo-600" />
            <h2 className="text-sm font-bold text-slate-900">정규화 배달 주문 목록</h2>
          </div>
          <span className="text-xs font-semibold text-slate-500">{orders.length}건</span>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2.5 pr-3">영업일</th>
                <th className="py-2.5 pr-3">외부 주문번호</th>
                <th className="py-2.5 pr-3">매장</th>
                <th className="py-2.5 pr-3">플랫폼</th>
                <th className="py-2.5 pr-3">상태</th>
                <th className="py-2.5 pr-3 text-right">총매출</th>
                <th className="py-2.5 pr-3 text-right">배달비</th>
                <th className="py-2.5 pr-3 text-right">순결제액</th>
                <th className="py-2.5">주문 시각</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-xs">
              {orders.length === 0 ? (
                <tr>
                  <td colSpan={9} className="py-10 text-center text-slate-400">
                    조건에 해당하는 배달 주문이 없습니다.
                  </td>
                </tr>
              ) : (
                orders.map((o) => (
                  <tr
                    key={o.id}
                    onClick={() => void handleSelectOrder(o.id)}
                    className={cn(
                      "cursor-pointer transition",
                      selectedId === o.id ? "bg-indigo-50/70" : "hover:bg-slate-50/80"
                    )}
                  >
                    <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{o.businessDate}</td>
                    <td className="py-3 pr-3 font-mono font-semibold text-indigo-700">{o.externalOrderId}</td>
                    <td className="py-3 pr-3 text-slate-700">{o.storeName}</td>
                    <td className="py-3 pr-3 font-mono text-[11px] text-slate-600">{o.platformCode}</td>
                    <td className="py-3 pr-3">
                      <OrderStatusBadge status={o.orderStatus} />
                    </td>
                    <td className="py-3 pr-3 text-right tabular-nums">{formatKrw(o.grossAmountKrw)}</td>
                    <td className="py-3 pr-3 text-right tabular-nums text-slate-500">{formatKrw(o.deliveryFeeKrw)}</td>
                    <td className="py-3 pr-3 text-right tabular-nums font-bold text-slate-900">
                      {formatKrw(o.netPaymentKrw)}
                    </td>
                    <td className="py-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(o.orderedAt)}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>

      {/* 1:1 Order Drill-Down & Partial Refund */}
      {loadingDetail && (
        <section className="bg-white rounded-2xl border border-slate-200/80 p-6 text-center text-xs text-slate-500">
          주문 1:1 상세 원장·전표 내역을 불러오는 중...
        </section>
      )}

      {detail && !loadingDetail && (
        <OrderDetailPanel
          detail={detail}
          canWrite={canWrite}
          refundDate={refundDate}
          refundAmount={refundAmount}
          refundIdemKey={refundIdemKey}
          refundReason={refundReason}
          submittingRefund={submittingRefund}
          onRefundDateChange={setRefundDate}
          onRefundAmountChange={setRefundAmount}
          onRefundIdemKeyChange={setRefundIdemKey}
          onRefundReasonChange={setRefundReason}
          onSubmitPartialRefund={handlePartialRefund}
        />
      )}
    </div>
  );
}
