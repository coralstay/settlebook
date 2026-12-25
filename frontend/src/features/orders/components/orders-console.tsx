// ---
// title: frontend/src/features/orders/components/orders-console.tsx
// description: '주문 검색 필터·목록·부분 환불 A/B 실험 슬롯·1:1 상세 패널을 조합하는 주문 콘솔'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] app/orders/page.tsx를 얇은 라우트 진입점으로 유지하고 주문 콘솔 조합 UI를 orders 피처에 응집시킨다.
// [동작] useOrdersConsole과 useTenantExperimentSlot을 조합해 맥락 안내·실험 슬롯·필터 바·주문 표·상세 패널을 렌더링한다.
// [확인] src/app/orders/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 단일 검색 결과는 백엔드 상한 100건 조회 기준으로 동작한다.

"use client";

import { PageContextGuide } from "@/components/common/page-context-guide";
import { SnapshotRefreshControl } from "@/components/common/snapshot-refresh-control";
import { useTenantExperimentSlot } from "@/features/analytics";
import { OrderDetailPanel } from "@/features/orders/components/order-detail-panel";
import { OrdersFilterBar } from "@/features/orders/components/orders-filter-bar";
import { OrdersTable } from "@/features/orders/components/orders-table";
import { useOrdersConsole } from "@/features/orders/hooks/use-orders-console";
import { ORDERS_CONTEXT_GUIDE } from "@/features/orders/model/context-guide";

export function OrdersConsole() {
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

      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-xs font-medium text-slate-500">
          주문·부분 환불 원장은 수동 조회 시점 기준으로 표시됩니다.
        </p>
        <SnapshotRefreshControl
          lastFetchedAt={ordersConsole.lastFetchedAt}
          loading={ordersConsole.loading}
          onRefresh={() => void ordersConsole.fetchOrders()}
          trackId="orders-refresh"
        />
      </div>

      <OrdersFilterBar
        filters={ordersConsole.filters}
        stores={ordersConsole.stores}
        loading={ordersConsole.loading}
        onFilterChange={ordersConsole.updateFilter}
        onSearch={() => void ordersConsole.fetchOrders()}
      />

      <OrdersTable
        orders={ordersConsole.orders}
        selectedOrderId={ordersConsole.selectedOrderId}
        onSelectOrder={(orderId) => void ordersConsole.selectOrder(orderId)}
      />

      {ordersConsole.loadingDetail && (
        <section className="bg-white rounded-2xl border border-slate-200/80 p-6 text-center text-xs text-slate-500">
          주문 1:1 상세 원장·전표 내역을 불러오는 중...
        </section>
      )}

      {ordersConsole.orderDetail && !ordersConsole.loadingDetail && (
        <OrderDetailPanel
          detail={ordersConsole.orderDetail}
          canWrite={ordersConsole.canWrite}
          refundForm={ordersConsole.refundForm}
        />
      )}
    </div>
  );
}
