// ---
// title: frontend/src/app/orders/page.tsx
// description: '배달 주문 필터 검색, 주문-원장-회계 전표 1:1 상세 추적 및 부분 환불 실행 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 운영자가 특정 배달 주문 번호·점포·플랫폼·상태로 개별 주문을 검색하고, 해당 주문에 연결된
//   복식부기 원장과 ERP 전표를 1:1로 대조한 뒤 개방 영업일에 부분 환불을 멱등 실행할 수 있어야 한다.
// [동작] useOrdersConsole 훅으로 검색·상세 조회·부분 환불 상태를 관리하고, useTenantExperimentSlot으로
//   부분 환불 안전 체크리스트 실험 슬롯과 주문 테이블·OrderDetailPanel을 선언적으로 렌더링한다.
// [확인] src/app/orders/page.test.tsx(Vitest), e2e/auth-and-navigation.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 단일 검색 결과는 백엔드 상한 200건 제한을 따른다.

"use client";

import { Receipt, RefreshCw, Search } from "lucide-react";
import { OrderDetailPanel, OrderStatusBadge } from "@/components/orders/order-detail-panel";
import { useOrdersConsole } from "@/components/orders/use-orders-console";
import { PageContextGuide } from "@/components/page-context-guide";
import { ORDERS_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { useTenantExperimentSlot } from "@/hooks/use-tenant-experiment-slot";
import { cn, formatKrw, formatKstDateTime } from "@/lib/format";

export default function OrdersPage() {
  const ordersConsole = useOrdersConsole();
  const {
    variant: refundGuidanceVariant,
    isTreatment: showRefundGuidanceTreatment,
    observeVisibility: observeRefundGuidanceSlot,
  } = useTenantExperimentSlot("orders_refund_guidance", "control");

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
              value={ordersConsole.fromDate}
              onChange={(event) => ordersConsole.setFromDate(event.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="orders-to" className="block text-[11px] font-semibold text-slate-500 mb-1">종료 영업일</label>
            <input
              id="orders-to"
              type="date"
              value={ordersConsole.toDate}
              onChange={(event) => ordersConsole.setToDate(event.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
            />
          </div>
          <div>
            <label htmlFor="orders-store" className="block text-[11px] font-semibold text-slate-500 mb-1">매장</label>
            <select
              id="orders-store"
              value={ordersConsole.storeId}
              onChange={(event) => ordersConsole.setStoreId(event.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
            >
              <option value="">전체 매장</option>
              {ordersConsole.stores.map((store) => (
                <option key={store.id} value={store.id}>
                  {store.name} ({store.storeCode})
                </option>
              ))}
            </select>
          </div>
          <div>
            <label htmlFor="orders-platform" className="block text-[11px] font-semibold text-slate-500 mb-1">플랫폼</label>
            <select
              id="orders-platform"
              value={ordersConsole.platformCode}
              onChange={(event) => ordersConsole.setPlatformCode(event.target.value)}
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
              value={ordersConsole.statusFilter}
              onChange={(event) => ordersConsole.setStatusFilter(event.target.value)}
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
              value={ordersConsole.queryText}
              onChange={(event) => ordersConsole.setQueryText(event.target.value)}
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
            onClick={() => void ordersConsole.fetchOrders()}
            disabled={ordersConsole.loading}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 cursor-pointer"
          >
            {ordersConsole.loading ? <RefreshCw className="h-3.5 w-3.5 animate-spin" /> : <Search className="h-3.5 w-3.5" />}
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
          <span className="text-xs font-semibold text-slate-500">{ordersConsole.orders.length}건</span>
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
              {ordersConsole.orders.length === 0 ? (
                <tr>
                  <td colSpan={9} className="py-10 text-center text-slate-400">
                    조건에 해당하는 배달 주문이 없습니다.
                  </td>
                </tr>
              ) : (
                ordersConsole.orders.map((order) => (
                  <tr
                    key={order.id}
                    onClick={() => void ordersConsole.selectOrder(order.id)}
                    className={cn(
                      "cursor-pointer transition",
                      ordersConsole.selectedOrderId === order.id ? "bg-indigo-50/70" : "hover:bg-slate-50/80"
                    )}
                  >
                    <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{order.businessDate}</td>
                    <td className="py-3 pr-3 font-mono font-semibold text-indigo-700">{order.externalOrderId}</td>
                    <td className="py-3 pr-3 text-slate-700">{order.storeName}</td>
                    <td className="py-3 pr-3 font-mono text-[11px] text-slate-600">{order.platformCode}</td>
                    <td className="py-3 pr-3">
                      <OrderStatusBadge status={order.orderStatus} />
                    </td>
                    <td className="py-3 pr-3 text-right tabular-nums">{formatKrw(order.grossAmountKrw)}</td>
                    <td className="py-3 pr-3 text-right tabular-nums text-slate-500">{formatKrw(order.deliveryFeeKrw)}</td>
                    <td className="py-3 pr-3 text-right tabular-nums font-bold text-slate-900">
                      {formatKrw(order.netPaymentKrw)}
                    </td>
                    <td className="py-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(order.orderedAt)}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>

      {/* 1:1 Order Drill-Down & Partial Refund */}
      {ordersConsole.loadingDetail && (
        <section className="bg-white rounded-2xl border border-slate-200/80 p-6 text-center text-xs text-slate-500">
          주문 1:1 상세 원장·전표 내역을 불러오는 중...
        </section>
      )}

      {ordersConsole.orderDetail && !ordersConsole.loadingDetail && (
        <OrderDetailPanel
          detail={ordersConsole.orderDetail}
          canWrite={ordersConsole.canWrite}
          refundDate={ordersConsole.refundDate}
          refundAmount={ordersConsole.refundAmount}
          refundIdemKey={ordersConsole.refundIdemKey}
          refundReason={ordersConsole.refundReason}
          submittingRefund={ordersConsole.submittingRefund}
          onRefundDateChange={ordersConsole.setRefundDate}
          onRefundAmountChange={ordersConsole.setRefundAmount}
          onRefundIdemKeyChange={ordersConsole.setRefundIdemKey}
          onRefundReasonChange={ordersConsole.setRefundReason}
          onSubmitPartialRefund={ordersConsole.submitPartialRefund}
        />
      )}
    </div>
  );
}
